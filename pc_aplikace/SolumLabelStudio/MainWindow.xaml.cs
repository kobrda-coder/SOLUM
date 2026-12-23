using Microsoft.Win32;
using SolumLabelStudio.Models;
using SolumLabelStudio.Services;
using System.IO;
using System.Windows;
using System.Windows.Media;

namespace SolumLabelStudio;

public partial class MainWindow : Window
{
    private readonly KnownLabelStore _knownLabels = new();
    private readonly PanelProfileStore _panelProfiles = new();
    private readonly BleInspector _inspector = new();
    private readonly BleScanner _scanner;
    private BleDeviceItem? _selectedDevice;
    private byte[]? _packedBitmap;
    private PanelProfile _currentProfile = PanelProfile.Small;
    private bool _updatingProfileSelection;

    public MainWindow()
    {
        InitializeComponent();
        _scanner = new BleScanner(_knownLabels);
        PanelProfileCombo.ItemsSource = PanelProfile.All;
        PanelProfileCombo.SelectedItem = _currentProfile;
        ApplyPanelProfileVisuals();
        SetBusy(false);
        Log("Aplikace pripravena. Nejdriv dejte Vyhledat stitky.");
    }

    private async void ScanButton_Click(object sender, RoutedEventArgs e)
    {
        await RunUiTaskAsync("Hledam BLE zarizeni...", async () =>
        {
            DeviceList.ItemsSource = null;
            var devices = await _scanner.ScanAsync(TimeSpan.FromSeconds(6), CancellationToken.None);
            foreach (var device in devices)
            {
                ApplyPanelBadge(device);
            }
            DeviceList.ItemsSource = devices;
            Log($"Nalezeno zarizeni: {devices.Count}");
            if (devices.Count > 0)
            {
                DeviceList.SelectedItem = devices.FirstOrDefault(d => d.IsSolum) ?? devices[0];
            }
        });
    }

    private async void InfoButton_Click(object sender, RoutedEventArgs e)
    {
        if (!RequireDevice())
        {
            return;
        }

        await RunUiTaskAsync("Ctu info ze stitku...", async () =>
        {
            await using var client = CreateBleClient(forUpload: false);
            await client.ConnectAsync();
            var info = await client.GetInfoTextAsync();
            var displayState = await client.ReadDisplayStateAsync();
            RememberSelectedLabel();
            Log($"Info {LabelName}: {info}; display state {displayState}");
        });
    }

    private async void InspectButton_Click(object sender, RoutedEventArgs e)
    {
        if (!RequireDevice())
        {
            return;
        }

        await RunUiTaskAsync("Inspectuji BLE sluzby...", async () =>
        {
            var result = await _inspector.InspectAsync(_selectedDevice!.BluetoothAddress);
            Log(result.Text.TrimEnd());
            if (result.HasSolumService)
            {
                RememberSelectedLabel();
                Log($"SOLUM service nalezena. Zarizeni ulozeno jako {LabelName}.");
            }
            else
            {
                Log("SOLUM service na tomto zarizeni nebyla nalezena.");
            }
        });
    }

    private async void TextButton_Click(object sender, RoutedEventArgs e)
    {
        if (!RequireDevice())
        {
            return;
        }

        await RunUiTaskAsync("Ctu textovy buffer...", async () =>
        {
            await using var client = CreateBleClient(forUpload: false);
            await client.ConnectAsync();
            var text = await client.GetTextAsync();
            Log($"Text {LabelName}: {text}");
        });
    }

    private void OpenImageButton_Click(object sender, RoutedEventArgs e)
    {
        var dialog = new OpenFileDialog
        {
            Filter = "Obrazky|*.png;*.jpg;*.jpeg;*.bmp|Vsechny soubory|*.*",
            Title = "Vybrat obrazek pro stitek"
        };

        if (dialog.ShowDialog(this) != true)
        {
            return;
        }

        try
        {
            ImagePathText.Text = dialog.FileName;
            PreviewImage.Source = BitmapPacker.LoadPreview(dialog.FileName, _currentProfile);
            _packedBitmap = BitmapPacker.LoadAndPack(dialog.FileName, _currentProfile);
            Log($"Obrazek pripraven: {_packedBitmap.Length} B pro {_currentProfile.Title}.");
        }
        catch (Exception ex)
        {
            Log($"Chyba pri nacitani obrazku: {ex.Message}");
            MessageBox.Show(this, ex.Message, "Obrazek", MessageBoxButton.OK, MessageBoxImage.Error);
        }
    }

