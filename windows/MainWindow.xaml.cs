using System.Diagnostics;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Text;
using System.Windows;

namespace Covenant;

public partial class MainWindow : Window
{
    private const int DiagnosticPort = 55381;
    private static readonly byte[] ProbeResponse = Encoding.ASCII.GetBytes(
        "HTTP/1.1 200 OK\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: 5\r\nConnection: close\r\n\r\nM0-OK");

    private TcpListener? _listener;
    private CancellationTokenSource? _listenerCancellation;
    private bool _isClosing;

    public MainWindow()
    {
        InitializeComponent();
        ApplyLocalization();
    }

    private void ApplyLocalization()
    {
        Title = AppLocalization.WindowTitle;
        AppLocalization.ApplyTo(this);
        ProductNameText.Text = AppLocalization.ProductName;
        DescriptionText.Text = AppLocalization.Description;
        ReachabilityHeadingText.Text = AppLocalization.ReachabilityHeading;
        ReachabilityDescriptionText.Text = AppLocalization.ReachabilityDescription;
        RefreshButton.Content = AppLocalization.Refresh;
        StartButton.Content = AppLocalization.StartListener;
        StopButton.Content = AppLocalization.StopListener;
        RecordHeadingText.Text = AppLocalization.RecordHeading;
        RecordWindowsText.Text = $"• {AppLocalization.RecordWindows}";
        RecordFirewallText.Text = $"• {AppLocalization.RecordFirewall}";
        RecordHostText.Text = $"• {AppLocalization.RecordHost}";
        RecordEventsText.Text = $"• {AppLocalization.RecordEvents}";
        StatusText.Text = AppLocalization.ListenerStopped;
    }

    private void SetStatus(string status)
    {
        StatusText.Text = status;
        if (System.Windows.Application.Current is App app)
        {
            app.UpdateTrayStatus(status);
        }
    }

    private void Window_Loaded(object sender, RoutedEventArgs e)
    {
        RefreshInterfaces();
    }

    private void RefreshInterfaces_Click(object sender, RoutedEventArgs e)
    {
        if (_listener is not null)
        {
            SetStatus("Stop the test listener before changing interfaces.");
            return;
        }

        RefreshInterfaces();
    }

    private void RefreshInterfaces()
    {
        try
        {
            var options = GetPrivateLanInterfaces();
            InterfaceSelector.ItemsSource = options;
            InterfaceSelector.SelectedIndex = options.Count > 0 ? 0 : -1;
            StartButton.IsEnabled = options.Count > 0;
            SetStatus(options.Count > 0
                ? $"Found {options.Count} active Wi-Fi/Ethernet private IPv4 address(es). Start only while the selected Windows profile is Private."
                : "No active Wi-Fi/Ethernet interface with a private IPv4 address was found. Connect to the intended LAN and refresh.");
        }
        catch (Exception ex)
        {
            InterfaceSelector.ItemsSource = null;
            StartButton.IsEnabled = false;
            SetStatus($"Could not read network interfaces: {ex.Message}");
        }
    }

    private static List<LanInterfaceOption> GetPrivateLanInterfaces()
    {
        var result = new List<LanInterfaceOption>();
        foreach (var adapter in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (adapter.OperationalStatus != OperationalStatus.Up ||
                adapter.NetworkInterfaceType is not (NetworkInterfaceType.Ethernet or NetworkInterfaceType.Wireless80211))
            {
                continue;
            }

            try
            {
                var properties = adapter.GetIPProperties();
                var ipv4Properties = properties?.GetIPv4Properties();
                if (properties is null || ipv4Properties is null || ipv4Properties.Index <= 0 ||
                    properties.UnicastAddresses is not { } unicastAddresses)
                {
                    continue;
                }

                foreach (var unicastAddress in unicastAddresses)
                {
                    var address = unicastAddress?.Address;
                    if (address is null || address.AddressFamily != AddressFamily.InterNetwork || !IsPrivateLanAddress(address))
                    {
                        continue;
                    }

                    result.Add(new LanInterfaceOption(adapter.Name, adapter.Description, ipv4Properties.Index, address));
                }
            }
            catch (NetworkInformationException)
            {
                // Interfaces without readable IPv4 properties are not eligible for this probe.
            }
            catch (PlatformNotSupportedException)
            {
                // Interfaces without IPv4 support are not eligible for this probe.
            }
            catch (InvalidOperationException)
            {
                // A network adapter may disappear while its properties are being read.
            }
            catch (NotSupportedException)
            {
                // Some virtual or driver-managed adapters do not expose standard IPv4 properties.
            }
        }

        return result
            .DistinctBy(option => option.Address)
            .OrderBy(option => option.DisplayName, StringComparer.CurrentCultureIgnoreCase)
            .ThenBy(option => option.Address.ToString(), StringComparer.Ordinal)
            .ToList();
    }

