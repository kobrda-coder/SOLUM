using SolumLabelStudio.Models;
using System.IO;
using System.Text.Json;

namespace SolumLabelStudio.Services;

public sealed class PanelProfileStore
{
    private readonly string _path;
    private readonly Dictionary<string, string> _profiles;

    public PanelProfileStore()
    {
        var dir = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "SolumLabelStudio");
        Directory.CreateDirectory(dir);
        _path = Path.Combine(dir, "panel_profiles.json");
        _profiles = Load();
    }

    public PanelProfile Get(ulong bluetoothAddress)
    {
        return _profiles.TryGetValue(Key(bluetoothAddress), out var id)
            ? PanelProfile.FromId(id)
            : PanelProfile.Small;
    }

    public bool TryGet(ulong bluetoothAddress, out PanelProfile profile)
    {
        if (_profiles.TryGetValue(Key(bluetoothAddress), out var id))
        {
            profile = PanelProfile.FromId(id);
            return true;
        }

        profile = PanelProfile.Small;
        return false;
    }

    public void Set(ulong bluetoothAddress, PanelProfile profile)
    {
        _profiles[Key(bluetoothAddress)] = profile.Id;
        Save();
    }

    private Dictionary<string, string> Load()
    {
        try
        {
            if (!File.Exists(_path))
            {
                return new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            }

            return JsonSerializer.Deserialize<Dictionary<string, string>>(File.ReadAllText(_path))
                   ?? new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        }
        catch
        {
            return new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        }
    }

    private void Save()
    {
        var json = JsonSerializer.Serialize(_profiles, new JsonSerializerOptions { WriteIndented = true });
        File.WriteAllText(_path, json);
    }

    private static string Key(ulong bluetoothAddress)
    {
        return bluetoothAddress.ToString("X12");
    }
}
