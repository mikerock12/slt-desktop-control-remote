using System.Diagnostics;
using System.Windows;
using System.Windows.Media;

namespace SltDesktopControlRemote.Host;

public partial class AboutWindow : Window
{
    private string? _updateUrl;

    public AboutWindow()
    {
        InitializeComponent();
        VersionText.Text = $"Versão {AppUpdateChecker.CurrentVersion} para Windows x64";
    }

    private async void CheckUpdate_Click(object sender, RoutedEventArgs e)
    {
        CheckUpdateBtn.IsEnabled = false;
        CheckUpdateBtn.Content = "Verificando…";
        UpdateStatusText.Visibility = Visibility.Visible;
        UpdateStatusText.Text = "Consultando a release mais recente no GitHub…";
        DownloadUpdateBtn.Visibility = Visibility.Collapsed;
        try
        {
            var update = await AppUpdateChecker.CheckAsync();
            if (update.UpdateAvailable)
            {
                UpdateStatusText.Text = $"Nova versão {update.LatestVersion} disponível. A versão instalada é {update.CurrentVersion}.";
                UpdateStatusText.Foreground = (Brush)FindResource("OkGreen");
                _updateUrl = update.ReleaseUrl;
                DownloadUpdateBtn.Visibility = Visibility.Visible;
            }
            else
            {
                UpdateStatusText.Text = $"Nenhuma atualização disponível. Instalada: {update.CurrentVersion} · Release pública: {update.LatestVersion}.";
                UpdateStatusText.Foreground = (Brush)FindResource("TextSecondary");
            }
        }
        catch (Exception ex)
        {
            UpdateStatusText.Text = $"Não foi possível verificar agora: {ex.Message}";
            UpdateStatusText.Foreground = (Brush)FindResource("DangerRed");
        }
        finally
        {
            CheckUpdateBtn.IsEnabled = true;
            CheckUpdateBtn.Content = "Verificar atualização";
        }
    }

    private void DownloadUpdate_Click(object sender, RoutedEventArgs e) => OpenUrl(_updateUrl);
    private void Portal_Click(object sender, RoutedEventArgs e) => OpenUrl("https://softwares.smellsliketech.com.br/apps/desktop-control-remote/");
    private void Close_Click(object sender, RoutedEventArgs e) => Close();

    private static void OpenUrl(string? url)
    {
        if (!string.IsNullOrWhiteSpace(url))
            Process.Start(new ProcessStartInfo(url) { UseShellExecute = true });
    }
}
