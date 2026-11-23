using System;
using System.Diagnostics;
using System.IO;
using System.Threading.Tasks;
using System.Windows;
using Microsoft.Win32;

namespace ScanBridge.Installer
{
    public partial class MainWindow : Window
    {
        private readonly bool _isUninstallMode;
        private string _targetDirectory;

        public MainWindow(bool isUninstallMode = false)
        {
            InitializeComponent();
            _isUninstallMode = isUninstallMode;
            _targetDirectory = InstallService.DefaultInstallPath;

            if (_isUninstallMode)
            {
                SetupUninstallView();
            }
            else
            {
                SetupInstallView();
            }
        }

        private void SetupInstallView()
        {
            txtInstallDir.Text = _targetDirectory;
            UpdateDiskSpace(_targetDirectory);

            ViewOptions.Visibility = Visibility.Visible;
            FooterOptions.Visibility = Visibility.Visible;

            ViewProgress.Visibility = Visibility.Collapsed;
            ViewCompleted.Visibility = Visibility.Collapsed;
            ViewUninstall.Visibility = Visibility.Collapsed;
            FooterCompleted.Visibility = Visibility.Collapsed;
            FooterUninstall.Visibility = Visibility.Collapsed;
        }

        private void SetupUninstallView()
        {
            txtHeaderTitle.Text = "ScanBridge Uninstaller";
            txtHeaderSubtitle.Text = "Remove ScanBridge and all system integration";

            // If running from installed folder, use that folder
            string currentExe = Environment.ProcessPath ?? "";
            string currentDir = Path.GetDirectoryName(currentExe) ?? _targetDirectory;
            _targetDirectory = Directory.Exists(currentDir) && File.Exists(Path.Combine(currentDir, "ScanBridge.App.exe"))
                ? currentDir
                : InstallService.DefaultInstallPath;

            txtUninstallPath.Text = $"Target folder: {_targetDirectory}";

            ViewOptions.Visibility = Visibility.Collapsed;
            FooterOptions.Visibility = Visibility.Collapsed;
            ViewProgress.Visibility = Visibility.Collapsed;
            ViewCompleted.Visibility = Visibility.Collapsed;

            ViewUninstall.Visibility = Visibility.Visible;
            FooterUninstall.Visibility = Visibility.Visible;
        }

        private void UpdateDiskSpace(string path)
        {
            try
            {
                string root = Path.GetPathRoot(Path.GetFullPath(path)) ?? "C:\\";
                var drive = new DriveInfo(root);
                double freeGb = drive.AvailableFreeSpace / (1024.0 * 1024.0 * 1024.0);
                txtDiskSpace.Text = $"Space required: 16 MB • Available on {drive.Name.TrimEnd('\\')}: {freeGb:F1} GB";
            }
            catch
            {
                txtDiskSpace.Text = "Space required: 16 MB";
            }
        }

        private void BrowseFolder_Click(object sender, RoutedEventArgs e)
        {
            try
            {
                var dialog = new OpenFolderDialog
                {
                    Title = "Select ScanBridge Installation Folder",
                    InitialDirectory = Directory.Exists(txtInstallDir.Text) ? txtInstallDir.Text : Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData)
                };

                if (dialog.ShowDialog(this) == true)
                {
                    txtInstallDir.Text = dialog.FolderName;
                    _targetDirectory = dialog.FolderName;
                    UpdateDiskSpace(_targetDirectory);
                }
            }
            catch (Exception ex)
            {
                MessageBox.Show(this, "Could not open folder picker: " + ex.Message, "ScanBridge Setup", MessageBoxButton.OK, MessageBoxImage.Warning);
            }
        }

