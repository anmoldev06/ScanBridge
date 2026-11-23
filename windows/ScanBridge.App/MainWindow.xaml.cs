using System.IO;
using System.Text.Json;
using System.Windows;
using System.Windows.Media.Imaging;
using ScanBridge.Core;
using ScanBridge.Core.Models;
using ScanBridge.Input;
using ScanBridge.Network;
using ScanBridge.Pairing;
using Forms = System.Windows.Forms;

namespace ScanBridge.App;

public partial class MainWindow : Window
{
    private readonly IPairingService _pairingService;
    private readonly IKeyboardInjector _keyboardInjector;
    private readonly IBarcodeServer _barcodeServer;
    private readonly DiscoveryBeacon _discoveryBeacon;
    private readonly DesktopUpdateService _updateService;

    private DesktopUpdateInfo? _availableUpdate;
    private InputSuffixOption _currentSuffix = InputSuffixOption.Enter;
    private InputInjectionMode _currentMode = InputInjectionMode.DirectTyping;
    private string _customDeviceName = string.Empty;
    private int _totalScans = 0;
    private int _totalInjections = 0;
    private Forms.NotifyIcon? _notifyIcon;
    private bool _isExplicitExit = false;
    private bool _runInBackground = false;
    private bool _isLoaded = false;
    private readonly HashSet<string> _trustedDevices = new(StringComparer.OrdinalIgnoreCase);
    private readonly object _trustedDevicesLock = new();
    private TaskCompletionSource<bool>? _approvalTcs;
    private readonly string _settingsFilePath = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
        "ScanBridge", "settings.json");

    public MainWindow()
    {
        _pairingService = new PairingService();
        _keyboardInjector = new WindowsKeyboardInjector();
        _barcodeServer = new BarcodeWebSocketServer();
        _discoveryBeacon = new DiscoveryBeacon();
        _updateService = new DesktopUpdateService();

        _barcodeServer.StateChanged += OnServerStateChanged;
        _barcodeServer.DeviceStatusChanged += OnDeviceStatusChanged;
        _barcodeServer.BarcodeReceived += OnBarcodeReceived;
        _barcodeServer.LogMessage += OnLogMessage;
        _barcodeServer.IsDeviceTrustedChecker = IsDeviceTrusted;
        _barcodeServer.ConnectionApprovalHandler = HandleConnectionApprovalRequestAsync;

        InitializeComponent();

        Loaded += OnWindowLoaded;
    }

    private void OnWindowLoaded(object sender, RoutedEventArgs e)
    {
        _isLoaded = true;
        LoadSettings();
        SetupSystemTray();
        RefreshPairingInfo();
        TxtDesktopCurrentVer.Text = $"v{_updateService.GetCurrentVersion()}";
        UpdateModeLabel();
        _ = StartServerAsync();
        _ = Task.Run(() => CheckForUpdatesAsync(silent: true));
    }

    private void UpdateModeLabel()
    {
        if (TxtCurrentModeLabel == null) return;
        string modeStr = _currentMode == InputInjectionMode.DirectTyping ? "Direct Typing" : "Auto Paste (Ctrl+V)";
        string suffixStr = _currentSuffix == InputSuffixOption.Enter ? "+ Enter" : (_currentSuffix == InputSuffixOption.Tab ? "+ Tab" : "(No Suffix)");
        TxtCurrentModeLabel.Text = $"{modeStr} {suffixStr}";
    }

    private void LoadSettings()
    {
        try
        {
            if (File.Exists(_settingsFilePath))
            {
                var json = File.ReadAllText(_settingsFilePath);
                var settings = JsonSerializer.Deserialize<AppSettings>(json);
                if (settings != null)
                {
                    _runInBackground = settings.MinimizeToTray;
                    ChkRunInBackground.IsChecked = _runInBackground;
                    _currentSuffix = settings.Suffix;
                    RadioSuffixEnter.IsChecked = _currentSuffix == InputSuffixOption.Enter;
                    RadioSuffixTab.IsChecked = _currentSuffix == InputSuffixOption.Tab;
                    RadioSuffixNone.IsChecked = _currentSuffix == InputSuffixOption.None;

                    _currentMode = settings.InjectionMode;
                    if (_currentMode == InputInjectionMode.DirectTyping)
                    {
                        RadioModeTyping.IsChecked = true;
                        RadioModePaste.IsChecked = false;
                    }
                    else
                    {
                        RadioModePaste.IsChecked = true;
                        RadioModeTyping.IsChecked = false;
                    }

                    _customDeviceName = settings.CustomDeviceName ?? string.Empty;
                    if (TxtCustomPcName != null)
                        TxtCustomPcName.Text = string.IsNullOrWhiteSpace(_customDeviceName) ? Environment.MachineName : _customDeviceName;
                    _barcodeServer.ServerName = string.IsNullOrWhiteSpace(_customDeviceName) ? Environment.MachineName : _customDeviceName;

                    if (settings.TrustedDevices != null)
                    {
                        lock (_trustedDevicesLock)
                        {
                            _trustedDevices.Clear();
                            foreach (var dev in settings.TrustedDevices)
                            {
                                if (!string.IsNullOrWhiteSpace(dev))
                                    _trustedDevices.Add(dev.Trim());
                            }
                        }
                    }

                    UpdateModeLabel();
                    return;
                }
            }
        }
        catch { }

        // Default: Run in background is disabled (so closing [X] completely closes the app)
        _runInBackground = false;
        ChkRunInBackground.IsChecked = false;
        RadioModeTyping.IsChecked = true;
        RadioModePaste.IsChecked = false;
        _currentMode = InputInjectionMode.DirectTyping;
        RadioSuffixEnter.IsChecked = true;
        _customDeviceName = string.Empty;
        if (TxtCustomPcName != null)
            TxtCustomPcName.Text = Environment.MachineName;
        _barcodeServer.ServerName = Environment.MachineName;
        UpdateModeLabel();
    }

    private void SaveSettings()
    {
        try
        {
            var dir = Path.GetDirectoryName(_settingsFilePath);
            if (!string.IsNullOrEmpty(dir)) Directory.CreateDirectory(dir);

            List<string> trusted;
            lock (_trustedDevicesLock)
            {
                trusted = _trustedDevices.ToList();
            }

            var settings = new AppSettings
            {
                MinimizeToTray = _runInBackground,
                Suffix = _currentSuffix,
                InjectionMode = _currentMode,
                SettleDelayMs = 125,
                CustomDeviceName = _customDeviceName,
                TrustedDevices = trusted
            };
            File.WriteAllText(_settingsFilePath, JsonSerializer.Serialize(settings));
        }
        catch { }
    }

    private bool IsDeviceTrusted(string deviceName, string endpoint)
    {
        lock (_trustedDevicesLock)
        {
            string ip = endpoint.Split(':')[0].Trim();
            return _trustedDevices.Contains(deviceName)
                || _trustedDevices.Contains(ip)
                || _trustedDevices.Contains($"{deviceName}@{ip}");
        }
    }

    private async Task<bool> HandleConnectionApprovalRequestAsync(ConnectionApprovalRequest req)
    {
        return await Dispatcher.InvokeAsync(async () =>
        {
            // Restore window if minimized or hidden in system tray
            if (WindowState == WindowState.Minimized || Visibility != Visibility.Visible)
            {
                Show();
                WindowState = WindowState.Normal;
            }
            Activate();
            Topmost = true;
            Topmost = false;
            Focus();

            TxtReqDeviceName.Text = req.DeviceName;
            TxtReqDeviceIp.Text = req.Endpoint;
            ChkRememberDevice.IsChecked = true;
            OverlayConnectionRequest.Visibility = Visibility.Visible;

            _approvalTcs = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);

            using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(35));
            cts.Token.Register(() => _approvalTcs.TrySetResult(false));

            bool approved = false;
            try
            {
                approved = await _approvalTcs.Task;
            }
            catch
            {
                approved = false;
            }

            OverlayConnectionRequest.Visibility = Visibility.Collapsed;

            if (approved && ChkRememberDevice.IsChecked == true)
            {
                lock (_trustedDevicesLock)
                {
                    string ip = req.Endpoint.Split(':')[0].Trim();
                    if (!string.IsNullOrEmpty(req.DeviceName)) _trustedDevices.Add(req.DeviceName);
                    if (!string.IsNullOrEmpty(ip)) _trustedDevices.Add(ip);
                    _trustedDevices.Add($"{req.DeviceName}@{ip}");
                }
                SaveSettings();
                AddLog($"Device '{req.DeviceName}' approved & added to trusted devices.");
            }
            else if (!approved)
            {
                AddLog($"Connection from '{req.DeviceName}' ({req.Endpoint}) was declined or timed out.");
            }

            return approved;
        }).Task.Unwrap();
    }

    private void BtnAcceptRequest_Click(object sender, RoutedEventArgs e)
    {
        _approvalTcs?.TrySetResult(true);
    }

    private void BtnDeclineRequest_Click(object sender, RoutedEventArgs e)
    {
        _approvalTcs?.TrySetResult(false);
    }

    private void RadioMode_Checked(object sender, RoutedEventArgs e)
    {
        if (!_isLoaded || RadioModeTyping == null || RadioModePaste == null) return;

        if (RadioModeTyping.IsChecked == true)
            _currentMode = InputInjectionMode.DirectTyping;
        else
            _currentMode = InputInjectionMode.AutoPaste;

        UpdateModeLabel();
        SaveSettings();
        AddLog($"Input method switched to: {(_currentMode == InputInjectionMode.DirectTyping ? "Direct Keystroke Typing (Hardware Gun Style)" : "Auto-Paste (Ctrl+V)")}");
    }

    private void ChkRunInBackground_Changed(object sender, RoutedEventArgs e)
    {
        if (!_isLoaded || ChkRunInBackground == null) return;
        _runInBackground = ChkRunInBackground.IsChecked == true;
        SaveSettings();
        AddLog($"Run in background: {(_runInBackground ? "Enabled (Minimizes to tray on close)" : "Disabled (Exits completely on close)")}");
    }

    private void SetupSystemTray()
    {
        try
        {
            System.Drawing.Icon trayIcon = System.Drawing.SystemIcons.Application;
            try
            {
                if (File.Exists("icon.ico"))
                {
                    trayIcon = new System.Drawing.Icon("icon.ico");
                }
                else
                {
                    var exePath = Environment.ProcessPath;
                    if (!string.IsNullOrEmpty(exePath))
                    {
                        trayIcon = System.Drawing.Icon.ExtractAssociatedIcon(exePath) ?? System.Drawing.SystemIcons.Application;
                    }
                }
            }
            catch { }

            _notifyIcon = new Forms.NotifyIcon
            {
                Icon = trayIcon,
                Text = "ScanBridge Receiver",
                Visible = true
            };

            var menu = new Forms.ContextMenuStrip();
            var showItem = new Forms.ToolStripMenuItem("Show ScanBridge", null, (s, e) => ShowWindow());
            var startItem = new Forms.ToolStripMenuItem("Start Server", null, async (s, e) => await StartServerAsync());
            var stopItem = new Forms.ToolStripMenuItem("Stop Server", null, async (s, e) => await StopServerAsync());
            var sep1 = new Forms.ToolStripSeparator();
            var exitItem = new Forms.ToolStripMenuItem("Exit ScanBridge", null, (s, e) => ExitApplication());

            menu.Items.AddRange(new Forms.ToolStripItem[] { showItem, startItem, stopItem, sep1, exitItem });
            _notifyIcon.ContextMenuStrip = menu;
            _notifyIcon.DoubleClick += (s, e) => ShowWindow();
        }
        catch (Exception ex)
        {
            AddLog($"System Tray error: {ex.Message}");
        }
    }

    private void ShowWindow()
    {
        Show();
        WindowState = WindowState.Normal;
        Activate();
    }

    private void ExitApplication()
    {
        _isExplicitExit = true;
        _notifyIcon?.Dispose();
        _notifyIcon = null;
        Close();
        System.Windows.Application.Current.Shutdown();
    }

    protected override void OnStateChanged(EventArgs e)
    {
        base.OnStateChanged(e);
        if (WindowState == WindowState.Minimized && _runInBackground)
        {
            Hide();
            _notifyIcon?.ShowBalloonTip(1500, "ScanBridge", "ScanBridge is running in the background", Forms.ToolTipIcon.Info);
        }
    }

    protected override void OnClosing(System.ComponentModel.CancelEventArgs e)
    {
        if (_isExplicitExit)
        {
            base.OnClosing(e);
            return;
        }

        if (_runInBackground)
        {
            e.Cancel = true;
            Hide();
            _notifyIcon?.ShowBalloonTip(1500, "ScanBridge", "ScanBridge minimized to tray. Double-click icon to restore.", Forms.ToolTipIcon.Info);
            return;
        }

        // Run in background is disabled: Completely terminate app, stop server, release port, and exit!
        _isExplicitExit = true;
        _notifyIcon?.Dispose();
        _notifyIcon = null;
        _discoveryBeacon.Stop();
        _ = _barcodeServer.DisposeAsync();
        System.Windows.Application.Current.Shutdown();
    }

    private void RefreshPairingInfo()
    {
        try
        {
            string effectiveName = string.IsNullOrWhiteSpace(_customDeviceName) ? Environment.MachineName : _customDeviceName.Trim();
            var payload = _pairingService.CreatePairingPayload(8765, effectiveName);
            TxtLocalIp.Text = payload.Ip;
            TxtPort.Text = payload.Port.ToString();
            if (TxtApkDownloadUrl != null)
            {
                TxtApkDownloadUrl.Text = $"Phone link: http://{payload.Ip}:{payload.Port}/apk";
            }

            byte[] qrBytes = _pairingService.GenerateQrCodePng(payload, 8);
            using var ms = new MemoryStream(qrBytes);
            var bitmap = new BitmapImage();
            bitmap.BeginInit();
            bitmap.CacheOption = BitmapCacheOption.OnLoad;
            bitmap.StreamSource = ms;
            bitmap.EndInit();
            bitmap.Freeze();

            ImgQrCode.Source = bitmap;

            // Start UDP Auto-Discovery beacon
            _discoveryBeacon.Start(payload);
        }
        catch (Exception ex)
        {
            AddLog($"QR/Beacon Error: {ex.Message}");
        }
    }

    private void BtnSavePcName_Click(object sender, RoutedEventArgs e)
    {
        if (TxtCustomPcName == null) return;
        string newName = TxtCustomPcName.Text.Trim();
        if (string.IsNullOrWhiteSpace(newName))
        {
            newName = Environment.MachineName;
            TxtCustomPcName.Text = newName;
        }

        _customDeviceName = newName;
        _barcodeServer.ServerName = newName;
        SaveSettings();
        RefreshPairingInfo();
        AddLog($"PC Display Name updated to: '{newName}' (Beacon & QR updated)");
    }

    private async Task StartServerAsync()
    {
        try
        {
            string token = _pairingService.GetOrCreateToken();
            await _barcodeServer.StartAsync(8765, token);
            string effectiveName = string.IsNullOrWhiteSpace(_customDeviceName) ? Environment.MachineName : _customDeviceName.Trim();
            var payload = _pairingService.CreatePairingPayload(8765, effectiveName);
            _discoveryBeacon.Start(payload);
        }
        catch (Exception ex)
        {
            AddLog($"Failed to start server: {ex.Message}");
        }
    }

    private async Task StopServerAsync()
    {
        try
        {
            _discoveryBeacon.Stop();
            await _barcodeServer.StopAsync();
        }
        catch (Exception ex)
        {
            AddLog($"Failed to stop server: {ex.Message}");
        }
    }

    private void OnServerStateChanged(object? sender, ServerState state)
    {
        Dispatcher.BeginInvoke(() =>
        {
            switch (state)
            {
                case ServerState.Running:
                    ServerStatusBadge.Background = new System.Windows.Media.SolidColorBrush(System.Windows.Media.Color.FromRgb(6, 78, 59));
                    ServerStatusDot.Fill = new System.Windows.Media.SolidColorBrush(System.Windows.Media.Color.FromRgb(16, 185, 129));
                    ServerStatusText.Text = "SERVER ACTIVE";
                    ServerStatusText.Foreground = new System.Windows.Media.SolidColorBrush(System.Windows.Media.Color.FromRgb(52, 211, 153));
                    BtnToggleServer.Content = "Stop Server";
                    BtnToggleServer.Background = new System.Windows.Media.SolidColorBrush(System.Windows.Media.Color.FromRgb(239, 68, 68));
                    break;
                case ServerState.Stopped:
                case ServerState.Error:
                    ServerStatusBadge.Background = new System.Windows.Media.SolidColorBrush(System.Windows.Media.Color.FromRgb(127, 29, 29));
                    ServerStatusDot.Fill = new System.Windows.Media.SolidColorBrush(System.Windows.Media.Color.FromRgb(239, 68, 68));
                    ServerStatusText.Text = state == ServerState.Error ? "SERVER ERROR" : "SERVER STOPPED";
                    ServerStatusText.Foreground = new System.Windows.Media.SolidColorBrush(System.Windows.Media.Color.FromRgb(248, 113, 113));
                    BtnToggleServer.Content = "Start Server";
                    BtnToggleServer.Background = new System.Windows.Media.SolidColorBrush(System.Windows.Media.Color.FromRgb(16, 185, 129));
                    break;
                case ServerState.Starting:
                    ServerStatusText.Text = "STARTING...";
                    break;
            }
        });
    }

    private void OnDeviceStatusChanged(object? sender, DeviceStatusEventArgs e)
    {
        Dispatcher.BeginInvoke(() =>
        {
            if (e.IsConnected)
            {
                TxtConnectedDevice.Text = $"{e.DeviceName} ({e.ClientEndpoint})";
                TxtConnectedDevice.Foreground = new System.Windows.Media.SolidColorBrush(System.Windows.Media.Color.FromRgb(52, 211, 153));
            }
            else
            {
                TxtConnectedDevice.Text = "None (Disconnected)";
                TxtConnectedDevice.Foreground = new System.Windows.Media.SolidColorBrush(System.Windows.Media.Color.FromRgb(245, 158, 11));
            }
        });
    }

    private void OnBarcodeReceived(object? sender, BarcodeReceivedEventArgs e)
    {
        var msg = e.Message;
        _totalScans++;

        // Clean trailing newlines/carriage returns that break spreadsheet row jumping
        string cleanValue = msg.Value.TrimEnd('\r', '\n');
        if (string.IsNullOrEmpty(cleanValue)) cleanValue = msg.Value;

        // 1. Copy to Windows Clipboard immediately (STA Thread safe)
        Dispatcher.BeginInvoke(async () =>
        {
            try
            {
                System.Windows.Clipboard.SetDataObject(cleanValue, true);
            }
            catch (Exception ex)
            {
                System.Diagnostics.Debug.WriteLine($"Clipboard copy warning: {ex.Message}");
            }

            TxtLastBarcodeValue.Text = cleanValue;
            TxtBarcodeFormat.Text = string.IsNullOrEmpty(msg.Format) ? "BARCODE" : msg.Format;
            TxtLastScanTimestamp.Text = DateTime.Now.ToString("HH:mm:ss.fff");
            TxtTotalScans.Text = _totalScans.ToString();

            bool injected = false;
            if (_currentMode == InputInjectionMode.DirectTyping)
            {
                // Direct character keystrokes (Universal for all ERPs, spreadsheets & web forms)
                injected = _keyboardInjector.InjectText(cleanValue, _currentSuffix);
            }
            else
            {
                // Auto-Paste (Ctrl+V) with 125ms settle delay and modifier release for Excel/Google Sheets
                await Task.Delay(40); // Allow OS clipboard propagation
                injected = _keyboardInjector.InjectPaste(_currentSuffix, 125);
                if (!injected)
                {
                    // Fallback to direct keystroke typing
                    injected = _keyboardInjector.InjectText(cleanValue, _currentSuffix);
                }
            }

            if (injected)
            {
                _totalInjections++;
                TxtTotalInjections.Text = _totalInjections.ToString();
            }
        });

        AddLog($"Received: '{cleanValue}' [{msg.Format}] -> {(_currentMode == InputInjectionMode.DirectTyping ? "Typed" : "Auto-Pasted (Ctrl+V)")} (Suffix: {_currentSuffix})");
    }

    private void OnLogMessage(object? sender, string message)
    {
        AddLog(message);
    }

    private void AddLog(string msg)
    {
        if (!_isLoaded || ListLogs == null) return;

        if (Dispatcher.CheckAccess())
        {
            ListLogs.Items.Insert(0, msg);
            while (ListLogs.Items.Count > 150)
            {
                ListLogs.Items.RemoveAt(ListLogs.Items.Count - 1);
            }
        }
        else
        {
            Dispatcher.BeginInvoke(() =>
            {
                if (ListLogs == null) return;
                ListLogs.Items.Insert(0, msg);
                while (ListLogs.Items.Count > 150)
                {
                    ListLogs.Items.RemoveAt(ListLogs.Items.Count - 1);
                }
            });
        }
    }

    private async void BtnToggleServer_Click(object sender, RoutedEventArgs e)
    {
        if (_barcodeServer.State == ServerState.Running)
        {
            await StopServerAsync();
        }
        else
        {
            await StartServerAsync();
        }
    }

    private void BtnRefreshPairing_Click(object sender, RoutedEventArgs e)
    {
        if (_pairingService is PairingService ps)
        {
            ps.SetToken(string.Empty);
        }
        RefreshPairingInfo();
        AddLog("Pairing token regenerated. Re-pair your Android scanner.");
    }

    private void BtnDownloadApk_Click(object sender, RoutedEventArgs e)
    {
        string ip = TxtLocalIp?.Text ?? "localhost";
        string port = TxtPort?.Text?.Split(' ')[0] ?? "8765";
        string url = $"http://{ip}:{port}/apk";

        try
        {
            System.Windows.Clipboard.SetText(url);
            AddLog($"Copied Mobile APK Download URL to clipboard: {url}");
            System.Windows.MessageBox.Show(
                $"To install or update the ScanBridge Android app on your phone, open this link in your phone's browser (Chrome) on the same Wi-Fi:\n\n{url}\n\n(The link has also been copied to your clipboard!)",
                "Download ScanBridge Mobile APK",
                MessageBoxButton.OK,
                MessageBoxImage.Information);
        }
        catch (Exception ex)
        {
            AddLog($"Failed to copy URL: {ex.Message}");
        }
    }

    private void TxtApkDownloadUrl_MouseDown(object sender, System.Windows.Input.MouseButtonEventArgs e)
    {
        BtnDownloadApk_Click(sender, e);
    }

    private void RadioSuffix_Checked(object sender, RoutedEventArgs e)
    {
        if (!_isLoaded || RadioSuffixEnter == null || RadioSuffixTab == null || RadioSuffixNone == null) return;

        if (RadioSuffixEnter.IsChecked == true)
            _currentSuffix = InputSuffixOption.Enter;
        else if (RadioSuffixTab.IsChecked == true)
            _currentSuffix = InputSuffixOption.Tab;
        else if (RadioSuffixNone.IsChecked == true)
            _currentSuffix = InputSuffixOption.None;

        UpdateModeLabel();
        SaveSettings();
    }

    private async void BtnTestInject_Click(object sender, RoutedEventArgs e)
    {
        string text = TxtTestBarcode.Text;
        if (string.IsNullOrEmpty(text)) return;

        string clean = text.TrimEnd('\r', '\n');

        try
        {
            System.Windows.Clipboard.SetDataObject(clean, true);
        }
        catch { }

        bool success = false;
        if (_currentMode == InputInjectionMode.DirectTyping)
        {
            success = _keyboardInjector.InjectText(clean, _currentSuffix);
        }
        else
        {
            await Task.Delay(40);
            success = _keyboardInjector.InjectPaste(_currentSuffix, 125);
            if (!success)
            {
                success = _keyboardInjector.InjectText(clean, _currentSuffix);
            }
        }

        _totalInjections++;
        TxtTotalInjections.Text = _totalInjections.ToString();
        AddLog($"Test injection: '{clean}' (Success: {success})");
    }

    private void BtnClearLog_Click(object sender, RoutedEventArgs e)
    {
        ListLogs.Items.Clear();
    }

    #region Desktop OTA Update Handlers

    private async Task CheckForUpdatesAsync(bool silent)
    {
        try
        {
            var info = await _updateService.CheckForUpdatesAsync().ConfigureAwait(false);
            _availableUpdate = info;

            await Dispatcher.InvokeAsync(() =>
            {
                if (info.IsUpdateAvailable)
                {
                    UpdateBadge.Visibility = Visibility.Visible;
                    TxtTopUpdateVer.Text = $"Update v{info.LatestVersion} Available";
                    PnlUpdateAvailable.Visibility = Visibility.Visible;
                    TxtNewVersionTitle.Text = $"New version available: v{info.LatestVersion} ({info.FileSizeMb:0.1} MB)";
                    TxtNewVersionNotes.Text = string.IsNullOrWhiteSpace(info.ReleaseNotes) ? "Latest stability, Excel Enter auto-row, and performance fixes." : info.ReleaseNotes;
                    TxtUpdateStatus.Text = "A new update is available for ScanBridge.";
                    AddLog($"OTA Update: Newer version v{info.LatestVersion} detected on GitHub.");
                }
                else
                {
                    UpdateBadge.Visibility = Visibility.Collapsed;
                    PnlUpdateAvailable.Visibility = Visibility.Collapsed;
                    if (!silent)
                    {
                        TxtUpdateStatus.Text = $"ScanBridge is up to date (v{info.CurrentVersion}).";
                        AddLog($"ScanBridge is up to date (v{info.CurrentVersion}).");
                    }
                }
            });
        }
        catch (Exception ex)
        {
            if (!silent)
            {
                await Dispatcher.InvokeAsync(() =>
                {
                    TxtUpdateStatus.Text = $"Update check failed: {ex.Message}";
                });
            }
        }
    }

    private async void BtnCheckUpdates_Click(object sender, RoutedEventArgs e)
    {
        BtnCheckUpdates.IsEnabled = false;
        TxtUpdateStatus.Text = "Checking GitHub for updates...";
        await Task.Run(() => CheckForUpdatesAsync(silent: false));
        BtnCheckUpdates.IsEnabled = true;
    }

    private async void BtnApplyUpdate_Click(object sender, RoutedEventArgs e)
    {
        if (_availableUpdate == null || string.IsNullOrEmpty(_availableUpdate.DownloadUrl))
            return;

        BtnApplyUpdate.IsEnabled = false;
        PrgUpdateDownload.Visibility = Visibility.Visible;
        PrgUpdateDownload.Value = 0;
        TxtNewVersionTitle.Text = "Downloading update...";
        AddLog($"Downloading ScanBridge v{_availableUpdate.LatestVersion} update...");

        try
        {
            await Task.Run(async () =>
            {
                await _updateService.DownloadAndApplyUpdateAsync(_availableUpdate, pct =>
                {
                    Dispatcher.Invoke(() => PrgUpdateDownload.Value = pct);
                });
            });
        }
        catch (Exception ex)
        {
            BtnApplyUpdate.IsEnabled = true;
            PrgUpdateDownload.Visibility = Visibility.Collapsed;
            TxtNewVersionTitle.Text = "Update failed";
            TxtUpdateStatus.Text = $"Error applying update: {ex.Message}";
            AddLog($"Update error: {ex.Message}");
        }
    }

    private void UpdateBadge_MouseDown(object sender, System.Windows.Input.MouseButtonEventArgs e)
    {
        PnlUpdateAvailable.Visibility = Visibility.Visible;
    }

    #endregion

    protected override async void OnClosed(EventArgs e)
    {
        _notifyIcon?.Dispose();
        _discoveryBeacon.Stop();
        await _barcodeServer.DisposeAsync();
        base.OnClosed(e);
    }
}
