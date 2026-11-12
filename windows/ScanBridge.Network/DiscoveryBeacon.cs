using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.Json;
using ScanBridge.Core.Models;

namespace ScanBridge.Network;

public class DiscoveryBeacon : IAsyncDisposable
{
    public const int DiscoveryPort = 8766;
    private UdpClient? _udpClient;
    private CancellationTokenSource? _cts;
    private Task? _broadcastTask;
    private Task? _listenTask;

    public void Start(PairingPayload payload)
    {
        Stop();

        _cts = new CancellationTokenSource();
        var token = _cts.Token;

        try
        {
            _udpClient = new UdpClient();
            _udpClient.EnableBroadcast = true;
            _udpClient.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
            _udpClient.Client.Bind(new IPEndPoint(IPAddress.Any, DiscoveryPort));

            byte[] beaconBytes = Encoding.UTF8.GetBytes(JsonSerializer.Serialize(new
            {
                service = "scanbridge",
                version = payload.Version,
                name = payload.Name,
                ip = payload.Ip,
                port = payload.Port,
                token = payload.Token
            }));

            // Broadcast beacon every 1.5 seconds
            _broadcastTask = Task.Run(async () =>
            {
                var broadcastEndpoint = new IPEndPoint(IPAddress.Broadcast, DiscoveryPort);
                while (!token.IsCancellationRequested)
                {
                    try
                    {
                        if (_udpClient != null)
                        {
                            await _udpClient.SendAsync(beaconBytes, beaconBytes.Length, broadcastEndpoint);
                        }
                    }
                    catch { }
                    await Task.Delay(1500, token);
                }
            }, token);

            // Respond to incoming probe requests immediately
            _listenTask = Task.Run(async () =>
            {
                while (!token.IsCancellationRequested && _udpClient != null)
                {
                    try
                    {
                        var result = await _udpClient.ReceiveAsync(token);
                        string query = Encoding.UTF8.GetString(result.Buffer);
                        if (query.Contains("scanbridge"))
                        {
                            await _udpClient.SendAsync(beaconBytes, beaconBytes.Length, result.RemoteEndPoint);
                        }
                    }
                    catch (OperationCanceledException) { break; }
                    catch { }
                }
            }, token);
        }
        catch (Exception ex)
        {
            System.Diagnostics.Debug.WriteLine($"Discovery beacon start error: {ex.Message}");
        }
    }

    public void Stop()
    {
        try
        {
            _cts?.Cancel();
            _udpClient?.Close();
            _udpClient?.Dispose();
        }
        catch { }
        finally
        {
            _udpClient = null;
            _cts = null;
        }
    }

    public ValueTask DisposeAsync()
    {
        Stop();
        return ValueTask.CompletedTask;
    }
}
