using System.Threading;
using System.Windows;

namespace SltDesktopControlRemote.Host;

public partial class App : System.Windows.Application
{
    private const string InstanceMutexName = @"Local\SLT-Desktop-Control-Remote-SingleInstance";
    private const string ShowWindowEventName = @"Local\SLT-Desktop-Control-Remote-ShowWindow";

    private TrayIconManager? _tray;
    private Mutex? _instanceMutex;
    private EventWaitHandle? _showWindowEvent;
    private CancellationTokenSource? _activationCts;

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

        if (string.IsNullOrWhiteSpace(screenshotPath))
        {
            _instanceMutex = new Mutex(true, InstanceMutexName, out var createdNew);
            if (!createdNew)
            {
                try
                {
                    using var existingEvent = EventWaitHandle.OpenExisting(ShowWindowEventName);
                    existingEvent.Set();
                }
                catch
                {
                    // Ignore if existing instance has not initialized its wait handle yet
                }
                Shutdown();
                return;
            }

            _showWindowEvent = new EventWaitHandle(false, EventResetMode.AutoReset, ShowWindowEventName);
            _activationCts = new CancellationTokenSource();
            StartActivationListener(_activationCts.Token);
        }

        var settings = HostSettings.Load();
        _tray = new TrayIconManager(OpenMainWindow, OpenSettings, OpenAbout, ExitApplication);
        var window = new MainWindow(settings, _tray, screenshotPath);
        MainWindow = window;
        window.Show();
    }

    private void StartActivationListener(CancellationToken token)
    {
        var waitHandle = _showWindowEvent;
        if (waitHandle is null) return;

        Task.Run(() =>
        {
            WaitHandle[] handles = [waitHandle, token.WaitHandle];
            while (!token.IsCancellationRequested)
            {
                var signaled = WaitHandle.WaitAny(handles);
                if (signaled == 0)
                {
                    OpenMainWindow();
                }
                else
                {
                    break;
                }
            }
        }, token);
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
        _activationCts?.Cancel();
        _activationCts?.Dispose();
        _showWindowEvent?.Dispose();
        try { _instanceMutex?.ReleaseMutex(); } catch { /* ignore */ }
        _instanceMutex?.Dispose();
        _tray?.Dispose();
        base.OnExit(e);
    }
}
