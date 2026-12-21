using System.Collections.ObjectModel;
using System.ComponentModel;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;

namespace Covenant;

public partial class MainWindow : Window
{
    private readonly TaskStore _store = new();
    private readonly ObservableCollection<CovenantTask> _allTasks = new();
    private readonly ObservableCollection<CovenantTask> _visibleTasks = new();
    private readonly DateOnly _tomorrow = DateOnly.FromDateTime(DateTime.Now).AddDays(1);
    private bool _tomorrowFrozen;
    private bool _isClosing;

    public ObservableCollection<CovenantTask> VisibleTasks => _visibleTasks;

    public MainWindow()
    {
        InitializeComponent();
        DataContext = this;
        ApplyLocalization();
    }

    private void ApplyLocalization()
    {
        Title = AppLocalization.WindowTitle;
        AppLocalization.ApplyTo(this);
        ProductNameText.Text = AppLocalization.ProductName;
        DescriptionText.Text = AppLocalization.Description;
        LanguageButton.Content = AppLocalization.LanguageButton;
        AddHeadingText.Text = AppLocalization.AddHeading;
        TaskTitleInput.ToolTip = AppLocalization.TaskTitlePlaceholder;
        RequiredInput.Content = AppLocalization.Required;
        AddTaskButton.Content = AppLocalization.AddTask;
        TaskListHeadingText.Text = AppLocalization.TaskListHeading;
        SearchInput.ToolTip = AppLocalization.SearchTasks;
        DeleteTaskButton.Content = AppLocalization.DeleteTask;
        TaskHintText.Text = AppLocalization.TaskHint;
        TomorrowGroup.Header = AppLocalization.Tomorrow;
        TomorrowHeadingText.Text = $"{AppLocalization.Tomorrow} · {_tomorrow:yyyy-MM-dd}";
        TomorrowDescriptionText.Text = AppLocalization.TomorrowDescription;
        SavePlanButton.Content = AppLocalization.SavePlan;
        FreezePlanButton.Content = AppLocalization.FreezePlan;
        HistoryGroup.Header = AppLocalization.History;
        HistorySearchInput.ToolTip = AppLocalization.SearchHistory;
        PlanColumn.Header = AppLocalization.Plan;
        DoneColumn.Header = AppLocalization.Done;
        TitleColumn.Header = AppLocalization.TaskTitle;
        CategoryColumn.Header = AppLocalization.Category;
        RequiredColumn.Header = AppLocalization.Required;
        CategorySelector.ItemsSource = AppLocalization.Categories;
        if (CategorySelector.SelectedIndex < 0) CategorySelector.SelectedIndex = 0;
        RefreshLocalizedTaskLabels();
        UpdatePlanState();
        UpdateTodayStatus();
        SetStatus(AppLocalization.TaskHint);
    }

    private void Window_Loaded(object sender, RoutedEventArgs e)
    {
        _allTasks.Clear();
        foreach (var task in _store.LoadTasks())
        {
            task.PropertyChanged += Task_PropertyChanged;
            _allTasks.Add(task);
        }
        var plan = _store.LoadTomorrowPlan(_tomorrow);
        _tomorrowFrozen = plan.IsFrozen;
        foreach (var task in _allTasks) task.IsPlanned = plan.TaskIds.Contains(task.Id);
        RefreshTasks();
        RefreshHistory();
        UpdatePlanState();
    }

    private void Window_Closing(object? sender, CancelEventArgs e) => _isClosing = true;

    private void LanguageButton_Click(object sender, RoutedEventArgs e)
    {
        AppLocalization.SetLanguage(AppLocalization.IsRightToLeft ? "en" : "ar");
        ApplyLocalization();
        RefreshTasks();
        RefreshHistory();
        if (System.Windows.Application.Current is App app) app.UpdateTrayStatus(StatusText.Text);
    }

    private void AddTask_Click(object sender, RoutedEventArgs e)
    {
        AddTask();
    }

    private void TaskTitleInput_KeyDown(object sender, System.Windows.Input.KeyEventArgs e)
    {
        if (e.Key == Key.Enter) AddTask();
    }

    private void AddTask()
    {
        var title = TaskTitleInput.Text.Trim();
        if (title.Length < 2)
        {
            SetStatus(AppLocalization.TaskTitleRequired);
            TaskTitleInput.Focus();
            return;
        }
        var category = CategorySelector.SelectedItem as string ?? AppLocalization.CategoryKeys[0];
        var task = _store.AddTask(title, AppLocalization.CategoryKey(category), RequiredInput.IsChecked == true);
        task.PropertyChanged += Task_PropertyChanged;
        _allTasks.Insert(0, task);
        TaskTitleInput.Clear();
        RequiredInput.IsChecked = false;
        RefreshTasks();
        RefreshHistory();
        SetStatus(AppLocalization.TaskAdded);
    }

    private void DeleteTask_Click(object sender, RoutedEventArgs e)
    {
        if (TaskList.SelectedItem is not CovenantTask task)
        {
            SetStatus(AppLocalization.SelectTask);
            return;
        }
        _store.DeleteTask(task);
        _allTasks.Remove(task);
        RefreshTasks();
        RefreshHistory();
        SetStatus(AppLocalization.TaskDeleted);
    }

