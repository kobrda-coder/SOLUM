using SolumLabelStudio.Models;
using Windows.Devices.Bluetooth.Advertisement;

namespace SolumLabelStudio.Services;

public sealed class BleScanner
{
    private readonly KnownLabelStore _knownLabels;

    public BleScanner(KnownLabelStore knownLabels)
    {
        _knownLabels = knownLabels;
    }

    public async Task<IReadOnlyList<BleDeviceItem>> ScanAsync(TimeSpan duration, CancellationToken cancellationToken)
    {
        var devices = new Dictionary<ulong, BleDeviceItem>();
        using var finished = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        var watcher = new BluetoothLEAdvertisementWatcher
        {
            ScanningMode = BluetoothLEScanningMode.Active
        };

        watcher.Received += (_, args) =>
        {
            var advertisedName = string.IsNullOrWhiteSpace(args.Advertisement.LocalName)
                ? "<bez jmena>"
                : args.Advertisement.LocalName.Trim();
            var knownName = _knownLabels.TryGetName(args.BluetoothAddress);
            var name = knownName ?? advertisedName;
            var isSolum = name.StartsWith("SOLUM-", StringComparison.OrdinalIgnoreCase)
                          || args.Advertisement.ServiceUuids.Any(u => u == SolumProtocol.ServiceUuid);

            if (!isSolum && advertisedName == "<bez jmena>")
            {
                return;
            }

            devices[args.BluetoothAddress] = new BleDeviceItem
            {
                BluetoothAddress = args.BluetoothAddress,
                Name = name,
                Rssi = args.RawSignalStrengthInDBm,
                IsSolum = isSolum
            };
        };

        watcher.Start();
        try
        {
            await Task.Delay(duration, finished.Token);
        }
        catch (TaskCanceledException)
        {
        }
        finally
        {
            watcher.Stop();
        }

        return devices.Values
            .OrderByDescending(d => d.IsSolum)
            .ThenByDescending(d => d.Name.StartsWith("SOLUM-", StringComparison.OrdinalIgnoreCase))
            .ThenByDescending(d => d.Rssi)
            .ToList();
    }
}