    private async void UploadButton_Click(object sender, RoutedEventArgs e)
    {
        if (!RequireDevice())
        {
            return;
        }

        if (_packedBitmap is null)
        {
            MessageBox.Show(this, "Nejdriv vyberte obrazek.", "Upload", MessageBoxButton.OK, MessageBoxImage.Information);
            return;
        }

        await RunUiTaskAsync("Odesilam obrazek do stitku...", async () =>
        {
            var progress = new Progress<string>(Log);
            var timeout = UploadTimeoutForProfile(_currentProfile);
            Log($"Upload profil {_currentProfile.Title}, timeout {timeout.TotalSeconds:0} s.");
            await using var client = CreateBleClient(forUpload: true);
            await client.ConnectAsync();
            await client.UploadBitmapAsync(_packedBitmap, progress, CancellationToken.None);
            await Task.Delay(_currentProfile.UsesBigBitmapProtocol ? TimeSpan.FromSeconds(2) : TimeSpan.FromMilliseconds(400));
            var displayState = await client.ReadDisplayStateAsync();
            Log($"Hotovo: obrazek odeslan do {LabelName} pro {_currentProfile.Title}. Display state {displayState}");
        });
    }

    private void ClearCacheButton_Click(object sender, RoutedEventArgs e)
    {
        if (!RequireDevice())
        {
            return;
        }

        var keyName = BleCacheCleaner.DeviceKeyName(_selectedDevice!);
        var answer = MessageBox.Show(
            this,
            $"Vymazat Windows BLE cache pro {_selectedDevice!.Name}?\n\nRegistry klic:\nHKLM\\SYSTEM\\CurrentControlSet\\Services\\BTHPORT\\Parameters\\Devices\\{keyName}\n\nAplikace spusti PowerShell jako administrator a pred smazanim vytvori zalohu .reg na plose.",
            "Vymazat BLE cache",
            MessageBoxButton.YesNo,
            MessageBoxImage.Warning);

        if (answer != MessageBoxResult.Yes)
        {
            return;
        }

        try
        {
            BleCacheCleaner.ClearWithElevation(_selectedDevice);
            Log($"Spusteno mazani BLE cache pro {LabelName}. Potvrdte UAC okno administratora.");
        }
        catch (Exception ex)
        {
            Log($"Cache cleanup se nepodaril spustit: {ex.Message}");
            MessageBox.Show(this, ex.Message, "BLE cache", MessageBoxButton.OK, MessageBoxImage.Error);
        }
    }

    private void DeviceList_SelectionChanged(object sender, System.Windows.Controls.SelectionChangedEventArgs e)
    {
        _selectedDevice = DeviceList.SelectedItem as BleDeviceItem;
        if (_selectedDevice is null)
        {
            SelectedDeviceText.Text = "";
            return;
        }

        var hasRememberedProfile = _panelProfiles.TryGet(_selectedDevice.BluetoothAddress, out var rememberedProfile);
        var guessedProfile = PanelProfileGuesser.Guess(_selectedDevice);
        var autoProfile = hasRememberedProfile ? rememberedProfile : guessedProfile ?? PanelProfile.Small;
        SetCurrentProfile(autoProfile, updateCombo: true);
        ApplyPanelBadge(_selectedDevice);
        SelectedDeviceText.Text = $"Vybrano: {_selectedDevice.Name} / {_selectedDevice.AddressText} / {_currentProfile.Title}";
        if (!hasRememberedProfile && guessedProfile is not null)
        {
            _panelProfiles.Set(_selectedDevice.BluetoothAddress, autoProfile);
            ApplyPanelBadge(_selectedDevice);
            Log($"Profil panelu odhadnut automaticky: {_currentProfile.Title}.");
        }
    }

    private void PanelProfileCombo_SelectionChanged(object sender, System.Windows.Controls.SelectionChangedEventArgs e)
    {
        if (_updatingProfileSelection)
        {
            return;
        }

        if (PanelProfileCombo.SelectedItem is not PanelProfile profile)
        {
            return;
        }

        SetCurrentProfile(profile, updateCombo: false);
        if (_selectedDevice is not null)
        {
            _panelProfiles.Set(_selectedDevice.BluetoothAddress, profile);
            ApplyPanelBadge(_selectedDevice);
            DeviceList.Items.Refresh();
            SelectedDeviceText.Text = $"Vybrano: {_selectedDevice.Name} / {_selectedDevice.AddressText} / {_currentProfile.Title}";
            Log($"Panel pro {LabelName} nastaven na {_currentProfile.Title}.");
        }

        if (!string.IsNullOrWhiteSpace(ImagePathText.Text) && File.Exists(ImagePathText.Text))
        {
            try
            {
                PreviewImage.Source = BitmapPacker.LoadPreview(ImagePathText.Text, _currentProfile);
                _packedBitmap = BitmapPacker.LoadAndPack(ImagePathText.Text, _currentProfile);
                Log($"Obrazek prepocitan pro {_currentProfile.Title}: {_packedBitmap.Length} B.");
            }
            catch (Exception ex)
            {
                Log($"Prepocet obrazku selhal: {ex.Message}");
            }
        }
    }

    private bool RequireDevice()
    {
        if (_selectedDevice is not null)
        {
            return true;
        }

        MessageBox.Show(this, "Nejdriv vyberte stitek ze scan listu.", "Bluetooth", MessageBoxButton.OK, MessageBoxImage.Information);
        return false;
    }

