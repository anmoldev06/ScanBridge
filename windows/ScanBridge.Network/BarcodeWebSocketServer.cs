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
        Log($"Incoming TCP connection from {endpoint}");

        NetworkStream stream = tcpClient.GetStream();
        WebSocket? webSocket = null;

        try
        {
            // 1. Perform RFC 6455 WebSocket Handshake
            string? secWebSocketKey = await ReadHandshakeKeyAsync(stream, ct).ConfigureAwait(false);
            if (string.IsNullOrEmpty(secWebSocketKey))
            {
                Log($"Invalid WebSocket handshake from {endpoint}");
                tcpClient.Close();
                return;
            }

            string acceptKey = ComputeWebSocketAcceptKey(secWebSocketKey);
            string response =
                "HTTP/1.1 101 Switching Protocols\r\n" +
                "Upgrade: websocket\r\n" +
                "Connection: Upgrade\r\n" +
                $"Sec-WebSocket-Accept: {acceptKey}\r\n\r\n";

            byte[] responseBytes = Encoding.ASCII.GetBytes(response);
            await stream.WriteAsync(responseBytes, ct).ConfigureAwait(false);
            await stream.FlushAsync(ct).ConfigureAwait(false);

            // 2. Wrap network stream with native .NET WebSocket
            webSocket = WebSocket.CreateFromStream(stream, new WebSocketCreationOptions
            {
                IsServer = true,
                KeepAliveInterval = TimeSpan.FromSeconds(15)
            });

            // Disconnect any existing connection if a new authenticated one arrives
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

                        if (string.Equals(token, _expectedAuthToken, StringComparison.Ordinal))
                        {
                            isAuthenticated = true;
                            _connectedDeviceName = clientDeviceName;
                            DeviceStatusChanged?.Invoke(this, new DeviceStatusEventArgs(clientDeviceName, endpoint, true));
                            Log($"Authenticated device: {clientDeviceName} ({endpoint})");

                            var pairSuccess = new PairSuccessMessage
                            {
                                ServerName = ServerName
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
                            // Deduplication check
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

                            // Always acknowledge received message so phone knows it was received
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

    private async Task<string?> ReadHandshakeKeyAsync(NetworkStream stream, CancellationToken ct)
    {
        var buffer = new byte[2048];
        int totalRead = 0;
        string headers = string.Empty;

        // Read until \r\n\r\n
        while (totalRead < buffer.Length && !headers.Contains("\r\n\r\n"))
        {
            int read = await stream.ReadAsync(buffer.AsMemory(totalRead, buffer.Length - totalRead), ct).ConfigureAwait(false);
            if (read == 0) return null;
            totalRead += read;
            headers = Encoding.ASCII.GetString(buffer, 0, totalRead);
        }

        var match = Regex.Match(headers, @"Sec-WebSocket-Key:\s*([^\r\n]+)", RegexOptions.IgnoreCase);
        return match.Success ? match.Groups[1].Value.Trim() : null;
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
