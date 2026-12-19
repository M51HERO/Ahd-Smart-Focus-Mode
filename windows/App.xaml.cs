using System.Drawing;
using System.Diagnostics;
using System.Windows;
using Forms = System.Windows.Forms;

namespace Covenant;

public partial class App : System.Windows.Application
{
    private Forms.NotifyIcon? _trayIcon;
    private Forms.ToolStripMenuItem? _openMenuItem;

    private async void Application_Startup(object sender, StartupEventArgs e)
    {
        AppLocalization.Initialize();
        if (e.Args.Length > 0 && e.Args[0] == "--smoke-test")
        {
            if (e.Args.Length != 2 || string.IsNullOrWhiteSpace(e.Args[1]))
            {
                Trace.TraceError("Expected --smoke-test <output-json>.");
                Shutdown(1);
                return;
            }

            ShutdownMode = System.Windows.ShutdownMode.OnExplicitShutdown;
            var exitCode = await RuntimeSmokeCheck.RunAsync(this, e.Args[1]);
            Shutdown(exitCode);
            return;
        }

        var window = new MainWindow();
        MainWindow = window;
        InitializeTrayIcon(window);
        window.Show();
    }

    private void InitializeTrayIcon(MainWindow window)
    {
        _openMenuItem = new Forms.ToolStripMenuItem(AppLocalization.OpenWindow);
        _openMenuItem.Click += (_, _) => ShowMainWindow(window);

        var exitMenuItem = new Forms.ToolStripMenuItem(AppLocalization.ExitApplication);
        exitMenuItem.Click += (_, _) => Shutdown();

        var menu = new Forms.ContextMenuStrip();
        menu.RightToLeft = AppLocalization.IsRightToLeft ? Forms.RightToLeft.Yes : Forms.RightToLeft.No;
        menu.Items.Add(_openMenuItem);
        menu.Items.Add(new Forms.ToolStripSeparator());
        menu.Items.Add(exitMenuItem);

        _trayIcon = new Forms.NotifyIcon
        {
            Icon = SystemIcons.Application,
            Text = AppLocalization.ProductName,
            ContextMenuStrip = menu,
            Visible = true
        };
        _trayIcon.DoubleClick += (_, _) => ShowMainWindow(window);
    }

    internal void UpdateTrayStatus(string status)
    {
        if (_trayIcon is null)
        {
            return;
        }

        var text = string.IsNullOrWhiteSpace(status)
            ? AppLocalization.ProductName
            : $"{AppLocalization.ProductName}: {status}";
        _trayIcon.Text = text.Length <= 63 ? text : text[..63];
    }

    private static void ShowMainWindow(MainWindow window)
    {
        if (!window.IsVisible)
        {
            window.Show();
        }

        if (window.WindowState == WindowState.Minimized)
        {
            window.WindowState = WindowState.Normal;
        }

        window.Activate();
    }

    private void Application_Exit(object sender, ExitEventArgs e)
    {
        _trayIcon?.Dispose();
        _trayIcon = null;
    }
}
