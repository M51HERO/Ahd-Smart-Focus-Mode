using System.Diagnostics;
using System.IO;
using System.Net;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using QRCoder;
using Controls = System.Windows.Controls;

namespace Covenant;

internal sealed class PairingWindow : Window
{
    private readonly BridgeRuntimeService _bridge;
    private readonly Controls.ComboBox _addresses = new() { Margin = new Thickness(0, 10, 0, 10), MinHeight = 30 };
    private readonly Controls.Button _generate = new() { Padding = new Thickness(12, 6, 12, 6) };
    private readonly Controls.Image _qr = new() { Width = 280, Height = 280, Visibility = Visibility.Collapsed };
    private readonly TextBlock _status = new() { TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 12, 0, 0) };
    private readonly DispatcherTimer _timer = new() { Interval = TimeSpan.FromSeconds(1) };
    private readonly CancellationTokenSource _closeToken = new();
    private PairingInvitation? _invitation;
    private string? _previousPairId;
    private bool _closed;

    internal PairingWindow(BridgeRuntimeService bridge)
    {
        _bridge = bridge;
        SetResourceReference(StyleProperty, "PageWindow");
        _generate.SetResourceReference(StyleProperty, "Primary");
        Title = AppLocalization.PairPhone;
        Width = 480;
        SizeToContent = System.Windows.SizeToContent.Height;
        ResizeMode = System.Windows.ResizeMode.NoResize;
        WindowStartupLocation = WindowStartupLocation.CenterOwner;
        AppLocalization.ApplyTo(this);
        var panel = new StackPanel { Margin = new Thickness(20) };
        panel.Children.Add(new TextBlock { Text = AppLocalization.PairingInstructions, TextWrapping = TextWrapping.Wrap });
        panel.Children.Add(_addresses);
        panel.Children.Add(_generate);
        panel.Children.Add(_qr);
        panel.Children.Add(_status);
        Content = panel;
        _addresses.ItemsSource = BridgeRuntimeService.LocalAddresses();
        _addresses.FlowDirection = System.Windows.FlowDirection.LeftToRight;
        _addresses.SelectedItem = _bridge.Address;
        if (_addresses.SelectedIndex == -1 && _addresses.Items.Count > 0) _addresses.SelectedIndex = 0;
        _generate.Content = AppLocalization.ShowPairingCode;
        _generate.IsEnabled = _addresses.Items.Count > 0;
        _generate.Click += Generate_Click;
        if (_addresses.Items.Count == 0) _status.Text = AppLocalization.NoPairingAddresses;
        RenderOptions.SetBitmapScalingMode(_qr, BitmapScalingMode.NearestNeighbor);
        _qr.FlowDirection = System.Windows.FlowDirection.LeftToRight;
        _timer.Tick += (_, _) => UpdateInvitation();
        Closed += (_, _) =>
        {
            _closed = true;
            _closeToken.Cancel();
            ClearInvitation();
        };
    }

    private async void Generate_Click(object sender, RoutedEventArgs e)
    {
        if (_addresses.SelectedItem is not IPAddress address) return;
        ClearInvitation();
        _generate.IsEnabled = false;
        _addresses.IsEnabled = false;
        _status.Text = AppLocalization.PairingStarting;
        try
        {
            _previousPairId = _bridge.ActivePairId;
            var invitation = await _bridge.CreateInvitationAsync(address, _closeToken.Token);
            if (_closed)
            {
                invitation.Cancel();
                return;
            }
            _invitation = invitation;
            using var generator = new QRCodeGenerator();
            using var data = generator.CreateQrCode(invitation.QrPayload, QRCodeGenerator.ECCLevel.M);
            using var png = new PngByteQRCode(data);
            using var stream = new MemoryStream(png.GetGraphic(6));
            var image = new BitmapImage();
            image.BeginInit();
            image.CacheOption = BitmapCacheOption.OnLoad;
            image.StreamSource = stream;
            image.EndInit();
            image.Freeze();
            _qr.Source = image;
            _qr.Visibility = Visibility.Visible;
            UpdateInvitation();
            _timer.Start();
        }
        catch (OperationCanceledException) when (_closed) { }
        catch (Exception error)
        {
            ClearInvitation();
            Trace.TraceWarning("Could not open Covenant pairing ({0}).", error.GetType().Name);
            if (!_closed) _status.Text = AppLocalization.PairingUnavailable;
        }
        finally
        {
            if (!_closed)
            {
                _generate.IsEnabled = true;
                _addresses.IsEnabled = true;
            }
        }
    }

    private void UpdateInvitation()
    {
        if (_invitation is null) return;
        if (_bridge.ActivePairId is { } active && active != _previousPairId)
        {
            ClearInvitation();
            _status.Text = AppLocalization.PhonePaired;
            return;
        }
        if (DateTimeOffset.UtcNow >= _invitation.ExpiresAt)
        {
            ClearInvitation();
            _status.Text = AppLocalization.PairingExpired;
            return;
        }
        var remaining = _invitation.ExpiresAt - DateTimeOffset.UtcNow;
        _status.Text = string.Format(AppLocalization.PairingRemaining, Math.Max(0, (int)Math.Ceiling(remaining.TotalSeconds)));
    }

    private void ClearInvitation()
    {
        _timer.Stop();
        _invitation?.Cancel();
        _invitation = null;
        _qr.Source = null;
        _qr.Visibility = Visibility.Collapsed;
    }
}
