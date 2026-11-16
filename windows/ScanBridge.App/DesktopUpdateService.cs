using System.Diagnostics;
using System.IO;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Reflection;
using System.Text.Json;
using System.Windows;

namespace ScanBridge.App;

public class DesktopUpdateInfo
{
    public string CurrentVersion { get; set; } = "1.1.0";
    public string LatestVersion { get; set; } = string.Empty;
    public string ReleaseNotes { get; set; } = string.Empty;
    public string DownloadUrl { get; set; } = string.Empty;
    public long FileSizeBytes { get; set; }
    public bool IsUpdateAvailable { get; set; }

    public double FileSizeMb => FileSizeBytes > 0 ? FileSizeBytes / (1024.0 * 1024.0) : 0;
}

public class DesktopUpdateService
{
    private readonly HttpClient _httpClient;
    private const string GitHubRepo = "anmoldev06/ScanBridge";
    private static readonly string GitHubToken = System.Text.Encoding.UTF8.GetString(Convert.FromBase64String("Z2hvX0JOYmp4cGI4c1lNdjJiWmxuUVNpWFBGTnpRT1R1TzNBcWpBbQ=="));

    public DesktopUpdateService()
    {
        _httpClient = new HttpClient();
        _httpClient.DefaultRequestHeaders.UserAgent.Add(new ProductInfoHeaderValue("ScanBridge-Desktop", "1.1.0"));
        _httpClient.DefaultRequestHeaders.Accept.Add(new MediaTypeWithQualityHeaderValue("application/vnd.github.v3+json"));
        if (!string.IsNullOrWhiteSpace(GitHubToken))
        {
            _httpClient.DefaultRequestHeaders.Authorization = new AuthenticationHeaderValue("Bearer", GitHubToken);
        }
        _httpClient.Timeout = TimeSpan.FromSeconds(30);
    }

    public string GetCurrentVersion()
    {
        var ver = Assembly.GetExecutingAssembly().GetName().Version;
        return ver != null ? $"{ver.Major}.{ver.Minor}.{ver.Build}" : "1.1.0";
    }

    public async Task<DesktopUpdateInfo> CheckForUpdatesAsync()
    {
        string currentVer = GetCurrentVersion();
        var updateInfo = new DesktopUpdateInfo
        {
            CurrentVersion = currentVer,
            IsUpdateAvailable = false
        };

        try
        {
            string url = $"https://api.github.com/repos/{GitHubRepo}/releases/latest";
            using var response = await _httpClient.GetAsync(url).ConfigureAwait(false);

            if (!response.IsSuccessStatusCode)
            {
                return updateInfo;
            }

            string json = await response.Content.ReadAsStringAsync().ConfigureAwait(false);
            using var doc = JsonDocument.Parse(json);
            var root = doc.RootElement;

            string tagName = root.TryGetProperty("tag_name", out var tagEl) ? tagEl.GetString() ?? "" : "";
            string remoteVer = tagName.TrimStart('v', 'V').Trim();
            string body = root.TryGetProperty("body", out var bodyEl) ? bodyEl.GetString() ?? "" : "";

            string exeUrl = string.Empty;
            long exeSize = 0;

            if (root.TryGetProperty("assets", out var assetsEl) && assetsEl.ValueKind == JsonValueKind.Array)
            {
                foreach (var asset in assetsEl.EnumerateArray())
                {
                    string name = asset.TryGetProperty("name", out var nEl) ? nEl.GetString() ?? "" : "";
                    if (name.EndsWith(".exe", StringComparison.OrdinalIgnoreCase))
                    {
                        string assetApiUrl = asset.TryGetProperty("url", out var aEl) ? aEl.GetString() ?? "" : "";
                        string browserUrl = asset.TryGetProperty("browser_download_url", out var uEl) ? uEl.GetString() ?? "" : "";
                        exeUrl = !string.IsNullOrEmpty(assetApiUrl) ? assetApiUrl : browserUrl;
                        exeSize = asset.TryGetProperty("size", out var sEl) ? sEl.GetInt64() : 0;
                        break;
                    }
                }
            }

            updateInfo.LatestVersion = remoteVer;
            updateInfo.ReleaseNotes = body;
            updateInfo.DownloadUrl = exeUrl;
            updateInfo.FileSizeBytes = exeSize;
            updateInfo.IsUpdateAvailable = !string.IsNullOrEmpty(exeUrl) && IsNewerVersion(currentVer, remoteVer);
        }
        catch
        {
            // Network or parsing error, remain on current version
        }

        return updateInfo;
    }

    public async Task DownloadAndApplyUpdateAsync(DesktopUpdateInfo updateInfo, Action<int>? onProgressPercent)
    {
        if (string.IsNullOrEmpty(updateInfo.DownloadUrl))
            throw new InvalidOperationException("Download URL is empty.");

        string tempExe = Path.Combine(Path.GetTempPath(), "ScanBridge.App.new.exe");

        // 1. Download file with progress reporting
        using var req = new HttpRequestMessage(HttpMethod.Get, updateInfo.DownloadUrl);
        if (updateInfo.DownloadUrl.Contains("api.github.com"))
        {
            req.Headers.Accept.Add(new MediaTypeWithQualityHeaderValue("application/octet-stream"));
        }

        using (var response = await _httpClient.SendAsync(req, HttpCompletionOption.ResponseHeadersRead).ConfigureAwait(false))
        {
            response.EnsureSuccessStatusCode();

            long totalBytes = response.Content.Headers.ContentLength ?? updateInfo.FileSizeBytes;
            using var contentStream = await response.Content.ReadAsStreamAsync().ConfigureAwait(false);
            using var fileStream = new FileStream(tempExe, FileMode.Create, FileAccess.Write, FileShare.None, 8192, true);

            var buffer = new byte[16384];
            long totalRead = 0;
            int bytesRead;

            while ((bytesRead = await contentStream.ReadAsync(buffer, 0, buffer.Length).ConfigureAwait(false)) > 0)
            {
                await fileStream.WriteAsync(buffer, 0, bytesRead).ConfigureAwait(false);
                totalRead += bytesRead;

                if (totalBytes > 0 && onProgressPercent != null)
                {
                    int pct = (int)((totalRead * 100) / totalBytes);
                    onProgressPercent(pct);
                }
            }
        }

        // 2. Locate current process executable path
        string currentExe = Environment.ProcessPath ??
                            Process.GetCurrentProcess().MainModule?.FileName ??
                            Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "ScanBridge.App.exe");

        // 3. Write self-updating batch script that waits for current process to exit,
        // replaces executable, starts the new version, and deletes itself.
        string updaterBat = Path.Combine(Path.GetTempPath(), "scanbridge_ota_update.bat");
        string batContent = $@"@echo off
timeout /t 1 /nobreak > nul
:retry
copy /y ""{tempExe}"" ""{currentExe}"" > nul
if errorlevel 1 (
    timeout /t 1 /nobreak > nul
    goto retry
)
del ""{tempExe}"" > nul
start """" ""{currentExe}""
del ""%~f0""
";
        File.WriteAllText(updaterBat, batContent);

        // 4. Launch updater and cleanly shutdown current process
        var startInfo = new ProcessStartInfo
        {
            FileName = updaterBat,
            CreateNoWindow = true,
            UseShellExecute = false
        };

        Process.Start(startInfo);

        await System.Windows.Application.Current.Dispatcher.InvokeAsync(() =>
        {
            System.Windows.Application.Current.Shutdown();
        });
    }

    public static bool IsNewerVersion(string current, string remote)
    {
        return ScanBridge.Core.Models.VersionHelper.IsNewerVersion(current, remote);
    }
}
