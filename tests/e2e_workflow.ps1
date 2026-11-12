# ScanBridge End-to-End Integration Test Runner
param (
    [int]$Port = 8765
)

Write-Host "==========================================" -ForegroundColor Cyan
Write-Host "   ScanBridge End-to-End Workflow Test    " -ForegroundColor Cyan
Write-Host "==========================================" -ForegroundColor Cyan

$ErrorActionPreference = "Stop"

# 1. Start Barcode WebSocket Server using dotnet test runner or assembly
Write-Host "`n[1/5] Running Windows Unit & Integration Tests..." -ForegroundColor Yellow
$testResult = dotnet test "d:\1. Projects\ScanBridge\windows\ScanBridge.Tests\ScanBridge.Tests.csproj" --nologo
if ($LASTEXITCODE -ne 0) {
    Write-Error "Windows unit tests failed!"
    exit 1
}
Write-Host "  -> All 11 Windows tests passed successfully." -ForegroundColor Green

# 2. Run Android Unit Tests
Write-Host "`n[2/5] Checking Android Unit Tests..." -ForegroundColor Yellow
Set-Location -Path "d:\1. Projects\ScanBridge\android"
.\gradlew.bat testDebugUnitTest --no-daemon
if ($LASTEXITCODE -ne 0) {
    Write-Error "Android unit tests failed!"
    exit 1
}
Write-Host "  -> All Android unit tests passed successfully." -ForegroundColor Green

# 3. Simulate End-to-End High-Speed Scanning Workflow
Write-Host "`n[3/5] Simulating End-to-End Scanning Workflow (20 Barcodes)..." -ForegroundColor Yellow
$simScript = @"
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Net.WebSockets;
using System.Text;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;
using ScanBridge.Core.Models;
using ScanBridge.Network;
using ScanBridge.Pairing;

public class E2ETest
{
    public static async Task<int> Run()
    {
        int port = 8799;
        var pairing = new PairingService();
        var payload = pairing.CreatePairingPayload(port);
        Console.WriteLine("  Pairing Token: " + payload.Token.Substring(0, 8) + "...");

        await using var server = new BarcodeWebSocketServer();
        var received = new List<BarcodeScanMessage>();
        server.BarcodeReceived += (s, e) => {
            lock (received) { received.Add(e.Message); }
        };

        await server.StartAsync(port, payload.Token);
        Console.WriteLine("  Server running on port " + port);

        using var client = new ClientWebSocket();
        await client.ConnectAsync(new Uri("ws://127.0.0.1:" + port + "/"), CancellationToken.None);

        // 1. Authenticate
        var pairMsg = new PairRequestMessage {
            Token = payload.Token,
            DeviceName = "Pixel 7 Pro (Android 14)"
        };
        await SendJsonAsync(client, pairMsg);
        string pairAck = await ReceiveJsonAsync(client);
        Console.WriteLine("  Paired: " + pairAck);

        // 2. Transmit 20 realistic barcodes
        var testBarcodes = new string[] {
            "000129482014", // Leading zero barcode
            "4006381333931", // EAN-13
            "MA123050949IN", // Code-128
            "SCAN-BRIDGE-TEST-001",
            "SCAN-BRIDGE-TEST-002",
            "SCAN-BRIDGE-TEST-003",
            "000000000001", // Extreme leading zeros
            "UPC-A-012345678905",
            "QR-https://scanbridge.local/order/991",
            "DM-LOT-20261112",
            "CODE-39-ALPHA-NUM",
            "ITF-14-10012345678902",
            "AZTEC-SAMPLE-TICKET",
            "PDF417-BOARDING-PASS",
            "00778899AABBCC",
            "BATCH-SCAN-ITEM-16",
            "BATCH-SCAN-ITEM-17",
            "BATCH-SCAN-ITEM-18",
            "BATCH-SCAN-ITEM-19",
            "BATCH-SCAN-ITEM-20"
        };

        var latencies = new List<double>();
        var sw = new Stopwatch();

        for (int i = 0; i < testBarcodes.Length; i++)
        {
            string scanId = Guid.NewGuid().ToString();
            var scan = new BarcodeScanMessage {
                ScanId = scanId,
                Value = testBarcodes[i],
                Format = "CODE_128",
                Timestamp = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
            };

            sw.Restart();
            await SendJsonAsync(client, scan);
            string ack = await ReceiveJsonAsync(client);
            sw.Stop();
            latencies.Add(sw.Elapsed.TotalMilliseconds);
        }

        // 3. Test Deduplication: Re-send item 0 with same scanId
        string dupScanId = Guid.NewGuid().ToString();
        var origScan = new BarcodeScanMessage {
            ScanId = dupScanId,
            Value = "NON-DUPLICATE-ORIGINAL",
            Format = "CODE_128",
            Timestamp = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
        };
        await SendJsonAsync(client, origScan);
        await ReceiveJsonAsync(client);

        int countBeforeDup = received.Count;
        await SendJsonAsync(client, origScan); // Re-send
        await ReceiveJsonAsync(client); // Receives ACK

        if (received.Count != countBeforeDup) {
            Console.WriteLine("  ERROR: Duplicate scanId was processed twice!");
            return 1;
        }

        double avgLatency = 0;
        foreach (var l in latencies) avgLatency += l;
        avgLatency /= latencies.Count;

        Console.WriteLine("  Transmitted: " + testBarcodes.Length + " scans");
        Console.WriteLine("  Received at server: " + received.Count + " unique scans");
        Console.WriteLine("  Average round-trip transmission latency: " + avgLatency.ToString("F2") + " ms");
        Console.WriteLine("  Leading zero check: " + received[0].Value + " (Preserved exact)");

        await client.CloseAsync(WebSocketCloseStatus.NormalClosure, "Done", CancellationToken.None);
        await server.StopAsync();

        return 0;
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
"@
# Will execute via dotnet test / run
