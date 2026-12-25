using System.Collections.ObjectModel;
using System.ComponentModel;
using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Interop;
using System.Windows.Threading;
using System.Runtime.InteropServices;

namespace Covenant;

public partial class MainWindow : Window
{
    private readonly TaskStore _store = new();
    private readonly ObservableCollection<CovenantTask> _allTasks = new();
    private readonly ObservableCollection<CovenantTask> _visibleTasks = new();
    private DateOnly _tomorrow = DateOnly.FromDateTime(DateTime.Now).AddDays(1);
    private readonly DispatcherTimer _commitmentTimer = new() { Interval = TimeSpan.FromSeconds(5) };
    private PairingWindow? _pairingWindow;
    private bool _reloadingPlan;
    private bool _tomorrowFrozen;
    private bool _tomorrowLegacyFrozen;
    private bool _resettingInvalidCompletion;
    private HwndSource? _hotkeySource;
    private bool _globalShortcutRegistered;

    public ObservableCollection<CovenantTask> VisibleTasks => _visibleTasks;

    public MainWindow()
    {
        InitializeComponent();
        DataContext = this;
        _commitmentTimer.Tick += (_, _) => RefreshCommitment();
        Closed += (_, _) => _commitmentTimer.Stop();
        ApplyLocalization();
    }

    private void ApplyLocalization()
    {
        Title = AppLocalization.WindowTitle;
        AppLocalization.ApplyTo(this);
        ProductNameText.Text = AppLocalization.ProductName;
        DescriptionText.Text = AppLocalization.Description;
        LanguageButton.Content = AppLocalization.LanguageButton;
        PairPhoneButton.Content = AppLocalization.PairPhone;
        AddHeadingText.Text = AppLocalization.AddHeading;
        TaskTitleInput.ToolTip = AppLocalization.TaskTitlePlaceholder;
        RequiredInput.Content = AppLocalization.Required;
        AddTaskButton.Content = AppLocalization.AddTask;
        AddSubtaskButton.Content = AppLocalization.AddSubtask;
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
        StartupCheckBox.Content = AppLocalization.StartWithWindows;
        StartupCheckBox.IsChecked = StartupRegistration.IsEnabled;
        CategorySelector.ItemsSource = AppLocalization.Categories;
        if (CategorySelector.SelectedIndex < 0) CategorySelector.SelectedIndex = 0;
        RefreshLocalizedTaskLabels();
        UpdatePlanState();
        UpdateTodayStatus();
        SetStatus(AppLocalization.TaskHint);
        RefreshCommitment();
    }

    private void Window_Loaded(object sender, RoutedEventArgs e)
    {
        _allTasks.Clear();
        foreach (var task in _store.LoadTasks())
        {
            task.PropertyChanged += Task_PropertyChanged;
            _allTasks.Add(task);
        }
        ReloadTomorrow();
        RefreshTasks();
        RefreshHistory();
        UpdatePlanState();
        RefreshCommitment();
        _commitmentTimer.Start();
    }

    private void ReloadTomorrow()
    {
        var plan = _store.LoadTomorrowPlan(_tomorrow);
        _tomorrowFrozen = plan.IsFrozen;
        _tomorrowLegacyFrozen = plan.IsLegacyFrozen;
        _reloadingPlan = true;
        try
        {
            foreach (var task in _allTasks) task.IsPlanned = task.IsRootTask && plan.TaskIds.Contains(task.Id);
        }
        finally { _reloadingPlan = false; }
        TomorrowHeadingText.Text = $"{AppLocalization.Tomorrow} · {_tomorrow:yyyy-MM-dd}";
        UpdatePlanState();
    }

    private void PairPhoneButton_Click(object sender, RoutedEventArgs e)
    {
        if (System.Windows.Application.Current is not App { BridgeRuntime: { } runtime }) return;
        if (_pairingWindow is not null)
        {
            _pairingWindow.Activate();
            return;
        }
        _pairingWindow = new PairingWindow(runtime) { Owner = this };
        _pairingWindow.Closed += (_, _) => { _pairingWindow = null; RefreshCommitment(); };
        _pairingWindow.Show();
    }

    private void RefreshCommitment()
    {
        if (CommitmentStatusText is null) return;
        var app = System.Windows.Application.Current as App;
        string status;
        try
        {
            var today = DateOnly.FromDateTime(DateTime.Now);
            if (_tomorrow != today.AddDays(1))
            {
                _tomorrow = today.AddDays(1);
                ReloadTomorrow();
            }
            status = _store.GetCommitmentDelivery(today, app?.BridgeRuntime?.ActivePairId) switch
            {
                CommitmentDelivery.NoManifest => AppLocalization.NoTodayCommitment,
                CommitmentDelivery.Delivered => AppLocalization.CommitmentDelivered,
                _ => AppLocalization.CommitmentWaiting
            };
        }
        catch (Exception error) when (error is IOException or ArgumentException or Microsoft.Data.Sqlite.SqliteException)
        {
            status = AppLocalization.CommitmentUnavailable;
        }
        CommitmentStatusText.Text = status;
        app?.UpdateTrayStatus(status);
    }

