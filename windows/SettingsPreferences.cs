using System.IO;

namespace Covenant;

internal sealed record UserPreferences(string Language, AppearanceMode Appearance)
{
    internal static UserPreferences Default => new("ar", AppearanceMode.System);
}

internal static class SettingsPreferences
{
    private static readonly string PathName = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Covenant", "preferences.txt");
    internal static UserPreferences Current { get; private set; } = UserPreferences.Default;
    private static bool _testMode;

    internal static void Initialize(bool smoke)
    {
        _testMode = smoke;
        if (smoke) { Current = UserPreferences.Default; return; }
        try { Current = Load(PathName); }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException) { Current = UserPreferences.Default; }
        AppLocalization.SetLanguage(Current.Language);
    }

    internal static UserPreferences Load(string path)
    {
        var values = File.ReadAllLines(path);
        if (values.Length != 2 || values[0] is not ("ar" or "en") ||
            !Enum.TryParse<AppearanceMode>(values[1], out var appearance) || !Enum.IsDefined(appearance))
            return UserPreferences.Default;
        return new UserPreferences(values[0], appearance);
    }

    internal static bool Save(string language, AppearanceMode appearance)
    {
        if (_testMode)
        {
            if (language is not ("ar" or "en") || !Enum.IsDefined(appearance)) return false;
        }
        else if (!TrySave(PathName, language, appearance)) return false;
        Current = new UserPreferences(language, appearance);
        return true;
    }

    internal static bool TrySave(string path, string language, AppearanceMode appearance)
    {
        if (language is not ("ar" or "en") || !Enum.IsDefined(appearance)) return false;
        try
        {
            Directory.CreateDirectory(Path.GetDirectoryName(path)!);
            var temporary = path + ".tmp";
            File.WriteAllLines(temporary, [language, appearance.ToString()]);
            File.Move(temporary, path, true);
            return true;
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException) { return false; }
    }
}