    private static bool IsPrivateLanAddress(IPAddress address)
    {
        if (IPAddress.IsLoopback(address))
        {
            return false;
        }

        var bytes = address.GetAddressBytes();
        return bytes.Length == 4 &&
               (bytes[0] == 10 ||
                (bytes[0] == 172 && bytes[1] is >= 16 and <= 31) ||
                (bytes[0] == 192 && bytes[1] == 168));
    }

    private async void StartListener_Click(object sender, RoutedEventArgs e)
    {
        if (_listener is not null)
        {
            SetStatus("The diagnostic listener is already running.");
            return;
        }

        if (InterfaceSelector.SelectedItem is not LanInterfaceOption selected)
        {
            SetStatus("Select an active private LAN IPv4 interface first.");
            return;
        }

        StartButton.IsEnabled = false;
        SetStatus($"Checking the Windows network profile for {selected.Address}…");
        try
        {
            selected = FindCurrentInterface(selected)
                ?? throw new InvalidOperationException("The selected address is no longer assigned to an active Wi-Fi/Ethernet interface. Refresh the interface list.");

            var profile = await GetNetworkProfileAsync(selected.InterfaceIndex);
            if (!string.Equals(profile, "Private", StringComparison.OrdinalIgnoreCase))
            {
                throw new InvalidOperationException(
                    $"The selected interface is classified as '{profile}'. Set its Windows network profile to Private before starting the listener.");
            }

            if (_isClosing)
            {
                return;
            }

            selected = FindCurrentInterface(selected)
                ?? throw new InvalidOperationException("The selected address changed while the network profile was checked. Refresh the interface list and try again.");

            var listener = new TcpListener(selected.Address, DiagnosticPort);
            listener.Start();
            var cancellation = new CancellationTokenSource();
            _listener = listener;
            _listenerCancellation = cancellation;
            StopButton.IsEnabled = true;
            EndpointText.Text = $"Test endpoint: http://{selected.Address}:{DiagnosticPort}/";
            SetStatus("Listening on the selected private IPv4 address only. Add the Private + LocalSubnet firewall rule, then open the endpoint from the phone.");
            _ = RunListenerAsync(listener, cancellation);
        }
        catch (SocketException ex)
        {
            SetStatus(ex.SocketErrorCode == SocketError.AddressAlreadyInUse
                ? $"TCP port {DiagnosticPort} is already in use. Stop the other listener and try again."
                : $"Could not bind TCP port {DiagnosticPort} to {selected.Address}: {ex.Message}");
        }
        catch (Exception ex)
        {
            SetStatus($"Listener was not started: {ex.Message}");
        }
        finally
        {
            if (_listener is null && !_isClosing)
            {
                StartButton.IsEnabled = InterfaceSelector.Items.Count > 0;
            }
        }
    }

    private void StopListener_Click(object sender, RoutedEventArgs e)
    {
        StopListener("Test listener stopped.");
    }

    private void Window_Closing(object? sender, System.ComponentModel.CancelEventArgs e)
    {
        _isClosing = true;
        StopListener("Test listener stopped because the window is closing.");
    }

