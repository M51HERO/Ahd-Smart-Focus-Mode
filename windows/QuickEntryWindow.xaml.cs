using System.Windows;
using System.Windows.Input;
using KeyEventArgs = System.Windows.Input.KeyEventArgs;

namespace Covenant;

public partial class QuickEntryWindow : Window
{
    private readonly Action<string> _save;

    public QuickEntryWindow(Action<string> save)
    {
        _save = save;
        InitializeComponent();
        Title = AppLocalization.QuickEntry;
        AppLocalization.ApplyTo(this);
        TaskInput.ToolTip = AppLocalization.TaskTitlePlaceholder;
        SaveButton.Content = AppLocalization.AddTask;
        Loaded += (_, _) => TaskInput.Focus();
    }

    private void SaveButton_Click(object sender, RoutedEventArgs e) => Save();

    private void TaskInput_KeyDown(object sender, KeyEventArgs e)
    {
        if (e.Key == Key.Enter)
        {
            Save();
            e.Handled = true;
        }
    }

    private void Window_KeyDown(object sender, KeyEventArgs e)
    {
        if (e.Key == Key.Escape) Close();
    }

    private void Save()
    {
        var title = TaskInput.Text.Trim();
        if (title.Length < 2)
        {
            TaskInput.Focus();
            return;
        }

        _save(title);
        Close();
    }
}
