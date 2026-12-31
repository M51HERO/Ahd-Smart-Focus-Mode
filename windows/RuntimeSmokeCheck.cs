using System.Collections.Concurrent;
using System.Buffers.Binary;
using System.Diagnostics;
using System.IO;
using System.Net;
using System.Globalization;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Windows;
using System.Windows.Automation.Peers;
using System.Windows.Input;
using Microsoft.Data.Sqlite;
using Controls = System.Windows.Controls;

namespace Covenant;

internal static class RuntimeSmokeCheck
{
    internal static async Task<int> RunAsync(App application, string outputPath)
    {
        var checks = new ConcurrentQueue<CheckResult>();
        var startedAt = DateTimeOffset.UtcNow;
        var completed = 0;
        System.Windows.Threading.DispatcherUnhandledExceptionEventHandler unhandledException = (_, args) =>
        {
            args.Handled = true;
            if (Interlocked.CompareExchange(ref completed, 1, 0) == 0)
            {
                checks.Enqueue(new CheckResult(
                    "dispatcher_exception", false, $"{args.Exception.GetType().Name}: {args.Exception.Message}"));
                Trace.TraceError("Unhandled WPF smoke dispatcher exception: {0}", args.Exception);
                WriteReport(outputPath, startedAt, checks, false);
            }

            Environment.Exit(1);
        };
        application.DispatcherUnhandledException += unhandledException;
        using var deadline = new System.Threading.Timer(_ =>
        {
            if (Interlocked.CompareExchange(ref completed, 1, 0) != 0)
            {
                return;
            }

            checks.Enqueue(new CheckResult("runtime_deadline", false, "WPF runtime smoke exceeded 30 seconds."));
            WriteReport(outputPath, startedAt, checks, false);
            Environment.Exit(1);
        }, null, TimeSpan.FromSeconds(30), Timeout.InfiniteTimeSpan);

        var passed = false;
        try
        {
            Require(ReferenceEquals(System.Windows.Application.Current, application),
                "application_started", "The production WPF Application is active.", checks);
            Require(application.Dispatcher.CheckAccess() &&
                    Thread.CurrentThread.GetApartmentState() == ApartmentState.STA,
                "sta_dispatcher", "The smoke is running on the production WPF STA dispatcher.", checks);
            Require(typeof(App).Assembly.GetName().Name == "Covenant",
                "application_identity", "The running application assembly is Covenant.", checks);
            Require(AppLocalization.IsRightToLeft && AppLocalization.ProductName == "العهد",
                "default_language", "A fresh application starts in Arabic.", checks);
            CheckTaskStore(checks);
            CheckPreferences(checks);

            var folder = Directory.CreateTempSubdirectory("covenant-window-smoke-");
            try
            {
                var store = new TaskStore(Path.Combine(folder.FullName, "tasks.db"));
                await CheckWindowAsync(application, store, "ar", "العهد", System.Windows.FlowDirection.RightToLeft, checks);
                AppLocalization.SetLanguage("en");
                await CheckWindowAsync(application, store, "en", "The Covenant", System.Windows.FlowDirection.LeftToRight, checks);
            }
            finally
            {
                SqliteConnection.ClearAllPools();
                folder.Delete(recursive: true);
            }
            passed = true;
        }
        catch (Exception ex)
        {
            Trace.TraceError("WPF runtime smoke failed: {0}", ex);
            checks.Enqueue(new CheckResult("runtime_exception", false, $"{ex.GetType().Name}: {ex.Message}"));
        }
        finally
        {
            application.DispatcherUnhandledException -= unhandledException;
            AppLocalization.Initialize();
        }

        if (Interlocked.CompareExchange(ref completed, 1, 0) != 0)
        {
            return 1;
        }

        return WriteReport(outputPath, startedAt, checks, passed) && passed ? 0 : 1;
    }

    private static void CheckTaskStore(ConcurrentQueue<CheckResult> checks)
    {
        var folder = Path.Combine(Path.GetTempPath(), "covenant-smoke-" + Guid.NewGuid().ToString("N"));
        var database = Path.Combine(folder, "tasks.db");
        try
        {
            var day = new DateOnly(2031, 5, 14);
            var store = new TaskStore(database);
            var required = store.AddTask("Smoke required", "Work", true);
            var optional = store.AddTask("Smoke optional", "Personal", false);
            CheckBridgeReplayState(database, required.Id, checks);
            required.IsCompleted = true;
            store.UpdateTask(required);
            store.SaveTomorrowPlan(day, [required.Id, optional.Id]);

            var reloadedStore = new TaskStore(database);
            var reloadedTasks = reloadedStore.LoadTasks();
            var persistedRequired = reloadedTasks.SingleOrDefault(task => task.Id == required.Id);
            var savedPlan = reloadedStore.LoadTomorrowPlan(day);
            Require(persistedRequired is { IsRequired: true, IsCompleted: true } && persistedRequired.Category == "Work",
                "task_store_persistence", "Required/category/completion state survived reopening the SQLite store.", checks);
            Require(!savedPlan.IsFrozen && savedPlan.TaskIds.SetEquals([required.Id, optional.Id]),
                "tomorrow_plan_persistence", "The editable tomorrow plan survived reopening the SQLite store.", checks);

            var frozenManifest = reloadedStore.FreezeManifest(day, "UTC", [optional.Id, required.Id]);
            var expectedJson = "{\"dayId\":\"" + day.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture) +
                "\",\"policy\":{\"protection\":\"frozen\"},\"tasks\":[" +
                "{\"id\":\"" + optional.Id.ToString(CultureInfo.InvariantCulture) + "\",\"ordinal\":0,\"parentId\":null,\"required\":false}," +
                "{\"id\":\"" + required.Id.ToString(CultureInfo.InvariantCulture) + "\",\"ordinal\":1,\"parentId\":null,\"required\":true}],\"zoneId\":\"UTC\"}";
            var expectedBytes = Encoding.UTF8.GetBytes(expectedJson);
            var expectedHash = Convert.ToBase64String(SHA256.HashData(expectedBytes)).TrimEnd('=').Replace('+', '-').Replace('/', '_');
            Require(frozenManifest.ZoneId == "UTC" && frozenManifest.CanonicalJsonUtf8.SequenceEqual(expectedBytes) &&
                    frozenManifest.Hash == expectedHash,
                "frozen_manifest_canonical_json", "The frozen plan is stored as canonical UTF-8 JSON with its SHA-256 base64url hash.", checks);

            reloadedStore.SaveTomorrowPlan(day, [required.Id]);
            var frozenPlan = reloadedStore.LoadTomorrowPlan(day);
            Require(frozenPlan.IsFrozen && frozenPlan.TaskIds.SetEquals([required.Id, optional.Id]),
                "tomorrow_plan_freeze", "Freezing preserved the saved selection and rejected later plan edits.", checks);

            var editedRequired = reloadedStore.LoadTasks().Single(task => task.Id == required.Id);
            editedRequired.Title = "Edited after freeze";
            editedRequired.IsRequired = false;
            reloadedStore.UpdateTask(editedRequired);
            var persistedManifest = new TaskStore(database).LoadFrozenManifest(day);
            var repeatedFreeze = reloadedStore.FreezeManifest(day, "Europe/London");
            Require(persistedManifest is not null && persistedManifest.ZoneId == "UTC" &&
                    persistedManifest.CanonicalJsonUtf8.SequenceEqual(frozenManifest.CanonicalJsonUtf8) &&
                    persistedManifest.Hash == frozenManifest.Hash &&
                    repeatedFreeze.CanonicalJsonUtf8.SequenceEqual(frozenManifest.CanonicalJsonUtf8) && repeatedFreeze.Hash == frozenManifest.Hash,
                "frozen_manifest_immutable", "Later task edits and repeated freeze calls preserve the original manifest bytes and hash.", checks);

            var directMutationRejected = false;
            using (var connection = new SqliteConnection($"Data Source={database}"))
            {
                connection.Open();
                using var command = connection.CreateCommand();
                command.CommandText = "UPDATE FrozenManifests SET ZoneId = 'Europe/London' WHERE Day = $day";
                command.Parameters.AddWithValue("$day", day.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture));
                try { command.ExecuteNonQuery(); }
                catch (SqliteException) { directMutationRejected = true; }
            }
            Require(directMutationRejected && new TaskStore(database).LoadFrozenManifest(day)?.Hash == frozenManifest.Hash,
                "frozen_manifest_database_immutability", "SQLite rejects updates to the stored frozen manifest.", checks);

