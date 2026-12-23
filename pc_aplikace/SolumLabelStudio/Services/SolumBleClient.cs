using SolumLabelStudio.Models;
using System.Buffers.Binary;
using System.Text;
using Windows.Devices.Bluetooth;
using Windows.Devices.Bluetooth.GenericAttributeProfile;
using Windows.Storage.Streams;

namespace SolumLabelStudio.Services;

public sealed class SolumBleClient : IAsyncDisposable
{
    private readonly ulong _address;
    private readonly TimeSpan _timeout;
    private readonly PanelProfile _profile;
    private BluetoothLEDevice? _device;
    private GattCharacteristic? _commandRx;
    private GattCharacteristic? _responseTx;
    private GattCharacteristic? _displayState;
    private byte _sequence = 1;
    private TaskCompletionSource<SolumResponse>? _pendingResponse;
    private byte _pendingCommand;
    private byte _pendingSequence;

    public SolumBleClient(ulong address, TimeSpan timeout, PanelProfile profile)
    {
        _address = address;
        _timeout = timeout;
        _profile = profile;
    }

    public async Task ConnectAsync()
    {
        _device = await BluetoothLEDevice.FromBluetoothAddressAsync(_address)
                  ?? throw new InvalidOperationException("Nelze otevrit BLE zarizeni.");

        var services = await _device.GetGattServicesForUuidAsync(SolumProtocol.ServiceUuid, BluetoothCacheMode.Uncached);
        if (services.Status != GattCommunicationStatus.Success || services.Services.Count == 0)
        {
            throw new InvalidOperationException("SOLUM GATT service nebyla nalezena.");
        }

        var service = services.Services[0];
        _commandRx = await GetCharacteristicAsync(service, SolumProtocol.CommandRxUuid);
        _responseTx = await GetCharacteristicAsync(service, SolumProtocol.ResponseTxUuid);
        _displayState = await GetCharacteristicAsync(service, SolumProtocol.DisplayStateUuid);

        _responseTx.ValueChanged += OnResponseReceived;
        var notifyStatus = await _responseTx.WriteClientCharacteristicConfigurationDescriptorAsync(
            GattClientCharacteristicConfigurationDescriptorValue.Notify);
        if (notifyStatus != GattCommunicationStatus.Success)
        {
            throw new InvalidOperationException("Nelze zapnout notifikace odpovedi.");
        }
    }

    public async Task<string> GetInfoTextAsync()
    {
        var response = await SendCommandAsync(SolumProtocol.CmdGetInfo, Array.Empty<byte>());
        EnsureOk(response, "GET_INFO");
        if (response.Payload.Length != 11)
        {
            return $"GET_INFO vratil {response.Payload.Length} B: {Convert.ToHexString(response.Payload)}";
        }

        var capabilities = BinaryPrimitives.ReadUInt32LittleEndian(response.Payload.AsSpan(4, 4));
        var battery = BinaryPrimitives.ReadUInt16LittleEndian(response.Payload.AsSpan(8, 2));
        return $"FW {response.Payload[1]}.{response.Payload[2]}.{response.Payload[3]}, protocol {response.Payload[0]}, battery {battery} mV, capabilities 0x{capabilities:X8}, display {response.Payload[10]}";
    }

    public async Task<string> GetTextAsync()
    {
        var response = await SendCommandAsync(SolumProtocol.CmdGetText, Array.Empty<byte>());
        EnsureOk(response, "GET_TEXT");
        return Encoding.UTF8.GetString(response.Payload);
    }

