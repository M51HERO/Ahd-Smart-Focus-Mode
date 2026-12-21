using System.IO;
using Microsoft.Win32;

namespace Covenant;

internal static class StartupRegistration
{
    private const string RunKey = "Software\\Microsoft\\Windows\\CurrentVersion\\Run";
    private const string ValueName = "TheCovenant";

    internal static bool IsEnabled
    {
        get
        {
            using var key = Registry.CurrentUser.OpenSubKey(RunKey, writable: false);
            var value = key?.GetValue(ValueName) as string;
            var executable = Environment.ProcessPath;
            if (string.IsNullOrWhiteSpace(value) || string.IsNullOrWhiteSpace(executable)) return false;
            return string.Equals(value.Trim().Trim('"'), Path.GetFullPath(executable), StringComparison.OrdinalIgnoreCase);
        }
    }

    internal static void SetEnabled(bool enabled)
    {
        using var key = Registry.CurrentUser.CreateSubKey(RunKey, writable: true)
            ?? throw new InvalidOperationException("Could not open the current user's startup registry key.");
        if (!enabled)
        {
            key.DeleteValue(ValueName, throwOnMissingValue: false);
            return;
        }

        var executable = Environment.ProcessPath;
        if (string.IsNullOrWhiteSpace(executable))
            throw new InvalidOperationException("Could not resolve the current executable path.");
        key.SetValue(ValueName, $"\"{Path.GetFullPath(executable)}\"", RegistryValueKind.String);
    }
}
