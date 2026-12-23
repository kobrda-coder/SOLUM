using SolumLabelStudio.Models;

namespace SolumLabelStudio.Services;

public static class PanelProfileGuesser
{
    private static readonly HashSet<string> KnownBigNames = new(StringComparer.OrdinalIgnoreCase)
    {
        "SOLUM-BFEE3",
    };

    private static readonly HashSet<string> KnownBigAddresses = new(StringComparer.OrdinalIgnoreCase)
    {
        "34:8D:13:22:FE:E3",
    };

    public static PanelProfile? Guess(BleDeviceItem device)
    {
        if (KnownBigNames.Contains(device.Name) || KnownBigAddresses.Contains(device.AddressText))
        {
            return PanelProfile.Big;
        }

        return null;
    }
}
