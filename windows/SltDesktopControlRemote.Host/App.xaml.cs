using System.Windows;

namespace SltDesktopControlRemote.Host;

public partial class App : Application
{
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

        var window = new MainWindow(screenshotPath);
        MainWindow = window;
        window.Show();
    }
}