    public async Task UploadBitmapAsync(byte[] bitmap, IProgress<string>? progress, CancellationToken cancellationToken)
    {
        if (bitmap.Length != _profile.PackedLength)
        {
            throw new ArgumentException($"Bitmapa musi mit {_profile.PackedLength} B.", nameof(bitmap));
        }

        var begin = SolumProtocol.BuildBitmapBeginPayload(_profile, bitmap.Length);

        EnsureOk(await SendCommandAsync(SolumProtocol.CmdBitmapBegin, begin), "BITMAP_BEGIN");

        var chunks = 0;
        for (var offset = 0; offset < bitmap.Length; offset += _profile.MaxChunkData)
        {
            cancellationToken.ThrowIfCancellationRequested();
            var count = Math.Min(_profile.MaxChunkData, bitmap.Length - offset);
            var payload = new byte[_profile.ChunkHeaderSize + count];
            if (_profile.UsesBigBitmapProtocol)
            {
                BinaryPrimitives.WriteUInt32LittleEndian(payload.AsSpan(0, 4), (uint)offset);
            }
            else
            {
                BinaryPrimitives.WriteUInt16LittleEndian(payload.AsSpan(0, 2), (ushort)offset);
            }
            System.Buffer.BlockCopy(bitmap, offset, payload, _profile.ChunkHeaderSize, count);
            EnsureOk(await SendCommandAsync(SolumProtocol.CmdBitmapChunk, payload), $"BITMAP_CHUNK @{offset}");
            chunks++;
            if (chunks % 25 == 0 || offset + count >= bitmap.Length)
            {
                progress?.Report($"Odeslano {offset + count}/{bitmap.Length} B");
            }
        }

        EnsureOk(await SendCommandAsync(SolumProtocol.CmdBitmapCommit, Array.Empty<byte>()), "BITMAP_COMMIT");
    }

    public async Task<byte> ReadDisplayStateAsync()
    {
        if (_displayState is null)
        {
            throw new InvalidOperationException("Klient neni pripojeny.");
        }

        var result = await _displayState.ReadValueAsync(BluetoothCacheMode.Uncached);
        if (result.Status != GattCommunicationStatus.Success)
        {
            throw new InvalidOperationException($"Cteni Display State selhalo: {result.Status}");
        }

        var reader = DataReader.FromBuffer(result.Value);
        return reader.ReadByte();
    }

    private async Task<SolumResponse> SendCommandAsync(byte commandId, byte[] payload)
    {
        if (_commandRx is null)
        {
            throw new InvalidOperationException("Klient neni pripojeny.");
        }

        var sequence = NextSequence();
        var request = SolumProtocol.BuildRequest(commandId, sequence, payload);
        _pendingCommand = commandId;
        _pendingSequence = sequence;
        _pendingResponse = new TaskCompletionSource<SolumResponse>(TaskCreationOptions.RunContinuationsAsynchronously);

        var writer = new DataWriter();
        writer.WriteBytes(request);
        var status = await _commandRx.WriteValueAsync(writer.DetachBuffer(), GattWriteOption.WriteWithResponse);
        if (status != GattCommunicationStatus.Success)
        {
            throw new InvalidOperationException($"BLE write selhal: {status}");
        }

        var completed = await Task.WhenAny(_pendingResponse.Task, Task.Delay(_timeout));
        if (completed != _pendingResponse.Task)
        {
            throw new TimeoutException("Stitek neodpovedel v limitu.");
        }

        return await _pendingResponse.Task;
    }

    private void OnResponseReceived(GattCharacteristic sender, GattValueChangedEventArgs args)
    {
        var data = new byte[args.CharacteristicValue.Length];
        DataReader.FromBuffer(args.CharacteristicValue).ReadBytes(data);
        var response = SolumProtocol.ParseResponse(data);
        if (response.CommandId == _pendingCommand && response.Sequence == _pendingSequence)
        {
            _pendingResponse?.TrySetResult(response);
        }
    }

    private byte NextSequence()
    {
        var result = _sequence;
        _sequence++;
        if (_sequence == 0)
        {
            _sequence = 1;
        }

        return result;
    }

    private static void EnsureOk(SolumResponse response, string commandName)
    {
        if (response.Status != 0)
        {
            throw new InvalidOperationException($"{commandName} selhal: {response.StatusName}");
        }
    }

    private static async Task<GattCharacteristic> GetCharacteristicAsync(GattDeviceService service, Guid uuid)
    {
        var result = await service.GetCharacteristicsForUuidAsync(uuid, BluetoothCacheMode.Uncached);
        if (result.Status != GattCommunicationStatus.Success || result.Characteristics.Count == 0)
        {
            throw new InvalidOperationException($"Nenalezena charakteristika {uuid}.");
        }

        return result.Characteristics[0];
    }

    public async ValueTask DisposeAsync()
    {
        if (_responseTx is not null)
        {
            _responseTx.ValueChanged -= OnResponseReceived;
            await _responseTx.WriteClientCharacteristicConfigurationDescriptorAsync(
                GattClientCharacteristicConfigurationDescriptorValue.None);
        }

        _device?.Dispose();
    }
}