    private async Task RunUiTaskAsync(string status, Func<Task> action)
    {
        try
        {
            SetBusy(true);
            StatusText.Text = status;
            Log(status);
            await action();
            StatusText.Text = "Pripraveno";
        }
        catch (Exception ex)
        {
            StatusText.Text = "Chyba";
            Log($"Chyba: {ex.Message}");
            MessageBox.Show(this, ex.Message, "SOLUM Label Studio", MessageBoxButton.OK, MessageBoxImage.Error);
        }
        finally
        {
            SetBusy(false);
        }
    }

    private void SetBusy(bool busy)
    {
        ScanButton.IsEnabled = !busy;
        InfoButton.IsEnabled = !busy;
        TextButton.IsEnabled = !busy;
        InspectButton.IsEnabled = !busy;
        OpenImageButton.IsEnabled = !busy;
        UploadButton.IsEnabled = !busy;
        ClearCacheButton.IsEnabled = !busy;
    }

    private void Log(string message)
    {
        LogText.AppendText($"[{DateTime.Now:HH:mm:ss}] {message}{Environment.NewLine}");
        LogText.ScrollToEnd();
    }

    private string LabelName => _selectedDevice?.Name ?? _selectedDevice?.AddressText ?? "<bez vyberu>";

    private void SetCurrentProfile(PanelProfile profile, bool updateCombo)
    {
        _currentProfile = profile;
        ApplyPanelProfileVisuals();
        if (updateCombo)
        {
            _updatingProfileSelection = true;
            PanelProfileCombo.SelectedItem = profile;
            _updatingProfileSelection = false;
        }
    }

    private void ApplyPanelProfileVisuals()
    {
        ProfileBadgeText.Text = _currentProfile.Title;
        PreviewInfoText.Text = $"Aktivni profil: {_currentProfile.Title}";
        PreviewImage.Width = 360;
        PreviewImage.Height = Math.Round(360.0 * _currentProfile.Height / _currentProfile.Width);
    }

    private SolumBleClient CreateBleClient(bool forUpload)
    {
        var timeout = forUpload ? UploadTimeoutForProfile(_currentProfile) : CommandTimeoutForProfile(_currentProfile);
        return new SolumBleClient(_selectedDevice!.BluetoothAddress, timeout, _currentProfile);
    }

    private static TimeSpan CommandTimeoutForProfile(PanelProfile profile)
    {
        return profile.UsesBigBitmapProtocol ? TimeSpan.FromSeconds(30) : TimeSpan.FromSeconds(10);
    }

    private static TimeSpan UploadTimeoutForProfile(PanelProfile profile)
    {
        return profile.UsesBigBitmapProtocol ? TimeSpan.FromSeconds(180) : TimeSpan.FromSeconds(12);
    }

    private void RememberSelectedLabel()
    {
        if (_selectedDevice is null)
        {
            return;
        }

        var savedName = _knownLabels.RememberSolum(_selectedDevice.BluetoothAddress, _selectedDevice.Name);
        _selectedDevice = new BleDeviceItem
        {
            BluetoothAddress = _selectedDevice.BluetoothAddress,
            Name = savedName,
            Rssi = _selectedDevice.Rssi,
            IsSolum = true,
            PanelBadge = _selectedDevice.PanelBadge,
            PanelDetail = _selectedDevice.PanelDetail,
            PanelBadgeBackground = _selectedDevice.PanelBadgeBackground,
            PanelBadgeForeground = _selectedDevice.PanelBadgeForeground
        };
        SelectedDeviceText.Text = $"Vybrano: {_selectedDevice.Name} / {_selectedDevice.AddressText} / {_currentProfile.Title}";
    }

    private void ApplyPanelBadge(BleDeviceItem device)
    {
        var hasRememberedProfile = _panelProfiles.TryGet(device.BluetoothAddress, out var rememberedProfile);
        var guessedProfile = PanelProfileGuesser.Guess(device);

        if (hasRememberedProfile)
        {
            SetPanelBadge(device, rememberedProfile, "Ulozeny profil pro tento stitek.");
            return;
        }

        if (guessedProfile is not null)
        {
            SetPanelBadge(device, guessedProfile, "Automaticky odhad podle znameho stitku.");
            return;
        }

        device.PanelBadge = "NEURCENO";
        device.PanelDetail = "Profil jeste neni ulozen. Vyberte panel rucne.";
        device.PanelBadgeBackground = Brush("#E5E7EB");
        device.PanelBadgeForeground = Brush("#374151");
    }

    private static void SetPanelBadge(BleDeviceItem device, PanelProfile profile, string detail)
    {
        var isBig = string.Equals(profile.Id, PanelProfile.Big.Id, StringComparison.OrdinalIgnoreCase);
        device.PanelBadge = isBig ? "BIG" : "SMALL";
        device.PanelDetail = detail;
        device.PanelBadgeBackground = Brush(isBig ? "#FDE68A" : "#DBEAFE");
        device.PanelBadgeForeground = Brush(isBig ? "#92400E" : "#1D4ED8");
    }

    private static Brush Brush(string color)
    {
        return new SolidColorBrush((Color)ColorConverter.ConvertFromString(color));
    }
}