    private void TaskCompleted_Changed(object sender, RoutedEventArgs e)
    {
        if (sender is CheckBox { DataContext: CovenantTask task })
        {
            _store.UpdateTask(task);
            RefreshTasks();
            RefreshHistory();
            UpdateTodayStatus();
        }
    }

    private void PlanCheckBox_Changed(object sender, RoutedEventArgs e)
    {
        if (sender is not CheckBox { DataContext: CovenantTask task }) return;
        if (_tomorrowFrozen)
        {
            task.IsPlanned = !task.IsPlanned;
            SetStatus(AppLocalization.PlanFrozen);
            return;
        }
        var requiredCount = _allTasks.Count(t => t.IsPlanned && t.IsRequired);
        if (requiredCount > 5)
        {
            task.IsPlanned = false;
            SetStatus(AppLocalization.RequiredLimit);
        }
        UpdatePlanState();
    }

    private void SavePlan_Click(object sender, RoutedEventArgs e)
    {
        SavePlan(false);
    }

    private void FreezePlan_Click(object sender, RoutedEventArgs e)
    {
        var requiredCount = _allTasks.Count(t => t.IsPlanned && t.IsRequired);
        if (requiredCount is < 1 or > 5)
        {
            SetStatus(AppLocalization.RequiredRange);
            return;
        }
        SavePlan(true);
    }

    private void SavePlan(bool freeze)
    {
        if (_tomorrowFrozen)
        {
            SetStatus(AppLocalization.PlanFrozen);
            return;
        }
        var requiredCount = _allTasks.Count(t => t.IsPlanned && t.IsRequired);
        if (requiredCount > 5)
        {
            SetStatus(AppLocalization.RequiredLimit);
            return;
        }
        _store.SaveTomorrowPlan(_tomorrow, _allTasks.Where(t => t.IsPlanned).Select(t => t.Id), freeze);
        _tomorrowFrozen = freeze;
        RefreshHistory();
        UpdatePlanState();
        SetStatus(freeze ? AppLocalization.PlanFrozen : AppLocalization.PlanSaved);
    }

    private void SearchInput_TextChanged(object sender, TextChangedEventArgs e) => RefreshTasks();
    private void HistorySearch_TextChanged(object sender, TextChangedEventArgs e) => RefreshHistory();

    private void Task_PropertyChanged(object? sender, PropertyChangedEventArgs e)
    {
        if (e.PropertyName == nameof(CovenantTask.IsCompleted))
        {
            UpdateTodayStatus();
        }
    }

    private void RefreshTasks()
    {
        var query = SearchInput?.Text.Trim() ?? string.Empty;
        _visibleTasks.Clear();
        foreach (var task in _allTasks.Where(t => string.IsNullOrWhiteSpace(query) || t.Title.Contains(query, StringComparison.CurrentCultureIgnoreCase) || AppLocalization.CategoryName(t.Category).Contains(query, StringComparison.CurrentCultureIgnoreCase)))
        {
            _visibleTasks.Add(task);
        }
        RefreshLocalizedTaskLabels();
        UpdatePlanState();
    }

    private void RefreshLocalizedTaskLabels()
    {
        if (TaskList is null) return;
        CategoryColumn.DisplayMemberBinding = new System.Windows.Data.Binding("Category") { Converter = new CategoryConverter() };
        RequiredColumn.DisplayMemberBinding = new System.Windows.Data.Binding("IsRequired") { Converter = new RequiredConverter() };
    }

    private void RefreshHistory()
    {
        if (HistoryList is null) return;
        HistoryList.ItemsSource = _store.SearchHistory(HistorySearchInput?.Text ?? string.Empty);
    }

    private void UpdatePlanState()
    {
        if (PlanStatusText is null) return;
        var planned = _allTasks.Count(t => t.IsPlanned);
        var required = _allTasks.Count(t => t.IsPlanned && t.IsRequired);
        RequiredCountText.Text = string.Format(AppLocalization.RequiredCount, required);
        PlanStatusText.Text = _tomorrowFrozen ? AppLocalization.Frozen : string.Format(AppLocalization.PlanCount, planned);
        SavePlanButton.IsEnabled = !_tomorrowFrozen;
        FreezePlanButton.IsEnabled = !_tomorrowFrozen;
    }

    private void UpdateTodayStatus()
    {
        var total = _allTasks.Count;
        var done = _allTasks.Count(t => t.IsCompleted);
        TodayStatusText.Text = string.Format(AppLocalization.TodayStatus, done, total);
    }

    private void SetStatus(string message)
    {
        StatusText.Text = message;
        if (System.Windows.Application.Current is App app) app.UpdateTrayStatus(message);
    }

    private sealed class CategoryConverter : System.Windows.Data.IValueConverter
    {
        public object Convert(object value, Type targetType, object parameter, System.Globalization.CultureInfo culture) => AppLocalization.CategoryName(value?.ToString() ?? string.Empty);
        public object ConvertBack(object value, Type targetType, object parameter, System.Globalization.CultureInfo culture) => throw new NotSupportedException();
    }

    private sealed class RequiredConverter : System.Windows.Data.IValueConverter
    {
        public object Convert(object value, Type targetType, object parameter, System.Globalization.CultureInfo culture) =>
            value is true ? AppLocalization.Required : AppLocalization.Optional;
        public object ConvertBack(object value, Type targetType, object parameter, System.Globalization.CultureInfo culture) => throw new NotSupportedException();
    }
}
