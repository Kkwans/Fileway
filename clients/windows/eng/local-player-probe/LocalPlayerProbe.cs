using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Text.Json;
using Fileway.App.MediaSurfaces;
using Fileway.Core.Contracts;
using Fileway.Core.Integration;
using Fileway.Playback;
using Fileway.Playback.Contracts;
using Microsoft.UI.Dispatching;
using Microsoft.UI.Windowing;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation.Peers;
using Microsoft.UI.Xaml.Automation.Provider;
using Microsoft.UI.Xaml.Controls;
using Windows.Graphics;

namespace Fileway.App;

public partial class App
{
    private sealed class ProbeLeaseRejection : IResourceLeaseProvider
    {
        public Task<IResourceLease> AcquireAsync(RemoteResourceRef resource, CancellationToken cancellationToken) =>
            throw new InvalidOperationException("The local playback probe cannot obtain a remote lease.");
    }

    private sealed class ProbeSurfaceCapture(DispatcherQueue queue) : IPlaybackSurfaceFactory
    {
        private readonly PlaybackWindowFactory _inner = new(queue);
        internal PlayerWindow? Current { get; private set; }
        public async Task<IPlaybackSurface> CreateAsync(IPlaybackSession session, CancellationToken cancellationToken)
        {
            var surface = await _inner.CreateAsync(session, cancellationToken);
            Current = (PlayerWindow)surface;
            return surface;
        }
    }

    private sealed class ProbeManifest
    {
        public ProbeManifest() { }
        public int SchemaVersion { get; set; }
        public string? FixtureId { get; set; }
        public int FrameCount { get; set; }
        public int FramesPerSecond { get; set; }
        public long ByteLength { get; set; }
        public string? Sha256 { get; set; }
    }

    private sealed record ProbeObservation(string Check, double ElapsedMs, object? Detail);
    private const string PlayerProbeAviSha = "6549098053B18F0B25D8AAD3119B37464F3E955CC1B12C553671555BBCC4593E";
    private const string PlayerProbeFixtureName = "fixture.avi";
    private const string PlayerProbeSrt = "1\n00:00:09,000 --> 00:00:12,000\nFileway synthetic cue one\n\n2\n00:00:44,000 --> 00:00:48,000\nFileway synthetic cue two\n";
    private static readonly JsonSerializerOptions PlayerProbeJson = new() { WriteIndented = true };
    private static readonly JsonSerializerOptions PlayerProbeInputJson = new() { PropertyNameCaseInsensitive = true };

