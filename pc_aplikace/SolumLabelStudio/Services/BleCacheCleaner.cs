using SolumLabelStudio.Models;
using System.Diagnostics;
using System.IO;
using System.Text;

namespace SolumLabelStudio.Services;

public static class BleCacheCleaner
{
    public static string DeviceKeyName(BleDeviceItem device)
    {
        return device.BluetoothAddress.ToString("x12");
    }

    public static void ClearWithElevation(BleDeviceItem device)
    {
        var keyName = DeviceKeyName(device);
        var backupPath = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory),
            $"solum_ble_cache_backup_{keyName}_{DateTime.Now:yyyyMMdd_HHmmss}.reg");

        var script = $@"
$ErrorActionPreference = 'Continue'
$regPath = 'HKLM\SYSTEM\CurrentControlSet\Services\BTHPORT\Parameters\Devices\{keyName}'
$backup = '{backupPath}'
Write-Host 'SOLUM BLE cache cleanup'
Write-Host 'Device cache key:' $regPath
reg.exe export $regPath $backup /y
reg.exe delete $regPath /f
Write-Host ''
Write-Host 'Hotovo. Pokud stitek porad hlasi stare charakteristiky, vypnete/zapnete Bluetooth nebo odpojte/pripojte BT adapter.'
Start-Sleep -Seconds 2
";

        var encoded = Convert.ToBase64String(Encoding.Unicode.GetBytes(script));
        var startInfo = new ProcessStartInfo
        {
            FileName = "powershell.exe",
            Arguments = $"-NoProfile -ExecutionPolicy Bypass -EncodedCommand {encoded}",
            UseShellExecute = true,
            Verb = "runas",
            WindowStyle = ProcessWindowStyle.Normal
        };

        Process.Start(startInfo);
    }
}
