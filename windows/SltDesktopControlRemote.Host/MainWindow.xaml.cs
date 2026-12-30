using System.Diagnostics;
using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using QRCoder;
using SltDesktopControlRemote.Core;
using SltDesktopControlRemote.Host.Native;

namespace SltDesktopControlRemote.Host;

public partial class MainWindow : Window
{
    private readonly WindowsScreenCapturer _capturer = new();
    private readonly WindowsInputInjector _input;
    private readonly WindowsTextFocusDetector _focusDetector = new();
    private readonly string? _previewScreenshotPath;
    private readonly HostSettings _settings;
    private readonly TrayIconManager _tray;

    private RemoteHostServer? _server;
    private List<LanInterfaceInfo> _interfaces = [];
    private bool _isPasswordVisible;
    private bool _updatingPasswordSync;
    private bool _forceClose;
    private bool _isClosing;

    public MainWindow(HostSettings settings, TrayIconManager tray, string? previewScreenshotPath = null)
    {
        InitializeComponent();
        _settings = settings;
        _tray = tray;
        _previewScreenshotPath = previewScreenshotPath;
        _input = new WindowsInputInjector(_capturer);

        PcNameValueText.Text = Environment.MachineName;
        SubtitleVersionText.Text = $"Rede local criptografada · ECDH + AES-256-GCM · v{AppUpdateChecker.CurrentVersion}";
        LoadNetworkInterfaces();
        UpdatePasswordValidationUi(string.Empty);
        AddLog("Pronto. Crie uma senha de 12 caracteres para iniciar o servidor LAN.");

        Loaded += MainWindow_Loaded;
        Closing += MainWindow_Closing;
    }

    private async void MainWindow_Loaded(object sender, RoutedEventArgs e)
    {
        if (!string.IsNullOrWhiteSpace(_previewScreenshotPath))
        {
            // Automated preview mode for visual verification & portal screenshot
            var samplePassword = PasswordPolicy.GenerateStrongPassword();
            SetPasswordText(samplePassword);
            _isPasswordVisible = true;
            PasswordHiddenBox.Visibility = Visibility.Collapsed;
            PasswordVisibleBox.Visibility = Visibility.Visible;
            ToggleRevealBtn.Content = "Ocultar";

            StartServerInternal();
            await Task.Delay(500);
            SaveWindowScreenshot(_previewScreenshotPath);
            await CloseAndStopServerAsync();
            System.Windows.Application.Current.Shutdown();
            return;
        }

        var startupPortSelection = PortSelector.SelectAvailablePort(
            _settings.Port,
            allowCustomPort: _settings.UseCustomPort);
        PortTextBox.Text = startupPortSelection.Port.ToString();
        AddLog(startupPortSelection.Reason);

        var savedPassword = _settings.LoadPassword();
        if (PasswordPolicy.Validate(savedPassword ?? string.Empty).IsValid)
        {
            SetPasswordText(savedPassword!);
            AddLog("Senha protegida recuperada. Iniciando o servidor com a mesma senha.");
            StartServerInternal(isManualStart: false);
        }
    }

    private async void MainWindow_Closing(object? sender, System.ComponentModel.CancelEventArgs e)
    {
        if (_forceClose) return;
        if (_previewScreenshotPath is null && _settings.MinimizeToTray)
        {
            e.Cancel = true;
            Hide();
            _tray.NotifyMinimized();
            return;
        }

        e.Cancel = true;
        if (_isClosing) return;
        _isClosing = true;
        await CloseAndStopServerAsync();
        System.Windows.Application.Current.Shutdown();
    }

    public async Task CloseAndStopServerAsync()
    {
        _forceClose = true;
        await StopServerInternalAsync();
        Close();
    }

    private string CurrentPassword =>
        _isPasswordVisible ? PasswordVisibleBox.Text : PasswordHiddenBox.Password;

    private void SetPasswordText(string value)
    {
        _updatingPasswordSync = true;
        try
        {
            PasswordHiddenBox.Password = value;
            PasswordVisibleBox.Text = value;
        }
        finally
        {
            _updatingPasswordSync = false;
        }
        UpdatePasswordValidationUi(value);
    }

    private void PasswordHiddenBox_PasswordChanged(object sender, RoutedEventArgs e)
    {
        if (_updatingPasswordSync) return;
        _updatingPasswordSync = true;
        PasswordVisibleBox.Text = PasswordHiddenBox.Password;
        _updatingPasswordSync = false;
        UpdatePasswordValidationUi(PasswordHiddenBox.Password);
    }