    private void Window_Closing(object? sender, System.ComponentModel.CancelEventArgs e)
    {
        if (System.Windows.Application.Current is App app && !app.IsShuttingDown)
        {
            e.Cancel = true;
            Hide();
        }
    }

    internal void RegisterGlobalQuickEntryShortcut()
    {
        if (_globalShortcutRegistered) return;
        var handle = new WindowInteropHelper(this).Handle;
        _hotkeySource = HwndSource.FromHwnd(handle);
        _hotkeySource?.AddHook(GlobalHotkeyHook);
        _globalShortcutRegistered = RegisterHotKey(handle, HotkeyId, ModControl | ModShift, VirtualKeySpace);
        if (!_globalShortcutRegistered) SetStatus(AppLocalization.QuickEntryShortcutUnavailable);
    }

    internal void UnregisterGlobalQuickEntryShortcut()
    {
        if (_globalShortcutRegistered) UnregisterHotKey(new WindowInteropHelper(this).Handle, HotkeyId);
        _globalShortcutRegistered = false;
        _hotkeySource?.RemoveHook(GlobalHotkeyHook);
        _hotkeySource = null;
    }

    private IntPtr GlobalHotkeyHook(IntPtr handle, int message, IntPtr wParam, IntPtr lParam, ref bool handled)
    {
        if (message == WmHotkey && wParam == (IntPtr)HotkeyId)
        {
            ShowQuickEntry();
            handled = true;
        }
        return IntPtr.Zero;
    }

    internal void ShowQuickEntry()
    {
        var quickEntry = new QuickEntryWindow(AddQuickTask);
        quickEntry.Show();
        quickEntry.Activate();
    }

    private void AddQuickTask(string title)
    {
        var task = _store.AddTask(title, "Personal", false);
        task.PropertyChanged += Task_PropertyChanged;
        _allTasks.Insert(0, task);
        RefreshTasks();
        RefreshHistory();
        SetStatus(AppLocalization.TaskAdded);
    }

