using System.Diagnostics;
using System.Net.WebSockets;
using System.Text;
using System.Text.Json;
using ScanBridge.Core.Models;
using ScanBridge.Network;
using ScanBridge.Pairing;
using Xunit;
using Xunit.Abstractions;

namespace ScanBridge.Tests;

public class EndToEndWorkflowTests
{
    private readonly ITestOutputHelper _output;

    public EndToEndWorkflowTests(ITestOutputHelper output)
    {
        _output = output;
    }

    private static int GetRandomPort()
    {
        var listener = new System.Net.Sockets.TcpListener(System.Net.IPAddress.Loopback, 0);
        listener.Start();
        int port = ((System.Net.IPEndPoint)listener.LocalEndpoint).Port;
        listener.Stop();
        return port;
    }

    [Fact]
    public async Task CompleteAndroidToWindows_Workflow_20ConsecutiveScans_MatchesRequirements()
    {
        int port = GetRandomPort();
        var pairing = new PairingService();
        var payload = pairing.CreatePairingPayload(port);

        await using var server = new BarcodeWebSocketServer();
        var receivedScans = new List<BarcodeScanMessage>();
        server.BarcodeReceived += (s, e) =>
        {
            lock (receivedScans)
            {
                receivedScans.Add(e.Message);
            }
        };

        await server.StartAsync(port, payload.Token);
        _output.WriteLine($"Server started on port {port} with token {payload.Token[..8]}...");

        // Connect simulated Android client
        using var client = new ClientWebSocket();
        var uri = new Uri($"ws://127.0.0.1:{port}/");
        await client.ConnectAsync(uri, CancellationToken.None);
        Assert.Equal(WebSocketState.Open, client.State);

        // 1. Handshake / Pairing
        var pairMsg = new PairRequestMessage
        {
            Token = payload.Token,
            DeviceName = "Google Pixel 8 Pro (Android 14)"
        };
        await SendJsonAsync(client, pairMsg);

        string pairSuccessJson = await ReceiveJsonAsync(client);
        using var pairDoc = JsonDocument.Parse(pairSuccessJson);
        Assert.Equal("pair_success", pairDoc.RootElement.GetProperty("type").GetString());
        _output.WriteLine("Handshake completed successfully.");

        // 2. Transmit 20 consecutive realistic barcodes
        var testBarcodes = new (string Value, string Format)[]
        {
            ("000129482014", "CODE_128"),     // Leading zeros
            ("4006381333931", "EAN_13"),      // Standard EAN-13
            ("MA123050949IN", "CODE_128"),    // Alphanumeric tracking number
            ("012345678905", "UPC_A"),        // Standard UPC-A
            ("000000000001", "CODE_39"),      // Extreme leading zeros
            ("https://scanbridge.local/p/49", "QR_CODE"), // URL QR code
            ("DM-LOT-20261112", "DATA_MATRIX"),
            ("AZTEC-FLIGHT-TK882", "AZTEC"),
            ("PDF417-BOARDING-PASS-99", "PDF_417"),
            ("10012345678902", "ITF"),
            ("A1234567B", "CODABAR"),
            ("008899AABBCCDDEE", "CODE_128"),
            ("ITEM-BATCH-A-01", "CODE_128"),
            ("ITEM-BATCH-A-02", "CODE_128"),
            ("ITEM-BATCH-A-03", "CODE_128"),
            ("ITEM-BATCH-A-04", "CODE_128"),
            ("ITEM-BATCH-A-05", "CODE_128"),
            ("ITEM-BATCH-A-06", "CODE_128"),
            ("ITEM-BATCH-A-07", "CODE_128"),
            ("ITEM-BATCH-A-08", "CODE_128")
        };

        var latencies = new List<double>();
        var sw = new Stopwatch();

        for (int i = 0; i < testBarcodes.Length; i++)
        {
            var (value, format) = testBarcodes[i];
            string scanId = Guid.NewGuid().ToString();
            var scan = new BarcodeScanMessage
            {
                ScanId = scanId,
                Value = value,
                Format = format,
                Timestamp = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
            };

            sw.Restart();
            await SendJsonAsync(client, scan);

            string ackJson = await ReceiveJsonAsync(client);
            sw.Stop();
            latencies.Add(sw.Elapsed.TotalMilliseconds);

            using var ackDoc = JsonDocument.Parse(ackJson);
            Assert.Equal("ack", ackDoc.RootElement.GetProperty("type").GetString());
            Assert.Equal(scanId, ackDoc.RootElement.GetProperty("scanId").GetString());
            Assert.Equal("success", ackDoc.RootElement.GetProperty("status").GetString());
        }

        // 3. Verify Server State
        Assert.Equal(testBarcodes.Length, receivedScans.Count);

        for (int i = 0; i < testBarcodes.Length; i++)
        {
            Assert.Equal(testBarcodes[i].Value, receivedScans[i].Value);
            Assert.Equal(testBarcodes[i].Format, receivedScans[i].Format);
        }

        // Verify preservation of leading zeros
        Assert.StartsWith("000", receivedScans[0].Value);
        Assert.Equal("000000000001", receivedScans[4].Value);

        double avgLatency = latencies.Average();
        _output.WriteLine($"Transmitted {testBarcodes.Length} barcodes successfully.");
        _output.WriteLine($"Average round-trip transmission latency: {avgLatency:F2} ms (Target: <50ms)");
        Assert.True(avgLatency < 50.0, $"Latency {avgLatency}ms exceeds target 50ms");

        // 4. Test Deduplication
        string dupScanId = Guid.NewGuid().ToString();
        var dupScan = new BarcodeScanMessage
        {
            ScanId = dupScanId,
            Value = "DUP-CHECK-VALUE",
            Format = "CODE_128",
            Timestamp = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
        };

        // First send
        await SendJsonAsync(client, dupScan);
        string ack1 = await ReceiveJsonAsync(client);
        Assert.Equal(21, receivedScans.Count);

        // Second send with SAME scanId
        await SendJsonAsync(client, dupScan);
        string ack2 = await ReceiveJsonAsync(client);

        // ACK is still received so client knows server got it
        using var dupAckDoc = JsonDocument.Parse(ack2);
        Assert.Equal("ack", dupAckDoc.RootElement.GetProperty("type").GetString());
        Assert.Equal(dupScanId, dupAckDoc.RootElement.GetProperty("scanId").GetString());

        // But receivedScans count MUST remain 21 (no double injection!)
        Assert.Equal(21, receivedScans.Count);
        _output.WriteLine("Deduplication successfully prevented double processing.");

        // 5. Clean teardown
        await client.CloseAsync(WebSocketCloseStatus.NormalClosure, "Test Complete", CancellationToken.None);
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
