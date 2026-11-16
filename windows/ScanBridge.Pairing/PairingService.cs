using System.IO;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text.Json;
using QRCoder;
using ScanBridge.Core;
using ScanBridge.Core.Models;

namespace ScanBridge.Pairing;

public class PairingService : IPairingService
{
    private string? _cachedToken;
    private readonly string _tokenFilePath;

    public PairingService()
    {
        string appData = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
        string folder = Path.Combine(appData, "ScanBridge");
        Directory.CreateDirectory(folder);
        _tokenFilePath = Path.Combine(folder, "pairing_token.txt");

        try
        {
            if (File.Exists(_tokenFilePath))
            {
                string saved = File.ReadAllText(_tokenFilePath).Trim();
                if (saved.Length >= 16)
                {
                    _cachedToken = saved;
                }
            }
        }
        catch { }
    }

    public string GetOrCreateToken()
    {
        if (string.IsNullOrEmpty(_cachedToken))
        {
            byte[] bytes = new byte[24];
            RandomNumberGenerator.Fill(bytes);
            _cachedToken = Convert.ToHexString(bytes).ToLowerInvariant();
            SaveTokenToDisk(_cachedToken);
        }
        return _cachedToken;
    }

    public void SetToken(string token)
    {
        _cachedToken = string.IsNullOrWhiteSpace(token) ? null : token.Trim();
        if (_cachedToken != null)
        {
            SaveTokenToDisk(_cachedToken);
        }
        else
        {
            try { File.Delete(_tokenFilePath); } catch { }
        }
    }

    private void SaveTokenToDisk(string token)
    {
        try
        {
            File.WriteAllText(_tokenFilePath, token);
        }
        catch { }
    }

    public string GetLocalIpAddress()
    {
        try
        {
            var candidates = new List<IPAddress>();

            foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (ni.OperationalStatus != OperationalStatus.Up)
                    continue;
                if (ni.NetworkInterfaceType == NetworkInterfaceType.Loopback)
                    continue;

                var ipProps = ni.GetIPProperties();
                foreach (var addr in ipProps.UnicastAddresses)
                {
                    if (addr.Address.AddressFamily == AddressFamily.InterNetwork)
                    {
                        var ip = addr.Address;
                        byte[] bytes = ip.GetAddressBytes();
                        if (bytes[0] == 192 && bytes[1] == 168)
                            return ip.ToString();
                        if (bytes[0] == 10)
                            candidates.Insert(0, ip);
                        else if (bytes[0] == 172 && bytes[1] >= 16 && bytes[1] <= 31)
                            candidates.Insert(0, ip);
                        else
                            candidates.Add(ip);
                    }
                }
            }

            if (candidates.Count > 0)
                return candidates[0].ToString();
        }
        catch { }

        return "127.0.0.1";
    }

    public PairingPayload CreatePairingPayload(int port, string? customName = null)
    {
        return new PairingPayload
        {
            Version = 1,
            Ip = GetLocalIpAddress(),
            Port = port,
            Token = GetOrCreateToken(),
            Name = string.IsNullOrWhiteSpace(customName) ? Environment.MachineName : customName.Trim()
        };
    }

    public byte[] GenerateQrCodePng(PairingPayload payload, int pixelsPerModule = 8)
    {
        string json = JsonSerializer.Serialize(payload);
        using var qrGenerator = new QRCodeGenerator();
        using var qrCodeData = qrGenerator.CreateQrCode(json, QRCodeGenerator.ECCLevel.M);
        var qrCode = new PngByteQRCode(qrCodeData);
        return qrCode.GetGraphic(pixelsPerModule);
    }
}