    private void StartupCheckBox_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            StartupRegistration.SetEnabled(StartupCheckBox.IsChecked == true);
            SetStatus(AppLocalization.StartupSettingSaved);
        }
        catch (Exception error) when (error is UnauthorizedAccessException or IOException or InvalidOperationException)
        {
            StartupCheckBox.IsChecked = StartupRegistration.IsEnabled;
            SetStatus(AppLocalization.StartupSettingFailed);
        }
    }

    private void LanguageButton_Click(object sender, RoutedEventArgs e)
    {
        AppLocalization.SetLanguage(AppLocalization.IsRightToLeft ? "en" : "ar");
        ApplyLocalization();
        RefreshTasks();
        RefreshHistory();
        if (System.Windows.Application.Current is App app) app.RefreshTrayLanguage();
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

    private void AddSubtask_Click(object sender, RoutedEventArgs e)
    {
        var title = TaskTitleInput.Text.Trim();
        if (title.Length < 2)
        {
            SetStatus(AppLocalization.TaskTitleRequired);
            TaskTitleInput.Focus();
            return;
        }
        if (TaskList.SelectedItem is not CovenantTask selected)
        {
            SetStatus(AppLocalization.SelectParentTask);
            return;
        }
        var parent = selected.IsSubtask
            ? _allTasks.SingleOrDefault(task => task.Id == selected.ParentTaskId)
            : selected;
        if (parent is null)
        {
            SetStatus(AppLocalization.SelectParentTask);
            return;
        }

        var wasCompleted = parent.IsCompleted;
        var task = _store.AddSubtask(title, parent);
        if (wasCompleted) parent.IsCompleted = false;
        task.PropertyChanged += Task_PropertyChanged;
        _allTasks.Add(task);
        TaskTitleInput.Clear();
        RefreshTasks();
        RefreshHistory();
        SetStatus(AppLocalization.SubtaskAdded);
    }

    private void DeleteTask_Click(object sender, RoutedEventArgs e)
    {
        if (TaskList.SelectedItem is not CovenantTask task)
        {
            SetStatus(AppLocalization.SelectTask);
            return;
        }
        if (_tomorrowLegacyFrozen && task.IsPlanned)
        {
            SetStatus(AppLocalization.FrozenWithoutSyncSnapshot);
            return;
        }
        _store.DeleteTask(task);
        foreach (var removed in _allTasks.Where(candidate => candidate.Id == task.Id || candidate.ParentTaskId == task.Id).ToArray())
        {
            removed.PropertyChanged -= Task_PropertyChanged;
            _allTasks.Remove(removed);
        }
        RefreshTasks();
        RefreshHistory();
        SetStatus(AppLocalization.TaskDeleted);
    }

    private void TaskCompleted_Changed(object sender, RoutedEventArgs e)
    {
        if (_resettingInvalidCompletion) return;
        if (sender is System.Windows.Controls.CheckBox { DataContext: CovenantTask task })
        {
            if (task.IsRootTask && task.IsCompleted && _allTasks.Any(candidate => candidate.ParentTaskId == task.Id && !candidate.IsCompleted))
            {
                _resettingInvalidCompletion = true;
                try { task.IsCompleted = false; }
                finally { _resettingInvalidCompletion = false; }
                SetStatus(AppLocalization.CompleteSubtasksFirst);
                return;
            }
            _store.UpdateTask(task);
            RefreshTasks();
            RefreshHistory();
            UpdateTodayStatus();
        }
    }

    private void PlanCheckBox_Changed(object sender, RoutedEventArgs e)
    {
        if (_reloadingPlan) return;
        if (sender is not System.Windows.Controls.CheckBox { DataContext: CovenantTask task }) return;
        if (_tomorrowFrozen)
        {
            _reloadingPlan = true;
            try { task.IsPlanned = !task.IsPlanned; }
            finally { _reloadingPlan = false; }
            SetStatus(AppLocalization.PlanFrozen);
            return;
        }
        var requiredCount = RootTasks.Count(t => t.IsPlanned && t.IsRequired);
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
        var requiredCount = RootTasks.Count(t => t.IsPlanned && t.IsRequired);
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
        var requiredCount = RootTasks.Count(t => t.IsPlanned && t.IsRequired);
        if (requiredCount > 5)
        {
            SetStatus(AppLocalization.RequiredLimit);
            return;
        }
        var selectedTaskIds = RootTasks.Where(t => t.IsPlanned).Select(t => t.Id).ToArray();
        if (freeze)
        {
            try
            {
                _store.FreezeManifest(_tomorrow, TaskStore.GetSystemIanaTimeZoneId(), selectedTaskIds);
            }
            catch (Exception error) when (error is InvalidOperationException or ArgumentException or InvalidDataException or Microsoft.Data.Sqlite.SqliteException)
            {
                System.Diagnostics.Trace.TraceError("Could not freeze tomorrow's manifest: {0}", error);
                SetStatus(AppLocalization.PlanFreezeFailed);
                return;
            }
        }
        else
        {
            _store.SaveTomorrowPlan(_tomorrow, selectedTaskIds);
        }
        _tomorrowFrozen = freeze;
        _tomorrowLegacyFrozen = false;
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
        foreach (var parent in RootTasks)
        {
            var children = _allTasks.Where(task => task.ParentTaskId == parent.Id)
                .OrderBy(task => task.IsCompleted).ThenByDescending(task => task.CreatedAt).ToArray();
            var parentMatches = MatchesTask(parent, query);
            var matchingChildren = children.Where(task => MatchesTask(task, query)).ToArray();
            if (string.IsNullOrWhiteSpace(query) || parentMatches || matchingChildren.Length > 0)
            {
                _visibleTasks.Add(parent);
                foreach (var child in string.IsNullOrWhiteSpace(query) || parentMatches ? children : matchingChildren)
                {
                    _visibleTasks.Add(child);
                }
            }
        }
        RefreshLocalizedTaskLabels();
        UpdatePlanState();
    }

    private void RefreshLocalizedTaskLabels()
    {
        if (TaskList is null) return;
        TitleColumn.DisplayMemberBinding = new System.Windows.Data.Binding("DisplayTitle");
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
        var planned = RootTasks.Count(t => t.IsPlanned);
        var required = RootTasks.Count(t => t.IsPlanned && t.IsRequired);
        RequiredCountText.Text = string.Format(AppLocalization.RequiredCount, required);
        PlanStatusText.Text = _tomorrowLegacyFrozen
            ? AppLocalization.FrozenWithoutSyncSnapshot
            : _tomorrowFrozen ? AppLocalization.Frozen : string.Format(AppLocalization.PlanCount, planned);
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

    private IEnumerable<CovenantTask> RootTasks => _allTasks.Where(task => task.IsRootTask);

    private static bool MatchesTask(CovenantTask task, string query) =>
        string.IsNullOrWhiteSpace(query) || task.Title.Contains(query, StringComparison.CurrentCultureIgnoreCase) ||
        AppLocalization.CategoryName(task.Category).Contains(query, StringComparison.CurrentCultureIgnoreCase);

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

    private const int HotkeyId = 0xC071;
    private const int WmHotkey = 0x0312;
    private const uint ModControl = 0x0002;
    private const uint ModShift = 0x0004;
    private const uint VirtualKeySpace = 0x20;

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool RegisterHotKey(IntPtr hWnd, int id, uint modifiers, uint virtualKey);

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool UnregisterHotKey(IntPtr hWnd, int id);
}
