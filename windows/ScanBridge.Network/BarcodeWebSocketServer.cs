using System.Collections.Concurrent;
using System.Net;
using System.Net.Sockets;
using System.Net.WebSockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using ScanBridge.Core;
using ScanBridge.Core.Models;

namespace ScanBridge.Network;

public class BarcodeWebSocketServer : IBarcodeServer
{
    private TcpListener? _listener;
    private CancellationTokenSource? _serverCts;
    private Task? _listenTask;
    private readonly ConcurrentDictionary<string, DateTimeOffset> _processedScanIds = new();
    private readonly SemaphoreSlim _sendLock = new(1, 1);
    private WebSocket? _activeSocket;
    private string? _expectedAuthToken;
    private string? _connectedDeviceName;

    public ServerState State { get; private set; } = ServerState.Stopped;
    public int Port { get; private set; } = 8765;
    public string? ConnectedDevice => _connectedDeviceName;
    public string ServerName { get; set; } = Environment.MachineName;
    public string LatestApkVersion { get; set; } = "1.3.1";
    public string ApkReleaseNotes { get; set; } = "v1.3.1: 100% Barcode Accuracy Engine (Multi-frame consensus debouncing, EAN/UPC/ITF checksum validation, and paced keystroke injection).";
    public string? ExplicitApkPath { get; set; }

    public string? GetApkFilePath()
    {
        if (!string.IsNullOrEmpty(ExplicitApkPath) && File.Exists(ExplicitApkPath))
            return ExplicitApkPath;

        string baseDir = AppDomain.CurrentDomain.BaseDirectory;
        string localAppDataDir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "ScanBridge");

        string[] candidates = new[]
        {
            Path.Combine(baseDir, "ScanBridge-release.apk"),
            Path.Combine(baseDir, "updates", "ScanBridge-release.apk"),
            Path.Combine(baseDir, "android", "ScanBridge-release.apk"),
            Path.Combine(localAppDataDir, "updates", "ScanBridge-release.apk"),
            Path.Combine(localAppDataDir, "ScanBridge-release.apk"),
            Path.GetFullPath(Path.Combine(baseDir, @"..\..\..\..\dist\android\ScanBridge-release.apk")),
            Path.GetFullPath(Path.Combine(baseDir, @"..\..\dist\android\ScanBridge-release.apk")),
            Path.GetFullPath(Path.Combine(baseDir, @"..\..\..\android\app\build\outputs\apk\release\app-release.apk")),
            @"D:\1. Projects\ScanBridge\dist\android\ScanBridge-release.apk",
            @"C:\ScanBridge\ScanBridge-release.apk"
        };

