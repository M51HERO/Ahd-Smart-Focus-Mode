using Microsoft.Data.Sqlite;
using System.IO;
using System.Collections.ObjectModel;
using System.ComponentModel;
using System.Runtime.CompilerServices;

namespace Covenant;

public sealed class CovenantTask : INotifyPropertyChanged
{
    private bool _isCompleted;
    private bool _isPlanned;

    public int Id { get; init; }
    public string Title { get; set; } = string.Empty;
    public string Category { get; set; } = "Personal";
    public bool IsRequired { get; set; }
    public DateTimeOffset CreatedAt { get; init; }
    public DateTimeOffset? CompletedAt { get; internal set; }

    public bool IsCompleted
    {
        get => _isCompleted;
        set
        {
            if (_isCompleted == value) return;
            _isCompleted = value;
            CompletedAt = value ? DateTimeOffset.UtcNow : null;
            OnPropertyChanged();
            OnPropertyChanged(nameof(CompletedLabel));
        }
    }

    public bool IsPlanned
    {
        get => _isPlanned;
        set
        {
            if (_isPlanned == value) return;
            _isPlanned = value;
            OnPropertyChanged();
        }
    }

    public string CompletedLabel => IsCompleted ? AppLocalization.Completed : AppLocalization.Open;

    public event PropertyChangedEventHandler? PropertyChanged;
    private void OnPropertyChanged([CallerMemberName] string? name = null) => PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(name));
}

internal sealed record TomorrowPlan(DateOnly Day, bool IsFrozen, IReadOnlySet<int> TaskIds);

internal sealed class TaskStore
{
    private readonly string _databasePath;

