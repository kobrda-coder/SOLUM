using System.Windows.Media;

namespace SolumLabelStudio.Models;

public sealed class BleDeviceItem
{
    public ulong BluetoothAddress { get; init; }
    public string Name { get; init; } = "";
    public short Rssi { get; init; }
    public bool IsSolum { get; init; }
    public string PanelBadge { get; set; } = "NEURCENO";
    public string PanelDetail { get; set; } = "Profil panelu zatim neni urcen.";
    public Brush PanelBadgeBackground { get; set; } = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#E5E7EB"));
    public Brush PanelBadgeForeground { get; set; } = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#374151"));

    public string AddressText
    {
        get
        {
            var raw = BluetoothAddress.ToString("X12");
            return string.Join(":", Enumerable.Range(0, 6).Select(i => raw.Substring(i * 2, 2)));
        }
    }

    public string DisplayText => $"{(IsSolum ? "*" : " ")} {Name,-18} [{PanelBadge}] {AddressText} RSSI={Rssi}";
}