    [DllImport("user32.dll", SetLastError = true)]
    private static extern nint GetThreadDesktop(uint threadId);
    [DllImport("user32.dll", SetLastError = true)]
    private static extern nint OpenInputDesktop(uint flags, [MarshalAs(UnmanagedType.Bool)] bool inherit, uint access);
    [DllImport("user32.dll", SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool CloseDesktop(nint desktop);
    [DllImport("kernel32.dll")]
    private static extern uint GetCurrentThreadId();
    [DllImport("user32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool GetUserObjectInformationW(nint handle, int index, [Out] char[] text, uint bytes, out uint needed);
    [DllImport("user32.dll", SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool IsWindow(nint window);
    [DllImport("user32.dll", SetLastError = true)]
    private static extern uint GetWindowThreadProcessId(nint handle, out uint processId);

    private static void RequirePlayerProbe(bool condition, string check)
    {
        if (!condition) throw new InvalidOperationException(check);
    }

    private static string RequirePlayerProbeDesktop()
    {
        var chars = new char[256];
        var handle = GetThreadDesktop(GetCurrentThreadId());
        RequirePlayerProbe(GetUserObjectInformationW(handle, 2, chars, 512, out _), "desktop-query");
        var desktop = new string(chars).TrimEnd('\0');
        var root = Environment.GetEnvironmentVariable("FILEWAY_PLAYER_PROBE_ROOT");
        RequirePlayerProbe(desktop.StartsWith("FwLocalPlayerProbe_", StringComparison.Ordinal) &&
            desktop == Environment.GetEnvironmentVariable("FILEWAY_PLAYER_PROBE_DESKTOP") &&
            !string.IsNullOrEmpty(root) && DataDirectory() == Path.Combine(root, "data"), "desktop-isolation");
        // Refuse if the assigned desktop itself became the input desktop.
        var active = OpenInputDesktop(0, false, 0x1);
        if (active != 0)
        {
            try
            {
                Array.Clear(chars);
                RequirePlayerProbe(GetUserObjectInformationW(active, 2, chars, 512, out _) &&
                    new string(chars).TrimEnd('\0') != desktop, "not-the-input-desktop");
            }
            finally { _ = CloseDesktop(active); }
        }
        return root!;
    }

    private static bool ProbeOwned(nint handle)
    {
        _ = GetWindowThreadProcessId(handle, out var pid);
        return pid == Environment.ProcessId;
    }

    private static async Task WaitPlayerProbeAsync(Func<bool> predicate, string check, CancellationToken token, int timeout = 5000)
    {
        var started = Stopwatch.GetTimestamp();
        do
        {
            token.ThrowIfCancellationRequested();
            if (predicate()) return;
            await Task.Delay(16, token);
        } while (Stopwatch.GetElapsedTime(started).TotalMilliseconds < timeout);
        throw new TimeoutException(check);
    }

    private static T ProbeElement<T>(FrameworkElement parent, string name) where T : FrameworkElement =>
        parent.FindName(name) as T ?? throw new InvalidOperationException("element:" + name);

    private static bool ProbeInvoke(Button button)
    {
        if (!button.IsEnabled || button.Visibility != Visibility.Visible) return false;
        var peer = FrameworkElementAutomationPeer.FromElement(button) ?? FrameworkElementAutomationPeer.CreatePeerForElement(button);
        if (peer?.GetPattern(PatternInterface.Invoke) is not IInvokeProvider invoke) return false;
        invoke.Invoke();
        return true;
    }

    private static bool ProbeRange(Slider slider, double value)
    {
        var peer = FrameworkElementAutomationPeer.FromElement(slider) ?? FrameworkElementAutomationPeer.CreatePeerForElement(slider);
        if (peer?.GetPattern(PatternInterface.RangeValue) is not IRangeValueProvider range || range.IsReadOnly ||
            value < range.Minimum || value > range.Maximum) return false;
        range.SetValue(value);
        return true;
    }

    private static bool ProbeSameRect(NativePlayerOverlay.Rect first, NativePlayerOverlay.Rect second) =>
        Math.Abs(first.Left - second.Left) <= 1 && Math.Abs(first.Top - second.Top) <= 1 &&
        Math.Abs(first.Right - second.Right) <= 1 && Math.Abs(first.Bottom - second.Bottom) <= 1;

    private static bool ProbeAligned(nint owner, nint child, nint hud, out int delta, out int width, out int height)
    {
        delta = width = height = 0;
        if (!ProbeOwned(owner) || !ProbeOwned(child) || !ProbeOwned(hud) ||
            !NativePlayerOverlay.GetClientRect(owner, out var client) ||
            !NativePlayerOverlay.GetWindowRect(child, out var video) ||
            !NativePlayerOverlay.GetWindowRect(hud, out var overlay)) return false;
        var origin = new NativeVideoWindow.NativePoint();
        if (!NativeVideoWindow.ClientToScreen(owner, ref origin)) return false;
        var expected = new NativePlayerOverlay.Rect
        {
            Left = origin.X,
            Top = origin.Y,
            Right = origin.X + client.Right - client.Left,
            Bottom = origin.Y + client.Bottom - client.Top,
        };
        width = client.Right - client.Left;
        height = client.Bottom - client.Top;
        delta = new[] { Math.Abs(video.Left - overlay.Left), Math.Abs(video.Top - overlay.Top),
            Math.Abs(video.Right - overlay.Right), Math.Abs(video.Bottom - overlay.Bottom) }.Max();
        return ProbeSameRect(video, expected) && ProbeSameRect(video, overlay);
    }

    protected override async void OnLaunched(LaunchActivatedEventArgs args)
    {
        // Refuse before touching WinUI app preferences, playback, files or HWNDs.
        string root;
        try { root = RequirePlayerProbeDesktop(); }
        catch (InvalidOperationException) { Exit(); return; }

        var observations = new List<ProbeObservation>();
        var clock = Stopwatch.StartNew();
        string? failure = null;
        try
        {
            using var stop = new CancellationTokenSource(TimeSpan.FromSeconds(65));
            var token = stop.Token;
            var avi = Path.Combine(root, PlayerProbeFixtureName);
            var receipt = JsonSerializer.Deserialize<ProbeManifest>(
                File.ReadAllText(avi + ".fixture.json"), PlayerProbeInputJson);
            using (var stream = File.OpenRead(avi))
            {
                RequirePlayerProbe(receipt is { SchemaVersion: 1, FixtureId: "fileway-player-smoke-v1", FrameCount: 2160,
                    FramesPerSecond: 12, ByteLength: 93364072 } && stream.Length == receipt.ByteLength &&
                    string.Equals(receipt.Sha256, PlayerProbeAviSha, StringComparison.OrdinalIgnoreCase) &&
                    Convert.ToHexString(await System.Security.Cryptography.SHA256.HashDataAsync(stream, token)) == PlayerProbeAviSha, "fixture-manifest");
            }
            var srt = Path.Combine(root, "fixture.srt");
            await File.WriteAllTextAsync(srt, PlayerProbeSrt, token);
            Record("isolated-fixtures", null);
            UiPreferences.Configure(DataDirectory());
            PopupMaterial = UiPreferences.LoadPopupMaterial();
            Controls.PopupMaterials.Initialize(DispatcherQueue.GetForCurrentThread(), PopupMaterial);
            var factory = new ProbeSurfaceCapture(DispatcherQueue.GetForCurrentThread());
            await using var service = new MpvPlaybackService(new ProbeLeaseRejection(), factory, Path.Combine(AppContext.BaseDirectory, "media"));
            await using var session = await service.OpenAsync(new PlaybackOpenRequest(new LocalPlaybackInput(avi, "Fileway native player probe")), token);
            var player = factory.Current ?? throw new InvalidOperationException("player-instance");
            var overlay = player.ProbeOverlay;
            var controls = overlay.PlayerControls;
            var ownerHwnd = WinRT.Interop.WindowNative.GetWindowHandle(player);
            var overlayHwnd = WinRT.Interop.WindowNative.GetWindowHandle(overlay);
            var videoHwnd = ((IPlaybackSurface)player).ParentHwnd;
            RequirePlayerProbe(ProbeOwned(ownerHwnd) && ProbeOwned(overlayHwnd) && ProbeOwned(videoHwnd) &&
                NativeVideoWindow.GetWindow(overlayHwnd, 4) == ownerHwnd, "native-window-ownership");
            await WaitPlayerProbeAsync(() => session.Snapshot is { Seekable: true, ConfirmedPosition: not null } state &&
                state.Tracks.Any(t => t.Kind == MediaTrackKind.Video), "real-mpv-playback", token, 14000);
            Record("real-mpv-playback", new { session.Snapshot.Diagnostics.VideoWidth, session.Snapshot.Diagnostics.VideoHeight });
            await player.ShowControlsAsync(token);
            // Window.Activate stays within the already-verified non-input desktop;
            // it lets WinUI materialize XAML peers without faking a mouse or key event.
            overlay.Activate();
            await WaitPlayerProbeAsync(() => controls.XamlRoot is not null && controls.IsLoaded, "hud-xaml", token);
            Record("hud-xaml", new { controls.XamlRoot!.RasterizationScale, controls.ControlsVisible });
            await session.SetPausedAsync(true, token);
            await WaitPlayerProbeAsync(() => session.Snapshot.IsPaused == true, "engine-paused", token);
            var slider = ProbeElement<Slider>(controls, "SeekSlider");
            await WaitPlayerProbeAsync(() => slider.IsEnabled && slider.Maximum > 60, "timeline-enabled", token);
            foreach (var target in new[] { 10d, 45d, 20d })
            {
                var start = Stopwatch.GetTimestamp();
                RequirePlayerProbe(ProbeRange(slider, target), "seek-peer-range");
                await WaitPlayerProbeAsync(() =>
                    session.Snapshot.Status != PlaybackStatus.Seeking &&
                    session.Snapshot.ConfirmedPosition is { } actual &&
                    Math.Abs(actual.TotalSeconds - target) <= 1.5, "seek-observed", token);
                Record("seek-observed", new { TargetSeconds = target, PositionSeconds = session.Snapshot.ConfirmedPosition!.Value.TotalSeconds,
                    RangePeerToObservationMs = Stopwatch.GetElapsedTime(start).TotalMilliseconds });
            }

            await session.AddSubtitleAsync(new LocalPlaybackInput(srt, "fixture.srt"), token);
            await WaitPlayerProbeAsync(() => session.Snapshot.Tracks.Any(t =>
                t is { Kind: MediaTrackKind.Subtitle, External: true, Selected: true }), "external-subtitle-selected", token);
            RequirePlayerProbe(session.Snapshot.SubtitleCapabilities is { CanPosition: true, CanDelay: true }, "text-subtitle-capabilities");
            await session.SetSubtitlesAsync(new SubtitlePreferences(VerticalPositionPercent: 89, Delay: TimeSpan.FromMilliseconds(250)), token);
            Record("external-subtitle-selected-and-style-command-accepted", null);

            var resizeWidth = 1060;
            var resizeHeight = 670;
            player.AppWindow.MoveAndResize(new RectInt32(80, 80, resizeWidth, resizeHeight));
            await WaitPlayerProbeAsync(() => ProbeAligned(ownerHwnd, videoHwnd, overlayHwnd, out _, out var width, out var height) &&
                width == resizeWidth && height == resizeHeight, "initial-geometry", token);
            foreach (var rect in new[] { new RectInt32(84, 86, 1060, 670), new RectInt32(98, 94, 1060, 670),
                new RectInt32(98, 94, 940, 600), new RectInt32(98, 94, 840, 565), new RectInt32(101, 99, 840, 565),
                new RectInt32(101, 99, 960, 600), new RectInt32(101, 99, 1060, 670), new RectInt32(101, 99, 1060, 670) })
            {
                var start = Stopwatch.GetTimestamp();
                player.AppWindow.MoveAndResize(rect);
                int delta = 0;
                await WaitPlayerProbeAsync(() => ProbeAligned(ownerHwnd, videoHwnd, overlayHwnd, out delta, out var width, out var height) &&
                    width == rect.Width && height == rect.Height && NativePlayerOverlay.GetWindowRect(ownerHwnd, out var outer) &&
                    outer.Left == rect.X && outer.Top == rect.Y, "geometry-synchronized", token);
                Record("geometry-synchronized", new { rect.X, rect.Y, rect.Width, rect.Height, MaxOverlayEdgeDeltaPx = delta,
                    ApiToGeometryMs = Stopwatch.GetElapsedTime(start).TotalMilliseconds });
            }

            var openWindows = new HashSet<nint>();
            nint firstSpeed = 0;
            foreach (var buttonName in new[] { "SpeedButton", "SubtitleButton", "SpeedButton" })
            {
                var button = ProbeElement<Button>(controls, buttonName);
                var start = Stopwatch.GetTimestamp();
                RequirePlayerProbe(ProbeInvoke(button), "settings-peer-invoke");
                await WaitPlayerProbeAsync(() => overlay.ProbeSettings is { } popup && ProbeOwned(popup.Hwnd) &&
                    NativePlayerOverlay.IsWindowVisible(popup.Hwnd), "settings-visible", token);
                var menu = overlay.ProbeSettings!;
                var settingsHwnd = menu.Hwnd;
                var expectedRoot = buttonName == "SpeedButton" ? "ScreenboxSpeedControl" : "ScreenboxTrackPicker";
                RequirePlayerProbe(menu.ProbeMenuType == expectedRoot && NativeVideoWindow.GetWindow(settingsHwnd, 4) == overlayHwnd, "settings-content-owner");
                var reused = firstSpeed != 0;
                if (!reused) firstSpeed = settingsHwnd;
                else RequirePlayerProbe(settingsHwnd == firstSpeed, "settings-shell-reused");
                openWindows.Add(settingsHwnd);
                Record("settings-visible", new { Menu = buttonName, Reused = reused,
                    PeerToVisibilityMs = Stopwatch.GetElapsedTime(start).TotalMilliseconds });
                if (!reused)
                {
                    // The test preference still uses a real DispatcherQueue timer; an open
                    // menu must keep its controls and the owned HWND visible beyond the timeout.
                    await Task.Delay(TimeSpan.FromSeconds(PresentationPreferences.ControlsHideSeconds) +
                        TimeSpan.FromMilliseconds(160), token);
                    RequirePlayerProbe(controls.ControlsVisible && NativePlayerOverlay.IsWindowVisible(overlayHwnd) &&
                        NativePlayerOverlay.IsWindowVisible(settingsHwnd), "menu-pins-visible-hud");
                    Record("menu-pins-visible-hud", null);
                }
                menu.Dismiss();
                await WaitPlayerProbeAsync(() => overlay.ProbeSettings is null && !NativePlayerOverlay.IsWindowVisible(settingsHwnd),
                    "settings-hidden", token);
                RequirePlayerProbe(IsWindow(settingsHwnd) && menu.IsParked && menu.ProbeMenuType is null, "settings-parked-no-old-content");
                Record("settings-hidden", null);
            }

            await WaitPlayerProbeAsync(() => !controls.ControlsVisible && !NativePlayerOverlay.IsWindowVisible(overlayHwnd),
                "hud-autohides-after-dismissal", token,
                (int)TimeSpan.FromSeconds(PresentationPreferences.ControlsHideSeconds + 3).TotalMilliseconds);
            await player.ShowControlsAsync(token);
            await WaitPlayerProbeAsync(() => controls.ControlsVisible && NativePlayerOverlay.IsWindowVisible(overlayHwnd),
                "hud-reveals-programmatically", token);
            Record("hud-autohide-and-reveal", null);

            RequirePlayerProbe(NativePlayerOverlay.GetWindowRect(ownerHwnd, out var windowed), "windowed-placement-captured");
            var fullscreen = ProbeElement<Button>(controls, "FullscreenButton");
            RequirePlayerProbe(ProbeInvoke(fullscreen), "fullscreen-enter-peer");
            await WaitPlayerProbeAsync(() => player.AppWindow.Presenter.Kind == AppWindowPresenterKind.FullScreen &&
                ProbeAligned(ownerHwnd, videoHwnd, overlayHwnd, out _, out _, out _), "fullscreen-geometry", token);
            Record("fullscreen-geometry", null);
            await player.ShowControlsAsync(token);
            RequirePlayerProbe(ProbeInvoke(fullscreen), "fullscreen-exit-peer");
            await WaitPlayerProbeAsync(() => player.AppWindow.Presenter.Kind == AppWindowPresenterKind.Overlapped &&
                NativePlayerOverlay.GetWindowRect(ownerHwnd, out var restored) && ProbeSameRect(windowed, restored) &&
                ProbeAligned(ownerHwnd, videoHwnd, overlayHwnd, out _, out _, out _), "fullscreen-placement-restored", token);
            Record("fullscreen-placement-restored", null);

            var capture = player.ProbeDiagnostics?.Capture() ?? throw new InvalidOperationException("numeric-diagnostics-not-enabled");
            await File.WriteAllTextAsync(Path.Combine(root, "responsiveness-final.json"),
                JsonSerializer.Serialize(capture, PlayerProbeJson), token);
            RequirePlayerProbe(capture.EventsRecorded == capture.Entries.Length && capture.ContendedWrites == 0,
                "diagnostic-events-complete");
            var observedSeeks = capture.Entries.Where(e => e.Event == PlaybackDiagnosticEvent.SeekPositionObserved).ToArray();
            var dispatchedSeeks = capture.Entries.Where(e => e.Event == PlaybackDiagnosticEvent.SeekDispatched).ToArray();
            var acceptedSeeks = capture.Entries.Where(e => e.Event == PlaybackDiagnosticEvent.SeekCommandAccepted).ToArray();
            RequirePlayerProbe(observedSeeks.Length == 3 && dispatchedSeeks.Length == 3 && acceptedSeeks.Length == 3,
                "three-unambiguous-diagnostic-seeks");
            var paired = dispatchedSeeks.Select(start =>
            {
                var accepted = acceptedSeeks.Single(e => e.Value == start.Value);
                var observed = observedSeeks.Single(e => e.Value == start.Value);
                RequirePlayerProbe(accepted.Sequence > start.Sequence && observed.Sequence > start.Sequence, "diagnostic-seek-order");
                return new { start.Value, DispatchToAcceptedUs = accepted.ElapsedMicroseconds - start.ElapsedMicroseconds,
                    DispatchToObservedUs = observed.ElapsedMicroseconds - start.ElapsedMicroseconds };
            }).ToArray();
            Record("complete-numeric-diagnostics", new { capture.EventsRecorded, SeekPairs = paired });

            await session.StopAsync(token);
            await session.DisposeAsync();
            await WaitPlayerProbeAsync(() => !IsWindow(ownerHwnd) && !IsWindow(overlayHwnd) &&
                openWindows.All(window => !IsWindow(window)), "native-window-teardown", token);
            Record("native-window-teardown", null);
        }
        catch (Exception exception)
        {
            failure = exception is TimeoutException or InvalidOperationException
                ? exception.Message : exception.GetType().Name + ":" + exception.HResult;
        }
        finally
        {
            RequirePlayerProbeDesktop();
            await File.WriteAllTextAsync(Path.Combine(root, "observations.json"), JsonSerializer.Serialize(
                new { Scope = "non-input desktop; no screen capture, system picker, real focus, gesture or DWM acceptance",
                    Passed = failure is null, Failure = failure, Checks = observations }, PlayerProbeJson));
            Exit();
        }

        void Record(string check, object? detail)
        {
            observations.Add(new ProbeObservation(check, clock.Elapsed.TotalMilliseconds, detail));
            File.AppendAllText(Path.Combine(root, "observed.txt"), check + Environment.NewLine);
        }
    }
}