    private void PasswordVisibleBox_TextChanged(object sender, TextChangedEventArgs e)
    {
        if (_updatingPasswordSync) return;
        _updatingPasswordSync = true;
        PasswordHiddenBox.Password = PasswordVisibleBox.Text;
        _updatingPasswordSync = false;
        UpdatePasswordValidationUi(PasswordVisibleBox.Text);
    }

    private void ToggleRevealBtn_Click(object sender, RoutedEventArgs e)
    {
        _isPasswordVisible = !_isPasswordVisible;
        if (_isPasswordVisible)
        {
            PasswordVisibleBox.Text = PasswordHiddenBox.Password;
            PasswordHiddenBox.Visibility = Visibility.Collapsed;
            PasswordVisibleBox.Visibility = Visibility.Visible;
            ToggleRevealBtn.Content = "Ocultar";
            PasswordVisibleBox.Focus();
            PasswordVisibleBox.CaretIndex = PasswordVisibleBox.Text.Length;
        }
        else
        {
            PasswordHiddenBox.Password = PasswordVisibleBox.Text;
            PasswordVisibleBox.Visibility = Visibility.Collapsed;
            PasswordHiddenBox.Visibility = Visibility.Visible;
            ToggleRevealBtn.Content = "Mostrar";
            PasswordHiddenBox.Focus();
        }
    }

    private void GenerateBtn_Click(object sender, RoutedEventArgs e)
    {
        if (_server is not null) return;
        var pwd = PasswordPolicy.GenerateStrongPassword();
        SetPasswordText(pwd);
        if (!_isPasswordVisible)
            ToggleRevealBtn_Click(sender, e);
        AddLog("Nova senha forte de 12 caracteres gerada.");
    }

    private void UpdatePasswordValidationUi(string pwd)
    {
        var res = PasswordPolicy.Validate(pwd);
        TextLen.Text = $"{res.CurrentLength}/12 caracteres";
        StyleBadge(BadgeLen, TextLen, res.HasExactLength && res.HasNoInvalidWhitespace);
        StyleBadge(BadgeUpper, TextUpper, res.HasUppercase);
        StyleBadge(BadgeLower, TextLower, res.HasLowercase);
        StyleBadge(BadgeDigit, TextDigit, res.HasDigit);
        StyleBadge(BadgeSpecial, TextSpecial, res.HasSpecial);

        PasswordHintText.Text = res.Summary;
        PasswordHintText.Foreground = (Brush)FindResource(res.IsValid ? "OkGreen" : "WarnAmber");

        if (_server is null)
            StartStopBtn.IsEnabled = res.IsValid;
    }

    private void StyleBadge(Border border, TextBlock label, bool ok)
    {
        if (ok)
        {
            border.Background = (Brush)FindResource("OkGreenBg");
            label.Foreground = (Brush)FindResource("OkGreen");
        }
        else
        {
            border.Background = new SolidColorBrush(Color.FromRgb(0x1D, 0x24, 0x33));
            label.Foreground = (Brush)FindResource("TextSecondary");
        }
    }

    private void LoadNetworkInterfaces()
    {
        _interfaces = NetworkHelper.GetLocalLanAddresses();
        NetworkCombo.Items.Clear();

        if (_interfaces.Count == 0)
        {
            NetworkCombo.Items.Add("127.0.0.1 (sem rede LAN ativa)");
            NetworkCombo.SelectedIndex = 0;
            return;
        }

        foreach (var nic in _interfaces)
        {
            NetworkCombo.Items.Add($"{nic.IpAddress} — {nic.Name}");
        }
        NetworkCombo.SelectedIndex = 0;
    }

    private string SelectedIp =>
        _interfaces.Count > 0 && NetworkCombo.SelectedIndex >= 0 && NetworkCombo.SelectedIndex < _interfaces.Count
            ? _interfaces[NetworkCombo.SelectedIndex].IpAddress
            : "127.0.0.1";