    private void StopListener(string status)
    {
        var listener = _listener;
        var cancellation = _listenerCancellation;
        _listener = null;
        _listenerCancellation = null;
        cancellation?.Cancel();
        listener?.Stop();

        StartButton.IsEnabled = InterfaceSelector.Items.Count > 0;
        StopButton.IsEnabled = false;
        EndpointText.Text = string.Empty;
        SetStatus(status);
    }

    private static LanInterfaceOption? FindCurrentInterface(LanInterfaceOption selected)
    {
        return GetPrivateLanInterfaces().FirstOrDefault(option =>
            option.InterfaceIndex == selected.InterfaceIndex && option.Address.Equals(selected.Address));
    }

    private async Task RunListenerAsync(TcpListener listener, CancellationTokenSource cancellation)
    {
        var token = cancellation.Token;
        string? failure = null;
        try
        {
            while (!token.IsCancellationRequested)
            {
                using var client = await listener.AcceptTcpClientAsync(token);
                using var stream = client.GetStream();
                await stream.WriteAsync(ProbeResponse.AsMemory(), token);
                SetStatus("A LAN client reached the probe; the HTTP response body was M0-OK.");
            }
        }
        catch (OperationCanceledException) when (token.IsCancellationRequested)
        {
        }
        catch (SocketException) when (token.IsCancellationRequested)
        {
        }
        catch (ObjectDisposedException) when (token.IsCancellationRequested)
        {
        }
        catch (Exception ex)
        {
            failure = $"Listener stopped after a network error: {ex.Message}";
        }
        finally
        {
            listener.Stop();
            if (ReferenceEquals(_listener, listener))
            {
                _listener = null;
                if (ReferenceEquals(_listenerCancellation, cancellation))
                {
                    _listenerCancellation = null;
                }

                StartButton.IsEnabled = InterfaceSelector.Items.Count > 0;
                StopButton.IsEnabled = false;
                EndpointText.Text = string.Empty;
                SetStatus(failure ?? AppLocalization.ListenerStopped);
            }

            cancellation.Dispose();
        }
    }

    private static async Task<string> GetNetworkProfileAsync(int interfaceIndex)
    {
        var startInfo = new ProcessStartInfo("powershell.exe")
        {
            UseShellExecute = false,
            CreateNoWindow = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true
        };
        startInfo.ArgumentList.Add("-NoLogo");
        startInfo.ArgumentList.Add("-NoProfile");
        startInfo.ArgumentList.Add("-NonInteractive");
        startInfo.ArgumentList.Add("-Command");
        startInfo.ArgumentList.Add(
            $"$ErrorActionPreference = 'Stop'; (Get-NetConnectionProfile -InterfaceIndex {interfaceIndex} -ErrorAction Stop | Select-Object -First 1).NetworkCategory");

        using var process = Process.Start(startInfo)
            ?? throw new InvalidOperationException("Could not start Windows PowerShell to verify the network profile.");
        var outputTask = process.StandardOutput.ReadToEndAsync();
        var errorTask = process.StandardError.ReadToEndAsync();
        using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(8));
        try
        {
            await process.WaitForExitAsync(timeout.Token);
        }
        catch (OperationCanceledException)
        {
            try
            {
                process.Kill(entireProcessTree: true);
            }
            catch (InvalidOperationException)
            {
            }

            throw new TimeoutException("Timed out while checking the Windows network profile.");
        }

        var output = (await outputTask).Trim();
        var error = (await errorTask).Trim();
        if (process.ExitCode != 0 || string.IsNullOrWhiteSpace(output))
        {
            throw new InvalidOperationException(
                string.IsNullOrWhiteSpace(error)
                    ? "Windows did not return a network profile for this interface."
                    : $"Could not read the Windows network profile: {error}");
        }

        return output;
    }

    private sealed record LanInterfaceOption(string Name, string Description, int InterfaceIndex, IPAddress Address)
    {
        public string DisplayName => $"{Name} — {Address}";
        public string Label => string.IsNullOrWhiteSpace(Description) || Description == Name
            ? DisplayName
            : $"{DisplayName} ({Description})";
    }
}