    internal TaskStore() : this(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Covenant", "tasks.db"))
    {
    }

    internal TaskStore(string databasePath)
    {
        _databasePath = Path.GetFullPath(databasePath);
        var folder = Path.GetDirectoryName(_databasePath)!;
        Directory.CreateDirectory(folder);
        using var connection = Open();
        using var command = connection.CreateCommand();
        command.CommandText = """
            PRAGMA journal_mode = WAL;
            CREATE TABLE IF NOT EXISTS Tasks (
                Id INTEGER PRIMARY KEY AUTOINCREMENT,
                Title TEXT NOT NULL,
                Category TEXT NOT NULL,
                IsRequired INTEGER NOT NULL DEFAULT 0,
                IsCompleted INTEGER NOT NULL DEFAULT 0,
                CreatedAt TEXT NOT NULL,
                CompletedAt TEXT NULL
            );
            CREATE TABLE IF NOT EXISTS DailyPlans (
                Day TEXT PRIMARY KEY,
                IsFrozen INTEGER NOT NULL DEFAULT 0,
                UpdatedAt TEXT NOT NULL
            );
            CREATE TABLE IF NOT EXISTS PlanItems (
                Day TEXT NOT NULL,
                TaskId INTEGER NOT NULL,
                PRIMARY KEY (Day, TaskId),
                FOREIGN KEY (Day) REFERENCES DailyPlans(Day) ON DELETE CASCADE,
                FOREIGN KEY (TaskId) REFERENCES Tasks(Id) ON DELETE CASCADE
            );
            CREATE TABLE IF NOT EXISTS TaskHistory (
                Id INTEGER PRIMARY KEY AUTOINCREMENT,
                TaskId INTEGER NULL,
                Action TEXT NOT NULL,
                Detail TEXT NOT NULL,
                OccurredAt TEXT NOT NULL
            );
            """;
        command.ExecuteNonQuery();
    }

    internal ObservableCollection<CovenantTask> LoadTasks()
    {
        using var connection = Open();
        using var command = connection.CreateCommand();
        command.CommandText = "SELECT Id, Title, Category, IsRequired, IsCompleted, CreatedAt, CompletedAt FROM Tasks ORDER BY IsCompleted, CreatedAt DESC, Id DESC";
        using var reader = command.ExecuteReader();
        var tasks = new ObservableCollection<CovenantTask>();
        while (reader.Read())
        {
            tasks.Add(new CovenantTask
            {
                Id = reader.GetInt32(0),
                Title = reader.GetString(1),
                Category = reader.GetString(2),
                IsRequired = reader.GetInt64(3) != 0,
                IsCompleted = reader.GetInt64(4) != 0,
                CreatedAt = DateTimeOffset.Parse(reader.GetString(5)),
                CompletedAt = reader.IsDBNull(6) ? null : DateTimeOffset.Parse(reader.GetString(6))
            });
        }
        return tasks;
    }

    internal CovenantTask AddTask(string title, string category, bool required)
    {
        using var connection = Open();
        using var command = connection.CreateCommand();
        var created = DateTimeOffset.UtcNow;
        command.CommandText = "INSERT INTO Tasks (Title, Category, IsRequired, CreatedAt) VALUES ($title, $category, $required, $created); SELECT last_insert_rowid();";
        command.Parameters.AddWithValue("$title", title);
        command.Parameters.AddWithValue("$category", category);
        command.Parameters.AddWithValue("$required", required ? 1 : 0);
        command.Parameters.AddWithValue("$created", created.ToString("O"));
        var id = Convert.ToInt32(command.ExecuteScalar());
        AddHistory(connection, id, "created", title);
        return new CovenantTask { Id = id, Title = title, Category = category, IsRequired = required, CreatedAt = created };
    }

    internal void UpdateTask(CovenantTask task)
    {
        using var connection = Open();
        using var command = connection.CreateCommand();
        command.CommandText = "UPDATE Tasks SET Title = $title, Category = $category, IsRequired = $required, IsCompleted = $completed, CompletedAt = $completedAt WHERE Id = $id";
        command.Parameters.AddWithValue("$title", task.Title);
        command.Parameters.AddWithValue("$category", task.Category);
        command.Parameters.AddWithValue("$required", task.IsRequired ? 1 : 0);
        command.Parameters.AddWithValue("$completed", task.IsCompleted ? 1 : 0);
        command.Parameters.AddWithValue("$completedAt", task.CompletedAt?.ToString("O") ?? (object)DBNull.Value);
        command.Parameters.AddWithValue("$id", task.Id);
        command.ExecuteNonQuery();
        AddHistory(connection, task.Id, task.IsCompleted ? "completed" : "reopened", task.Title);
    }

    internal void DeleteTask(CovenantTask task)
    {
        using var connection = Open();
        using var command = connection.CreateCommand();
        command.CommandText = "DELETE FROM Tasks WHERE Id = $id";
        command.Parameters.AddWithValue("$id", task.Id);
        command.ExecuteNonQuery();
        AddHistory(connection, task.Id, "deleted", task.Title);
    }

    internal TomorrowPlan LoadTomorrowPlan(DateOnly day)
    {
        using var connection = Open();
        using var plan = connection.CreateCommand();
        plan.CommandText = "SELECT IsFrozen FROM DailyPlans WHERE Day = $day";
        plan.Parameters.AddWithValue("$day", day.ToString("yyyy-MM-dd"));
        var frozen = Convert.ToInt64(plan.ExecuteScalar() ?? 0) != 0;
        using var items = connection.CreateCommand();
        items.CommandText = "SELECT TaskId FROM PlanItems WHERE Day = $day";
        items.Parameters.AddWithValue("$day", day.ToString("yyyy-MM-dd"));
        using var reader = items.ExecuteReader();
        var ids = new HashSet<int>();
        while (reader.Read()) ids.Add(reader.GetInt32(0));
        return new TomorrowPlan(day, frozen, ids);
    }

    internal void SaveTomorrowPlan(DateOnly day, IEnumerable<int> taskIds, bool freeze)
    {
        if (LoadTomorrowPlan(day).IsFrozen)
        {
            return;
        }
        var dayText = day.ToString("yyyy-MM-dd");
        using var connection = Open();
        using var transaction = connection.BeginTransaction();
        using (var plan = connection.CreateCommand())
        {
            plan.Transaction = transaction;
            plan.CommandText = "INSERT INTO DailyPlans (Day, IsFrozen, UpdatedAt) VALUES ($day, $frozen, $updated) ON CONFLICT(Day) DO UPDATE SET IsFrozen = CASE WHEN DailyPlans.IsFrozen = 1 THEN 1 ELSE excluded.IsFrozen END, UpdatedAt = excluded.UpdatedAt";
            plan.Parameters.AddWithValue("$day", dayText);
            plan.Parameters.AddWithValue("$frozen", freeze ? 1 : 0);
            plan.Parameters.AddWithValue("$updated", DateTimeOffset.UtcNow.ToString("O"));
            plan.ExecuteNonQuery();
        }
        {
            using var clear = connection.CreateCommand();
            clear.Transaction = transaction;
            clear.CommandText = "DELETE FROM PlanItems WHERE Day = $day";
            clear.Parameters.AddWithValue("$day", dayText);
            clear.ExecuteNonQuery();
            foreach (var taskId in taskIds.Distinct())
            {
                using var item = connection.CreateCommand();
                item.Transaction = transaction;
                item.CommandText = "INSERT OR IGNORE INTO PlanItems (Day, TaskId) VALUES ($day, $taskId)";
                item.Parameters.AddWithValue("$day", dayText);
                item.Parameters.AddWithValue("$taskId", taskId);
                item.ExecuteNonQuery();
            }
        }
        transaction.Commit();
        using var historyConnection = Open();
        AddHistory(historyConnection, null, freeze ? "plan_frozen" : "plan_saved", dayText);
    }

    internal IReadOnlyList<string> SearchHistory(string query)
    {
        using var connection = Open();
        using var command = connection.CreateCommand();
        command.CommandText = "SELECT OccurredAt, Action, Detail FROM TaskHistory WHERE $query = '' OR Detail LIKE $like OR Action LIKE $like ORDER BY Id DESC LIMIT 80";
        command.Parameters.AddWithValue("$query", query.Trim());
        command.Parameters.AddWithValue("$like", $"%{query.Trim()}%");
        using var reader = command.ExecuteReader();
        var result = new List<string>();
        while (reader.Read()) result.Add($"{DateTimeOffset.Parse(reader.GetString(0)):g} · {reader.GetString(1)} · {reader.GetString(2)}");
        return result;
    }

    private SqliteConnection Open()
    {
        var connection = new SqliteConnection($"Data Source={_databasePath}");
        connection.Open();
        using var foreignKeys = connection.CreateCommand();
        foreignKeys.CommandText = "PRAGMA foreign_keys = ON;";
        foreignKeys.ExecuteNonQuery();
        return connection;
    }

    private static void AddHistory(SqliteConnection connection, int? taskId, string action, string detail)
    {
        using var command = connection.CreateCommand();
        command.CommandText = "INSERT INTO TaskHistory (TaskId, Action, Detail, OccurredAt) VALUES ($taskId, $action, $detail, $occurred)";
        command.Parameters.AddWithValue("$taskId", taskId ?? (object)DBNull.Value);
        command.Parameters.AddWithValue("$action", action);
        command.Parameters.AddWithValue("$detail", detail);
        command.Parameters.AddWithValue("$occurred", DateTimeOffset.UtcNow.ToString("O"));
        command.ExecuteNonQuery();
    }
}
