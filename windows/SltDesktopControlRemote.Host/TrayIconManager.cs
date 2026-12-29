using System.Drawing;
using System.Windows;
using System.Windows.Forms;

namespace SltDesktopControlRemote.Host;

public sealed class TrayIconManager : IDisposable
{
    private readonly NotifyIcon _notifyIcon;

    public TrayIconManager(Action open, Action settings, Action about, Action exit)
    {
        var menu = new ContextMenuStrip();
        menu.Items.Add("Abrir SLT Desktop Control Remote", null, (_, _) => open());
        menu.Items.Add("Configurações", null, (_, _) => settings());
        menu.Items.Add("Sobre e atualizações", null, (_, _) => about());
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add("Sair e parar o servidor", null, (_, _) => exit());

        _notifyIcon = new NotifyIcon
        {
            Text = "SLT Desktop Control Remote",
            Icon = Icon.ExtractAssociatedIcon(Environment.ProcessPath!) ?? SystemIcons.Application,
            ContextMenuStrip = menu,
            Visible = true
        };
        _notifyIcon.DoubleClick += (_, _) => open();
    }

    public void ShowMainWindow(MainWindow window)
    {
        window.Show();
        window.WindowState = WindowState.Normal;
        window.Activate();
        window.Focus();
    }

    public void NotifyMinimized()
    {
        _notifyIcon.ShowBalloonTip(2500, "SLT continua em execução", "O servidor segue ativo na bandeja. Para encerrar, clique com o botão direito no ícone e escolha Sair.", ToolTipIcon.Info);
    }

    public void Dispose()
    {
        _notifyIcon.Visible = false;
        _notifyIcon.ContextMenuStrip?.Dispose();
        _notifyIcon.Dispose();
    }
}
