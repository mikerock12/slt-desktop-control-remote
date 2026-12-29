using System.Windows;

namespace SltDesktopControlRemote.Host;

public partial class SettingsWindow : Window
{
    private readonly HostSettings _settings;

    public SettingsWindow(HostSettings settings)
    {
        InitializeComponent();
        _settings = settings;
        MinimizeToTrayCheck.IsChecked = settings.MinimizeToTray;
    }

    private void Save_Click(object sender, RoutedEventArgs e)
    {
        _settings.MinimizeToTray = MinimizeToTrayCheck.IsChecked == true;
        try
        {
            _settings.Save();
            DialogResult = true;
        }
        catch (Exception ex)
        {
            MessageBox.Show($"Não foi possível salvar as configurações: {ex.Message}", "Erro", MessageBoxButton.OK, MessageBoxImage.Error);
        }
    }

    private void Cancel_Click(object sender, RoutedEventArgs e) => DialogResult = false;
}