        foreach (var path in candidates)
        {
            try
            {
                if (File.Exists(path))
                    return path;
            }
            catch { }
        }
        return null;
    }

    public long GetApkFileSize()
    {
        try
        {
            var path = GetApkFilePath();
            if (!string.IsNullOrEmpty(path) && File.Exists(path))
            {
                return new FileInfo(path).Length;
            }
        }
        catch { }
        return 0;
    }

    public Func<ConnectionApprovalRequest, Task<bool>>? ConnectionApprovalHandler { get; set; }
    public Func<string, string, bool>? IsDeviceTrustedChecker { get; set; }

    public event EventHandler<BarcodeReceivedEventArgs>? BarcodeReceived;
    public event EventHandler<DeviceStatusEventArgs>? DeviceStatusChanged;
    public event EventHandler<ServerState>? StateChanged;
    public event EventHandler<string>? LogMessage;

    public Task StartAsync(int port, string authToken, CancellationToken cancellationToken = default)
    {
        if (State == ServerState.Running || State == ServerState.Starting)
            return Task.CompletedTask;

        SetState(ServerState.Starting);
        Port = port;
        _expectedAuthToken = authToken;
        _serverCts = new CancellationTokenSource();

        try
        {
            _listener = new TcpListener(IPAddress.Any, port);
            _listener.Start();
            SetState(ServerState.Running);
            Log($"WebSocket server started on port {port}");

            _listenTask = Task.Run(() => AcceptLoopAsync(_serverCts.Token));
            return Task.CompletedTask;
        }
        catch (Exception ex)
        {
            SetState(ServerState.Error);
            Log($"Failed to start server on port {port}: {ex.Message}");
            throw;
        }
    }

    private void SetState(ServerState newState)
    {
        State = newState;
        StateChanged?.Invoke(this, newState);
    }

    private void Log(string message)
    {
        LogMessage?.Invoke(this, $"[{DateTime.Now:HH:mm:ss.fff}] {message}");
    }

    private async Task AcceptLoopAsync(CancellationToken ct)
    {
        while (!ct.IsCancellationRequested && _listener != null)
        {
            TcpClient? tcpClient = null;
            try
            {
                tcpClient = await _listener.AcceptTcpClientAsync(ct).ConfigureAwait(false);
                tcpClient.NoDelay = true; // Low-latency TCP packet delivery

                // Handle client in dedicated task
                _ = Task.Run(() => HandleClientAsync(tcpClient, ct), ct);
            }
            catch (OperationCanceledException)
            {
                break;
            }
            catch (Exception ex)
            {
                if (!ct.IsCancellationRequested)
                {
                    Log($"Accept client error: {ex.Message}");
                }
            }
        }
    }

    private async Task HandleClientAsync(TcpClient tcpClient, CancellationToken ct)
    {
        string endpoint = tcpClient.Client.RemoteEndPoint?.ToString() ?? "unknown";
        NetworkStream stream = tcpClient.GetStream();
        WebSocket? webSocket = null;

        try
        {
            var (headers, secWebSocketKey) = await ReadHttpRequestHeaderAsync(stream, ct).ConfigureAwait(false);
            if (string.IsNullOrEmpty(headers))
            {
                tcpClient.Close();
                return;
            }

            string firstLine = headers.Split("\r\n", StringSplitOptions.RemoveEmptyEntries).FirstOrDefault() ?? string.Empty;
            var parts = firstLine.Split(' ');
            string method = parts.Length > 0 ? parts[0].ToUpperInvariant() : "GET";
            string rawPath = parts.Length > 1 ? parts[1] : "/";
            string path = rawPath.Split('?')[0].ToLowerInvariant();

            // 1. Direct HTTP APK download request
            if ((method == "GET" || method == "HEAD") && (path == "/apk" || path == "/api/apk" || path.EndsWith(".apk")))
            {
                await ServeApkFileAsync(stream, tcpClient, isHead: method == "HEAD", ct).ConfigureAwait(false);
                return;
            }

            // 2. Direct HTTP Version check request
            if ((method == "GET" || method == "HEAD") && (path == "/version" || path == "/api/version" || path == "/api/update"))
            {
                await ServeVersionJsonAsync(stream, tcpClient, isHead: method == "HEAD", ct).ConfigureAwait(false);
                return;
            }

            // 3. WebSocket Handshake
            if (!string.IsNullOrEmpty(secWebSocketKey))
            {
                string acceptKey = ComputeWebSocketAcceptKey(secWebSocketKey);
                string response =
                    "HTTP/1.1 101 Switching Protocols\r\n" +
                    "Upgrade: websocket\r\n" +
                    "Connection: Upgrade\r\n" +
                    $"Sec-WebSocket-Accept: {acceptKey}\r\n\r\n";

                byte[] responseBytes = Encoding.ASCII.GetBytes(response);
                await stream.WriteAsync(responseBytes, ct).ConfigureAwait(false);
                await stream.FlushAsync(ct).ConfigureAwait(false);

                webSocket = WebSocket.CreateFromStream(stream, new WebSocketCreationOptions
                {
                    IsServer = true,
                    KeepAliveInterval = TimeSpan.FromSeconds(15)
                });

                if (_activeSocket != null && _activeSocket.State == WebSocketState.Open)
                {
                    try
                    {
                        await _activeSocket.CloseAsync(WebSocketCloseStatus.NormalClosure, "New client connected", CancellationToken.None).ConfigureAwait(false);
                    }
                    catch { }
                }

                _activeSocket = webSocket;
                bool isAuthenticated = false;
                string clientDeviceName = "Unknown Device";

                var buffer = new byte[8192];
                var ms = new MemoryStream();

                while (webSocket.State == WebSocketState.Open && !ct.IsCancellationRequested)
                {
                    ms.SetLength(0);
                    WebSocketReceiveResult result;

                    do
                    {
                        result = await webSocket.ReceiveAsync(new ArraySegment<byte>(buffer), ct).ConfigureAwait(false);
                        if (result.MessageType == WebSocketMessageType.Close)
                        {
                            Log($"Client {endpoint} initiated close");
                            await webSocket.CloseAsync(WebSocketCloseStatus.NormalClosure, "Closing", CancellationToken.None).ConfigureAwait(false);
                            return;
                        }
                        ms.Write(buffer, 0, result.Count);
                    }
                    while (!result.EndOfMessage);

                    string json = Encoding.UTF8.GetString(ms.ToArray());
                    if (string.IsNullOrWhiteSpace(json))
                        continue;

                    using var doc = JsonDocument.Parse(json);
                    var root = doc.RootElement;
                    if (!root.TryGetProperty("type", out var typeProp))
                        continue;

                    string msgType = typeProp.GetString() ?? string.Empty;

                    if (!isAuthenticated)
                    {
                        if (msgType == "pair")
                        {
                            string token = root.TryGetProperty("token", out var t) ? t.GetString() ?? "" : "";
                            clientDeviceName = root.TryGetProperty("deviceName", out var d) ? d.GetString() ?? "Android Device" : "Android Device";
                            string clientAppVer = root.TryGetProperty("appVersion", out var av) ? av.GetString() ?? "" : "";

                            if (string.Equals(token, _expectedAuthToken, StringComparison.Ordinal))
                            {
                                bool isTrusted = IsDeviceTrustedChecker?.Invoke(clientDeviceName, endpoint) ?? false;
                                if (!isTrusted && ConnectionApprovalHandler != null)
                                {
                                    Log($"Approval requested on PC for device: {clientDeviceName} ({endpoint})");
                                    await SendMessageAsync(webSocket, new { type = "pairing_pending", message = "Approval requested on PC" }, ct).ConfigureAwait(false);

                                    bool approved = false;
                                    try
                                    {
                                        approved = await ConnectionApprovalHandler(new ConnectionApprovalRequest(clientDeviceName, endpoint)).ConfigureAwait(false);
                                    }
                                    catch (Exception ex)
                                    {
                                        Log($"Approval handler error: {ex.Message}");
                                        approved = false;
                                    }

                                    if (!approved)
                                    {
                                        Log($"Connection declined by PC user for {clientDeviceName} ({endpoint})");
                                        var declineErr = new ErrorMessage { Code = "CONNECTION_DECLINED", Message = "Connection was declined by the PC user" };
                                        await SendMessageAsync(webSocket, declineErr, ct).ConfigureAwait(false);
                                        await webSocket.CloseAsync(WebSocketCloseStatus.PolicyViolation, "Declined by user", CancellationToken.None).ConfigureAwait(false);
                                        return;
                                    }
                                }

                                isAuthenticated = true;
                                _connectedDeviceName = clientDeviceName;
                                DeviceStatusChanged?.Invoke(this, new DeviceStatusEventArgs(clientDeviceName, endpoint, true));
                                string verSuffix = !string.IsNullOrEmpty(clientAppVer) ? $" [v{clientAppVer}]" : "";
                                Log($"Authenticated device: {clientDeviceName}{verSuffix} ({endpoint})");

                                var pairSuccess = new PairSuccessMessage
                                {
                                    ServerName = ServerName,
                                    LatestApkVersion = LatestApkVersion,
                                    ApkDownloadPath = "/api/apk",
                                    ApkSizeBytes = GetApkFileSize(),
                                    ReleaseNotes = ApkReleaseNotes
                                };
                                await SendMessageAsync(webSocket, pairSuccess, ct).ConfigureAwait(false);
                            }
                            else
                            {
                                Log($"Authentication failed for token from {endpoint}");
                                var err = new ErrorMessage { Code = "AUTH_FAILED", Message = "Invalid pairing token" };
                                await SendMessageAsync(webSocket, err, ct).ConfigureAwait(false);
                                await webSocket.CloseAsync(WebSocketCloseStatus.PolicyViolation, "Invalid token", CancellationToken.None).ConfigureAwait(false);
                                return;
                            }
                        }
                        else
                        {
                            var err = new ErrorMessage { Code = "UNAUTHENTICATED", Message = "Authentication required" };
                            await SendMessageAsync(webSocket, err, ct).ConfigureAwait(false);
                            return;
                        }
                    }
                    else
                    {
                        // Authenticated message handling
                        if (msgType == "barcode")
                        {
                            var barcodeMsg = JsonSerializer.Deserialize<BarcodeScanMessage>(json);
                            if (barcodeMsg != null && !string.IsNullOrEmpty(barcodeMsg.ScanId))
                            {
                                bool isDuplicate = false;
                                if (_processedScanIds.TryGetValue(barcodeMsg.ScanId, out var seenTime))
                                {
                                    if ((DateTimeOffset.UtcNow - seenTime).TotalSeconds < 300)
                                    {
                                        isDuplicate = true;
                                        Log($"Duplicate scanId {barcodeMsg.ScanId} received - skipping keyboard injection");
                                    }
                                }

                                if (!isDuplicate)
                                {
                                    _processedScanIds[barcodeMsg.ScanId] = DateTimeOffset.UtcNow;
                                    CleanOldScanIds();

                                    BarcodeReceived?.Invoke(this, new BarcodeReceivedEventArgs(barcodeMsg));
                                }

                                var ack = new AckMessage
                                {
                                    ScanId = barcodeMsg.ScanId,
                                    Status = "success",
                                    Timestamp = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
                                };
                                await SendMessageAsync(webSocket, ack, ct).ConfigureAwait(false);
                            }
                        }
                        else if (msgType == "heartbeat")
                        {
                            var pong = new HeartbeatResponseMessage
                            {
                                Timestamp = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
                            };
                            await SendMessageAsync(webSocket, pong, ct).ConfigureAwait(false);
                        }
                        else if (msgType == "disconnect")
                        {
                            Log($"Client {clientDeviceName} sent disconnect notification");
                            break;
                        }
                    }
                }
            }
            else
            {
                // 4. Default HTTP browser landing page
                await ServeLandingPageAsync(stream, tcpClient, ct).ConfigureAwait(false);
                return;
            }
        }
        catch (OperationCanceledException) { }
        catch (Exception ex)
        {
            Log($"Client connection error ({endpoint}): {ex.Message}");
        }
        finally
        {
            if (ReferenceEquals(_activeSocket, webSocket))
            {
                _activeSocket = null;
                _connectedDeviceName = null;
                DeviceStatusChanged?.Invoke(this, new DeviceStatusEventArgs("None", endpoint, false));
            }

            try { webSocket?.Dispose(); } catch { }
            try { tcpClient.Close(); } catch { }
            Log($"Connection closed with {endpoint}");
        }
    }

    private void CleanOldScanIds()
    {
        // Keep scanId set bounded
        if (_processedScanIds.Count > 2000)
        {
            var cutoff = DateTimeOffset.UtcNow.AddMinutes(-5);
            foreach (var kvp in _processedScanIds)
            {
                if (kvp.Value < cutoff)
                {
                    _processedScanIds.TryRemove(kvp.Key, out _);
                }
            }
        }
    }

    private async Task<(string headers, string? secWebSocketKey)> ReadHttpRequestHeaderAsync(NetworkStream stream, CancellationToken ct)
    {
        var buffer = new byte[4096];
        int totalRead = 0;
        string headers = string.Empty;

        // Read until \r\n\r\n
        while (totalRead < buffer.Length && !headers.Contains("\r\n\r\n"))
        {
            int read = await stream.ReadAsync(buffer.AsMemory(totalRead, buffer.Length - totalRead), ct).ConfigureAwait(false);
            if (read == 0) return (string.Empty, null);
            totalRead += read;
            headers = Encoding.ASCII.GetString(buffer, 0, totalRead);
        }

        var match = Regex.Match(headers, @"Sec-WebSocket-Key:\s*([^\r\n]+)", RegexOptions.IgnoreCase);
        string? key = match.Success ? match.Groups[1].Value.Trim() : null;
        return (headers, key);
    }

    private async Task ServeApkFileAsync(NetworkStream stream, TcpClient tcpClient, bool isHead, CancellationToken ct)
    {
        string? apkPath = GetApkFilePath();
        if (string.IsNullOrEmpty(apkPath) || !File.Exists(apkPath))
        {
            Log("APK requested via HTTP but file not found on PC");
            string notFound = "HTTP/1.1 404 Not Found\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: 28\r\nConnection: close\r\n\r\nAPK file not found on PC.";
            byte[] notFoundBytes = Encoding.UTF8.GetBytes(notFound);
            await stream.WriteAsync(notFoundBytes, ct).ConfigureAwait(false);
            await stream.FlushAsync(ct).ConfigureAwait(false);
            tcpClient.Close();
            return;
        }

        var fileInfo = new FileInfo(apkPath);
        long length = fileInfo.Length;
        Log($"Serving APK ({length / (1024 * 1024.0):F1} MB) from '{apkPath}' to client...");

        string header = "HTTP/1.1 200 OK\r\n" +
                        "Content-Type: application/vnd.android.package-archive\r\n" +
                        $"Content-Length: {length}\r\n" +
                        "Content-Disposition: attachment; filename=\"ScanBridge-release.apk\"\r\n" +
                        "Accept-Ranges: bytes\r\n" +
                        "Access-Control-Allow-Origin: *\r\n" +
                        "Connection: close\r\n\r\n";

        byte[] headerBytes = Encoding.ASCII.GetBytes(header);
        await stream.WriteAsync(headerBytes, ct).ConfigureAwait(false);

        if (!isHead)
        {
            byte[] buffer = new byte[64 * 1024];
            using (var fs = new FileStream(apkPath, FileMode.Open, FileAccess.Read, FileShare.Read))
            {
                int bytesRead;
                while ((bytesRead = await fs.ReadAsync(buffer, ct).ConfigureAwait(false)) > 0)
                {
                    await stream.WriteAsync(buffer.AsMemory(0, bytesRead), ct).ConfigureAwait(false);
                }
            }
        }

        await stream.FlushAsync(ct).ConfigureAwait(false);
        Log("Finished serving APK to client.");
        tcpClient.Close();
    }

    private async Task ServeVersionJsonAsync(NetworkStream stream, TcpClient tcpClient, bool isHead, CancellationToken ct)
    {
        long sizeBytes = GetApkFileSize();
        var payload = new
        {
            version = LatestApkVersion,
            apkUrl = "/api/apk",
            sizeBytes = sizeBytes,
            releaseNotes = ApkReleaseNotes
        };

        byte[] jsonBytes = JsonSerializer.SerializeToUtf8Bytes(payload);
        string header = "HTTP/1.1 200 OK\r\n" +
                        "Content-Type: application/json; charset=utf-8\r\n" +
                        $"Content-Length: {jsonBytes.Length}\r\n" +
                        "Access-Control-Allow-Origin: *\r\n" +
                        "Connection: close\r\n\r\n";

        byte[] headerBytes = Encoding.ASCII.GetBytes(header);
        await stream.WriteAsync(headerBytes, ct).ConfigureAwait(false);
        if (!isHead)
        {
            await stream.WriteAsync(jsonBytes, ct).ConfigureAwait(false);
        }
        await stream.FlushAsync(ct).ConfigureAwait(false);
        tcpClient.Close();
    }

    private async Task ServeLandingPageAsync(NetworkStream stream, TcpClient tcpClient, CancellationToken ct)
    {
        string? apkPath = GetApkFilePath();
        bool hasApk = !string.IsNullOrEmpty(apkPath) && File.Exists(apkPath);
        long sizeBytes = GetApkFileSize();
        string sizeStr = hasApk ? $"({sizeBytes / (1024.0 * 1024.0):F1} MB)" : "";

        string html = $@"<!DOCTYPE html>
<html>
<head>
    <meta charset='utf-8'>
    <meta name='viewport' content='width=device-width, initial-scale=1'>
    <title>ScanBridge Server</title>
    <style>
        body {{ font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; background: #FAF9F5; color: #141413; display: flex; align-items: center; justify-content: center; min-height: 100vh; margin: 0; padding: 20px; box-sizing: border-box; }}
        .card {{ background: #EFE9DE; border: 1px solid #E6DFD8; border-radius: 16px; padding: 32px; max-width: 440px; width: 100%; text-align: center; box-shadow: 0 4px 20px rgba(0,0,0,0.06); }}
        h1 {{ font-size: 22px; margin-top: 0; margin-bottom: 8px; font-weight: 700; }}
        p {{ color: #58575A; font-size: 14px; line-height: 1.5; margin-bottom: 24px; }}
        .btn {{ display: inline-block; background: #CC785C; color: white; padding: 14px 28px; border-radius: 10px; font-weight: 600; text-decoration: none; font-size: 15px; transition: background 0.2s; }}
        .btn:hover {{ background: #B8664B; }}
        .tag {{ display: inline-block; background: #E6DFD8; padding: 4px 10px; border-radius: 20px; font-size: 12px; font-weight: 600; color: #141413; margin-bottom: 16px; }}
    </style>
</head>
<body>
    <div class='card'>
        <div class='tag'>ScanBridge Local Server</div>
        <h1>ScanBridge Android App</h1>
        <p>Download and install or update the ScanBridge Scanner app directly from this PC over local Wi-Fi.</p>
        <a class='btn' href='/api/apk'>Download APK v{LatestApkVersion} {sizeStr}</a>
    </div>
</body>
</html>";

        byte[] htmlBytes = Encoding.UTF8.GetBytes(html);
        string header = "HTTP/1.1 200 OK\r\n" +
                        "Content-Type: text/html; charset=utf-8\r\n" +
                        $"Content-Length: {htmlBytes.Length}\r\n" +
                        "Connection: close\r\n\r\n";

        byte[] headerBytes = Encoding.ASCII.GetBytes(header);
        await stream.WriteAsync(headerBytes, ct).ConfigureAwait(false);
        await stream.WriteAsync(htmlBytes, ct).ConfigureAwait(false);
        await stream.FlushAsync(ct).ConfigureAwait(false);
        tcpClient.Close();
    }

    private static string ComputeWebSocketAcceptKey(string secWebSocketKey)
    {
        const string magic = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
        byte[] hash = SHA1.HashData(Encoding.UTF8.GetBytes(secWebSocketKey + magic));
        return Convert.ToBase64String(hash);
    }

    private async Task SendMessageAsync<T>(WebSocket socket, T message, CancellationToken ct)
    {
        if (socket.State != WebSocketState.Open) return;

        byte[] jsonBytes = JsonSerializer.SerializeToUtf8Bytes(message);
        await _sendLock.WaitAsync(ct).ConfigureAwait(false);
        try
        {
            if (socket.State == WebSocketState.Open)
            {
                await socket.SendAsync(new ArraySegment<byte>(jsonBytes), WebSocketMessageType.Text, true, ct).ConfigureAwait(false);
            }
        }
        finally
        {
            _sendLock.Release();
        }
    }

    public async Task StopAsync()
    {
        if (State == ServerState.Stopped) return;

        try
        {
            _serverCts?.Cancel();
            _listener?.Stop();
            _listener = null;

            if (_activeSocket != null && _activeSocket.State == WebSocketState.Open)
            {
                await _activeSocket.CloseAsync(WebSocketCloseStatus.NormalClosure, "Server stopped", CancellationToken.None).ConfigureAwait(false);
            }
        }
        catch { }
        finally
        {
            _activeSocket = null;
            _connectedDeviceName = null;
            SetState(ServerState.Stopped);
            Log("Server stopped");
        }
    }

    public async Task DisconnectClientAsync()
    {
        if (_activeSocket != null && _activeSocket.State == WebSocketState.Open)
        {
            try
            {
                var dc = new DisconnectMessage { Reason = "server_requested" };
                await SendMessageAsync(_activeSocket, dc, CancellationToken.None).ConfigureAwait(false);
                await _activeSocket.CloseAsync(WebSocketCloseStatus.NormalClosure, "Disconnected by host", CancellationToken.None).ConfigureAwait(false);
            }
            catch { }
            finally
            {
                _activeSocket = null;
                _connectedDeviceName = null;
                DeviceStatusChanged?.Invoke(this, new DeviceStatusEventArgs("None", "", false));
                Log("Client forcibly disconnected by host");
            }
        }
    }

    public async ValueTask DisposeAsync()
    {
        await StopAsync().ConfigureAwait(false);
        _sendLock.Dispose();
        _serverCts?.Dispose();
    }
}
