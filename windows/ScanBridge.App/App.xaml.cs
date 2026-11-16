using System.IO;
using System.Runtime.InteropServices;
using System.Threading;
using System.Windows;

namespace ScanBridge.App;

public partial class App : System.Windows.Application
{
    private static Mutex? _singleInstanceMutex;

    [DllImport("user32.dll", SetLastError = true)]
    private static extern IntPtr FindWindow(string? lpClassName, string lpWindowName);

    [DllImport("user32.dll")]
    private static extern bool ShowWindow(IntPtr hWnd, int nCmdShow);

    [DllImport("user32.dll")]
    private static extern bool SetForegroundWindow(IntPtr hWnd);

    private const int SW_RESTORE = 9;

    protected override void OnStartup(StartupEventArgs e)
    {
        try
        {
            const string mutexName = "ScanBridge_SingleInstance_App_Mutex";
            _singleInstanceMutex = new Mutex(true, mutexName, out bool createdNew);

            if (!createdNew)
            {
                // Another instance is already running - bring it to front and exit this one
                IntPtr hWnd = FindWindow(null, "ScanBridge — Wireless Barcode Receiver");
                if (hWnd != IntPtr.Zero)
                {
                    ShowWindow(hWnd, SW_RESTORE);
                    SetForegroundWindow(hWnd);
                }
                Shutdown();
                return;
            }
        }
        catch { }

        AppDomain.CurrentDomain.UnhandledException += (s, args) =>
        {
            try
            {
                File.WriteAllText("crash.log", args.ExceptionObject.ToString());
            }
            catch { }
        };

        DispatcherUnhandledException += (s, args) =>
        {
            try
            {
                File.WriteAllText("crash.log", args.Exception.ToString());
                System.Windows.MessageBox.Show($"ScanBridge Startup Error:\n\n{args.Exception.Message}\n\n{args.Exception.StackTrace}", "ScanBridge Error", MessageBoxButton.OK, MessageBoxImage.Error);
            }
            catch { }
            args.Handled = false;
        };

        base.OnStartup(e);
    }

    protected override void OnExit(ExitEventArgs e)
    {
        try
        {
            _singleInstanceMutex?.ReleaseMutex();
            _singleInstanceMutex?.Dispose();
        }
        catch { }
        base.OnExit(e);
    }
}
