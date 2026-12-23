using System.Text;
using Windows.Devices.Bluetooth;
using Windows.Devices.Bluetooth.GenericAttributeProfile;

namespace SolumLabelStudio.Services;

public sealed class BleInspector
{
    public async Task<InspectResult> InspectAsync(ulong bluetoothAddress)
    {
        using var device = await BluetoothLEDevice.FromBluetoothAddressAsync(bluetoothAddress)
                           ?? throw new InvalidOperationException("Nelze otevrit BLE zarizeni.");

        var builder = new StringBuilder();
        builder.AppendLine($"Device: {device.Name}");
        builder.AppendLine($"Address: {bluetoothAddress:X12}");

        var services = await device.GetGattServicesAsync(BluetoothCacheMode.Uncached);
        builder.AppendLine($"Services status: {services.Status}");
        if (services.Status != GattCommunicationStatus.Success)
        {
            return new InspectResult(false, builder.ToString());
        }

        var hasSolum = false;
        foreach (var service in services.Services.OrderBy(s => s.Uuid.ToString()))
        {
            var isSolumService = service.Uuid == SolumProtocol.ServiceUuid;
            hasSolum |= isSolumService;
            builder.AppendLine($"{(isSolumService ? "*" : " ")} service {service.Uuid}");

            var characteristics = await service.GetCharacteristicsAsync(BluetoothCacheMode.Uncached);
            builder.AppendLine($"  chars status: {characteristics.Status}");
            if (characteristics.Status != GattCommunicationStatus.Success)
            {
                continue;
            }

            foreach (var characteristic in characteristics.Characteristics.OrderBy(c => c.Uuid.ToString()))
            {
                var marker = characteristic.Uuid == SolumProtocol.CommandRxUuid
                             || characteristic.Uuid == SolumProtocol.ResponseTxUuid
                             || characteristic.Uuid == SolumProtocol.DisplayStateUuid
                    ? "*"
                    : " ";
                builder.AppendLine($"  {marker} char {characteristic.Uuid} [{characteristic.CharacteristicProperties}]");
            }
        }

        return new InspectResult(hasSolum, builder.ToString());
    }
}

public sealed record InspectResult(bool HasSolumService, string Text);
