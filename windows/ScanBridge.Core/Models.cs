using System.Text.Json.Serialization;

namespace ScanBridge.Core.Models;

public enum InputSuffixOption
{
    None = 0,
    Enter = 1,
    Tab = 2
}

public enum ServerState
{
    Stopped,
    Starting,
    Running,
    Error
}

public class MessageBase
{
    [JsonPropertyName("type")]
    public string Type { get; set; } = string.Empty;
}

public class PairRequestMessage : MessageBase
{
    public PairRequestMessage() { Type = "pair"; }

    [JsonPropertyName("protocolVersion")]
    public int ProtocolVersion { get; set; } = 1;

    [JsonPropertyName("token")]
    public string Token { get; set; } = string.Empty;

    [JsonPropertyName("deviceName")]
    public string DeviceName { get; set; } = string.Empty;

    [JsonPropertyName("appVersion")]
    public string AppVersion { get; set; } = string.Empty;
}

public class PairSuccessMessage : MessageBase
{
    public PairSuccessMessage() { Type = "pair_success"; }

    [JsonPropertyName("protocolVersion")]
    public int ProtocolVersion { get; set; } = 1;

    [JsonPropertyName("serverName")]
    public string ServerName { get; set; } = string.Empty;

    [JsonPropertyName("latestApkVersion")]
    public string LatestApkVersion { get; set; } = string.Empty;

    [JsonPropertyName("apkDownloadPath")]
    public string ApkDownloadPath { get; set; } = "/api/apk";

    [JsonPropertyName("apkSizeBytes")]
    public long ApkSizeBytes { get; set; }

    [JsonPropertyName("releaseNotes")]
    public string ReleaseNotes { get; set; } = string.Empty;
}

public class BarcodeScanMessage : MessageBase
{
    public BarcodeScanMessage() { Type = "barcode"; }

    [JsonPropertyName("protocolVersion")]
    public int ProtocolVersion { get; set; } = 1;

    [JsonPropertyName("scanId")]
    public string ScanId { get; set; } = string.Empty;

    [JsonPropertyName("value")]
    public string Value { get; set; } = string.Empty;

    [JsonPropertyName("format")]
    public string Format { get; set; } = string.Empty;

    [JsonPropertyName("timestamp")]
    public long Timestamp { get; set; }
}

public class AckMessage : MessageBase
{
    public AckMessage() { Type = "ack"; }

    [JsonPropertyName("scanId")]
    public string ScanId { get; set; } = string.Empty;

    [JsonPropertyName("status")]
    public string Status { get; set; } = "success";

    [JsonPropertyName("timestamp")]
    public long Timestamp { get; set; }
}

public class HeartbeatMessage : MessageBase
{
    public HeartbeatMessage() { Type = "heartbeat"; }

    [JsonPropertyName("timestamp")]
    public long Timestamp { get; set; }
}

public class HeartbeatResponseMessage : MessageBase
{
    public HeartbeatResponseMessage() { Type = "heartbeat_response"; }

    [JsonPropertyName("timestamp")]
    public long Timestamp { get; set; }
}

public class ErrorMessage : MessageBase
{
    public ErrorMessage() { Type = "error"; }

    [JsonPropertyName("code")]
    public string Code { get; set; } = string.Empty;

    [JsonPropertyName("message")]
    public string Message { get; set; } = string.Empty;
}

public class DisconnectMessage : MessageBase
{
    public DisconnectMessage() { Type = "disconnect"; }

    [JsonPropertyName("reason")]
    public string Reason { get; set; } = string.Empty;
}

public class PairingPayload
{
    [JsonPropertyName("version")]
    public int Version { get; set; } = 1;

    [JsonPropertyName("ip")]
    public string Ip { get; set; } = string.Empty;

    [JsonPropertyName("port")]
    public int Port { get; set; } = 8765;

    [JsonPropertyName("token")]
    public string Token { get; set; } = string.Empty;

    [JsonPropertyName("name")]
    public string Name { get; set; } = string.Empty;
}

public static class VersionHelper
{
    public static bool IsNewerVersion(string current, string remote)
    {
        if (string.IsNullOrWhiteSpace(remote)) return false;

        var curParts = current.TrimStart('v', 'V').Split('.').Select(p => int.TryParse(p.Trim(), out int v) ? v : 0).ToList();
        var remParts = remote.TrimStart('v', 'V').Split('.').Select(p => int.TryParse(p.Trim(), out int v) ? v : 0).ToList();

        int maxLen = Math.Max(curParts.Count, remParts.Count);
        for (int i = 0; i < maxLen; i++)
        {
            int c = i < curParts.Count ? curParts[i] : 0;
            int r = i < remParts.Count ? remParts[i] : 0;
            if (r > c) return true;
            if (r < c) return false;
        }

        return false;
    }
}
