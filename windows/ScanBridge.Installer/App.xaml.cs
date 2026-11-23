using System;
using System.Linq;
using System.Windows;

namespace ScanBridge.Installer
{
    public partial class App : Application
    {
        private void App_Startup(object sender, StartupEventArgs e)
        {
            bool isUninstall = e.Args.Any(a => a.Equals("--uninstall", StringComparison.OrdinalIgnoreCase) ||
                                              a.Equals("/uninstall", StringComparison.OrdinalIgnoreCase) ||
                                              a.Equals("-uninstall", StringComparison.OrdinalIgnoreCase));

            bool isSilent = e.Args.Any(a => a.Equals("--silent", StringComparison.OrdinalIgnoreCase) ||
                                           a.Equals("/S", StringComparison.OrdinalIgnoreCase) ||
                                           a.Equals("-s", StringComparison.OrdinalIgnoreCase));

            if (isSilent)
            {
                // Silent unattended installation
                var options = new InstallOptions();
                InstallService.InstallAsync(options, new Progress<InstallProgress>()).GetAwaiter().GetResult();
                Shutdown();
                return;
            }

            var mainWindow = new MainWindow(isUninstall);
            mainWindow.Show();
        }
    }
}
