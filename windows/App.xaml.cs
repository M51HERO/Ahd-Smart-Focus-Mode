using System.Drawing;
using System.Diagnostics;
using System.Windows;
using Forms = System.Windows.Forms;

namespace Covenant;

public partial class App : System.Windows.Application
{
    private Forms.NotifyIcon? _trayIcon;
    private Forms.ToolStripMenuItem? _openMenuItem;
    private Forms.ToolStripMenuItem? _quickEntryMenuItem;
    private Forms.ToolStripMenuItem? _exitMenuItem;
    private BridgeRuntimeService? _bridgeRuntime;
    private Mutex? _instanceMutex;
    internal bool IsShuttingDown { get; private set; }
    internal BridgeRuntimeService? BridgeRuntime => _bridgeRuntime;

    private async void Application_Startup(object sender, StartupEventArgs e)
    {
        AppLocalization.Initialize();
        SettingsPreferences.Initialize(e.Args.FirstOrDefault() == "--smoke-test");
        Appearance.Initialize(SettingsPreferences.Current.Appearance);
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

        // Prevent two listeners from holding different pairing generations for one user profile.
        using var identity = System.Security.Principal.WindowsIdentity.GetCurrent();
        _instanceMutex = new Mutex(false, $@"Global\Covenant-Bridge-{identity.User!.Value}");
        try
        {
            if (!_instanceMutex.WaitOne(0))
            {
                _instanceMutex.Dispose();
                _instanceMutex = null;
                Shutdown();
                return;
            }
        }
        catch (AbandonedMutexException) { }

        ShutdownMode = ShutdownMode.OnExplicitShutdown;
        _bridgeRuntime = new BridgeRuntimeService(new TaskStore());
        var window = new MainWindow();
        MainWindow = window;
        InitializeTrayIcon(window);
        window.SourceInitialized += (_, _) => window.RegisterGlobalQuickEntryShortcut();
        window.Show();

        await _bridgeRuntime.StartAsync();
    }

    private void InitializeTrayIcon(MainWindow window)
    {
        _openMenuItem = new Forms.ToolStripMenuItem(AppLocalization.OpenWindow);
        _openMenuItem.Click += (_, _) => ShowMainWindow(window);
        _quickEntryMenuItem = new Forms.ToolStripMenuItem(AppLocalization.QuickEntry);
        _quickEntryMenuItem.Click += (_, _) => window.ShowQuickEntry();

        _exitMenuItem = new Forms.ToolStripMenuItem(AppLocalization.ExitApplication);
        _exitMenuItem.Click += (_, _) => RequestExit();

        var menu = new Forms.ContextMenuStrip();
        menu.RightToLeft = AppLocalization.IsRightToLeft ? Forms.RightToLeft.Yes : Forms.RightToLeft.No;
        menu.Items.Add(_openMenuItem);
        menu.Items.Add(_quickEntryMenuItem);
        menu.Items.Add(new Forms.ToolStripSeparator());
        menu.Items.Add(_exitMenuItem);

        _trayIcon = new Forms.NotifyIcon
        {
            Icon = SystemIcons.Application,
            Text = AppLocalization.ProductName,
            ContextMenuStrip = menu,
            Visible = true
        };
        _trayIcon.DoubleClick += (_, _) => ShowMainWindow(window);
    }

    internal void RequestExit()
    {
        IsShuttingDown = true;
        Shutdown();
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

    internal void RefreshTrayLanguage()
    {
        if (_trayIcon is null) return;
        _trayIcon.ContextMenuStrip!.RightToLeft = AppLocalization.IsRightToLeft ? Forms.RightToLeft.Yes : Forms.RightToLeft.No;
        if (_openMenuItem is not null) _openMenuItem.Text = AppLocalization.OpenWindow;
        if (_quickEntryMenuItem is not null) _quickEntryMenuItem.Text = AppLocalization.QuickEntry;
        if (_exitMenuItem is not null) _exitMenuItem.Text = AppLocalization.ExitApplication;
        UpdateTrayStatus(string.Empty);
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
        if (MainWindow is MainWindow window) window.UnregisterGlobalQuickEntryShortcut();
        try
        {
            _bridgeRuntime?.DisposeAsync().AsTask().GetAwaiter().GetResult();
        }
        catch (Exception exception)
        {
            Trace.TraceError($"Bridge runtime shutdown failed: {exception}");
        }
        _bridgeRuntime = null;
        _trayIcon?.Dispose();
        _trayIcon = null;
        _instanceMutex?.ReleaseMutex();
        _instanceMutex?.Dispose();
        _instanceMutex = null;
    }
}
