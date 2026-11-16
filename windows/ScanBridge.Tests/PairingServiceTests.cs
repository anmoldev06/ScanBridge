using ScanBridge.Core.Models;
using ScanBridge.Pairing;
using Xunit;

namespace ScanBridge.Tests;

public class PairingServiceTests
{
    [Fact]
    public void GetOrCreateToken_GeneratesSecureHexToken()
    {
        var service = new PairingService();
        string token = service.GetOrCreateToken();

        Assert.NotNull(token);
        Assert.Equal(48, token.Length); // 24 bytes hex = 48 chars
        Assert.Matches("^[0-9a-fA-F]+$", token);
    }

    [Fact]
    public void CreatePairingPayload_ContainsValidNetworkInfo()
    {
        var service = new PairingService();
        var payload = service.CreatePairingPayload(8765);

        Assert.Equal(1, payload.Version);
        Assert.Equal(8765, payload.Port);
        Assert.False(string.IsNullOrWhiteSpace(payload.Ip));
        Assert.False(string.IsNullOrWhiteSpace(payload.Token));
        Assert.False(string.IsNullOrWhiteSpace(payload.Name));
    }

    [Fact]
    public void CreatePairingPayload_WithCustomName_UsesCustomName()
    {
        var service = new PairingService();
        var payload = service.CreatePairingPayload(8765, "Warehouse-Terminal-1");

        Assert.Equal("Warehouse-Terminal-1", payload.Name);
    }

    [Fact]
    public void GenerateQrCodePng_ProducesValidPngBytes()
    {
        var service = new PairingService();
        var payload = service.CreatePairingPayload(8765);
        byte[] png = service.GenerateQrCodePng(payload);

        Assert.NotNull(png);
        Assert.True(png.Length > 64);
        // PNG magic header: 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A
        Assert.Equal(0x89, png[0]);
        Assert.Equal((byte)'P', png[1]);
        Assert.Equal((byte)'N', png[2]);
        Assert.Equal((byte)'G', png[3]);
    }
}
