using Microsoft.Data.Sqlite;
using System.IO;
using System.Collections.ObjectModel;
using System.ComponentModel;
using System.Globalization;
using System.Security.Cryptography;
using System.Text.Encodings.Web;
using System.Text.Json;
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
    public int? ParentTaskId { get; init; }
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
    public bool IsSubtask => ParentTaskId.HasValue;
    public bool IsRootTask => !ParentTaskId.HasValue;
    public string DisplayTitle => IsSubtask ? $"↳ {Title}" : Title;

    public event PropertyChangedEventHandler? PropertyChanged;
    private void OnPropertyChanged([CallerMemberName] string? name = null) => PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(name));
}

internal sealed record TomorrowPlan(DateOnly Day, bool IsFrozen, bool HasFrozenManifest, IReadOnlySet<int> TaskIds)
{
    internal bool IsLegacyFrozen => IsFrozen && !HasFrozenManifest;
}
internal sealed record FrozenManifest(DateOnly Day, string ZoneId, byte[] CanonicalJsonUtf8, string Hash);

internal sealed partial class TaskStore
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
                CompletedAt TEXT NULL,
                ParentTaskId INTEGER NULL REFERENCES Tasks(Id) ON DELETE CASCADE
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
            CREATE TABLE IF NOT EXISTS FrozenManifests (
                Day TEXT PRIMARY KEY NOT NULL REFERENCES DailyPlans(Day) ON DELETE RESTRICT,
                ZoneId TEXT NOT NULL,
                JsonUtf8 BLOB NOT NULL,
                ManifestHash TEXT NOT NULL,
                CreatedAt TEXT NOT NULL
            );
            CREATE TRIGGER IF NOT EXISTS TR_FrozenManifests_ImmutableUpdate
            BEFORE UPDATE ON FrozenManifests
            BEGIN
                SELECT RAISE(ABORT, 'FrozenManifest rows are immutable');
            END;
            CREATE TRIGGER IF NOT EXISTS TR_FrozenManifests_ImmutableInsert
            BEFORE INSERT ON FrozenManifests
            WHEN EXISTS (SELECT 1 FROM FrozenManifests WHERE Day = NEW.Day)
            BEGIN
                SELECT RAISE(ABORT, 'FrozenManifest rows are immutable');
            END;
            CREATE TRIGGER IF NOT EXISTS TR_FrozenManifests_ImmutableDelete
            BEFORE DELETE ON FrozenManifests
            BEGIN
                SELECT RAISE(ABORT, 'FrozenManifest rows are immutable');
            END;
            """;
        command.ExecuteNonQuery();
        BridgeReplayStateStore.EnsureSchema(connection);
        EnsureBridgeInboundSchema(connection);
        EnsureParentTaskColumn();
        using var indexConnection = Open();
        using var index = indexConnection.CreateCommand();
        index.CommandText = "CREATE INDEX IF NOT EXISTS IX_Tasks_ParentTaskId ON Tasks(ParentTaskId)";
        index.ExecuteNonQuery();
    }

    internal static string GetSystemIanaTimeZoneId()
    {
        var localId = TimeZoneInfo.Local.Id;
        if (TimeZoneInfo.TryConvertWindowsIdToIanaId(localId, out var ianaId) && !string.IsNullOrWhiteSpace(ianaId))
            return ianaId;
        if (TimeZoneInfo.TryConvertIanaIdToWindowsId(localId, out _))
            return localId;
        throw new InvalidOperationException("The system time zone cannot be represented as an IANA time zone.");
    }

    internal ObservableCollection<CovenantTask> LoadTasks()
    {
        using var connection = Open();
        using var command = connection.CreateCommand();
        command.CommandText = "SELECT Id, Title, Category, IsRequired, IsCompleted, CreatedAt, CompletedAt, ParentTaskId FROM Tasks ORDER BY IsCompleted, CreatedAt DESC, Id DESC";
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
                CompletedAt = reader.IsDBNull(6) ? null : DateTimeOffset.Parse(reader.GetString(6)),
                ParentTaskId = reader.IsDBNull(7) ? null : reader.GetInt32(7)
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

    internal CovenantTask AddSubtask(string title, CovenantTask parent)
    {
        if (parent.IsSubtask) throw new InvalidOperationException("Subtasks can only be added to a root task.");

        using var connection = Open();
        using var transaction = connection.BeginTransaction();
        string parentTitle;
        string category;
        bool reopenParent;
        using (var lookup = connection.CreateCommand())
        {
            lookup.Transaction = transaction;
            lookup.CommandText = "SELECT Title, Category, IsCompleted FROM Tasks WHERE Id = $id AND ParentTaskId IS NULL";
            lookup.Parameters.AddWithValue("$id", parent.Id);
            using var reader = lookup.ExecuteReader();
            if (!reader.Read()) throw new InvalidOperationException("The selected parent task no longer exists.");
            parentTitle = reader.GetString(0);
            category = reader.GetString(1);
            reopenParent = reader.GetInt64(2) != 0;
        }

        if (reopenParent)
        {
            using var reopen = connection.CreateCommand();
            reopen.Transaction = transaction;
            reopen.CommandText = "UPDATE Tasks SET IsCompleted = 0, CompletedAt = NULL WHERE Id = $id";
            reopen.Parameters.AddWithValue("$id", parent.Id);
            reopen.ExecuteNonQuery();
        }

        var created = DateTimeOffset.UtcNow;
        int id;
        using (var insert = connection.CreateCommand())
        {
            insert.Transaction = transaction;
            insert.CommandText = "INSERT INTO Tasks (Title, Category, IsRequired, CreatedAt, ParentTaskId) VALUES ($title, $category, 0, $created, $parentId); SELECT last_insert_rowid();";
            insert.Parameters.AddWithValue("$title", title);
            insert.Parameters.AddWithValue("$category", category);
            insert.Parameters.AddWithValue("$created", created.ToString("O"));
            insert.Parameters.AddWithValue("$parentId", parent.Id);
            id = Convert.ToInt32(insert.ExecuteScalar());
        }
        AddHistory(connection, id, "subtask_created", $"{parentTitle} / {title}", transaction);
        if (reopenParent) AddHistory(connection, parent.Id, "reopened", parentTitle, transaction);
        transaction.Commit();
        return new CovenantTask { Id = id, Title = title, Category = category, CreatedAt = created, ParentTaskId = parent.Id };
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
        plan.CommandText = "SELECT IsFrozen, EXISTS (SELECT 1 FROM FrozenManifests F WHERE F.Day = DailyPlans.Day) FROM DailyPlans WHERE Day = $day";
        plan.Parameters.AddWithValue("$day", day.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture));
        var frozen = false;
        var hasFrozenManifest = false;
        using (var planReader = plan.ExecuteReader())
        {
            if (planReader.Read())
            {
                frozen = planReader.GetInt64(0) != 0;
                hasFrozenManifest = planReader.GetInt64(1) != 0;
            }
        }
        using var items = connection.CreateCommand();
        items.CommandText = "SELECT TaskId FROM PlanItems WHERE Day = $day";
        items.Parameters.AddWithValue("$day", day.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture));
        using var itemsReader = items.ExecuteReader();
        var ids = new HashSet<int>();
        while (itemsReader.Read()) ids.Add(itemsReader.GetInt32(0));
        return new TomorrowPlan(day, frozen, hasFrozenManifest, ids);
    }

    internal void SaveTomorrowPlan(DateOnly day, IEnumerable<int> taskIds)
    {
        var selectedTaskIds = taskIds.Distinct().ToArray();
        var dayText = day.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture);
        using var connection = Open();
        using var transaction = connection.BeginTransaction(deferred: false);
        using (var status = connection.CreateCommand())
        {
            status.Transaction = transaction;
            status.CommandText = "SELECT IsFrozen FROM DailyPlans WHERE Day = $day";
            status.Parameters.AddWithValue("$day", dayText);
            if (Convert.ToInt64(status.ExecuteScalar() ?? 0) != 0)
            {
                transaction.Commit();
                return;
            }
        }
        using (var plan = connection.CreateCommand())
        {
            plan.Transaction = transaction;
            plan.CommandText = "INSERT INTO DailyPlans (Day, IsFrozen, UpdatedAt) VALUES ($day, 0, $updated) ON CONFLICT(Day) DO UPDATE SET UpdatedAt = excluded.UpdatedAt";
            plan.Parameters.AddWithValue("$day", dayText);
            plan.Parameters.AddWithValue("$updated", DateTimeOffset.UtcNow.ToString("O"));
            plan.ExecuteNonQuery();
        }
        {
            using var clear = connection.CreateCommand();
            clear.Transaction = transaction;
            clear.CommandText = "DELETE FROM PlanItems WHERE Day = $day";
            clear.Parameters.AddWithValue("$day", dayText);
            clear.ExecuteNonQuery();
            foreach (var taskId in selectedTaskIds)
            {
                using var item = connection.CreateCommand();
                item.Transaction = transaction;
                item.CommandText = "INSERT OR IGNORE INTO PlanItems (Day, TaskId) SELECT $day, Id FROM Tasks WHERE Id = $taskId AND ParentTaskId IS NULL";
                item.Parameters.AddWithValue("$day", dayText);
                item.Parameters.AddWithValue("$taskId", taskId);
                item.ExecuteNonQuery();
            }
        }
        AddHistory(connection, null, "plan_saved", dayText, transaction);
        transaction.Commit();
    }

    internal FrozenManifest? LoadFrozenManifest(DateOnly day)
    {
        using var connection = Open();
        using var command = connection.CreateCommand();
        command.CommandText = "SELECT ZoneId, JsonUtf8, ManifestHash FROM FrozenManifests WHERE Day = $day";
        command.Parameters.AddWithValue("$day", day.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture));
        using var reader = command.ExecuteReader();
        if (!reader.Read()) return null;
        return ReadFrozenManifest(reader, day);
    }

    internal FrozenManifest FreezeManifest(DateOnly day, string zoneId, IEnumerable<int>? selectedTaskIds = null)
    {
        var dayText = day.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture);
        var selectedIds = selectedTaskIds?.Distinct().ToArray();
        using var connection = Open();
        using var transaction = connection.BeginTransaction(deferred: false);

        var existing = ReadFrozenManifest(connection, transaction, day);
        if (existing is not null)
        {
            transaction.Commit();
            return existing;
        }

        _ = GetIanaTimeZone(zoneId);
        if (selectedIds is not null)
        {
            using (var plan = connection.CreateCommand())
            {
                plan.Transaction = transaction;
                plan.CommandText = "INSERT INTO DailyPlans (Day, IsFrozen, UpdatedAt) VALUES ($day, 0, $updated) ON CONFLICT(Day) DO UPDATE SET UpdatedAt = excluded.UpdatedAt WHERE DailyPlans.IsFrozen = 0";
                plan.Parameters.AddWithValue("$day", dayText);
                plan.Parameters.AddWithValue("$updated", DateTimeOffset.UtcNow.ToString("O"));
                if (plan.ExecuteNonQuery() != 1)
                    throw new InvalidDataException("The plan was frozen before a canonical manifest was stored.");
            }
            using (var clear = connection.CreateCommand())
            {
                clear.Transaction = transaction;
                clear.CommandText = "DELETE FROM PlanItems WHERE Day = $day";
                clear.Parameters.AddWithValue("$day", dayText);
                clear.ExecuteNonQuery();
            }
            foreach (var taskId in selectedIds)
            {
                using var item = connection.CreateCommand();
                item.Transaction = transaction;
                item.CommandText = "INSERT INTO PlanItems (Day, TaskId) SELECT $day, Id FROM Tasks WHERE Id = $taskId AND ParentTaskId IS NULL";
                item.Parameters.AddWithValue("$day", dayText);
                item.Parameters.AddWithValue("$taskId", taskId);
                if (item.ExecuteNonQuery() != 1)
                    throw new InvalidOperationException("Every selected plan task must still exist as a root task.");
            }
        }
        using (var freeze = connection.CreateCommand())
        {
            freeze.Transaction = transaction;
            freeze.CommandText = "UPDATE DailyPlans SET IsFrozen = 1, UpdatedAt = $updated WHERE Day = $day AND IsFrozen = 0";
            freeze.Parameters.AddWithValue("$day", dayText);
            freeze.Parameters.AddWithValue("$updated", DateTimeOffset.UtcNow.ToString("O"));
            if (freeze.ExecuteNonQuery() != 1)
            {
                using var exists = connection.CreateCommand();
                exists.Transaction = transaction;
                exists.CommandText = "SELECT IsFrozen FROM DailyPlans WHERE Day = $day";
                exists.Parameters.AddWithValue("$day", dayText);
                var state = exists.ExecuteScalar();
                if (state is null or DBNull)
                    throw new InvalidOperationException("A saved plan is required before freezing its manifest.");
                throw new InvalidDataException("The plan was frozen before a canonical manifest was stored.");
            }
        }

        var manifestTasks = new List<FrozenManifestTask>();
        using (var tasks = connection.CreateCommand())
        {
            tasks.Transaction = transaction;
            tasks.CommandText = "SELECT T.Id, T.ParentTaskId, T.IsRequired FROM PlanItems P JOIN Tasks T ON T.Id = P.TaskId WHERE P.Day = $day ORDER BY T.CreatedAt DESC, T.Id DESC";
            tasks.Parameters.AddWithValue("$day", dayText);
            using var reader = tasks.ExecuteReader();
            while (reader.Read())
            {
                manifestTasks.Add(new FrozenManifestTask(
                    reader.GetInt32(0),
                    reader.IsDBNull(1) ? null : reader.GetInt32(1),
                    reader.GetInt64(2) != 0));
            }
        }
        if (selectedIds is not null)
        {
            var tasksById = manifestTasks.ToDictionary(task => task.Id);
            manifestTasks = selectedIds.Select(taskId => tasksById[taskId]).ToList();
        }

        var requiredCount = manifestTasks.Count(task => task.Required);
        if (requiredCount is < 1 or > 5)
            throw new InvalidOperationException("A frozen plan must contain between one and five required tasks.");

        var bytes = SerializeFrozenManifest(day, zoneId, manifestTasks);
        var hash = ComputeManifestHash(bytes);
        using (var insert = connection.CreateCommand())
        {
            insert.Transaction = transaction;
            insert.CommandText = "INSERT INTO FrozenManifests (Day, ZoneId, JsonUtf8, ManifestHash, CreatedAt) VALUES ($day, $zoneId, $json, $hash, $created)";
            insert.Parameters.AddWithValue("$day", dayText);
            insert.Parameters.AddWithValue("$zoneId", zoneId);
            insert.Parameters.Add("$json", SqliteType.Blob).Value = bytes;
            insert.Parameters.AddWithValue("$hash", hash);
            insert.Parameters.AddWithValue("$created", DateTimeOffset.UtcNow.ToString("O"));
            insert.ExecuteNonQuery();
        }
        AddHistory(connection, null, "plan_frozen", dayText, transaction);
        transaction.Commit();
        return new FrozenManifest(day, zoneId, bytes, hash);
    }

    private static bool IsValidManifestHash(ReadOnlySpan<byte> bytes, string storedHash) =>
        string.Equals(ComputeManifestHash(bytes), storedHash, StringComparison.Ordinal);

    private static string ComputeManifestHash(ReadOnlySpan<byte> bytes)
    {
        var digest = SHA256.HashData(bytes);
        return Convert.ToBase64String(digest).TrimEnd('=').Replace('+', '-').Replace('/', '_');
    }

    private static FrozenManifest? ReadFrozenManifest(SqliteConnection connection, SqliteTransaction transaction, DateOnly day)
    {
        using var command = connection.CreateCommand();
        command.Transaction = transaction;
        command.CommandText = "SELECT ZoneId, JsonUtf8, ManifestHash FROM FrozenManifests WHERE Day = $day";
        command.Parameters.AddWithValue("$day", day.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture));
        using var reader = command.ExecuteReader();
        return reader.Read() ? ReadFrozenManifest(reader, day) : null;
    }

    private static FrozenManifest ReadFrozenManifest(SqliteDataReader reader, DateOnly day)
    {
        var zoneId = reader.GetString(0);
        var bytes = reader.GetFieldValue<byte[]>(1);
        var storedHash = reader.GetString(2);
        if (!IsValidManifestHash(bytes, storedHash))
            throw new InvalidDataException("The stored frozen manifest does not match its SHA-256 hash.");
        return new FrozenManifest(day, zoneId, bytes, storedHash);
    }

    private static TimeZoneInfo GetIanaTimeZone(string zoneId)
    {
        if (string.IsNullOrWhiteSpace(zoneId) || !TimeZoneInfo.TryConvertIanaIdToWindowsId(zoneId, out _))
            throw new ArgumentException("A valid IANA time zone ID is required.", nameof(zoneId));
        try
        {
            return TimeZoneInfo.FindSystemTimeZoneById(zoneId);
        }
        catch (Exception error) when (error is TimeZoneNotFoundException or InvalidTimeZoneException)
        {
            throw new ArgumentException("The IANA time zone is unavailable on this system.", nameof(zoneId), error);
        }
    }

    private static byte[] SerializeFrozenManifest(DateOnly day, string zoneId, IReadOnlyList<FrozenManifestTask> tasks)
    {
        using var stream = new MemoryStream();
        using (var writer = new Utf8JsonWriter(stream, new JsonWriterOptions
        {
            Encoder = JavaScriptEncoder.UnsafeRelaxedJsonEscaping,
            Indented = false
        }))
        {
            writer.WriteStartObject();
            writer.WriteString("dayId", day.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture));
            writer.WritePropertyName("policy");
            writer.WriteStartObject();
            writer.WriteString("protection", "frozen");
            writer.WriteEndObject();
            writer.WritePropertyName("tasks");
            writer.WriteStartArray();
            for (var ordinal = 0; ordinal < tasks.Count; ordinal++)
            {
                var task = tasks[ordinal];
                writer.WriteStartObject();
                writer.WriteString("id", task.Id.ToString(CultureInfo.InvariantCulture));
                writer.WriteNumber("ordinal", ordinal);
                if (task.ParentId is null) writer.WriteNull("parentId");
                else writer.WriteString("parentId", task.ParentId.Value.ToString(CultureInfo.InvariantCulture));
                writer.WriteBoolean("required", task.Required);
                writer.WriteEndObject();
            }
            writer.WriteEndArray();
            writer.WriteString("zoneId", zoneId);
            writer.WriteEndObject();
        }
        return stream.ToArray();
    }

    private sealed record FrozenManifestTask(int Id, int? ParentId, bool Required);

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

    private void EnsureParentTaskColumn()
    {
        using var connection = Open();
        using var inspect = connection.CreateCommand();
        inspect.CommandText = "PRAGMA table_info(Tasks)";
        using var reader = inspect.ExecuteReader();
        while (reader.Read())
        {
            if (reader.GetString(1) == "ParentTaskId") return;
        }
        reader.Close();
        using var migrate = connection.CreateCommand();
        migrate.CommandText = "ALTER TABLE Tasks ADD COLUMN ParentTaskId INTEGER NULL REFERENCES Tasks(Id) ON DELETE CASCADE";
        migrate.ExecuteNonQuery();
    }

    private static void AddHistory(SqliteConnection connection, int? taskId, string action, string detail, SqliteTransaction? transaction = null)
    {
        using var command = connection.CreateCommand();
        command.Transaction = transaction;
        command.CommandText = "INSERT INTO TaskHistory (TaskId, Action, Detail, OccurredAt) VALUES ($taskId, $action, $detail, $occurred)";
        command.Parameters.AddWithValue("$taskId", taskId ?? (object)DBNull.Value);
        command.Parameters.AddWithValue("$action", action);
        command.Parameters.AddWithValue("$detail", detail);
        command.Parameters.AddWithValue("$occurred", DateTimeOffset.UtcNow.ToString("O"));
        command.ExecuteNonQuery();
    }
}
