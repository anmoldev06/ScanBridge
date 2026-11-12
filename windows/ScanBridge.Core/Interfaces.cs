using ScanBridge.Core.Models;

namespace ScanBridge.Core;

public class AppSettings
{
    public int Port { get; set; } = 8765;
    public InputSuffixOption Suffix { get; set; } = InputSuffixOption.Enter;
    public bool AutoStart { get; set; } = false;
    public bool MinimizeToTray { get; set; } = true;
    public bool StartWithWindows { get; set; } = false;
    public string PairingToken { get; set; } = string.Empty;
}

public interface IKeyboardInjector
{
    bool InjectText(string text, InputSuffixOption suffix);
    bool InjectPaste(InputSuffixOption suffix);
    bool InjectSuffix(InputSuffixOption suffix);
}

public class BarcodeReceivedEventArgs : EventArgs
{
    public BarcodeScanMessage Message { get; }
    public bool Handled { get; set; }

    public BarcodeReceivedEventArgs(BarcodeScanMessage message)
    {
        Message = message;
    }
}

public class DeviceStatusEventArgs : EventArgs
{
    public string DeviceName { get; }
    public string ClientEndpoint { get; }
    public bool IsConnected { get; }

    public DeviceStatusEventArgs(string deviceName, string clientEndpoint, bool isConnected)
    {
        DeviceName = deviceName;
        ClientEndpoint = clientEndpoint;
        IsConnected = isConnected;
    }
}

public interface IBarcodeServer : IAsyncDisposable
{
    ServerState State { get; }
    int Port { get; }
    string? ConnectedDevice { get; }
    event EventHandler<BarcodeReceivedEventArgs>? BarcodeReceived;
    event EventHandler<DeviceStatusEventArgs>? DeviceStatusChanged;
    event EventHandler<ServerState>? StateChanged;
    event EventHandler<string>? LogMessage;

    Task StartAsync(int port, string authToken, CancellationToken cancellationToken = default);
    Task StopAsync();
    Task DisconnectClientAsync();
}

public interface IPairingService
{
    string GetOrCreateToken();
    string GetLocalIpAddress();
    PairingPayload CreatePairingPayload(int port);
    byte[] GenerateQrCodePng(PairingPayload payload, int pixelsPerModule = 8);
}