            var replaceRejected = false;
            using (var connection = new SqliteConnection($"Data Source={database}"))
            {
                connection.Open();
                using var command = connection.CreateCommand();
                command.CommandText = "INSERT OR REPLACE INTO FrozenManifests (Day, ZoneId, JsonUtf8, ManifestHash, CreatedAt) VALUES ($day, 'Europe/London', X'7B7D', 'invalid', 'smoke')";
                command.Parameters.AddWithValue("$day", day.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture));
                try { command.ExecuteNonQuery(); }
                catch (SqliteException) { replaceRejected = true; }
            }
            Require(replaceRejected && new TaskStore(database).LoadFrozenManifest(day)?.Hash == frozenManifest.Hash,
                "frozen_manifest_replace_immutability", "SQLite rejects INSERT OR REPLACE attempts against an existing frozen manifest.", checks);

            var invalidDay = day.AddDays(1);
            reloadedStore.SaveTomorrowPlan(invalidDay, [required.Id]);
            var invalidRequiredCountRejected = false;
            try { reloadedStore.FreezeManifest(invalidDay, "UTC", [optional.Id]); }
            catch (InvalidOperationException) { invalidRequiredCountRejected = true; }
            var rolledBackPlan = reloadedStore.LoadTomorrowPlan(invalidDay);
            Require(invalidRequiredCountRejected && !rolledBackPlan.IsFrozen && rolledBackPlan.TaskIds.SetEquals([required.Id]) &&
                    reloadedStore.LoadFrozenManifest(invalidDay) is null,
                "frozen_manifest_required_count", "An invalid replacement selection rolls back, preserving the original editable plan without a manifest.", checks);

            var missingDay = day.AddDays(2);
            var missingPlanRejected = false;
            try { reloadedStore.FreezeManifest(missingDay, "UTC"); }
            catch (InvalidOperationException) { missingPlanRejected = true; }
            Require(missingPlanRejected && reloadedStore.LoadFrozenManifest(missingDay) is null,
                "frozen_manifest_missing_plan", "A missing saved plan does not produce an empty frozen manifest.", checks);

            var invalidZoneDay = day.AddDays(3);
            var zoneRequired = reloadedStore.AddTask("Zone required", "Work", true);
            reloadedStore.SaveTomorrowPlan(invalidZoneDay, [zoneRequired.Id]);
            var invalidZoneRejected = false;
            try { reloadedStore.FreezeManifest(invalidZoneDay, "Pacific Standard Time"); }
            catch (ArgumentException) { invalidZoneRejected = true; }
            Require(invalidZoneRejected && !reloadedStore.LoadTomorrowPlan(invalidZoneDay).IsFrozen &&
                    reloadedStore.LoadFrozenManifest(invalidZoneDay) is null,
                "frozen_manifest_requires_iana_zone", "A Windows time-zone label is rejected without freezing the saved plan.", checks);
            var history = reloadedStore.SearchHistory("Smoke");
            Require(history.Any(line => line.Contains("created", StringComparison.Ordinal)) &&
                    history.Any(line => line.Contains("completed", StringComparison.Ordinal)) &&
                    reloadedStore.SearchHistory("plan_frozen").Count > 0,
                "task_history_search", "Task creation, completion, and plan freeze events are searchable in history.", checks);

            var subtask = reloadedStore.AddSubtask("Smoke subtask", persistedRequired!);
            var subtaskReloaded = reloadedStore.LoadTasks().SingleOrDefault(task => task.Id == subtask.Id);
            var reopenedParent = reloadedStore.LoadTasks().SingleOrDefault(task => task.Id == required.Id);
            Require(subtaskReloaded is { IsSubtask: true, IsRequired: false } && subtaskReloaded.ParentTaskId == required.Id &&
                    subtaskReloaded.Category == persistedRequired!.Category && reopenedParent is { IsCompleted: false },
                "subtask_parent_persistence", "A subtask retains its parent and category; adding one reopens a completed parent.", checks);
            var subtaskPlanDay = day.AddDays(1);
            reloadedStore.SaveTomorrowPlan(subtaskPlanDay, [required.Id, subtask.Id]);
            var parentOnlyPlan = reloadedStore.LoadTomorrowPlan(subtaskPlanDay);
            Require(parentOnlyPlan.TaskIds.SetEquals([required.Id]),
                "subtask_excluded_from_plan", "Saving a plan keeps the parent task and excludes its subtask.", checks);

            CheckLegacyTaskMigration(folder, checks);
            CheckLegacyFrozenPlanCompatibility(folder, checks);
            CheckBridgeInbound(Path.Combine(folder, "bridge-inbound.db"), checks);
            CheckBridgeRequestProcessor(Path.Combine(folder, "bridge-processor.db"), checks);
            CheckBridgeEnrollment(Path.Combine(folder, "pairing.dpapi"), checks);

            var cascadeDay = day.AddDays(1);
            var disposable = reloadedStore.AddTask("Cascade probe", "Personal", false);
            var disposableChild = reloadedStore.AddSubtask("Cascade child", disposable);
            reloadedStore.SaveTomorrowPlan(cascadeDay, [disposable.Id]);
            reloadedStore.DeleteTask(disposable);
            Require(!reloadedStore.LoadTomorrowPlan(cascadeDay).TaskIds.Contains(disposable.Id) &&
                    reloadedStore.LoadTasks().All(task => task.Id != disposable.Id && task.Id != disposableChild.Id),
                "task_subtask_plan_cascade", "Deleting a parent removed its subtask and planned item through SQLite foreign-key cascades.", checks);
        }
        finally
        {
            try { if (Directory.Exists(folder)) Directory.Delete(folder, recursive: true); }
            catch (IOException) { }
            catch (UnauthorizedAccessException) { }
        }
    }

    private static void CheckBridgeRequestProcessor(string database, ConcurrentQueue<CheckResult> checks)
    {
        var day = new DateOnly(2031, 5, 14);
        var now = new DateTimeOffset(2031, 5, 14, 12, 0, 0, TimeSpan.Zero);
        var pairId = Enumerable.Repeat((byte)0x31, 16).ToArray();
        var secret = Enumerable.Repeat((byte)0x41, 32).ToArray();
        var nonce = Enumerable.Repeat((byte)0x51, 16).ToArray();
        var store = new TaskStore(database);
        var task = store.AddTask("Bridge processor task", "Work", true);
        store.SaveTomorrowPlan(day, [task.Id]);
        store.FreezeManifest(day, "UTC");

        using var credentials = new Covenant.Bridge.BridgePairCredentials(secret, pairId);
        var processor = new TaskStoreBridgeRequestProcessor(store, () => now);
        using var requestPayload = JsonDocument.Parse(
            """{"dayId":"2031-05-14","manifestHash":null,"requestedTaskIds":[],"zoneId":"UTC"}""");
        var request = new Covenant.Bridge.BridgeMessage(
            "phone_to_pc", "poll_request", pairId, 1, nonce, requestPayload.RootElement.Clone());
        var response = processor.ProcessAsync(request, credentials, CancellationToken.None).GetAwaiter().GetResult();
        Require(response.Body is not null && response.Signature is not null,
            "bridge_processor_poll_response", "A valid poll reaches TaskStore and returns a signed response.", checks);
        if (response.Body is null || response.Signature is null) return;

        var verified = Covenant.Bridge.ProtocolV1MessageVerifier.Verify(
            response.Body, response.Signature, secret, pairId, "pc_to_phone");
        Require(verified.IsValid && verified.Message!.MessageType == "poll_response" &&
                verified.Message.Payload.GetProperty("dayId").GetString() == "2031-05-14",
            "bridge_processor_response_signature", "The processor response verifies against the active pairing generation.", checks);
        var activePair = Covenant.Bridge.ProtocolV1MessageVerifier.EncodeBase64Url(pairId);
        Require(store.GetCommitmentDelivery(day, activePair) == CommitmentDelivery.Waiting,
            "bridge_delivery_waits_for_ack", "A signed poll alone does not mark the commitment delivered.", checks);

        var repeated = processor.ProcessAsync(request, credentials, CancellationToken.None).GetAwaiter().GetResult();
        VerifyBridgeError(repeated, "replay_detected", secret, pairId, "bridge_processor_replay", checks);

        using var stalePayload = JsonDocument.Parse(
            """{"dayId":"2031-05-14","manifestHash":null,"requestedTaskIds":[],"zoneId":"UTC"}""");
        var stale = processor.ProcessAsync(new Covenant.Bridge.BridgeMessage(
            "phone_to_pc", "poll_request", pairId, 1, Enumerable.Repeat((byte)0x52, 16).ToArray(), stalePayload.RootElement.Clone()),
            credentials, CancellationToken.None).GetAwaiter().GetResult();
        VerifyBridgeError(stale, "stale_sequence", secret, pairId, "bridge_processor_stale_sequence", checks);

        using var wrongDayPayload = JsonDocument.Parse(
            """{"dayId":"2031-05-13","manifestHash":null,"requestedTaskIds":[],"zoneId":"UTC"}""");
        var wrongDayRequest = new Covenant.Bridge.BridgeMessage(
            "phone_to_pc", "poll_request", pairId, 2, Enumerable.Repeat((byte)0x53, 16).ToArray(), wrongDayPayload.RootElement.Clone());
        var wrongDay = processor.ProcessAsync(wrongDayRequest, credentials, CancellationToken.None).GetAwaiter().GetResult();
        var wrongDayReply = Covenant.Bridge.ProtocolV1MessageVerifier.Verify(
            wrongDay.Body!, wrongDay.Signature!, secret, pairId, "pc_to_phone");
        Require(wrongDayReply.IsValid && wrongDayReply.Message!.MessageType == "poll_response" &&
                wrongDayReply.Message.Payload.GetProperty("dayId").GetString() == "2031-05-14" &&
                wrongDayReply.Message.Payload.GetProperty("pcTimeUtc").GetString() == "2031-05-14T12:00:00Z",
            "bridge_processor_day_mismatch", "A poll for a different day gets the signed PC date and time for clock checking.", checks);
        var repeatedWrongDay = processor.ProcessAsync(wrongDayRequest, credentials, CancellationToken.None).GetAwaiter().GetResult();
        VerifyBridgeError(repeatedWrongDay, "replay_detected", secret, pairId, "bridge_processor_day_mismatch_replay", checks);

        using var invalidPayload = JsonDocument.Parse(
            $$"""{"dayId":"2031-05-14","manifestHash":null,"requestedTaskIds":["{{task.Id}}"],"zoneId":"UTC"}""");
        var invalid = processor.ProcessAsync(new Covenant.Bridge.BridgeMessage(
            "phone_to_pc", "poll_request", pairId, 3, Enumerable.Repeat((byte)0x54, 16).ToArray(), invalidPayload.RootElement.Clone()),
            credentials, CancellationToken.None).GetAwaiter().GetResult();
        VerifyBridgeError(invalid, "invalid_message", secret, pairId, "bridge_processor_invalid_message", checks);

        var responseSequence = verified.Message.Sequence;
        var manifestHash = verified.Message.Payload.GetProperty("manifestHash").GetString();
        using var ackPayload = JsonDocument.Parse(
            $"{{\"ackSequence\":{responseSequence},\"manifestHash\":\"{manifestHash}\"}}");
        var ack = new Covenant.Bridge.BridgeMessage(
            "phone_to_pc", "ack", pairId, 4, Enumerable.Repeat((byte)0x61, 16).ToArray(), ackPayload.RootElement.Clone());
        var ackResponse = processor.ProcessAsync(ack, credentials, CancellationToken.None).GetAwaiter().GetResult();
        Require(ackResponse.StatusCode == 204,
            "bridge_processor_ack", "A valid ACK is applied transactionally and returns no body.", checks);
        Require(store.GetCommitmentDelivery(day, activePair) == CommitmentDelivery.Delivered &&
                store.GetCommitmentDelivery(day, null) == CommitmentDelivery.Waiting &&
                store.GetCommitmentDelivery(day.AddDays(1), activePair) == CommitmentDelivery.NoManifest,
            "bridge_delivery_tracks_active_generation", "Delivery requires a frozen plan and a receipt for the current pairing.", checks);

        using var badAckPayload = JsonDocument.Parse(
            $$"""{"ackSequence":{{responseSequence + 100}},"manifestHash":"{{manifestHash}}"}""");
        var badAck = processor.ProcessAsync(new Covenant.Bridge.BridgeMessage(
            "phone_to_pc", "ack", pairId, 5, Enumerable.Repeat((byte)0x62, 16).ToArray(), badAckPayload.RootElement.Clone()),
            credentials, CancellationToken.None).GetAwaiter().GetResult();
        VerifyBridgeError(badAck, "manifest_mismatch", secret, pairId, "bridge_processor_ack_manifest_mismatch", checks);
    }

    private static void CheckBridgeEnrollment(string path, ConcurrentQueue<CheckResult> checks)
    {
        var store = new BridgePairingStore(path);
        var address = IPAddress.Parse("192.168.1.15");
        var now = new EnrollmentTestClock();
        using var certificate = BridgeRuntimeService.CreateCertificate(address, now.GetUtcNow());
        using var offers = new BridgePairingOffers(store, address, BridgeRuntimeService.DefaultPort, certificate, time: now);
        Require(store.Load() is null, "bridge_no_pairing_before_enrollment", "A fresh profile has no active pairing.", checks);
        var first = offers.Generate();
        using var qr = JsonDocument.Parse(first.QrPayload);
        var pairId = qr.RootElement.GetProperty("pairId").GetString();
        var fingerprint = Covenant.Bridge.ProtocolV1MessageVerifier.EncodeBase64Url(
            Covenant.Bridge.CertificateFingerprint.ComputeSha256(certificate));
        Require(qr.RootElement.EnumerateObject().Count() == 6 &&
                qr.RootElement.GetProperty("version").GetInt32() == 1 &&
                qr.RootElement.GetProperty("certificateSha256").GetString() == fingerprint &&
                qr.RootElement.GetProperty("endpoint").GetString() == "https://192.168.1.15:55382/v1/bridge",
            "bridge_pairing_qr_contract", "The invitation advertises the v1 endpoint and the listener certificate fingerprint.", checks);

        var confirm = PairingConfirmation(first);
        using var invalid = offers.Consume("{}"u8);
        using var enrolled = offers.Consume(confirm);
        using var duplicate = offers.Consume(confirm);
        Require(invalid is null && enrolled is not null && duplicate is null && offers.ActivePairId == pairId,
            "bridge_pairing_consumed_once", "Only the matching canonical confirmation consumes the offer, once.", checks);
        var recovered = new BridgePairingStore(path).Load() ?? throw new InvalidDataException("Pairing was not persisted.");
        using var recoveredCertificate = recovered.Certificate;
        using var recoveredCredentials = recovered.Credentials;
        Require(recovered.PairId == pairId && recovered.Address.Equals(address) && recovered.Port == BridgeRuntimeService.DefaultPort &&
                recoveredCertificate.HasPrivateKey && recoveredCertificate.RawData.SequenceEqual(certificate.RawData),
            "bridge_pairing_survives_restart", "A reopened DPAPI store restores the active generation and the same TLS certificate.", checks);

        var cancelled = offers.Generate();
        cancelled.Cancel();
        using var cancelledResult = offers.Consume(PairingConfirmation(cancelled));
        var expired = offers.Generate();
        now.Advance(TimeSpan.FromMinutes(5));
        using var expiredResult = offers.Consume(PairingConfirmation(expired));
        Require(cancelledResult is null && expiredResult is null && offers.ActivePairId == pairId,
            "bridge_cancelled_or_expired_offer_keeps_pairing", "Cancelling or expiring a new offer leaves the current pairing intact.", checks);

        var second = offers.Generate();
        using var reenrolled = offers.Consume(PairingConfirmation(second));
        using var oldResult = offers.Consume(confirm);
        Require(reenrolled is not null && oldResult is null && offers.ActivePairId != pairId,
            "bridge_repair_replaces_generation", "Consuming a fresh invitation replaces the generation; the old invitation stays consumed.", checks);
    }

    private static byte[] PairingConfirmation(PairingInvitation invitation)
    {
        using var qr = JsonDocument.Parse(invitation.QrPayload);
        var pairId = qr.RootElement.GetProperty("pairId").GetString();
        var token = qr.RootElement.GetProperty("token").GetString();
        return Encoding.UTF8.GetBytes($$"""{"pairId":"{{pairId}}","token":"{{token}}"}""");
    }

    private sealed class EnrollmentTestClock : TimeProvider
    {
        private long _elapsed;
        public override long TimestampFrequency => TimeSpan.TicksPerSecond;
        public override long GetTimestamp() => _elapsed;
        internal void Advance(TimeSpan duration) => _elapsed += duration.Ticks;
    }

    private static Covenant.Bridge.BridgeMessage? VerifyBridgeError(
        Covenant.Bridge.BridgeSignedResponse response, string expectedCode, byte[] secret, byte[] pairId,
        string checkName, ConcurrentQueue<CheckResult> checks)
    {
        Require(response.Body is not null && response.Signature is not null,
            checkName, $"A rejected bridge message returns a signed {expectedCode} error.", checks);
        if (response.Body is null || response.Signature is null) return null;

        var verified = Covenant.Bridge.ProtocolV1MessageVerifier.Verify(
            response.Body, response.Signature, secret, pairId, "pc_to_phone");
        var valid = verified.IsValid && verified.Message!.MessageType == "error" &&
                    verified.Message.Payload.GetProperty("code").GetString() == expectedCode;
        Require(valid, $"{checkName}_signature", $"The signed bridge error contains code {expectedCode}.", checks);
        return verified.Message;
    }

    private static async Task CheckWindowAsync(
        App application, TaskStore store, string language, string title, System.Windows.FlowDirection direction,
        ConcurrentQueue<CheckResult> checks)
    {
        var loaded = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
        var rendered = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
        var window = new MainWindow(store);
        application.MainWindow = window;
        window.Loaded += (_, _) => loaded.TrySetResult(true);
        window.ContentRendered += (_, _) => rendered.TrySetResult(true);
        try
        {
            window.Show();
            await Task.WhenAll(loaded.Task, rendered.Task).WaitAsync(TimeSpan.FromSeconds(10));
            Require(window.IsLoaded && window.IsVisible && window.ActualWidth > 0 && window.ActualHeight > 0 &&
                    PresentationSource.FromVisual(window) is not null,
                $"{language}_window_rendered", "The production window reached Loaded and ContentRendered.", checks);
            Require(window.Title == title && window.FlowDirection == direction,
                $"{language}_identity_direction", $"Window title is {title}; flow direction is {direction}.", checks);
            var productName = Element<Controls.TextBlock>(window, "ProductNameText");
            Require(productName.Text == title && productName.IsVisible && productName.ActualWidth > 0 &&
                    productName.ActualHeight > 0 && productName.FlowDirection == direction,
                $"{language}_product_name", "The visible product heading matches the selected language and direction.", checks);
            Require(Element<Controls.TextBlock>(window, "DescriptionText").Text == AppLocalization.Description &&
                    Element<Controls.TextBlock>(window, "TaskListHeadingText").Text == AppLocalization.TaskListHeading,
                $"{language}_localized_content", "The task description and heading are localized.", checks);
            Require(Element<Controls.Button>(window, "AddTaskButton").Content?.ToString() == AppLocalization.AddTask &&
                    Element<Controls.Button>(window, "AddSubtaskButton").Content?.ToString() == AppLocalization.AddSubtask &&
                    Element<Controls.Button>(window, "SavePlanButton").Content?.ToString() == AppLocalization.SavePlan &&
                    Element<Controls.Button>(window, "FreezePlanButton").Content?.ToString() == AppLocalization.FreezePlan &&
                    Element<Controls.Button>(window, "SettingsButton").Content?.ToString() == AppLocalization.Settings,
                $"{language}_localized_actions", "Task, plan, and unified settings actions are present and localized.", checks);
            await CheckSettingsWindowAsync(window, language, checks);
            Require(Element<Controls.ListView>(window, "TaskList").IsLoaded &&
                    Element<Controls.TextBox>(window, "SearchInput").IsLoaded &&
                    !string.IsNullOrWhiteSpace(Element<Controls.TextBlock>(window, "StatusText").Text),
                $"{language}_initial_state", "The task list, search field, and status are loaded.", checks);
            await CheckQuickEntryWindowAsync(language, checks);
        }
        finally
        {
            window.Close();
        }
    }

    private static async Task CheckSettingsWindowAsync(MainWindow owner, string language, ConcurrentQueue<CheckResult> checks)
    {
        var settings = new SettingsWindow(owner.RefreshLocalizedContent, _ => { }, startupEnabled: false) { Owner = owner };
        var rendered = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
        settings.ContentRendered += (_, _) => rendered.TrySetResult(true);
        try
        {
            settings.Show();
            await rendered.Task.WaitAsync(TimeSpan.FromSeconds(10));
            Require(settings.IsVisible && settings.Title == AppLocalization.Settings &&
                    settings.LanguageControl.IsLoaded && settings.AppearanceControl.IsLoaded &&
                    settings.StartupControl.IsLoaded && settings.StartupControl.Content?.ToString() == AppLocalization.StartWithWindows,
                $"{language}_settings_rendered", "The single settings window displays language, appearance, pairing, and startup options.", checks);
            Require(settings.LanguageControl.SelectedIndex == (language == "ar" ? 0 : 1) &&
                    settings.AppearanceControl.SelectedIndex == 0 &&
                    Element<Controls.Button>(settings, "PairPhoneButton").Content?.ToString() == AppLocalization.PairPhone,
                $"{language}_settings_values", "Saved selections and the pairing entry point are visible.", checks);
            CheckSettingsAccessibility(settings, language, checks);

            settings.LanguageControl.SelectedIndex = language == "ar" ? 1 : 0;
            var changed = language == "ar" ? "en" : "ar";
            Require(AppLocalization.IsRightToLeft == (changed == "ar") &&
                    owner.FlowDirection == (changed == "ar" ? System.Windows.FlowDirection.RightToLeft : System.Windows.FlowDirection.LeftToRight) &&
                    settings.Title == AppLocalization.Settings &&
                    settings.LanguageControl.Items[0]?.ToString() == AppLocalization.ArabicLanguage,
                $"{language}_settings_language_switch", "Changing language in Settings immediately updates the application and choices.", checks);
            CheckSettingsAccessibility(settings, $"{language}_to_{changed}", checks);
            settings.LanguageControl.SelectedIndex = language == "ar" ? 0 : 1;

            foreach (var (index, mode) in new[] { (1, AppearanceMode.Light), (2, AppearanceMode.Dark), (0, AppearanceMode.System) })
            {
                settings.AppearanceControl.SelectedIndex = index;
                var pine = (System.Windows.Media.SolidColorBrush)System.Windows.Application.Current.Resources["PineBrush"];
                var expectedPine = (System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(
                    Appearance.DarkPalette ? "#A0D3BD" : "#1D5A4A");
                Require(Appearance.Mode == mode && pine.Color == expectedPine,
                    $"{language}_appearance_{mode}", $"Selecting {mode} updates the application theme and shared color palette.", checks);
            }
        }
        finally { settings.Close(); }
    }

    private static void CheckSettingsAccessibility(SettingsWindow settings, string scenario, ConcurrentQueue<CheckResult> checks)
    {
        (Controls.Control Control, string Name)[] stops =
        [
            (settings.LanguageControl, AppLocalization.LanguageSetting),
            (settings.AppearanceControl, AppLocalization.AppearanceSetting),
            (Element<Controls.Button>(settings, "PairPhoneButton"), AppLocalization.PairPhone),
            (settings.StartupControl, AppLocalization.StartWithWindows)
        ];
        Require(stops.All(stop => !string.IsNullOrWhiteSpace(stop.Name) &&
                UIElementAutomationPeer.CreatePeerForElement(stop.Control)?.GetName() == stop.Name),
            $"{scenario}_settings_accessible_names", "Settings automation peers expose the localized control labels.", checks);
        Require(settings.LanguageControl.IsKeyboardFocused, $"{scenario}_settings_focus",
            "The language selector has keyboard focus.", checks);
        foreach (var direction in new[] { FocusNavigationDirection.Next, FocusNavigationDirection.Previous })
        {
            var current = 0;
            var step = direction == FocusNavigationDirection.Next ? 1 : -1;
            do
            {
                var next = (current + step + stops.Length) % stops.Length;
                Require(stops[current].Control.MoveFocus(new TraversalRequest(direction)) && stops[next].Control.IsKeyboardFocused,
                    $"{scenario}_settings_{direction}_{stops[next].Control.Name}",
                    $"{direction} moves focus from {stops[current].Control.Name} to {stops[next].Control.Name}.", checks);
                current = next;
            } while (current != 0);
        }
    }

    private static void CheckPreferences(ConcurrentQueue<CheckResult> checks)
    {
        var folder = Path.Combine(Path.GetTempPath(), "covenant-settings-smoke-" + Guid.NewGuid().ToString("N"));
        try
        {
            var path = Path.Combine(folder, "preferences.txt");
            foreach (var language in new[] { "ar", "en" })
            foreach (var mode in Enum.GetValues<AppearanceMode>())
            {
                var saved = SettingsPreferences.TrySave(path, language, mode);
                var loaded = SettingsPreferences.Load(path);
                Require(saved && loaded == new UserPreferences(language, mode),
                    $"settings_persistence_{language}_{mode}", "Language and appearance round-trip through local preferences storage.", checks);
            }
            File.WriteAllLines(path, ["fr", "Unknown"]);
            Require(SettingsPreferences.Load(path) == UserPreferences.Default,
                "settings_invalid_values_safe_default", "Invalid preference values fall back safely.", checks);
        }
        finally
        {
            if (Directory.Exists(folder) && Path.GetFileName(folder).StartsWith("covenant-settings-smoke-", StringComparison.Ordinal))
                Directory.Delete(folder, recursive: true);
        }
    }

    private static async Task CheckQuickEntryWindowAsync(string language, ConcurrentQueue<CheckResult> checks)
    {
        var rendered = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
        var window = new QuickEntryWindow(_ => { });
        window.ContentRendered += (_, _) => rendered.TrySetResult(true);
        try
        {
            window.Show();
            await rendered.Task.WaitAsync(TimeSpan.FromSeconds(10));
            var input = Element<Controls.TextBox>(window, "TaskInput");
            var save = Element<Controls.Button>(window, "SaveButton");
            Require(window.IsVisible && window.Title == AppLocalization.QuickEntry && input.IsLoaded &&
                    save.Content?.ToString() == AppLocalization.AddTask,
                $"{language}_quick_entry_window", "The quick-entry window is visible and its input and save action are localized.", checks);
        }
        finally
        {
            window.Close();
        }
    }

    private static void CheckLegacyTaskMigration(string folder, ConcurrentQueue<CheckResult> checks)
    {
        var database = Path.Combine(folder, "legacy-tasks.db");
        var created = DateTimeOffset.UtcNow;
        using (var connection = new SqliteConnection($"Data Source={database}"))
        {
            connection.Open();
            using var command = connection.CreateCommand();
            command.CommandText = "CREATE TABLE Tasks (Id INTEGER PRIMARY KEY AUTOINCREMENT, Title TEXT NOT NULL, Category TEXT NOT NULL, IsRequired INTEGER NOT NULL DEFAULT 0, IsCompleted INTEGER NOT NULL DEFAULT 0, CreatedAt TEXT NOT NULL, CompletedAt TEXT NULL); INSERT INTO Tasks (Title, Category, IsRequired, CreatedAt) VALUES ('Legacy task', 'Work', 1, $created);";
            command.Parameters.AddWithValue("$created", created.ToString("O"));
            command.ExecuteNonQuery();
        }

        var migratedStore = new TaskStore(database);
        var legacyTask = migratedStore.LoadTasks().Single();
        var migrationPreservedTask = legacyTask.Title == "Legacy task" && legacyTask.IsRequired && legacyTask.ParentTaskId is null;
        var migratedChild = migratedStore.AddSubtask("Migrated child", legacyTask);
        var childAfterReopen = new TaskStore(database).LoadTasks().SingleOrDefault(task => task.Id == migratedChild.Id);
        Require(migrationPreservedTask && childAfterReopen?.ParentTaskId == legacyTask.Id,
            "legacy_task_parent_migration", "An existing task database opens unchanged, then stores a subtask relationship.", checks);
    }

    private static void CheckBridgeReplayState(string database, int existingTaskId, ConcurrentQueue<CheckResult> checks)
    {
        var pairId = Enumerable.Range(1, 16).Select(value => (byte)value).ToArray();
        var firstNonce = Enumerable.Range(32, 16).Select(value => (byte)value).ToArray();
        var secondNonce = Enumerable.Range(64, 16).Select(value => (byte)value).ToArray();
        var now = DateTimeOffset.Parse("2031-05-14T12:00:00Z", CultureInfo.InvariantCulture);
        BridgeReplayDecision firstDecision;
        using (var connection = new SqliteConnection($"Data Source={database}"))
        {
            connection.Open();
            using var transaction = connection.BeginTransaction(deferred: false);
            firstDecision = BridgeReplayStateStore.TryAccept(connection, transaction, pairId, "phone_to_pc", firstNonce, 1, now);
            transaction.Commit();
        }

        BridgeReplayDecision duplicateDecision;
        BridgeReplayDecision staleDecision;
        BridgeReplayDecision nextDecision;
        BridgeReplayDecision oppositeDirectionDecision;
        using (var connection = new SqliteConnection($"Data Source={database}"))
        {
            connection.Open();
            using var transaction = connection.BeginTransaction(deferred: false);
            duplicateDecision = BridgeReplayStateStore.TryAccept(connection, transaction, pairId, "phone_to_pc", firstNonce, 2, now.AddSeconds(1));
            staleDecision = BridgeReplayStateStore.TryAccept(connection, transaction, pairId, "phone_to_pc", secondNonce, 1, now.AddSeconds(1));
            nextDecision = BridgeReplayStateStore.TryAccept(connection, transaction, pairId, "phone_to_pc", secondNonce, 2, now.AddSeconds(1));
            oppositeDirectionDecision = BridgeReplayStateStore.TryAccept(connection, transaction, pairId, "pc_to_phone", firstNonce, 1, now.AddSeconds(1));
            transaction.Commit();
        }

        Require(firstDecision == BridgeReplayDecision.Accepted && duplicateDecision == BridgeReplayDecision.ReplayDetected &&
                staleDecision == BridgeReplayDecision.StaleSequence && nextDecision == BridgeReplayDecision.Accepted &&
                oppositeDirectionDecision == BridgeReplayDecision.Accepted,
            "bridge_replay_sqlite_persistence", "Replay nonce and sequence state survive reopening, reject duplicate or stale requests, and stay isolated by direction.", checks);

        var maximumSequencePairId = Enumerable.Repeat((byte)0xE7, 16).ToArray();
        var maximumSequenceNonce = Enumerable.Repeat((byte)0x17, 16).ToArray();
        var lowerSequenceNonce = Enumerable.Repeat((byte)0x18, 16).ToArray();
        BridgeReplayDecision maximumSequenceDecision;
        BridgeReplayDecision lowerAfterMaximumDecision;
        using (var connection = new SqliteConnection($"Data Source={database}"))
        {
            connection.Open();
            using var transaction = connection.BeginTransaction(deferred: false);
            maximumSequenceDecision = BridgeReplayStateStore.TryAccept(connection, transaction, maximumSequencePairId, "phone_to_pc", maximumSequenceNonce, ulong.MaxValue, now);
            transaction.Commit();
        }
        using (var connection = new SqliteConnection($"Data Source={database}"))
        {
            connection.Open();
            using var transaction = connection.BeginTransaction(deferred: false);
            lowerAfterMaximumDecision = BridgeReplayStateStore.TryAccept(connection, transaction, maximumSequencePairId, "phone_to_pc", lowerSequenceNonce, ulong.MaxValue - 1, now.AddSeconds(1));
            transaction.Commit();
        }
        Require(maximumSequenceDecision == BridgeReplayDecision.Accepted && lowerAfterMaximumDecision == BridgeReplayDecision.StaleSequence,
            "bridge_replay_uint64_sequence", "Big-endian sequence storage preserves comparison across the full unsigned 64-bit range.", checks);

        var retentionPairId = Enumerable.Repeat((byte)0xC3, 16).ToArray();
        var retentionNonce = Enumerable.Repeat((byte)0xD4, 16).ToArray();
        using (var connection = new SqliteConnection($"Data Source={database}"))
        {
            connection.Open();
            using var transaction = connection.BeginTransaction(deferred: false);
            BridgeReplayStateStore.TryAccept(connection, transaction, retentionPairId, "phone_to_pc", retentionNonce, 1, now);
            transaction.Commit();
        }
        BridgeReplayDecision justBeforeExpiry;
        using (var connection = new SqliteConnection($"Data Source={database}"))
        {
            connection.Open();
            using var transaction = connection.BeginTransaction(deferred: false);
            justBeforeExpiry = BridgeReplayStateStore.TryAccept(connection, transaction, retentionPairId, "phone_to_pc", retentionNonce, 2, now.AddHours(48).AddTicks(-1));
            transaction.Commit();
        }
        BridgeReplayDecision atExpiry;
        using (var connection = new SqliteConnection($"Data Source={database}"))
        {
            connection.Open();
            using var transaction = connection.BeginTransaction(deferred: false);
            atExpiry = BridgeReplayStateStore.TryAccept(connection, transaction, retentionPairId, "phone_to_pc", retentionNonce, 2, now.AddHours(48));
            transaction.Commit();
        }
        Require(justBeforeExpiry == BridgeReplayDecision.ReplayDetected && atExpiry == BridgeReplayDecision.Accepted,
            "bridge_replay_sqlite_retention_boundary", "A nonce is retained through 48 hours and becomes reusable only at the exact expiry boundary with a higher sequence.", checks);

        var rollbackPairId = Enumerable.Repeat((byte)0xA1, 16).ToArray();
        var rollbackNonce = Enumerable.Repeat((byte)0xB2, 16).ToArray();
        var rolledBackDecision = BridgeReplayDecision.ReplayDetected;
        using (var connection = new SqliteConnection($"Data Source={database}"))
        {
            connection.Open();
            using var transaction = connection.BeginTransaction(deferred: false);
            var accepted = BridgeReplayStateStore.TryAccept(connection, transaction, rollbackPairId, "phone_to_pc", rollbackNonce, 1, now);
            var taskMutationFailed = false;
            try
            {
                using var duplicateTask = connection.CreateCommand();
                duplicateTask.Transaction = transaction;
                duplicateTask.CommandText = "INSERT INTO Tasks (Id, Title, Category, IsRequired, IsCompleted, CreatedAt) VALUES ($id, 'Rollback probe', 'Work', 0, 0, '2031-05-14T12:00:00Z')";
                duplicateTask.Parameters.AddWithValue("$id", existingTaskId);
                duplicateTask.ExecuteNonQuery();
            }
            catch (SqliteException)
            {
                taskMutationFailed = true;
                transaction.Rollback();
            }

            if (taskMutationFailed && accepted == BridgeReplayDecision.Accepted)
            {
                using var retryConnection = new SqliteConnection($"Data Source={database}");
                retryConnection.Open();
                using var retryTransaction = retryConnection.BeginTransaction(deferred: false);
                rolledBackDecision = BridgeReplayStateStore.TryAccept(retryConnection, retryTransaction, rollbackPairId, "phone_to_pc", rollbackNonce, 1, now.AddSeconds(2));
                retryTransaction.Commit();
            }
        }

        Require(rolledBackDecision == BridgeReplayDecision.Accepted,
            "bridge_replay_sqlite_atomic_rollback", "A surrounding task-write failure rolls replay state back, allowing the same request tuple to be retried.", checks);
    }

    private static void CheckBridgeInbound(string database, ConcurrentQueue<CheckResult> checks)
    {
        var store = new TaskStore(database);
        var now = new DateTimeOffset(2031, 5, 14, 23, 30, 1, TimeSpan.Zero);
        var day = new DateOnly(2031, 5, 15);
        const string zone = "Asia/Tokyo";
        var pair = new byte[16];
        var otherPair = Enumerable.Repeat((byte)1, 16).ToArray();
        static byte[] Nonce(byte value) => Enumerable.Repeat(value, 16).ToArray();
        var required = store.AddTask("Bridge required", "Work", true);
        var optional = store.AddTask("Bridge optional", "Work", false);
        store.SaveTomorrowPlan(day, [required.Id, optional.Id]);

        var missing = store.ProcessVerifiedBridgePoll(pair, 1, Nonce(1), zone, null, [], now);
        var missingAgain = store.ProcessVerifiedBridgePoll(pair, 2, Nonce(2), zone, null, [], now);
        using (var json = JsonDocument.Parse(missing.CanonicalPayload!))
        {
            var payload = json.RootElement;
            Require(missing.Decision == BridgeInboundDecision.Accepted && missing.ResponseSequence == 1 &&
                    missingAgain.ResponseSequence == 2 && payload.GetProperty("dayId").GetString() == "2031-05-15" &&
                    payload.GetProperty("manifest").ValueKind == JsonValueKind.Null &&
                    payload.GetProperty("manifestHash").ValueKind == JsonValueKind.Null &&
                    payload.GetProperty("tasks").GetArrayLength() == 0 && store.LoadFrozenManifest(day) is null &&
                    store.SearchHistory("bridge_manifest_missing").Count == 1,
                "bridge_inbound_missing_manifest", "The PC clock selects the IANA day; an unfrozen plan stays unfrozen and absence is logged once.", checks);
        }

        var frozen = store.FreezeManifest(day, zone);
        var bootstrap = store.ProcessVerifiedBridgePoll(pair, 3, Nonce(3), zone, null, [], now);
        required.IsCompleted = true;
        store.UpdateTask(required);
        store = new TaskStore(database);
        var optionalId = optional.Id.ToString(CultureInfo.InvariantCulture);
        var requiredId = required.Id.ToString(CultureInfo.InvariantCulture);
        var current = store.ProcessVerifiedBridgePoll(pair, 4, Nonce(4), zone, frozen.Hash,
            [optionalId, "not-in-manifest", requiredId], now);
        using (var first = JsonDocument.Parse(bootstrap.CanonicalPayload!))
        using (var second = JsonDocument.Parse(current.CanonicalPayload!))
        {
            var payload = second.RootElement;
            var statuses = payload.GetProperty("tasks");
            Require(bootstrap.ResponseSequence == 3 && current.ResponseSequence == 4 &&
                    first.RootElement.GetProperty("tasks").GetArrayLength() == 0 &&
                    payload.GetProperty("pcTimeUtc").GetString() == "2031-05-14T23:30:01Z" &&
                    payload.GetProperty("manifestHash").GetString() == frozen.Hash &&
                    Encoding.UTF8.GetBytes(payload.GetProperty("manifest").GetRawText()).SequenceEqual(frozen.CanonicalJsonUtf8) &&
                    statuses.GetArrayLength() == 2 && statuses[0].GetProperty("id").GetString() == optionalId &&
                    statuses[0].GetProperty("state").GetString() == "locked" &&
                    statuses[1].GetProperty("id").GetString() == requiredId &&
                    statuses[1].GetProperty("state").GetString() == "completed" &&
                    CountRows("BridgeManifestReplies") == 1,
                "bridge_inbound_poll_snapshot", "Poll reuses the frozen bytes, returns requested live states in order, and coalesces contiguous replies.", checks);
        }
        var canonicalPoll = Encoding.UTF8.GetString(current.CanonicalPayload!);
        Require(canonicalPoll.StartsWith("{\"dayId\":\"2031-05-15\",\"manifest\":{", StringComparison.Ordinal) &&
                canonicalPoll.Contains("\"zoneId\":\"Asia/Tokyo\"", StringComparison.Ordinal) &&
                !canonicalPoll.Contains("\\u", StringComparison.Ordinal) &&
                canonicalPoll == JsonDocument.Parse(canonicalPoll).RootElement.GetRawText(),
            "bridge_inbound_canonical_json", "The response uses sorted envelope keys and UTF-8 JSON without the default escaped Unicode.", checks);

        var duplicate = store.ProcessVerifiedBridgePoll(pair, 5, Nonce(4), zone, frozen.Hash, [], now);
        var stale = store.ProcessVerifiedBridgeAck(pair, 4, Nonce(5), frozen.Hash, 3, now);
        var missingAck = store.ProcessVerifiedBridgeAck(pair, 5, Nonce(5), frozen.Hash, 2, now);
        var badHash = store.ProcessVerifiedBridgeAck(pair, 5, Nonce(5), new string('A', 43), 3, now);
        var otherPairAck = store.ProcessVerifiedBridgeAck(otherPair, 5, Nonce(5), frozen.Hash, 3, now);
        Require(duplicate.Decision == BridgeInboundDecision.ReplayDetected && stale == BridgeInboundDecision.StaleSequence &&
                missingAck == BridgeInboundDecision.ManifestMismatch && badHash == BridgeInboundDecision.ManifestMismatch &&
                otherPairAck == BridgeInboundDecision.ManifestMismatch && CountRows("BridgeCommitmentReceipts") == 0,
            "bridge_inbound_ack_rejections", "Replay, stale, missing-manifest, wrong-hash, and other-generation acknowledgements write no receipt.", checks);

        Execute("CREATE TRIGGER RejectBridgeReceipt BEFORE INSERT ON BridgeCommitmentReceipts BEGIN SELECT RAISE(ABORT, 'Smoke receipt failure'); END;");
        var failed = false;
        try { store.ProcessVerifiedBridgeAck(pair, 5, Nonce(5), frozen.Hash, 3, now); }
        catch (SqliteException) { failed = true; }
        Execute("DROP TRIGGER RejectBridgeReceipt");
        store = new TaskStore(database);
        var ack = store.ProcessVerifiedBridgeAck(pair, 5, Nonce(5), frozen.Hash, 3, now);
        var repeatedAck = store.ProcessVerifiedBridgeAck(pair, 6, Nonce(6), frozen.Hash, 4, now);
        var replayedAck = store.ProcessVerifiedBridgeAck(pair, 7, Nonce(6), frozen.Hash, 4, now);
        Require(failed && ack == BridgeInboundDecision.Accepted && repeatedAck == BridgeInboundDecision.Accepted &&
                replayedAck == BridgeInboundDecision.ReplayDetected && CountRows("BridgeCommitmentReceipts") == 1,
            "bridge_inbound_ack_atomic", "A write failure rolls replay back; a retry survives reopen and later acknowledgements do not duplicate the receipt.", checks);

        var gap = store.ProcessVerifiedBridgePoll(pair, 7, Nonce(7), zone, null, [], now.AddDays(1));
        var afterGap = store.ProcessVerifiedBridgePoll(pair, 8, Nonce(8), zone, frozen.Hash, [], now);
        var gapAck = store.ProcessVerifiedBridgeAck(pair, 9, Nonce(9), frozen.Hash, gap.ResponseSequence, now);
        var afterGapAck = store.ProcessVerifiedBridgeAck(pair, 9, Nonce(9), frozen.Hash, afterGap.ResponseSequence, now);
        Require(gap.ResponseSequence == 5 && afterGap.ResponseSequence == 6 && CountRows("BridgeManifestReplies") == 2 &&
                gapAck == BridgeInboundDecision.ManifestMismatch && afterGapAck == BridgeInboundDecision.Accepted,
            "bridge_inbound_reply_ranges", "A missing-manifest response between two manifest-bearing replies is never acknowledgeable.", checks);

        Execute("CREATE TRIGGER RejectBridgeReply BEFORE UPDATE ON BridgeManifestReplies BEGIN SELECT RAISE(ABORT, 'Smoke reply failure'); END;");
        failed = false;
        try { store.ProcessVerifiedBridgePoll(pair, 10, Nonce(10), zone, frozen.Hash, [], now); }
        catch (SqliteException) { failed = true; }
        Execute("DROP TRIGGER RejectBridgeReply");
        var retry = new TaskStore(database).ProcessVerifiedBridgePoll(pair, 10, Nonce(10), zone, frozen.Hash, [], now);
        Require(failed && retry.Decision == BridgeInboundDecision.Accepted && retry.ResponseSequence == 7 &&
                CountRows("BridgeManifestReplies") == 2,
            "bridge_inbound_poll_atomic", "A failed poll record write rolls back both inbound replay and the outbound response sequence.", checks);

        store.DeleteTask(optional);
        var deletedTaskPollFailed = false;
        try { store.ProcessVerifiedBridgePoll(pair, 11, Nonce(11), zone, frozen.Hash, [optionalId], now); }
        catch (InvalidDataException) { deletedTaskPollFailed = true; }
        var deletedTaskRetryFailed = false;
        try { store.ProcessVerifiedBridgePoll(pair, 11, Nonce(11), zone, frozen.Hash, [optionalId], now); }
        catch (InvalidDataException) { deletedTaskRetryFailed = true; }
        var afterDeletedTask = store.ProcessVerifiedBridgePoll(pair, 12, Nonce(12), zone, frozen.Hash, [requiredId], now);
        using (var json = JsonDocument.Parse(afterDeletedTask.CanonicalPayload!))
        {
            var statuses = json.RootElement.GetProperty("tasks");
            Require(deletedTaskPollFailed && deletedTaskRetryFailed &&
                    afterDeletedTask.Decision == BridgeInboundDecision.Accepted && afterDeletedTask.ResponseSequence == 8 &&
                    statuses.GetArrayLength() == 1 && statuses[0].GetProperty("id").GetString() == requiredId &&
                    statuses[0].GetProperty("state").GetString() == "completed" &&
                    CountRows("BridgeManifestReplies") == 2,
                "bridge_inbound_deleted_manifest_task", "A deleted frozen task fails closed; the request tuple rolls back and the next valid poll uses the unconsumed response sequence.", checks);
        }

        var rangePair = Enumerable.Repeat((byte)0x7A, 16).ToArray();
        var rangeStore = new TaskStore(database);
        static byte[] RangeNonce(ulong sequence)
        {
            var value = new byte[16];
            BinaryPrimitives.WriteUInt64BigEndian(value.AsSpan(8), sequence);
            value[0] = 0x7A;
            return value;
        }
        for (var index = 0; index < 128; index++)
        {
            var baseSequence = (ulong)(index * 2 + 1);
            var present = rangeStore.ProcessVerifiedBridgePoll(rangePair, baseSequence, RangeNonce(baseSequence),
                zone, null, [], now);
            var absent = rangeStore.ProcessVerifiedBridgePoll(rangePair, baseSequence + 1, RangeNonce(baseSequence + 1),
                zone, null, [], now.AddDays(1));
            if (present.Decision != BridgeInboundDecision.Accepted || absent.Decision != BridgeInboundDecision.Accepted)
                throw new InvalidOperationException("The reply range smoke fixture could not create separated acknowledgement ranges.");
        }
        var capped = false;
        try { rangeStore.ProcessVerifiedBridgePoll(rangePair, 257, RangeNonce(257), zone, null, [], now); }
        catch (InvalidOperationException) { capped = true; }
        Execute("DELETE FROM BridgeManifestReplies WHERE PairId = X'7A7A7A7A7A7A7A7A7A7A7A7A7A7A7A7A' AND FirstSequence = X'0000000000000001'");
        var rangeRetry = rangeStore.ProcessVerifiedBridgePoll(rangePair, 257, RangeNonce(257), zone, null, [], now);
        Require(capped && rangeRetry.Decision == BridgeInboundDecision.Accepted && rangeRetry.ResponseSequence == 257 &&
                CountRowsForPair(rangePair) == 128,
            "bridge_reply_range_limit", "At the range cap the reply fails closed without eviction; freeing a range lets the rolled back request retry.", checks);

        long CountRows(string table) => Execute($"SELECT COUNT(*) FROM {table}") is long count ? count : -1;

        long CountRowsForPair(byte[] pairId)
        {
            using var connection = new SqliteConnection(new SqliteConnectionStringBuilder { DataSource = database }.ToString());
            connection.Open();
            using var command = connection.CreateCommand();
            command.CommandText = "SELECT COUNT(*) FROM BridgeManifestReplies WHERE PairId = $pair";
            command.Parameters.Add("$pair", SqliteType.Blob).Value = pairId;
            return Convert.ToInt64(command.ExecuteScalar(), CultureInfo.InvariantCulture);
        }

        object? Execute(string sql)
        {
            using var connection = new SqliteConnection(new SqliteConnectionStringBuilder { DataSource = database }.ToString());
            connection.Open();
            using var command = connection.CreateCommand();
            command.CommandText = sql;
            return command.ExecuteScalar();
        }
    }

    private static void CheckLegacyFrozenPlanCompatibility(string folder, ConcurrentQueue<CheckResult> checks)
    {
        var database = Path.Combine(folder, "legacy-frozen-plan.db");
        var day = new DateOnly(2031, 5, 20);
        using (var connection = new SqliteConnection($"Data Source={database}"))
        {
            connection.Open();
            using var command = connection.CreateCommand();
            command.CommandText = """
                CREATE TABLE Tasks (Id INTEGER PRIMARY KEY, Title TEXT NOT NULL, Category TEXT NOT NULL, IsRequired INTEGER NOT NULL, IsCompleted INTEGER NOT NULL, CreatedAt TEXT NOT NULL, CompletedAt TEXT NULL, ParentTaskId INTEGER NULL REFERENCES Tasks(Id) ON DELETE CASCADE);
                CREATE TABLE DailyPlans (Day TEXT PRIMARY KEY, IsFrozen INTEGER NOT NULL DEFAULT 0, UpdatedAt TEXT NOT NULL);
                CREATE TABLE PlanItems (Day TEXT NOT NULL, TaskId INTEGER NOT NULL, PRIMARY KEY (Day, TaskId), FOREIGN KEY (Day) REFERENCES DailyPlans(Day) ON DELETE CASCADE, FOREIGN KEY (TaskId) REFERENCES Tasks(Id) ON DELETE CASCADE);
                INSERT INTO Tasks (Id, Title, Category, IsRequired, IsCompleted, CreatedAt) VALUES (41, 'Legacy planned task', 'Work', 1, 0, '2031-05-19T12:00:00Z');
                INSERT INTO Tasks (Id, Title, Category, IsRequired, IsCompleted, CreatedAt) VALUES (42, 'Replacement candidate', 'Personal', 1, 0, '2031-05-19T13:00:00Z');
                INSERT INTO DailyPlans (Day, IsFrozen, UpdatedAt) VALUES ('2031-05-20', 1, '2031-05-19T14:00:00Z');
                INSERT INTO PlanItems (Day, TaskId) VALUES ('2031-05-20', 41);
                """;
            command.ExecuteNonQuery();
        }

        var store = new TaskStore(database);
        var openedPlan = store.LoadTomorrowPlan(day);
        Require(openedPlan.IsFrozen && openedPlan.IsLegacyFrozen && !openedPlan.HasFrozenManifest && openedPlan.TaskIds.SetEquals([41]),
            "legacy_frozen_plan_detected", "Opening a pre-manifest frozen database preserves its frozen state and selected task IDs without inventing a snapshot.", checks);

        store.SaveTomorrowPlan(day, [42]);
        var afterSave = store.LoadTomorrowPlan(day);
        var freezeRejected = false;
        try { store.FreezeManifest(day, "UTC", [42]); }
        catch (InvalidDataException) { freezeRejected = true; }
        var afterFreeze = store.LoadTomorrowPlan(day);
        Require(freezeRejected && afterSave.IsFrozen && afterSave.TaskIds.SetEquals([41]) &&
                afterFreeze.IsFrozen && afterFreeze.IsLegacyFrozen && afterFreeze.TaskIds.SetEquals([41]) &&
                store.LoadFrozenManifest(day) is null,
            "legacy_frozen_plan_fail_closed", "Save and re-freeze attempts cannot rewrite a legacy frozen plan or fabricate a sync manifest.", checks);
    }

    private static T Element<T>(FrameworkElement window, string name) where T : FrameworkElement
        => window.FindName(name) as T ?? throw new InvalidOperationException($"Missing WPF element: {name}.");

    private static void Require(bool condition, string name, string detail, ConcurrentQueue<CheckResult> checks)
    {
        checks.Enqueue(new CheckResult(name, condition, detail));
        if (!condition)
        {
            throw new InvalidOperationException($"{name}: {detail}");
        }
    }

    private static bool WriteReport(
        string outputPath, DateTimeOffset startedAt, ConcurrentQueue<CheckResult> checks, bool passed)
    {
        try
        {
            var fullPath = Path.GetFullPath(outputPath);
            Directory.CreateDirectory(Path.GetDirectoryName(fullPath)!);
            var report = new
            {
                test = "windows-wpf-runtime-smoke",
                result = passed ? "passed" : "failed",
                startedAtUtc = startedAt,
                completedAtUtc = DateTimeOffset.UtcNow,
                runtimeVersion = Environment.Version.ToString(),
                operatingSystem = Environment.OSVersion.VersionString,
                checks = checks.ToArray()
            };
            File.WriteAllText(fullPath, JsonSerializer.Serialize(report, new JsonSerializerOptions
            {
                WriteIndented = true,
                PropertyNamingPolicy = JsonNamingPolicy.CamelCase
            }));
            Trace.WriteLine($"WPF runtime smoke {(passed ? "passed" : "failed")}; report: {fullPath}");
            return true;
        }
        catch (Exception ex)
        {
            Trace.TraceError("Could not save WPF smoke report: {0}", ex);
            return false;
        }
    }

    private sealed record CheckResult(string Name, bool Passed, string Detail);
}
