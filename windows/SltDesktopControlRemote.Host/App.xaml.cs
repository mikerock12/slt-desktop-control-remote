using System.Windows;

namespace SltDesktopControlRemote.Host;

public partial class App : System.Windows.Application
{
    private TrayIconManager? _tray;

    protected override void OnStartup(StartupEventArgs e)
    {
        base.OnStartup(e);

        string? screenshotPath = null;
        for (var i = 0; i < e.Args.Length - 1; i++)
        {
            if (string.Equals(e.Args[i], "--preview-screenshot", StringComparison.OrdinalIgnoreCase))
            {
                screenshotPath = e.Args[i + 1];
                break;
            }
        }

        var settings = HostSettings.Load();
        _tray = new TrayIconManager(OpenMainWindow, OpenSettings, OpenAbout, ExitApplication);
        var window = new MainWindow(settings, _tray, screenshotPath);
        MainWindow = window;
        window.Show();
    }

    private void OpenMainWindow()
    {
        Dispatcher.Invoke(() =>
        {
            if (MainWindow is MainWindow window && _tray is not null)
                _tray.ShowMainWindow(window);
        });
    }

    private void OpenSettings()
    {
        Dispatcher.Invoke(() => (MainWindow as MainWindow)?.OpenSettings());
    }

    private void OpenAbout()
    {
        Dispatcher.Invoke(() => (MainWindow as MainWindow)?.OpenAbout());
    }

    private async void ExitApplication()
    {
        if (MainWindow is MainWindow window)
            await window.CloseAndStopServerAsync();
        Shutdown();
    }

    protected override void OnExit(ExitEventArgs e)
    {
        _tray?.Dispose();
        base.OnExit(e);
    }
}
