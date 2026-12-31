using System.IO;
using System.Windows;
using Controls = System.Windows.Controls;

namespace Covenant;

public partial class SettingsWindow : Window
{
    private readonly Action _preferencesChanged;
    private readonly Action<Window> _openPairing;
    private bool _updating;

    internal SettingsWindow(Action preferencesChanged, Action<Window> openPairing, bool startupEnabled)
    {
        _preferencesChanged = preferencesChanged;
        _openPairing = openPairing;
        InitializeComponent();
        _updating = true;
        UpdateChoices();
        LanguageSelector.SelectedIndex = AppLocalization.IsRightToLeft ? 0 : 1;
        AppearanceSelector.SelectedIndex = Appearance.Mode switch { AppearanceMode.Light => 1, AppearanceMode.Dark => 2, _ => 0 };
        StartupCheckBox.IsChecked = startupEnabled;
        ApplyLocalization();
        _updating = false;
        LanguageSelector.SelectionChanged += LanguageSelector_SelectionChanged;
        AppearanceSelector.SelectionChanged += AppearanceSelector_SelectionChanged;
    }

    internal Controls.ComboBox LanguageControl => LanguageSelector;
    internal Controls.ComboBox AppearanceControl => AppearanceSelector;
    internal Controls.CheckBox StartupControl => StartupCheckBox;

    private void ApplyLocalization()
    {
        Title = AppLocalization.Settings;
        AppLocalization.ApplyTo(this);
        SettingsTitle.Text = AppLocalization.Settings;
        SettingsDescription.Text = AppLocalization.SettingsDescription;
        LanguageLabel.Text = AppLocalization.LanguageSetting;
        AppearanceLabel.Text = AppLocalization.AppearanceSetting;
        PairingHeading.Text = AppLocalization.PairingSettings;
        PairingDescription.Text = AppLocalization.PairingInstructions;
        PairPhoneButton.Content = AppLocalization.PairPhone;
        StartupCheckBox.Content = AppLocalization.StartWithWindows;
        StartupDescription.Text = AppLocalization.StartupDescription;
    }

    private void LanguageSelector_SelectionChanged(object sender, Controls.SelectionChangedEventArgs e)
    {
        if (_updating || LanguageSelector.SelectedIndex < 0) return;
        AppLocalization.SetLanguage(LanguageSelector.SelectedIndex == 0 ? "ar" : "en");
        _preferencesChanged();
        _updating = true;
        UpdateChoices();
        _updating = false;
        ApplyLocalization();
        SavePreferences();
    }

    private void AppearanceSelector_SelectionChanged(object sender, Controls.SelectionChangedEventArgs e)
    {
        if (_updating || AppearanceSelector.SelectedIndex < 0) return;
        Appearance.Apply(AppearanceSelector.SelectedIndex switch
        {
            1 => AppearanceMode.Light,
            2 => AppearanceMode.Dark,
            _ => AppearanceMode.System
        });
        SavePreferences();
    }

    private void SavePreferences()
    {
        var saved = SettingsPreferences.Save(AppLocalization.IsRightToLeft ? "ar" : "en", Appearance.Mode);
        SaveFeedback.Text = saved ? AppLocalization.PreferencesSaved : AppLocalization.PreferencesSaveFailed;
        SaveFeedback.Foreground = (System.Windows.Media.Brush)FindResource(saved ? "MutedBrush" : "DangerBrush");
        if (saved) _preferencesChanged();
    }

    private void StartupCheckBox_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            StartupRegistration.SetEnabled(StartupCheckBox.IsChecked == true);
            SaveFeedback.Text = AppLocalization.StartupSettingSaved;
            SaveFeedback.Foreground = (System.Windows.Media.Brush)FindResource("MutedBrush");
        }
        catch (Exception error) when (error is UnauthorizedAccessException or IOException or InvalidOperationException)
        {
            StartupCheckBox.IsChecked = StartupRegistration.IsEnabled;
            SaveFeedback.Text = AppLocalization.StartupSettingFailed;
            SaveFeedback.Foreground = (System.Windows.Media.Brush)FindResource("DangerBrush");
        }
    }

    private void PairPhoneButton_Click(object sender, RoutedEventArgs e) => _openPairing(this);

    private void UpdateChoices()
    {
        var language = LanguageSelector.SelectedIndex;
        var appearance = AppearanceSelector.SelectedIndex;
        LanguageSelector.ItemsSource = new[] { AppLocalization.ArabicLanguage, AppLocalization.EnglishLanguage };
        AppearanceSelector.ItemsSource = new[] { AppLocalization.FollowSystem, AppLocalization.LightAppearance, AppLocalization.DarkAppearance };
        if (language >= 0) LanguageSelector.SelectedIndex = language;
        if (appearance >= 0) AppearanceSelector.SelectedIndex = appearance;
    }
}
