using System.IO;
using System.Text.Json;

namespace SolumLabelStudio.Services;

public sealed class KnownLabelStore
{
    private readonly string _path;
    private readonly Dictionary<string, string> _names;

    public KnownLabelStore()
    {
        var dir = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "SolumLabelStudio");
        Directory.CreateDirectory(dir);
        _path = Path.Combine(dir, "known_labels.json");
        _names = Load();
    }

    public string? TryGetName(ulong bluetoothAddress)
    {
        return _names.TryGetValue(Key(bluetoothAddress), out var name) ? name : null;
    }

    public string RememberSolum(ulong bluetoothAddress, string? advertisedName = null)
    {
        var name = !string.IsNullOrWhiteSpace(advertisedName) && advertisedName.StartsWith("SOLUM-", StringComparison.OrdinalIgnoreCase)
            ? advertisedName.Trim().ToUpperInvariant()
            : BuildAlias(bluetoothAddress);
        _names[Key(bluetoothAddress)] = name;
        Save();
        return name;
    }

    public static string BuildAlias(ulong bluetoothAddress)
    {
        var raw = bluetoothAddress.ToString("X12");
        return $"SOLUM-{raw.Substring(8, 4)}";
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
        var json = JsonSerializer.Serialize(_names, new JsonSerializerOptions { WriteIndented = true });
        File.WriteAllText(_path, json);
    }

    private static string Key(ulong bluetoothAddress)
    {
        return bluetoothAddress.ToString("X12");
    }
}
