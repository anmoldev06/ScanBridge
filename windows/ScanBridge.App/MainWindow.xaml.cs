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

    private InputSuffixOption _currentSuffix = InputSuffixOption.Enter;
    private int _totalScans = 0;
    private int _totalInjections = 0;
    private Forms.NotifyIcon? _notifyIcon;
    private bool _isExplicitExit = false;
    private bool _runInBackground = false;
    private readonly string _settingsFilePath = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
        "ScanBridge", "settings.json");

    public MainWindow()
    {
        InitializeComponent();

        _pairingService = new PairingService();
        _keyboardInjector = new WindowsKeyboardInjector();
        _barcodeServer = new BarcodeWebSocketServer();
        _discoveryBeacon = new DiscoveryBeacon();

        _barcodeServer.StateChanged += OnServerStateChanged;
        _barcodeServer.DeviceStatusChanged += OnDeviceStatusChanged;
        _barcodeServer.BarcodeReceived += OnBarcodeReceived;
        _barcodeServer.LogMessage += OnLogMessage;

        Loaded += OnWindowLoaded;
    }

    private void OnWindowLoaded(object sender, RoutedEventArgs e)
    {
        LoadSettings();
        SetupSystemTray();
        RefreshPairingInfo();
        _ = StartServerAsync();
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
                    return;
                }
            }
        }
        catch { }

        // Default: Run in background is disabled (so closing [X] completely closes the app)
        _runInBackground = false;
        ChkRunInBackground.IsChecked = false;
    }

    private void SaveSettings()
    {
        try
        {
            var dir = Path.GetDirectoryName(_settingsFilePath);
            if (!string.IsNullOrEmpty(dir)) Directory.CreateDirectory(dir);

            var settings = new AppSettings
            {
                MinimizeToTray = _runInBackground,
                Suffix = _currentSuffix
            };
            File.WriteAllText(_settingsFilePath, JsonSerializer.Serialize(settings));
        }
        catch { }
    }

    private void ChkRunInBackground_Changed(object sender, RoutedEventArgs e)
    {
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
            var payload = _pairingService.CreatePairingPayload(8765);
            TxtLocalIp.Text = payload.Ip;
            TxtPort.Text = payload.Port.ToString();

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

    private async Task StartServerAsync()
    {
        try
        {
            string token = _pairingService.GetOrCreateToken();
            await _barcodeServer.StartAsync(8765, token);
            var payload = _pairingService.CreatePairingPayload(8765);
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

        // 1. Copy to Windows Clipboard immediately (STA Thread safe)
        Dispatcher.BeginInvoke(async () =>
        {
            try
            {
                System.Windows.Clipboard.SetDataObject(msg.Value, true);
            }
            catch (Exception ex)
            {
                System.Diagnostics.Debug.WriteLine($"Clipboard copy warning: {ex.Message}");
            }

            TxtLastBarcodeValue.Text = msg.Value;
            TxtBarcodeFormat.Text = string.IsNullOrEmpty(msg.Format) ? "BARCODE" : msg.Format;
            TxtLastScanTimestamp.Text = DateTime.Now.ToString("HH:mm:ss.fff");
            TxtTotalScans.Text = _totalScans.ToString();

            // 2. Auto-Paste (Ctrl+V) right at active cursor!
            await Task.Delay(40); // Allow OS clipboard propagation
            bool pasted = _keyboardInjector.InjectPaste(_currentSuffix);
            if (pasted)
            {
                _totalInjections++;
                TxtTotalInjections.Text = _totalInjections.ToString();
            }
            else
            {
                // Fallback to direct unicode keystrokes
                bool typed = _keyboardInjector.InjectText(msg.Value, _currentSuffix);
                if (typed)
                {
                    _totalInjections++;
                    TxtTotalInjections.Text = _totalInjections.ToString();
                }
            }
        });

        AddLog($"Received: '{msg.Value}' [{msg.Format}] -> Copied & Auto-Pasted (Ctrl+V)! (Suffix: {_currentSuffix})");
    }

    private void OnLogMessage(object? sender, string message)
    {
        AddLog(message);
    }

    private void AddLog(string msg)
    {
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

    private void RadioSuffix_Checked(object sender, RoutedEventArgs e)
    {
        if (RadioSuffixEnter.IsChecked == true)
            _currentSuffix = InputSuffixOption.Enter;
        else if (RadioSuffixTab.IsChecked == true)
            _currentSuffix = InputSuffixOption.Tab;
        else if (RadioSuffixNone.IsChecked == true)
            _currentSuffix = InputSuffixOption.None;

        SaveSettings();
    }

    private async void BtnTestInject_Click(object sender, RoutedEventArgs e)
    {
        string text = TxtTestBarcode.Text;
        if (string.IsNullOrEmpty(text)) return;

        try
        {
            System.Windows.Clipboard.SetDataObject(text, true);
        }
        catch { }

        await Task.Delay(40);
        bool success = _keyboardInjector.InjectPaste(_currentSuffix);
        if (!success)
        {
            success = _keyboardInjector.InjectText(text, _currentSuffix);
        }

        _totalInjections++;
        TxtTotalInjections.Text = _totalInjections.ToString();
        AddLog($"Test injection: '{text}' (Copied to Clipboard & Auto-Pasted: {success})");
    }

    private void BtnClearLog_Click(object sender, RoutedEventArgs e)
    {
        ListLogs.Items.Clear();
    }

    protected override async void OnClosed(EventArgs e)
    {
        _notifyIcon?.Dispose();
        _discoveryBeacon.Stop();
        await _barcodeServer.DisposeAsync();
        base.OnClosed(e);
    }
}
