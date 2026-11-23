using System.Net.WebSockets;
using System.Text;
using System.Text.Json;
using ScanBridge.Core;
using ScanBridge.Core.Models;
using ScanBridge.Network;
using Xunit;

namespace ScanBridge.Tests;

public class WebSocketServerTests
{
    private static int GetAvailablePort()
    {
        var listener = new System.Net.Sockets.TcpListener(System.Net.IPAddress.Loopback, 0);
        listener.Start();
        int port = ((System.Net.IPEndPoint)listener.LocalEndpoint).Port;
        listener.Stop();
        return port;
    }

    [Fact]
    public async Task Server_StartsAndStopsCleanly()
    {
        int port = GetAvailablePort();
        await using var server = new BarcodeWebSocketServer();

        Assert.Equal(ServerState.Stopped, server.State);
        await server.StartAsync(port, "test-token");
        Assert.Equal(ServerState.Running, server.State);

        await server.StopAsync();
        Assert.Equal(ServerState.Stopped, server.State);
    }

    [Fact]
    public async Task Client_ValidAuthenticationAndBarcodeDelivery_TriggersEventAndAck()
    {
        int port = GetAvailablePort();
        string token = "secure-test-token-1234";
        await using var server = new BarcodeWebSocketServer();
        await server.StartAsync(port, token);

        BarcodeScanMessage? receivedMessage = null;
        server.BarcodeReceived += (s, e) =>
        {
            receivedMessage = e.Message;
        };

        using var client = new ClientWebSocket();
        var uri = new Uri($"ws://127.0.0.1:{port}/");
        await client.ConnectAsync(uri, CancellationToken.None);
        Assert.Equal(WebSocketState.Open, client.State);

        // 1. Send pair request
        var pairMsg = new PairRequestMessage
        {
            Token = token,
            DeviceName = "TestPhone"
        };
        await SendJsonAsync(client, pairMsg);

        // Receive pair_success
        string pairRespJson = await ReceiveJsonAsync(client);
        using var pairDoc = JsonDocument.Parse(pairRespJson);
        Assert.Equal("pair_success", pairDoc.RootElement.GetProperty("type").GetString());

        // 2. Send barcode with leading zeros and symbols
        string testScanId = Guid.NewGuid().ToString();
        string testBarcodeValue = "0001289345-X";
        var barcodeMsg = new BarcodeScanMessage
        {
            ScanId = testScanId,
            Value = testBarcodeValue,
            Format = "CODE_128",
            Timestamp = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
        };
        await SendJsonAsync(client, barcodeMsg);

        // Receive ACK
        string ackJson = await ReceiveJsonAsync(client);
        using var ackDoc = JsonDocument.Parse(ackJson);
        Assert.Equal("ack", ackDoc.RootElement.GetProperty("type").GetString());
        Assert.Equal(testScanId, ackDoc.RootElement.GetProperty("scanId").GetString());
        Assert.Equal("success", ackDoc.RootElement.GetProperty("status").GetString());

        // Verify server raised event with exact value
        Assert.NotNull(receivedMessage);
        Assert.Equal(testScanId, receivedMessage.ScanId);
        Assert.Equal(testBarcodeValue, receivedMessage.Value);
        Assert.Equal("CODE_128", receivedMessage.Format);

        // 3. Test Deduplication: Send identical scanId again
        receivedMessage = null;
        await SendJsonAsync(client, barcodeMsg);

        // Should still receive ACK
        string dupAckJson = await ReceiveJsonAsync(client);
        using var dupDoc = JsonDocument.Parse(dupAckJson);
        Assert.Equal("ack", dupDoc.RootElement.GetProperty("type").GetString());
        Assert.Equal(testScanId, dupDoc.RootElement.GetProperty("scanId").GetString());

        // But server MUST NOT trigger BarcodeReceived event again
        Assert.Null(receivedMessage);

        // 4. Test Heartbeat
        var ping = new HeartbeatMessage { Timestamp = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() };
        await SendJsonAsync(client, ping);

        string pongJson = await ReceiveJsonAsync(client);
        using var pongDoc = JsonDocument.Parse(pongJson);
        Assert.Equal("heartbeat_response", pongDoc.RootElement.GetProperty("type").GetString());

        await client.CloseAsync(WebSocketCloseStatus.NormalClosure, "Done", CancellationToken.None);
        await server.StopAsync();
    }