        private async void InstallNow_Click(object sender, RoutedEventArgs e)
        {
            string installPath = txtInstallDir.Text.Trim();
            if (string.IsNullOrWhiteSpace(installPath))
            {
                MessageBox.Show(this, "Please select a valid installation directory.", "ScanBridge Setup", MessageBoxButton.OK, MessageBoxImage.Warning);
                return;
            }

            _targetDirectory = installPath;

            var options = new InstallOptions
            {
                InstallDirectory = _targetDirectory,
                CreateDesktopShortcut = chkDesktopShortcut.IsChecked == true,
                PinToTaskbar = chkPinTaskbar.IsChecked == true,
                CreateStartMenuShortcut = chkStartMenu.IsChecked == true,
                LaunchOnStartup = chkStartup.IsChecked == true,
                LaunchAfterInstall = false // We handle launching in Finish_Click
            };

            // Switch to progress view
            ViewOptions.Visibility = Visibility.Collapsed;
            FooterOptions.Visibility = Visibility.Collapsed;
            ViewProgress.Visibility = Visibility.Visible;

            txtProgressTitle.Text = "Installing ScanBridge...";
            var progress = new Progress<InstallProgress>(p =>
            {
                progressBar.Value = p.Percentage;
                txtProgressPercent.Text = $"{p.Percentage}%";
                txtProgressStatus.Text = p.StatusText;
            });

            try
            {
                await InstallService.InstallAsync(options, progress);

                // Show completed view
                ViewProgress.Visibility = Visibility.Collapsed;
                txtFinalInstallDir.Text = _targetDirectory;
                ViewCompleted.Visibility = Visibility.Visible;
                FooterCompleted.Visibility = Visibility.Visible;
            }
            catch (Exception ex)
            {
                MessageBox.Show(this, $"Installation error:\n\n{ex.Message}", "ScanBridge Setup Error", MessageBoxButton.OK, MessageBoxImage.Error);
                ViewProgress.Visibility = Visibility.Collapsed;
                ViewOptions.Visibility = Visibility.Visible;
                FooterOptions.Visibility = Visibility.Visible;
            }
        }

        private void Finish_Click(object sender, RoutedEventArgs e)
        {
            if (chkLaunchNow.IsChecked == true)
            {
                string exePath = Path.Combine(_targetDirectory, "ScanBridge.App.exe");
                if (File.Exists(exePath))
                {
                    try
                    {
                        Process.Start(new ProcessStartInfo
                        {
                            FileName = exePath,
                            WorkingDirectory = _targetDirectory,
                            UseShellExecute = true
                        });
                    }
                    catch { }
                }
            }
            Close();
        }

        private async void UninstallNow_Click(object sender, RoutedEventArgs e)
        {
            var result = MessageBox.Show(this,
                "Are you sure you want to completely remove ScanBridge from your computer?",
                "Confirm Uninstallation",
                MessageBoxButton.YesNo,
                MessageBoxImage.Question);

            if (result != MessageBoxResult.Yes) return;

            ViewUninstall.Visibility = Visibility.Collapsed;
            FooterUninstall.Visibility = Visibility.Collapsed;
            ViewProgress.Visibility = Visibility.Visible;

            txtProgressTitle.Text = "Uninstalling ScanBridge...";
            var progress = new Progress<InstallProgress>(p =>
            {
                progressBar.Value = p.Percentage;
                txtProgressPercent.Text = $"{p.Percentage}%";
                txtProgressStatus.Text = p.StatusText;
            });

            try
            {
                await InstallService.UninstallAsync(_targetDirectory, progress);
                MessageBox.Show(this, "ScanBridge has been successfully uninstalled from your PC.", "Uninstallation Complete", MessageBoxButton.OK, MessageBoxImage.Information);
                Close();
            }
            catch (Exception ex)
            {
                MessageBox.Show(this, $"Uninstallation warning:\n\n{ex.Message}", "ScanBridge Uninstaller", MessageBoxButton.OK, MessageBoxImage.Warning);
                Close();
            }
        }

        private void Cancel_Click(object sender, RoutedEventArgs e)
        {
            Close();
        }
    }
}