    private void NetworkCombo_SelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_server is not null)
        {
            RefreshQrCode();
        }
    }

    private void RefreshNetBtn_Click(object sender, RoutedEventArgs e)
    {
        LoadNetworkInterfaces();
        if (_server is not null) RefreshQrCode();
        AddLog("Lista de interfaces de rede atualizada.");
    }

    private async void StartStopBtn_Click(object sender, RoutedEventArgs e)
    {
        if (_server is null)
        {
            StartServerInternal(isManualStart: true);
        }
        else
        {
            await StopServerInternalAsync();
        }
    }

    private void StartServerInternal(bool isManualStart = false)
    {
        var pwd = CurrentPassword;
        var validation = PasswordPolicy.Validate(pwd);
        if (!validation.IsValid)
        {
            MessageBox.Show(validation.Summary, "Senha inválida", MessageBoxButton.OK, MessageBoxImage.Warning);
            return;
        }

        if (!int.TryParse(PortTextBox.Text.Trim(), out var requestedPort) || requestedPort < 1024 || requestedPort > 65535)
        {
            requestedPort = ProtocolConstants.DefaultPort;
        }

        var portSelection = PortSelector.SelectAvailablePort(
            requestedPort,
            allowCustomPort: isManualStart || _settings.UseCustomPort);
        var port = portSelection.Port;
        PortTextBox.Text = port.ToString();
        if (portSelection.ChangedFromPreferred)
        {
            AddLog(portSelection.Reason);
        }

        try
        {
            var savedIdentity = _previewScreenshotPath is null ? _settings.LoadIdentity() : null;
            var server = new RemoteHostServer(pwd, _capturer, _input, _focusDetector, identityPrivateKey: savedIdentity);
            server.Log += msg => Dispatcher.Invoke(() => AddLog(msg));
            server.ClientChanged += info => Dispatcher.Invoke(() => UpdateClientUi(info));
            server.StreamStatsUpdated += (fps, bytes) => Dispatcher.Invoke(() =>
            {
                if (_server?.ActiveClient is not null)
                {
                    var kb = bytes / 1024.0;
                    ClientStatsText.Text = $"{_server.ActiveClient.RemoteIp} · {fps} FPS · {kb:0} KB/frame · AES-256-GCM";
                }
            });

            var actualPort = server.Start(port);
            PortTextBox.Text = actualPort.ToString();
            _server = server;

            if (_previewScreenshotPath is null)
            {
                _settings.Port = actualPort;
                if (isManualStart)
                {
                    _settings.UseCustomPort = actualPort != ProtocolConstants.DefaultPort && !portSelection.ChangedFromPreferred;
                }
                else if (actualPort == ProtocolConstants.DefaultPort)
                {
                    _settings.UseCustomPort = false;
                }
                _settings.SavePassword(pwd);
                if (savedIdentity is null)
                {
                    var privateKey = server.ExportIdentityPrivateKey();
                    try
                    {
                        _settings.SaveIdentity(privateKey);
                    }
                    finally
                    {
                        System.Security.Cryptography.CryptographicOperations.ZeroMemory(privateKey);
                    }
                }
                _settings.Save();
            }

            SetInputsLocked(true);
            StartStopBtn.Content = "Parar Servidor";
            StartStopBtn.IsEnabled = true;

            StatusDot.Fill = (Brush)FindResource("AccentOrange");
            StatusBadgeText.Text = "Aguardando celular na LAN";

            RefreshQrCode();
        }
        catch (Exception ex)
        {
            MessageBox.Show($"Não foi possível iniciar o servidor: {ex.Message}", "Erro", MessageBoxButton.OK, MessageBoxImage.Error);
        }
    }

    private async Task StopServerInternalAsync()
    {
        var server = _server;
        _server = null;
        if (server is not null)
        {
            await server.StopAsync();
            server.Dispose();
        }

        SetInputsLocked(false);
        StartStopBtn.Content = "Iniciar Servidor e Gerar QR Code";
        UpdatePasswordValidationUi(CurrentPassword);

        StatusDot.Fill = new SolidColorBrush(Color.FromRgb(0x9A, 0xA7, 0xBC));
        StatusBadgeText.Text = "Servidor parado";
        ClientCard.Visibility = Visibility.Collapsed;

        QrImage.Source = null;
        QrImage.Visibility = Visibility.Collapsed;
        QrPlaceholder.Visibility = Visibility.Visible;
        AddressValueText.Text = "—";
        FingerprintValueText.Text = "—";
    }

    private void SetInputsLocked(bool locked)
    {
        PasswordHiddenBox.IsEnabled = !locked;
        PasswordVisibleBox.IsEnabled = !locked;
        GenerateBtn.IsEnabled = !locked;
        PortTextBox.IsEnabled = !locked;
    }

    private void RefreshQrCode()
    {
        if (_server is null) return;
        var primaryIp = SelectedIp;
        var allIps = _interfaces.Select(i => i.IpAddress).ToList();
        var payload = _server.BuildQrPayload(primaryIp, allIps);
        var json = FrameCodec.SerializeQrPayload(payload);

        using var generator = new QRCodeGenerator();
        using var data = generator.CreateQrCode(json, QRCodeGenerator.ECCLevel.Q);
        var pngQr = new PngByteQRCode(data);
        var pngBytes = pngQr.GetGraphic(12, [0x0B, 0x0D, 0x10], [0xFF, 0xFF, 0xFF], true);

        var bmp = new BitmapImage();
        using (var ms = new MemoryStream(pngBytes))
        {
            bmp.BeginInit();
            bmp.CacheOption = BitmapCacheOption.OnLoad;
            bmp.StreamSource = ms;
            bmp.EndInit();
            bmp.Freeze();
        }

        QrImage.Source = bmp;
        QrImage.Visibility = Visibility.Visible;
        QrPlaceholder.Visibility = Visibility.Collapsed;

        AddressValueText.Text = $"{primaryIp}:{_server.ListeningPort}";
        FingerprintValueText.Text = _server.FingerprintHex[..16].ToUpperInvariant() + "…";
    }

    private void UpdateClientUi(ClientSessionInfo? info)
    {
        if (info is null)
        {
            ClientCard.Visibility = Visibility.Collapsed;
            if (_server is not null)
            {
                StatusDot.Fill = (Brush)FindResource("AccentOrange");
                StatusBadgeText.Text = "Aguardando celular na LAN";
            }
            return;
        }

        ClientNameText.Text = $"Conectado: {info.DeviceName}";
        ClientStatsText.Text = $"{info.RemoteIp} · Sessão criptografada AES-256-GCM";
        ClientCard.Visibility = Visibility.Visible;
        StatusDot.Fill = (Brush)FindResource("OkGreen");
        StatusBadgeText.Text = $"Em controle: {info.DeviceName}";
    }

    private void DisconnectClientBtn_Click(object sender, RoutedEventArgs e)
    {
        _server?.DisconnectCurrentClient();
        AddLog("Desconexão manual solicitada no PC.");
    }

    private void FirewallBtn_Click(object sender, RoutedEventArgs e)
    {
        if (!int.TryParse(PortTextBox.Text.Trim(), out var port) || port < 1024 || port > 65535)
            port = ProtocolConstants.DefaultPort;

        try
        {
            var psi = new ProcessStartInfo
            {
                FileName = "netsh",
                Arguments = $"advfirewall firewall add rule name=\"SLT Desktop Control Remote LAN TCP {port}\" dir=in action=allow protocol=TCP localport={port} profile=private",
                UseShellExecute = true,
                Verb = "runas",
                WindowStyle = ProcessWindowStyle.Hidden
            };
            using var proc = Process.Start(psi);
            proc?.WaitForExit(10_000);
            AddLog($"Regra de Firewall LAN aplicada para porta TCP {port} (perfil Privado).");
        }
        catch (Exception ex)
        {
            AddLog($"Firewall não alterado: {ex.Message}");
        }
    }

    public void OpenSettings()
    {
        var dialog = new SettingsWindow(_settings);
        if (IsVisible) dialog.Owner = this;
        dialog.ShowDialog();
    }

    public void OpenAbout()
    {
        var dialog = new AboutWindow();
        if (IsVisible) dialog.Owner = this;
        dialog.ShowDialog();
    }

    private void SettingsBtn_Click(object sender, RoutedEventArgs e) => OpenSettings();
    private void AboutBtn_Click(object sender, RoutedEventArgs e) => OpenAbout();

    private void AddLog(string message)
    {
        var stamp = DateTime.Now.ToString("HH:mm:ss");
        LogList.Items.Add($"[{stamp}] {message}");
        while (LogList.Items.Count > 120)
            LogList.Items.RemoveAt(0);
        LogList.ScrollIntoView(LogList.Items[^1]);
    }

    private void SaveWindowScreenshot(string outputPath)
    {
        var dir = Path.GetDirectoryName(outputPath);
        if (!string.IsNullOrWhiteSpace(dir)) Directory.CreateDirectory(dir);

        var target = Content as FrameworkElement ?? this;
        var dpi = VisualTreeHelper.GetDpi(target);
        var width = (int)Math.Round(target.ActualWidth * dpi.DpiScaleX);
        var height = (int)Math.Round(target.ActualHeight * dpi.DpiScaleY);
        var dv = new DrawingVisual();
        using (var dc = dv.RenderOpen())
        {
            dc.DrawRectangle((Brush)FindResource("BgDeep"), null, new Rect(0, 0, target.ActualWidth, target.ActualHeight));
            dc.DrawRectangle(new VisualBrush(target), null, new Rect(0, 0, target.ActualWidth, target.ActualHeight));
        }

        var rtb = new RenderTargetBitmap(Math.Max(1, width), Math.Max(1, height), dpi.PixelsPerInchX, dpi.PixelsPerInchY, PixelFormats.Pbgra32);
        rtb.Render(dv);

        var encoder = new PngBitmapEncoder();
        encoder.Frames.Add(BitmapFrame.Create(rtb));
        using var fs = File.Create(outputPath);
        encoder.Save(fs);
    }
}