    [Fact]
    public async Task Client_InvalidToken_IsRejected()
    {
        int port = GetAvailablePort();
        await using var server = new BarcodeWebSocketServer();
        await server.StartAsync(port, "correct-token");

        using var client = new ClientWebSocket();
        var uri = new Uri($"ws://127.0.0.1:{port}/");
        await client.ConnectAsync(uri, CancellationToken.None);

        var badPair = new PairRequestMessage
        {
            Token = "wrong-token",
            DeviceName = "Intruder"
        };
        await SendJsonAsync(client, badPair);

        string errJson = await ReceiveJsonAsync(client);
        using var doc = JsonDocument.Parse(errJson);
        Assert.Equal("error", doc.RootElement.GetProperty("type").GetString());
        Assert.Equal("AUTH_FAILED", doc.RootElement.GetProperty("code").GetString());

        await server.StopAsync();
    }

    [Fact]
    public async Task Server_HttpVersionEndpoint_ReturnsValidJson()
    {
        int port = GetAvailablePort();
        await using var server = new BarcodeWebSocketServer();
        server.LatestApkVersion = "1.3.0";
        await server.StartAsync(port, "test-token");

        using var http = new HttpClient();
        var resp = await http.GetAsync($"http://127.0.0.1:{port}/api/version");
        Assert.True(resp.IsSuccessStatusCode);
        string content = await resp.Content.ReadAsStringAsync();
        using var doc = JsonDocument.Parse(content);
        Assert.Equal("1.3.0", doc.RootElement.GetProperty("version").GetString());
        Assert.Equal("/api/apk", doc.RootElement.GetProperty("apkUrl").GetString());

        await server.StopAsync();
    }

    [Fact]
    public async Task Server_HttpLandingPage_ReturnsHtml()
    {
        int port = GetAvailablePort();
        await using var server = new BarcodeWebSocketServer();
        await server.StartAsync(port, "test-token");

        using var http = new HttpClient();
        var resp = await http.GetAsync($"http://127.0.0.1:{port}/");
        Assert.True(resp.IsSuccessStatusCode);
        string content = await resp.Content.ReadAsStringAsync();
        Assert.Contains("ScanBridge", content);
        Assert.Contains("/api/apk", content);

        await server.StopAsync();
    }

    [Fact]
    public async Task Client_WhenApprovalDeclined_ReceivesDeclinedErrorAndCloses()
    {
        int port = GetAvailablePort();
        string token = "test-token-approval";
        await using var server = new BarcodeWebSocketServer();
        server.IsDeviceTrustedChecker = (dev, ep) => false;
        server.ConnectionApprovalHandler = async (req) =>
        {
            await Task.Yield();
            return false; // User declines
        };

        await server.StartAsync(port, token);

        using var client = new ClientWebSocket();
        await client.ConnectAsync(new Uri($"ws://127.0.0.1:{port}/"), CancellationToken.None);

        await SendJsonAsync(client, new PairRequestMessage { Token = token, DeviceName = "DeclinedPhone" });

        // First message should be pairing_pending
        string msg1 = await ReceiveJsonAsync(client);
        Assert.Contains("pairing_pending", msg1);

        // Second message should be error with CONNECTION_DECLINED
        string msg2 = await ReceiveJsonAsync(client);
        Assert.Contains("CONNECTION_DECLINED", msg2);

        await server.StopAsync();
    }

    [Fact]
    public async Task Client_WhenApprovalAccepted_ReceivesPairSuccess()
    {
        int port = GetAvailablePort();
        string token = "test-token-approval-accept";
        await using var server = new BarcodeWebSocketServer();
        server.IsDeviceTrustedChecker = (dev, ep) => false;
        server.ConnectionApprovalHandler = async (req) =>
        {
            await Task.Yield();
            return true; // User accepts
        };

        await server.StartAsync(port, token);

        using var client = new ClientWebSocket();
        await client.ConnectAsync(new Uri($"ws://127.0.0.1:{port}/"), CancellationToken.None);

        await SendJsonAsync(client, new PairRequestMessage { Token = token, DeviceName = "AcceptedPhone" });

        // First message: pairing_pending
        string msg1 = await ReceiveJsonAsync(client);
        Assert.Contains("pairing_pending", msg1);

        // Second message: pair_success
        string msg2 = await ReceiveJsonAsync(client);
        Assert.Contains("pair_success", msg2);

        await server.StopAsync();
    }

    private static async Task SendJsonAsync<T>(ClientWebSocket ws, T obj)
    {
        byte[] bytes = JsonSerializer.SerializeToUtf8Bytes(obj);
        await ws.SendAsync(new ArraySegment<byte>(bytes), WebSocketMessageType.Text, true, CancellationToken.None);
    }

    private static async Task<string> ReceiveJsonAsync(ClientWebSocket ws)
    {
        var buffer = new byte[4096];
        var ms = new MemoryStream();
        WebSocketReceiveResult res;
        do
        {
            res = await ws.ReceiveAsync(new ArraySegment<byte>(buffer), CancellationToken.None);
            ms.Write(buffer, 0, res.Count);
        } while (!res.EndOfMessage);

        return Encoding.UTF8.GetString(ms.ToArray());
    }
}
