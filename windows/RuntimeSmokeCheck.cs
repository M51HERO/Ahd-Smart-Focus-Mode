using System.Collections.Concurrent;
using System.Diagnostics;
using System.IO;
using System.Text.Json;
using System.Windows;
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

            await CheckWindowAsync(application, "ar", "العهد", System.Windows.FlowDirection.RightToLeft, checks);
            AppLocalization.SetLanguage("en");
            await CheckWindowAsync(application, "en", "The Covenant", System.Windows.FlowDirection.LeftToRight, checks);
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

    private static async Task CheckWindowAsync(
        App application, string language, string title, System.Windows.FlowDirection direction,
        ConcurrentQueue<CheckResult> checks)
    {
        var loaded = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
        var rendered = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
        var window = new MainWindow();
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
                    Element<Controls.TextBlock>(window, "ReachabilityHeadingText").Text == AppLocalization.ReachabilityHeading,
                $"{language}_localized_content", "The main description and section heading are localized.", checks);
            Require(Element<Controls.Button>(window, "RefreshButton").Content?.ToString() == AppLocalization.Refresh &&
                    Element<Controls.Button>(window, "StartButton").Content?.ToString() == AppLocalization.StartListener &&
                    Element<Controls.Button>(window, "StopButton").Content?.ToString() == AppLocalization.StopListener,
                $"{language}_localized_actions", "The main action buttons are present and localized.", checks);
            Require(!Element<Controls.Button>(window, "StopButton").IsEnabled &&
                    !string.IsNullOrWhiteSpace(Element<Controls.TextBlock>(window, "StatusText").Text) &&
                    Element<Controls.ComboBox>(window, "InterfaceSelector").IsLoaded,
                $"{language}_initial_state", "The interface selector and initial listener state are loaded.", checks);
        }
        finally
        {
            window.Close();
        }
    }

    private static T Element<T>(MainWindow window, string name) where T : FrameworkElement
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
