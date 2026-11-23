using System;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Threading;
using System.Threading.Tasks;
using Microsoft.Win32;

namespace ScanBridge.Installer
{
    public class InstallOptions
    {
        public string InstallDirectory { get; set; } = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "Programs",
            "ScanBridge"
        );

        public bool CreateDesktopShortcut { get; set; } = true;
        public bool PinToTaskbar { get; set; } = true;
        public bool CreateStartMenuShortcut { get; set; } = true;
        public bool LaunchOnStartup { get; set; } = false;
        public bool LaunchAfterInstall { get; set; } = true;
    }

    public record InstallProgress(int Percentage, string StatusText);

    public static class InstallService
    {
        private const string AppName = "ScanBridge";
        private const string ExeFileName = "ScanBridge.App.exe";
        private const string UninstallExeFileName = "ScanBridge-Uninstall.exe";
        private const string AppDescription = "ScanBridge — Ultra-fast Wireless Barcode & QR Scanner Bridge";
        private const string RegistryUninstallKey = @"Software\Microsoft\Windows\CurrentVersion\Uninstall\ScanBridge";
        private const string RegistryRunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";

        public static string DefaultInstallPath => Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "Programs",
            AppName
        );

        public static bool IsAppInstalled()
        {
            try
            {
                using var key = Registry.CurrentUser.OpenSubKey(RegistryUninstallKey);
                if (key != null) return true;

                string exePath = Path.Combine(DefaultInstallPath, ExeFileName);
                return File.Exists(exePath);
            }
            catch
            {
                return false;
            }
        }

        public static void StopRunningProcesses()
        {
            var targetNames = new[] { "ScanBridge.App", "ScanBridge" };
            foreach (var name in targetNames)
            {
                try
                {
                    var procs = Process.GetProcessesByName(name);
                    foreach (var p in procs)
                    {
                        try
                        {
                            p.Kill();
                            p.WaitForExit(3000);
                        }
                        catch { }
                    }
                }
                catch { }
            }
        }

        public static async Task InstallAsync(InstallOptions options, IProgress<InstallProgress> progress, CancellationToken ct = default)
        {
            await Task.Run(() =>
            {
                progress.Report(new InstallProgress(10, "Closing active ScanBridge instances..."));
                StopRunningProcesses();
                Thread.Sleep(300);

                progress.Report(new InstallProgress(25, "Preparing target installation directory..."));
                if (!Directory.Exists(options.InstallDirectory))
                {
                    Directory.CreateDirectory(options.InstallDirectory);
                }

                string targetExePath = Path.Combine(options.InstallDirectory, ExeFileName);
                string targetUninstallExePath = Path.Combine(options.InstallDirectory, UninstallExeFileName);

                progress.Report(new InstallProgress(45, "Extracting ScanBridge application files..."));
                ExtractEmbeddedPayload(targetExePath);

                // Copy installer itself as uninstaller
                try
                {
                    string currentInstallerExe = Environment.ProcessPath ?? Path.Combine(AppContext.BaseDirectory, "ScanBridge-Setup.exe");
                    if (File.Exists(currentInstallerExe))
                    {
                        File.Copy(currentInstallerExe, targetUninstallExePath, true);
                    }
                }
                catch { }

                progress.Report(new InstallProgress(60, "Configuring desktop and start menu shortcuts..."));
                string desktopShortcutPath = Path.Combine(
                    Environment.GetFolderPath(Environment.SpecialFolder.Desktop),
                    $"{AppName}.lnk"
                );

                string startMenuDir = Environment.GetFolderPath(Environment.SpecialFolder.Programs);
                string startMenuShortcutPath = Path.Combine(startMenuDir, $"{AppName}.lnk");

                // Create Start Menu Shortcut (Primary reference)
                if (options.CreateStartMenuShortcut || options.PinToTaskbar)
                {
                    CreateShortcut(startMenuShortcutPath, targetExePath, AppDescription);
                }

                // Create Desktop Shortcut
                if (options.CreateDesktopShortcut)
                {
                    CreateShortcut(desktopShortcutPath, targetExePath, AppDescription);
                }

                // Pin to Taskbar
                if (options.PinToTaskbar)
                {
                    progress.Report(new InstallProgress(75, "Pinning ScanBridge to Windows Taskbar..."));
                    string sourceShortcut = File.Exists(startMenuShortcutPath) ? startMenuShortcutPath : desktopShortcutPath;
                    PinToTaskbar(targetExePath, sourceShortcut);
                }

                // Windows Startup
                progress.Report(new InstallProgress(85, "Configuring system preferences..."));
                using (var runKey = Registry.CurrentUser.OpenSubKey(RegistryRunKey, true))
                {
                    if (runKey != null)
                    {
                        if (options.LaunchOnStartup)
                        {
                            runKey.SetValue(AppName, $"\"{targetExePath}\"");
                        }
                        else
                        {
                            runKey.DeleteValue(AppName, false);
                        }
                    }
                }

                // Register Uninstaller
                progress.Report(new InstallProgress(95, "Registering Windows uninstaller..."));
                RegisterUninstaller(options.InstallDirectory, targetExePath, targetUninstallExePath);

                progress.Report(new InstallProgress(100, "Installation completed successfully!"));
                Thread.Sleep(400);

                if (options.LaunchAfterInstall && File.Exists(targetExePath))
                {
                    try
                    {
                        Process.Start(new ProcessStartInfo
                        {
                            FileName = targetExePath,
                            WorkingDirectory = options.InstallDirectory,
                            UseShellExecute = true
                        });
                    }
                    catch { }
                }
            }, ct);
        }

        public static async Task UninstallAsync(string installDir, IProgress<InstallProgress> progress, CancellationToken ct = default)
        {
            await Task.Run(() =>
            {
                progress.Report(new InstallProgress(15, "Terminating running ScanBridge processes..."));
                StopRunningProcesses();
                Thread.Sleep(300);

                progress.Report(new InstallProgress(35, "Removing application shortcuts..."));
                // Remove Desktop shortcut
                string desktopShortcut = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Desktop), $"{AppName}.lnk");
                try { if (File.Exists(desktopShortcut)) File.Delete(desktopShortcut); } catch { }

                // Remove Start Menu shortcut
                string startMenuShortcut = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Programs), $"{AppName}.lnk");
                try { if (File.Exists(startMenuShortcut)) File.Delete(startMenuShortcut); } catch { }

                // Remove Pinned Taskbar shortcut
                try
                {
                    string appData = Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData);
                    string taskbarDir = Path.Combine(appData, @"Microsoft\Internet Explorer\Quick Launch\User Pinned\TaskBar");
                    string taskbarShortcut = Path.Combine(taskbarDir, $"{AppName}.lnk");
                    if (File.Exists(taskbarShortcut)) File.Delete(taskbarShortcut);
                }
                catch { }

                progress.Report(new InstallProgress(60, "Removing Windows startup and registry keys..."));
                // Remove Startup entry
                using (var runKey = Registry.CurrentUser.OpenSubKey(RegistryRunKey, true))
                {
                    runKey?.DeleteValue(AppName, false);
                }

                // Remove Uninstaller registry
                try
                {
                    Registry.CurrentUser.DeleteSubKeyTree(RegistryUninstallKey, false);
                }
                catch { }

                progress.Report(new InstallProgress(85, "Cleaning up program files..."));
                try
                {
                    string exePath = Path.Combine(installDir, ExeFileName);
                    if (File.Exists(exePath)) File.Delete(exePath);

                    // Delete remaining files except uninstaller itself
                    foreach (var file in Directory.GetFiles(installDir))
                    {
                        if (!file.EndsWith(UninstallExeFileName, StringComparison.OrdinalIgnoreCase))
                        {
                            try { File.Delete(file); } catch { }
                        }
                    }
                }
                catch { }

                // Schedule self-delete of uninstall executable and directory
                try
                {
                    Process.Start(new ProcessStartInfo
                    {
                        FileName = "cmd.exe",
                        Arguments = $"/C ping 127.0.0.1 -n 3 > nul & rmdir /S /Q \"{installDir}\"",
                        CreateNoWindow = true,
                        UseShellExecute = false
                    });
                }
                catch { }

                progress.Report(new InstallProgress(100, "ScanBridge successfully uninstalled."));
            }, ct);
        }

        private static void ExtractEmbeddedPayload(string destinationPath)
        {
            var assembly = Assembly.GetExecutingAssembly();
            string? resourceName = assembly.GetManifestResourceNames()
                .FirstOrDefault(n => n.EndsWith(ExeFileName, StringComparison.OrdinalIgnoreCase));

            if (resourceName == null)
            {
                throw new InvalidOperationException($"Embedded payload '{ExeFileName}' could not be located in setup resources.");
            }

            using var resourceStream = assembly.GetManifestResourceStream(resourceName);
            if (resourceStream == null)
            {
                throw new InvalidOperationException($"Unable to open resource stream for '{resourceName}'.");
            }

            string tempPath = destinationPath + ".tmp";
            using (var fileStream = new FileStream(tempPath, FileMode.Create, FileAccess.Write, FileShare.None))
            {
                resourceStream.CopyTo(fileStream);
            }

            if (File.Exists(destinationPath))
            {
                File.Delete(destinationPath);
            }

            File.Move(tempPath, destinationPath);
        }

        public static void CreateShortcut(string shortcutPath, string targetExePath, string description)
        {
            try
            {
                var shellType = Type.GetTypeFromProgID("WScript.Shell");
                if (shellType == null) return;

                dynamic shell = Activator.CreateInstance(shellType)!;
                dynamic shortcut = shell.CreateShortcut(shortcutPath);
                shortcut.TargetPath = targetExePath;
                shortcut.WorkingDirectory = Path.GetDirectoryName(targetExePath);
                shortcut.Description = description;
                shortcut.IconLocation = $"{targetExePath},0";
                shortcut.Save();
            }
            catch (Exception ex)
            {
                Debug.WriteLine($"Failed to create shortcut at '{shortcutPath}': {ex.Message}");
            }
        }

        public static bool PinToTaskbar(string targetExePath, string shortcutPath)
        {
            if (!File.Exists(shortcutPath)) return false;

            try
            {
                // 1. Copy to User Pinned\TaskBar directory
                string appData = Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData);
                string taskbarFolder = Path.Combine(appData, @"Microsoft\Internet Explorer\Quick Launch\User Pinned\TaskBar");
                if (Directory.Exists(taskbarFolder))
                {
                    string destShortcut = Path.Combine(taskbarFolder, Path.GetFileName(shortcutPath));
                    File.Copy(shortcutPath, destShortcut, true);
                }

                // 2. Invoke Windows Taskbar Pin command handler via temporary HKCU shell verb
                const string handlerGuid = "{90AA3A4E-1CBA-4233-B8BB-535773D48449}";
                using var classesKey = Registry.CurrentUser.OpenSubKey(@"Software\Classes\*", true);
                if (classesKey != null)
                {
                    using var shellKey = classesKey.CreateSubKey("shell", true);
                    using (var pinKey = shellKey.CreateSubKey("{PIN}", true))
                    {
                        pinKey.SetValue("ExplorerCommandHandler", handlerGuid);
                    }

                    try
                    {
                        var shellAppType = Type.GetTypeFromProgID("Shell.Application");
                        if (shellAppType != null)
                        {
                            dynamic shellApp = Activator.CreateInstance(shellAppType)!;
                            string dir = Path.GetDirectoryName(shortcutPath)!;
                            string file = Path.GetFileName(shortcutPath);
                            dynamic folder = shellApp.NameSpace(dir);
                            if (folder != null)
                            {
                                dynamic item = folder.ParseName(file);
                                item?.InvokeVerb("{PIN}");
                            }
                        }
                    }
                    finally
                    {
                        try { shellKey.DeleteSubKeyTree("{PIN}"); } catch { }
                    }
                }
                return true;
            }
            catch (Exception ex)
            {
                Debug.WriteLine($"Pin to taskbar failed: {ex.Message}");
                return false;
            }
        }

        private static void RegisterUninstaller(string installDir, string targetExePath, string targetUninstallExePath)
        {
            try
            {
                using var key = Registry.CurrentUser.CreateSubKey(RegistryUninstallKey, true);
                if (key == null) return;

                key.SetValue("DisplayName", AppName);
                key.SetValue("DisplayVersion", "1.3.1");
                key.SetValue("Publisher", "ScanBridge");
                key.SetValue("DisplayIcon", $"{targetExePath},0");
                key.SetValue("InstallLocation", installDir);
                key.SetValue("UninstallString", $"\"{targetUninstallExePath}\" --uninstall");
                key.SetValue("EstimatedSize", 16000); // ~16 MB in KB
                key.SetValue("NoModify", 1);
                key.SetValue("NoRepair", 1);
                key.SetValue("URLInfoAbout", "https://github.com/anmoldev06/ScanBridge");
            }
            catch (Exception ex)
            {
                Debug.WriteLine($"Failed to register uninstaller in registry: {ex.Message}");
            }
        }
    }
}
