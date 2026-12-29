using System.IO;
using System.Windows;
using System.Windows.Media;
using Microsoft.Win32;

namespace Covenant;

internal enum AppearanceMode { System, Light, Dark }

internal static class Appearance
{
    internal static AppearanceMode Mode { get; private set; }
    internal static bool DarkPalette => Mode == AppearanceMode.Dark || (Mode == AppearanceMode.System && SystemIsDark());

    internal static void Initialize(AppearanceMode initial)
    {
        Apply(initial);
        SystemEvents.UserPreferenceChanged += PreferenceChanged;
        System.Windows.Application.Current.Exit += (_, _) => SystemEvents.UserPreferenceChanged -= PreferenceChanged;
    }

    private static void PreferenceChanged(object sender, UserPreferenceChangedEventArgs args)
    {
        System.Windows.Application.Current?.Dispatcher.InvokeAsync(() =>
        {
            if (Mode == AppearanceMode.System) Apply(Mode);
        });
    }

    internal static void Apply(AppearanceMode mode)
    {
        Mode = mode;
        var app = System.Windows.Application.Current;
        var dark = mode == AppearanceMode.Dark || (mode == AppearanceMode.System && SystemIsDark());
#pragma warning disable WPF0001
        app.ThemeMode = dark ? ThemeMode.Dark : ThemeMode.Light;
#pragma warning restore WPF0001
        void Brush(string name, string light, string night)
        {
            var color = (System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(dark ? night : light);
            app.Resources[name] = new SolidColorBrush(color);
        }
        Brush("CanvasBrush", "#F7FAF8", "#111713");
        Brush("CardBrush", "#FFFFFF", "#1B231E");
        Brush("InkBrush", "#16251D", "#E2ECE5");
        Brush("MutedBrush", "#48594E", "#B5C6BB");
        Brush("PineBrush", "#1D5A4A", "#A0D3BD");
        Brush("OnPineBrush", "#FFFFFF", "#07382A");
        Brush("TintBrush", "#E4F2EC", "#253B30");
        Brush("EdgeBrush", "#D6E4DB", "#3B5144");
        Brush("DangerBrush", "#A7222A", "#FFB3B8");
    }

    private static bool SystemIsDark()
    {
        try
        {
            return Registry.GetValue(@"HKEY_CURRENT_USER\Software\Microsoft\Windows\CurrentVersion\Themes\Personalize",
                "AppsUseLightTheme", 1) is 0;
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException or System.Security.SecurityException)
        {
            return false;
        }
    }
}
