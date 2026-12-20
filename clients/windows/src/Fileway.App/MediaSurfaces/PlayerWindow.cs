using System.Runtime.InteropServices;
using Fileway.App.Branding;
using Fileway.App.Windowing;
using Fileway.Core.Contracts;
using Fileway.Playback.Contracts;
using Microsoft.UI.Windowing;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Windows.Foundation;
using Windows.Graphics;
using Windows.System;
using Windows.Storage.Pickers;

namespace Fileway.App.MediaSurfaces;

/// <summary>Native video owner and lifecycle; a separate owned WinUI window hosts the HUD.</summary>
internal sealed partial class PlayerWindow : Window, IPlaybackSurface, IHostOwnedPlaybackFullscreen
{
    private readonly IPlaybackSession _session;
    private readonly ICinemaEpisodeSession? _cinemaEpisodes;
    private CinemaVersion? _shownCinemaVersion;
    private readonly Fileway.Core.Contracts.IRemoteSubtitleSource? _remoteSubtitles;
    private readonly Fileway.Core.Contracts.IRemoteEpisodeSource? _remoteEpisodes;
    private readonly SemaphoreSlim _sourceGate = new(1, 1);
    private long _sourceRequest;
    private CancellationTokenSource? _qualityRead;
    private RemoteResourceRef? _sequenceOrigin;
    private bool _prefetchStarted;
    private CancellationTokenSource? _pickerRead;
    private CancellationTokenSource? _sequenceRead;
    private bool _switchingNeighbor;
    private readonly Fileway.Core.Contracts.ICompatibilityPlaybackSource? _compatibility;
    private Fileway.Core.Contracts.RemoteResourceRef? _compatibilityMedia;
    private string? _compatibilityTaskId;
    private SystemMediaController? _systemMedia;
    private bool _miniMode;
    private bool _miniWasTopmost;
    private (int Width, int Height) _sizeBeforeMini;
    private IReadOnlyList<Fileway.Core.Contracts.RemoteMediaOption>? _episodeCache;
    private Task<IReadOnlyList<RemoteMediaOption>>? _episodeRead;
    private long _episodeReadAt;
    private int _episodeIndex = -1;
    private bool _advanceAttempted;
    private readonly PlaybackResponsivenessDiagnostics? _responsiveness;
    private readonly PlaybackSnapshotDispatcher _snapshotDispatcher;
    private readonly Microsoft.UI.Dispatching.DispatcherQueueTimer _videoGestureTimer;
    private readonly long _videoGestureStarted = TimeProvider.System.GetTimestamp();
    private PlaybackVideoGesturePolicy? _videoGestures;
    private readonly CancellationTokenSource _watchCancellation = new();
    private readonly Grid _root = new() { Background = new SolidColorBrush(Controls.ThemePalette.Color("FwVideoMatteColor", ElementTheme.Dark)), RequestedTheme = ElementTheme.Dark };
    private readonly Grid _video = new();
    private readonly StackPanel _state = new() { Spacing = 16, MaxWidth = 440, Margin = new Thickness(40), HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center };
    private readonly Controls.LucideIcon _stateIcon = new()
    {
        IconName = "film-strip", Width = 32, Height = 32, HorizontalAlignment = HorizontalAlignment.Left,
        Foreground = Controls.ThemePalette.Brush("FwTextPrimaryBrush", ElementTheme.Dark),
    };
    private readonly TextBlock _stateTitle = new() { FontSize = 24, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold, TextWrapping = TextWrapping.Wrap };
    private readonly TextBlock _stateDescription = new() { TextWrapping = TextWrapping.Wrap, Style = (Style)Application.Current.Resources["FwCaptionTextStyle"] };
    private readonly ProgressBar _progress = new() { IsIndeterminate = true, Width = 160, HorizontalAlignment = HorizontalAlignment.Left };
    private readonly Button _retryState = new() { Content = "重试播放", Visibility = Visibility.Collapsed };
    private readonly Button _closeState = new() { Content = "关闭窗口", HorizontalAlignment = HorizontalAlignment.Left };
    private readonly NativeVideoWindow.SubclassProc _windowProcedure;
    private readonly nint _window;
    private readonly NonClientInputGate _inputGate;
    private readonly PlayerOverlayWindow _overlay;
    private OverlappedPresenter? _windowedPresenter;
    private bool _hasFrame;
    private long? _bufferingSince;
    private readonly Microsoft.UI.Dispatching.DispatcherQueueTimer _bufferingTimer;
    private readonly Microsoft.UI.Dispatching.DispatcherQueueTimer _boundsTimer;
    private bool _showingState = true;
    private bool _closing;
    private bool _disposed;
    private bool _detached;
    private nint _child;
    private bool _subtitlePickerOpen;
    private long _subtitlePickerGeneration;
    private bool _initialAspectApplied;
    private bool _userAdjustedWindow;
    private bool _hasRememberedVideoSize;
    private bool _videoVisible;
    private RectInt32? _videoBounds;

    public PlayerWindow(IPlaybackSession session, IVideoSpriteService? sprites = null,
        Fileway.Core.Contracts.IRemoteSubtitleSource? remoteSubtitles = null,
        Fileway.Core.Contracts.ICompatibilityPlaybackSource? compatibility = null)
    {
        _session = session;
        _cinemaEpisodes = session is ICinemaEpisodeSession { EpisodeQueue: not null } cinema ? cinema : null;
        _remoteSubtitles = remoteSubtitles;
        _remoteEpisodes = remoteSubtitles as Fileway.Core.Contracts.IRemoteEpisodeSource;
        _compatibility = compatibility;
        _bufferingTimer = DispatcherQueue.CreateTimer(); _bufferingTimer.IsRepeating = false; _bufferingTimer.Interval = TimeSpan.FromMilliseconds(500);
        _bufferingTimer.Tick += (_, _) => { if (!_closing && !_disposed && _hasFrame && _session.Snapshot.Status is PlaybackStatus.Seeking or PlaybackStatus.Buffering) _overlay?.ApplySnapshot(_session.Snapshot, transientLoading: true); };
        _boundsTimer = DispatcherQueue.CreateTimer(); _boundsTimer.IsRepeating = false; _boundsTimer.Interval = TimeSpan.FromMilliseconds(16);
        _boundsTimer.Tick += (_, _) => { if (!_disposed && _overlay is not null) ApplyBoundsFrame(); };
        var origin = session.Snapshot;
        // Settings and seek UIA work also defer at Low. Snapshot rendering must
        // yield to input without continually outranking those pending callbacks.
        _snapshotDispatcher = new PlaybackSnapshotDispatcher(origin.SessionId, origin.Generation,
            action => DispatcherQueue.TryEnqueue(Microsoft.UI.Dispatching.DispatcherQueuePriority.Low, () => action()), ApplySnapshot);
        Title = session.Snapshot.DisplayName + " · " + AppBranding.DisplayName;
        _windowedPresenter = AppWindow.Presenter as OverlappedPresenter;
        AppWindow.SetIcon(Path.Combine(AppContext.BaseDirectory, "Assets", "AppIcon.ico"));
        _root.Children.Add(_video);
        BuildAudioBody();
        _state.Children.Add(_stateIcon);
        _state.Children.Add(_stateTitle);
        _state.Children.Add(_stateDescription);
        _state.Children.Add(_progress);
        var actions = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8 };
        actions.Children.Add(_retryState);
        actions.Children.Add(_closeState);
        _state.Children.Add(actions);
        _retryState.Click += async (_, _) => await RetryPlaybackAsync();
        _root.Children.Add(_state);
        _closeState.Click += (_, _) => BeginClose();
        _root.KeyDown += Root_KeyDown;
        _root.PointerPressed += VideoRoot_PointerPressed;
        _root.PointerReleased += VideoRoot_PointerReleased;
        _root.PointerCanceled += (_, _) => CancelVideoInput(PlaybackVideoInputSurface.Root);
        _root.PointerCaptureLost += (_, _) => CancelVideoInput(PlaybackVideoInputSurface.Root);
        Content = _root;
        _window = WinRT.Interop.WindowNative.GetWindowHandle(this);
        _inputGate = new NonClientInputGate(_window);
        _systemMedia = SystemMediaController.TryCreate(_window,
            play: () => DispatcherQueue.TryEnqueue(() => { if (!_closing && !_disposed && !_detached) _ = RunCommandAsync(() => _session.SetPausedAsync(false, _watchCancellation.Token)); }),
            pause: () => DispatcherQueue.TryEnqueue(() => { if (!_closing && !_disposed && !_detached) _ = RunCommandAsync(() => _session.SetPausedAsync(true, _watchCancellation.Token)); }),
            next: () => DispatcherQueue.TryEnqueue(() => { if (!_closing && !_disposed && !_detached) _ = PlayEpisodeOffsetAsync(+1); }),
            previous: () => DispatcherQueue.TryEnqueue(() => { if (!_closing && !_disposed && !_detached) _ = PlayEpisodeOffsetAsync(-1); }),
            stop: () => DispatcherQueue.TryEnqueue(BeginClose));
        _videoGestureTimer = DispatcherQueue.CreateTimer();
        _videoGestureTimer.IsRepeating = false;
        _videoGestureTimer.Tick += VideoGestureTimer_Tick;
        _windowProcedure = WindowProcedure;
        NativeVideoWindow.SetWindowSubclass(_window, _windowProcedure, 1, 0);
        ApplyFramelessChrome();
        ApplyInitialWindowSize();
        _child = NativeVideoWindow.CreateWindowExW(0, "STATIC", "Fileway video", 0x50000004 | 0x04000000 | 0x02000000, 0, 0, 1, 1, _window, 0, 0, 0);
        if (_child == 0) throw new System.ComponentModel.Win32Exception(Marshal.GetLastWin32Error(), "无法创建原生视频容器。");
        NativeVideoWindow.SetWindowSubclass(_child, _windowProcedure, 3, 0);
        _responsiveness = PlaybackResponsivenessDiagnostics.TryCreate(
            action => DispatcherQueue.TryEnqueue(Microsoft.UI.Dispatching.DispatcherQueuePriority.Normal, () => action()));
        try { _overlay = new PlayerOverlayWindow(session, _window, _responsiveness, sprites); }
        catch
        {
            _responsiveness?.Dispose();
            NativeVideoWindow.RemoveWindowSubclass(_child, _windowProcedure, 3);
            NativeVideoWindow.RemoveWindowSubclass(_window, _windowProcedure, 1);
            NativeVideoWindow.DestroyWindow(_child);
            _child = 0;
            Close();
            throw;
        }
        _overlay.CloseRequested += (_, _) => BeginClose();
        _overlay.ToggleFullscreenRequested += (_, _) => _ = RunCommandAsync(() => SetFullscreenAsync(!DesiredFullscreen, _watchCancellation.Token).AsTask());
        _overlay.ExitFullscreenRequested += (_, _) => _ = RunCommandAsync(() => SetFullscreenAsync(false, _watchCancellation.Token).AsTask());
        _overlay.AddSubtitleRequested += Overlay_AddSubtitleRequested;
        _overlay.RemoteSubtitleRequested += Overlay_RemoteSubtitleRequested;
        _overlay.EpisodeRequested += Overlay_EpisodeRequested;
        _overlay.NextVideoRequested += Overlay_NextVideoRequested;
        _overlay.SupportsRemoteSubtitles = remoteSubtitles is not null && session.Snapshot.Origin is not null;
        _overlay.SupportsEpisodes = _cinemaEpisodes is not null ||
            _remoteEpisodes is not null && session.Snapshot.Origin is not null && session.Snapshot.Download is null;
        _overlay.SupportsCompatibilityPlayback = compatibility is not null && session.Snapshot.Origin is not null && session.Snapshot.Download is null;
        _overlay.QualitySelected += Overlay_QualitySelected;
        _overlay.MiniWindowRequested += Overlay_MiniWindowRequested;
        _overlay.MinimizeRequested += (_, _) => MinimizeWindow();
        _overlay.MaximizeRequested += (_, _) => ToggleWindowMaximized();
        _overlay.VideoPointerPressed += point => HandleVideoGesture(true, point, PlaybackVideoInputSurface.Hud);
        _overlay.VideoPointerReleased += point => HandleVideoGesture(false, point, PlaybackVideoInputSurface.Hud);
        _overlay.VideoPointerCanceled += () => CancelVideoInput(PlaybackVideoInputSurface.Hud);
        _overlay.VideoKeyboardInput += () => CancelVideoGestures();
        _overlay.ManualBoundsApplied += SyncManualBounds;
        NativeVideoWindow.ShowWindow(_child, 0);
        ShowState("正在打开媒体", "正在准备播放…", loading: true);
        _video.SizeChanged += (_, _) => UpdateBounds();
        _root.Loaded += (_, _) =>
        {
            if (_root.XamlRoot is not null) _root.XamlRoot.Changed += Root_Changed;
            UpdateBounds();
        };
        AppWindow.Changed += (_, _) => UpdateBounds();
        Activated += (_, args) =>
        {
            DispatcherQueue.TryEnqueue(_overlay.RefreshBackdropState);
            if (args.WindowActivationState == WindowActivationState.Deactivated)
                DispatcherQueue.TryEnqueue(() =>
                {
                    var foreground = NativePlayerOverlay.GetForegroundWindow();
                    if (foreground != 0 && !_overlay.OwnsInputWindow(foreground)) CancelVideoGestures();
                });
            else
                DispatcherQueue.TryEnqueue(() => { UpdateBounds(); _overlay.SynchronizePointerPosition(); });
        };
        AppWindow.Closing += (_, args) => { if (_disposed) return; args.Cancel = true; BeginClose(); };
        Closed += (_, _) => {
            _bufferingTimer.Stop(); _boundsTimer.Stop(); CancelVideoGestures(); _responsiveness?.Dispose(); _snapshotDispatcher.Stop(); _systemMedia?.Dispose();
            _sequenceRead?.Dispose();
            if (_compatibilityMedia is { } media && _compatibilityTaskId is { } task)
                _ = CancelCompatibilityAsync(media, task);
            if (!_disposed) _watchCancellation.Cancel();
        };
        _ = WatchAsync();
    }

    public nint ParentHwnd => _child;
    public event EventHandler<bool>? FullscreenChanged;

    private void ApplyInitialWindowSize()
    {
        var remembered = PresentationPreferences.RememberPlayerSize ? PresentationPreferences.PlayerSize : null;
        _hasRememberedVideoSize = remembered is not null;
        FitWindowToWorkArea(remembered?.Width ?? 1120, remembered?.Height ?? 630);
    }

    private void FitWindowToWorkArea(int requestedWidth, int requestedHeight)
    {
        var dpi = NativeVideoWindow.GetDpiForWindow(_window);
        var scale = dpi == 0 ? 1 : dpi / 96d;
        var work = DisplayArea.GetFromWindowId(AppWindow.Id, DisplayAreaFallback.Primary).WorkArea;
        var frameWidth = Math.Max(0, AppWindow.Size.Width - AppWindow.ClientSize.Width);
        var frameHeight = Math.Max(0, AppWindow.Size.Height - AppWindow.ClientSize.Height);
        var margin = (int)Math.Round(24 * scale);
        var availableWidth = Math.Max(1, work.Width - margin * 2 - frameWidth);
        var availableHeight = Math.Max(1, work.Height - margin * 2 - frameHeight);
        var fit = Math.Min(1, Math.Min(availableWidth / (requestedWidth * scale), availableHeight / (requestedHeight * scale)));
        var width = Math.Max(1, (int)Math.Floor(requestedWidth * scale * fit));
        var height = Math.Max(1, (int)Math.Floor(requestedHeight * scale * fit));
        var outerWidth = Math.Min(work.Width, width + frameWidth);
        var outerHeight = Math.Min(work.Height, height + frameHeight);
        AppWindow.MoveAndResize(new RectInt32(work.X + (work.Width - outerWidth) / 2, work.Y + (work.Height - outerHeight) / 2, outerWidth, outerHeight));
    }

    private void ApplyFramelessChrome()
    {
        ExtendsContentIntoTitleBar = true;
        if (AppWindow.Presenter is OverlappedPresenter presenter)
        {
            presenter.SetBorderAndTitleBar(false, false);
            presenter.IsResizable = true;
            presenter.IsMinimizable = true;
            presenter.IsMaximizable = true;
        }
        // Keep native resize/system/minimize/maximize capabilities for Snap
        // and keyboard commands, but remove the standard caption entirely.
        var style = NativePlayerOverlay.GetWindowLongPtrW(_window, -16).ToInt64();
        NativePlayerOverlay.SetWindowLongPtrW(_window, -16, (nint)((style & ~0x00c00000L) | 0x000f0000L));
        var dark = 1;
        var noBorderColor = unchecked((int)0xfffffffeu); // DWMWA_COLOR_NONE.
        var renderNonClient = 2; // DWMNCRP_ENABLED: retain the system window shadow.
        var roundCorners = 2; // DWMWCP_ROUND.
        _ = NativeVideoWindow.DwmSetWindowAttribute(_window, 2, ref renderNonClient, sizeof(int));
        _ = NativeVideoWindow.DwmSetWindowAttribute(_window, 20, ref dark, sizeof(int));
        _ = NativeVideoWindow.DwmSetWindowAttribute(_window, 33, ref roundCorners, sizeof(int));
        _ = NativeVideoWindow.DwmSetWindowAttribute(_window, 34, ref noBorderColor, sizeof(int));
        var shadowFrame = new NativeVideoWindow.FrameMargins { Left = 1, Right = 1, Top = 1, Bottom = 1 };
        _ = NativeVideoWindow.DwmExtendFrameIntoClientArea(_window, ref shadowFrame);
        NativeVideoWindow.SetWindowPos(_window, 0, 0, 0, 0, 0, 0x0037); // FRAMECHANGED, no activation/move/size/z-order.
    }

    private nint WindowProcedure(nint window, uint message, nuint wParam, nint lParam, nuint subclassId, nuint reference)
    {
        if (!_disposed && message == 0x0020 && ((long)lParam & 0xffff) == 1)
        {
            _ = NativePlayerOverlay.SetCursor(NativePlayerOverlay.LoadCursorW(0, (nint)32512));
            return 1;
        }
        if (window == _window && (message is 0x001a or 0x02e0)) CancelVideoGestures(resetPolicy: true);
        if ((window == _window || window == _child) && message == 0x001f) CancelVideoGestures();
        if (window == _child && message == 0x0215) CancelVideoInput(PlaybackVideoInputSurface.Native);
        if ((window == _window || window == _child) && message == 0x0008
            && wParam != 0 && !_overlay.OwnsInputWindow((nint)wParam)) CancelVideoGestures();
        if (window == _window && message == 0x0231) _userAdjustedWindow = true; // Native move/resize loop.
        if (window == _window && message == 0x0232) SaveWindowSize();
        if (!_disposed && window == _window && message == 0x0083) return 0; // WM_NCCALCSIZE: full-window client.
        if (!_disposed && window == _window && message == 0x0085) return 0;
        if (!_disposed && window == _window && message == 0x0086)
            return NativeVideoWindow.DefSubclassProc(window, message, wParam, (nint)(-1));
        if (!_disposed && window == _window && (message is 0x0006 or 0x001c))
            DispatcherQueue.TryEnqueue(() => _overlay?.RefreshBackdropState());
        if (!_disposed && window == _window && message == 0x0006 && ((uint)wParam & 0xffff) != 0)
        {
            // WM_ACTIVATE lParam is the previous active HWND. Returning focus from this
            // player's hidden HUD is internal bookkeeping, not new user activity.
            var internalActivation = lParam != 0 && NativePlayerOverlay.GetAncestor(lParam, 3) == _window;
            DispatcherQueue.TryEnqueue(() =>
            {
                if (internalActivation) _overlay?.SynchronizePointerPosition();
                else _overlay?.NotifyActivity();
            });
        }
        if (!_disposed && (window == _window || window == _child) && message == 0x0084)
        {
            var hit = HitTestFrame(NativePlayerOverlay.PointFromLParam(lParam));
            // Let the UI-thread parent receive resize/caption nonclient input,
            // rather than moving or sizing the video STATIC child itself.
            if (window == _window) return hit;
            if (hit != 1) return -1;
            // Own blank-video input explicitly instead of delegating hit testing
            // to STATIC. Interactive HUD controls live in their separate window.
            return 1;
        }
        if (!_disposed && window == _window && message == 0x00a0) _overlay?.NotifyPointerMoved();
        if (!_disposed && window == _window && (message is 0x00a1 or 0x0214 or 0x0216 or 0x0231 or 0x0232))
            _overlay?.NotifyActivity();
        // The mpv child is disabled in native-host mode, so this UI-thread
        // STATIC container receives the video's background input directly.
        if (!_disposed && !_detached && (window == _child || window == _window)
            && message == 0x0100)
        {
            var key = (VirtualKey)(uint)wParam;
            if (_showingState && key == VirtualKey.Space)
                return NativeVideoWindow.DefSubclassProc(window, message, wParam, lParam);
            if (key is VirtualKey.Space or VirtualKey.Left or VirtualKey.Right or VirtualKey.F10 or VirtualKey.F11 or VirtualKey.Escape or VirtualKey.Q)
            {
                if (key == VirtualKey.F11) _responsiveness?.Record(PlaybackDiagnosticEvent.NativeFullscreenInput);
                if ((lParam.ToInt64() & (1L << 30)) == 0) HandleNativeKey(key);
                return 0;
            }
        }
        if (!_disposed && !_detached && (window == _child || window == _window) && message == 0x0200)
            _overlay?.NotifyPointerMoved();
        if (!_disposed && !_detached && window == _child && (message is 0x0201 or 0x0203))
        {
            _overlay?.NotifyActivity();
            NativeVideoWindow.SetFocus(_child);
            HandleVideoGesture(message, lParam);
            if (_videoGestures?.OwnsPress(PlaybackVideoInputSurface.Native) == true) NativeVideoWindow.SetCapture(_child);
            return 0;
        }
        if (!_disposed && !_detached && window == _child && message == 0x0202)
        {
            HandleVideoGesture(message, lParam);
            if (NativeVideoWindow.GetCapture() == _child) NativeVideoWindow.ReleaseCapture();
            return 0;
        }
        if (!_disposed && window == _window && _inputGate.TryHandle(message, wParam, lParam) is nint gated) return gated;
        var result = NativeVideoWindow.DefSubclassProc(window, message, wParam, lParam);
        if (window == _window && (message is 0x02e0 or 0x007e)) FullscreenDisplayChanged();
        if (window == _window && (message is 0x0003 or 0x0005 or 0x02e0 or 0x0018))
            UpdateBounds();
        if (message == 0x0024 && !_disposed && !FullscreenGeometry)
        {
            var limits = Marshal.PtrToStructure<NativeVideoWindow.MinMaxInfo>(lParam);
            var minimum = PlaybackWindowBounds.Minimum(NativeVideoWindow.GetDpiForWindow(window), _miniMode);
            limits.MinimumTrackSize = new NativeVideoWindow.NativePoint { X = minimum.Width, Y = minimum.Height };
            var monitor = NativeVideoWindow.MonitorFromWindow(_window, 2);
            var info = new NativeVideoWindow.MonitorInfo { Size = Marshal.SizeOf<NativeVideoWindow.MonitorInfo>() };
            if (NativeVideoWindow.GetMonitorInfoW(monitor, ref info))
            {
                limits.MaximumPosition = new NativeVideoWindow.NativePoint { X = info.Work.Left - info.Monitor.Left, Y = info.Work.Top - info.Monitor.Top };
                limits.MaximumSize = new NativeVideoWindow.NativePoint { X = info.Work.Right - info.Work.Left, Y = info.Work.Bottom - info.Work.Top };
            }
            Marshal.StructureToPtr(limits, lParam, false);
        }
        return result;
    }

    private TimeSpan VideoGestureNow => TimeProvider.System.GetElapsedTime(_videoGestureStarted);

    private void HandleVideoGesture(uint message, nint lParam)
    {
        if (!_hasFrame || _showingState || _closing) { CancelVideoGestures(); return; }
        var point = NativePlayerOverlay.PointFromLParam(lParam);
        if (!NativeVideoWindow.ClientToScreen(_child, ref point)) { CancelVideoGestures(); return; }
        HandleVideoGesture(message != 0x0202, point);
    }

    private void HandleVideoGesture(bool pressed, NativeVideoWindow.NativePoint point, PlaybackVideoInputSurface surface = PlaybackVideoInputSurface.Native)
    {
        if (IsAudioPresentation || !_hasFrame || _showingState || _closing || _disposed || _detached) { CancelVideoGestures(); return; }
        if (_videoGestures is null)
        {
            var dpi = NativeVideoWindow.GetDpiForWindow(_child);
            if (dpi == 0) dpi = 96;
            _videoGestures = new PlaybackVideoGesturePolicy(
                TimeSpan.FromMilliseconds(Math.Max(1u, NativeVideoWindow.GetDoubleClickTime())),
                Math.Max(1, NativeVideoWindow.GetSystemMetricsForDpi(36, dpi)), // SM_CXDOUBLECLK.
                Math.Max(1, NativeVideoWindow.GetSystemMetricsForDpi(37, dpi)), // SM_CYDOUBLECLK.
                Math.Max(1, NativeVideoWindow.GetSystemMetricsForDpi(68, dpi)), // SM_CXDRAG.
                Math.Max(1, NativeVideoWindow.GetSystemMetricsForDpi(69, dpi))); // SM_CYDRAG.
        }
        var now = VideoGestureNow;
        var gesture = pressed ? _videoGestures.PointerPressed(now, point.X, point.Y, surface)
            : _videoGestures.PointerReleased(now, point.X, point.Y, surface);
        ApplyVideoGesture(gesture);
        ScheduleVideoGesture();
    }

    private bool TryVideoRootPointer(PointerRoutedEventArgs args, out NativeVideoWindow.NativePoint point)
    {
        point = default;
        if (IsAudioPresentation || args.Handled || args.Pointer.PointerDeviceType != Microsoft.UI.Input.PointerDeviceType.Mouse || _root.XamlRoot is null)
            return false;
        var position = args.GetCurrentPoint(_root).Position;
        var scale = _root.XamlRoot.RasterizationScale;
        point = new NativeVideoWindow.NativePoint { X = (int)Math.Round(position.X * scale), Y = (int)Math.Round(position.Y * scale) };
        return NativeVideoWindow.ClientToScreen(_window, ref point) && HitTestFrame(point) == 1;
    }

    private void VideoRoot_PointerPressed(object sender, PointerRoutedEventArgs args)
    {
        if (args.GetCurrentPoint(_root).Properties.PointerUpdateKind != Microsoft.UI.Input.PointerUpdateKind.LeftButtonPressed
            || !TryVideoRootPointer(args, out var point)) return;
        args.Handled = true;
        if (!_root.CapturePointer(args.Pointer)) return;
        _overlay.NotifyActivity();
        HandleVideoGesture(true, point, PlaybackVideoInputSurface.Root);
    }

    private void VideoRoot_PointerReleased(object sender, PointerRoutedEventArgs args)
    {
        if (args.GetCurrentPoint(_root).Properties.IsLeftButtonPressed
            || !TryVideoRootPointer(args, out var point)) return;
        args.Handled = true;
        HandleVideoGesture(false, point, PlaybackVideoInputSurface.Root);
        _root.ReleasePointerCapture(args.Pointer);
    }

    private void VideoGestureTimer_Tick(Microsoft.UI.Dispatching.DispatcherQueueTimer sender, object args)
    {
        if (_disposed || _detached || _closing || !_hasFrame || _showingState) { CancelVideoGestures(); return; }
        var foreground = NativePlayerOverlay.GetForegroundWindow();
        if (foreground == 0 || !_overlay.OwnsInputWindow(foreground)) { CancelVideoGestures(); return; }
        ApplyVideoGesture(_videoGestures?.Elapse(VideoGestureNow) ?? PlaybackVideoGesture.None);
        ScheduleVideoGesture();
    }

    private void ApplyVideoGesture(PlaybackVideoGesture gesture)
    {
        if (_disposed || _detached || _closing) return;
        if (gesture == PlaybackVideoGesture.TogglePause) _ = RunCommandAsync(TogglePausedAsync);
        else if (gesture == PlaybackVideoGesture.ToggleFullscreen)
            _ = RunCommandAsync(() => SetFullscreenAsync(!DesiredFullscreen, _watchCancellation.Token).AsTask());
    }

    private void ScheduleVideoGesture()
    {
        _videoGestureTimer.Stop();
        if (_videoGestures?.PendingDelay(VideoGestureNow) is not { } delay) return;
        _videoGestureTimer.Interval = delay > TimeSpan.Zero ? delay : TimeSpan.FromMilliseconds(1);
        _videoGestureTimer.Start();
    }

    private void CancelVideoGestures(bool resetPolicy = false)
    {
        _videoGestureTimer?.Stop();
        _videoGestures?.Cancel();
        if (NativeVideoWindow.GetCapture() == _child) NativeVideoWindow.ReleaseCapture();
        _root.ReleasePointerCaptures();
        _overlay?.ReleaseVideoPointer();
        if (resetPolicy) _videoGestures = null;
    }
    private void CancelVideoInput(PlaybackVideoInputSurface surface)
    {
        if (_videoGestures?.OwnsPress(surface) == true) CancelVideoGestures();
    }

    private nint HitTestFrame(NativeVideoWindow.NativePoint point)
    {
        if (FullscreenGeometry) return 1;
        if (!_miniMode)
        {
            var hit = NativePlayerOverlay.HitTestResize(_window, point);
            if (hit != 1) return hit;
        }
        return _overlay?.IsTitleDragPoint(point) == true ? 2 : 1; // HTCAPTION / HTCLIENT.
    }

    private void MinimizeWindow()
    {
        if (_disposed || _detached) return;
        NativeVideoWindow.ShowWindow(_window, 6); // Native minimize retains the active presenter.
    }

    private void ToggleWindowMaximized()
    {
        if (_disposed || _detached || FullscreenGeometry || AppWindow.Presenter is not OverlappedPresenter presenter) return;
        NativePlayerOverlay.SetForegroundWindow(_window);
        if (presenter.State == OverlappedPresenterState.Maximized) presenter.Restore();
        else presenter.Maximize();
        UpdateBounds();
    }

    private void HandleNativeKey(VirtualKey key)
    {
        CancelVideoGestures();
        _overlay.NotifyActivity();
        switch (key)
        {
            case VirtualKey.F10: _ = RunCommandAsync(() => ShowControlsAsync(_watchCancellation.Token).AsTask()); break;
            case VirtualKey.F11: _ = RunCommandAsync(() => SetFullscreenAsync(!DesiredFullscreen, _watchCancellation.Token).AsTask()); break;
            case VirtualKey.Escape: _ = RunCommandAsync(() => SetFullscreenAsync(false, _watchCancellation.Token).AsTask()); break;
            case VirtualKey.Space when _hasFrame: _ = RunCommandAsync(TogglePausedAsync); break;
            case VirtualKey.Left when _session.Snapshot.Seekable: _ = RunCommandAsync(() => SeekRelativeAsync(-10)); break;
            case VirtualKey.Right when _session.Snapshot.Seekable: _ = RunCommandAsync(() => SeekRelativeAsync(10)); break;
            case VirtualKey.Q: BeginClose(); break;
        }
    }

    private void Root_Changed(XamlRoot sender, XamlRootChangedEventArgs args) => UpdateBounds();
    private void UpdateBounds()
    {
        if (!_disposed && !_boundsTimer.IsRunning) _boundsTimer.Start();
    }
    private void SyncManualBounds()
    {
        // The HUD drag timer already limits the owner to one move or resize per frame.
        // Apply the measured physical geometry after SetWindowPos returns, not
        // from inside WM_MOVE/WM_SIZE and not one additional 16 ms timer later.
        if (_disposed || _detached || _closing || _fullscreenApplyingFrame) return;
        _boundsTimer.Stop();
        ApplyBoundsFrame(motion: true);
    }

    private void ApplyBoundsFrame(bool motion = false)
    {
        var diagnostics = _responsiveness;
        var started = diagnostics?.Timestamp ?? 0;
        try { RestoreAudioSizedVideoWindow(); UpdateBoundsCore(motion); }
        catch (Exception) when (_fullscreenApplyingFrame)
        {
            _fullscreenBoundsFailed = true;
        }
        finally { diagnostics?.RecordDuration(PlaybackDiagnosticEvent.BoundsDuration, started); }
    }

    private void UpdateBoundsCore(bool motion = false)
    {
        if (_disposed || _child == 0) return;
        if (!NativePlayerOverlay.GetClientRect(_window, out var client) || client.Right <= client.Left || client.Bottom <= client.Top)
        {
            if (_fullscreenApplyingFrame) throw FullscreenFailure();
            return;
        }
        // The video grid fills the native client. Native physical geometry is authoritative;
        // queued XAML SizeChanged notifications cannot resize the child to an older frame.
        var videoBounds = new RectInt32(client.Left, client.Top, client.Right - client.Left, client.Bottom - client.Top);
        if (_videoBounds is not { } previous || !previous.Equals(videoBounds))
        {
            _videoBounds = videoBounds;
            // MoveWindow(repaint: true) forces synchronous UpdateWindow on every drag
            // frame. Let the compositor coalesce repaints, preserving z-order and focus.
            var start = _responsiveness?.Timestamp ?? 0;
            if (!NativeVideoWindow.SetWindowPos(_child, 0, videoBounds.X, videoBounds.Y, videoBounds.Width, videoBounds.Height, 0x0214))
            {
                _videoBounds = null;
                if (_fullscreenApplyingFrame) throw FullscreenFailure();
            }
            _responsiveness?.RecordDuration(PlaybackDiagnosticEvent.VideoChildResizeDuration, start);
        }
        UpdateVideoVisibility();
        _overlay.SetWindowMaximized(NativePlayerOverlay.IsZoomed(_window));
        if (NativePlayerOverlay.GetWindowRect(_child, out var bounds))
        {
            var start = _responsiveness?.Timestamp ?? 0;
            if (_fullscreenApplyingFrame || motion) _overlay.SyncMotionBounds(bounds, !_detached);
            else _overlay.SyncBounds(bounds, !_detached);
            _responsiveness?.RecordDuration(PlaybackDiagnosticEvent.OverlaySyncDuration, start);
        }
        else if (_fullscreenApplyingFrame) throw FullscreenFailure();
    }

    private void UpdateVideoVisibility()
    {
        var presentMedia = !_showingState && !_detached;
        var audioWithoutCover = IsAudioPresentation && !_audioCoverSelected;
        var audioVisibility = presentMedia && audioWithoutCover ? Visibility.Visible : Visibility.Collapsed;
        if (_audioBody.Visibility != audioVisibility) _audioBody.Visibility = audioVisibility;
        if (audioVisibility == Visibility.Visible)
        {
            var iconVisibility = _root.ActualHeight is > 0 and < 260 ? Visibility.Collapsed : Visibility.Visible;
            if (_audioIconTile.Visibility != iconVisibility) _audioIconTile.Visibility = iconVisibility;
        }
        if (_child == 0) return;
        var visible = presentMedia && !audioWithoutCover;
        if (_videoVisible == visible) return;
        _videoVisible = visible;
        NativeVideoWindow.ShowWindow(_child, visible ? 8 : 0);
        if (visible) NativeVideoWindow.SetWindowPos(_child, 0, 0, 0, 0, 0, 0x0013);
    }

    private void FocusVideo()
    {
        if (_child == 0 || _showingState || _detached) return;
        _overlay.NotifyActivity();
    }

    private async Task WatchAsync()
    {
        try
        {
            await foreach (var snapshot in _session.WatchAsync(_watchCancellation.Token).ConfigureAwait(false))
                _snapshotDispatcher.Publish(snapshot);
        }
        catch (OperationCanceledException) { }
        catch (Exception exception)
        {
            _snapshotDispatcher.Stop();
            DispatcherQueue.TryEnqueue(() =>
            {
                if (!_closing && !_disposed && !_detached && _snapshotDispatcher.Owns(_session.Snapshot))
                    ShowState("播放暂时不可用", MainPage.ErrorMessage(exception), loading: false);
            });
        }
    }

    private void ApplySnapshot(PlaybackSnapshot snapshot)
    {
        if (_responsiveness is not { } diagnostics) { ApplySnapshotCore(snapshot); return; }
        var started = diagnostics.Timestamp;
        try { ApplySnapshotCore(snapshot); }
        finally { diagnostics.RecordDuration(PlaybackDiagnosticEvent.SnapshotApplyDuration, started); }
    }

    private void ApplySnapshotCore(PlaybackSnapshot snapshot)
    {
        if (_disposed || _detached || !_snapshotDispatcher.Owns(snapshot)
            || (_closing && !PlaybackSnapshotDispatcher.IsLifecycleSnapshot(snapshot))) return;
        var latest = _session.Snapshot;
        if (!_snapshotDispatcher.Owns(latest) || !SameSource(snapshot.Origin, latest.Origin)) return;
        if (_cinemaEpisodes is { } cinema)
        {
            // Folder origins are null for every cinema episode. Never let a queued end
            // notification advance the new episode a second time.
            snapshot = latest;
            var current = cinema.ActiveVersion;
            if (!ReferenceEquals(current, _shownCinemaVersion))
            {
                _shownCinemaVersion = current;
                _advanceAttempted = false;
                Interlocked.Increment(ref _subtitlePickerGeneration);
                Title = snapshot.DisplayName + " · " + AppBranding.DisplayName;
                UpdateNextVideoAvailability();
            }
        }
        var wasAudio = IsAudioPresentation;
        if (ApplyMediaPresentation(snapshot) == MediaPresentation.Video) FitInitialVideoAspect(snapshot.DisplayAspectRatio);
        if (_cinemaEpisodes is not null && wasAudio != IsAudioPresentation) UpdateNextVideoAvailability();
        // A repeated progress snapshot must not stop/start the loading animation.
        var waiting = snapshot.Error is null && _hasFrame && snapshot.Status is PlaybackStatus.Seeking or PlaybackStatus.Buffering;
        if (waiting && _bufferingSince is null) { _bufferingSince = TimeProvider.System.GetTimestamp(); _bufferingTimer.Start(); }
        if (!waiting && _bufferingSince is not null) { _bufferingSince = null; _bufferingTimer.Stop(); }
        var transientLoading = waiting && _bufferingSince is { } since && TimeProvider.System.GetElapsedTime(since) >= TimeSpan.FromMilliseconds(500);
        _overlay.ApplySnapshot(snapshot, transientLoading);
        ObserveVideoSequence(IsAudioPresentation || snapshot.Download is not null ? null : snapshot.Origin);
        if (!_prefetchStarted && _sequenceOrigin is { } media && _sequenceRead is { } read &&
            snapshot.Status is PlaybackStatus.Playing or PlaybackStatus.Paused && snapshot.ConfirmedPosition is not null)
        {
            // Folder enumeration must never contend with lease acquisition or initial buffering.
            _prefetchStarted = DispatcherQueue.TryEnqueue(Microsoft.UI.Dispatching.DispatcherQueuePriority.Low, () =>
            {
                if (ReferenceEquals(_sequenceRead, read) && IsCurrentSource(media)) _ = PrefetchEpisodesAsync(media);
            });
        }
        if (snapshot.Status == PlaybackStatus.Playing) _advanceAttempted = false;
        // Stop retains any prior failure metadata. Closing must still happen.
        if (_systemMedia is { } systemMedia)
        {
            systemMedia.Update(snapshot.DisplayName, snapshot.Status switch
            {
                PlaybackStatus.Playing => global::Windows.Media.MediaPlaybackStatus.Playing,
                PlaybackStatus.Preparing or PlaybackStatus.Buffering or PlaybackStatus.Seeking =>
                    global::Windows.Media.MediaPlaybackStatus.Changing,
                PlaybackStatus.Paused => global::Windows.Media.MediaPlaybackStatus.Paused,
                PlaybackStatus.Ended => global::Windows.Media.MediaPlaybackStatus.Stopped,
                PlaybackStatus.Failed => global::Windows.Media.MediaPlaybackStatus.Stopped,
                _ => global::Windows.Media.MediaPlaybackStatus.Closed,
            });
        }
        if (snapshot.Status == PlaybackStatus.Stopped) { BeginClose(); return; }
        if (snapshot.Error is { } error && snapshot.Status != PlaybackStatus.Closing)
        {
            string reason = error switch
            {
                { HttpStatus: 404 or 410 } => "文件已移动或删除，请刷新目录后重新选择。",
                { Code: ErrorCode.PermissionDenied } => "当前账户没有此文件的播放权限。",
                { Code: ErrorCode.AuthenticationExpired } => "登录已过期，请重新连接服务器。",
                { Code: ErrorCode.NetworkUnavailable or ErrorCode.Timeout } => "连接中断，请检查网络后重试。",
                _ => error.Message,
            };
            ShowState($"无法播放{MediaName}", reason, loading: false, retry: CanRetry(error));
            return;
        }
        switch (snapshot.Status)
        {
            case PlaybackStatus.Preparing:
                if (!_hasFrame) ShowState($"正在打开{MediaName}", "正在准备播放…", loading: true);
                break;
            case PlaybackStatus.Buffering:
                if (!_hasFrame) ShowState("正在缓冲", "准备好后会自动开始播放。", loading: true);
                else ShowTransientLoading();
                break;
            case PlaybackStatus.Seeking:
                ShowTransientLoading();
                break;
            case PlaybackStatus.Failed:
                ShowState($"无法播放{MediaName}", "媒体读取或解码失败，请检查连接和文件格式。", loading: false, retry: true);
                break;
            case PlaybackStatus.Ended:
                _hasFrame = true;
                if (!_advanceAttempted)
                {
                    _advanceAttempted = true;
                    _ = PlayEpisodeOffsetAsync(1, automatic: true);
                }
                break;
            case PlaybackStatus.Closing:
                ShowState($"正在关闭{MediaName}", "正在释放播放资源…", loading: true);
                break;
            default:
                _hasFrame = true;
                if (!_showingState) break;
                _showingState = false;
                _state.Visibility = Visibility.Collapsed;
                _progress.IsIndeterminate = false;
                UpdateVideoVisibility();
                break;
        }
    }

    private void ShowTransientLoading()
    {
        // Retain the last rendered frame during seek/buffering. The separate HUD
        // only shows its loading indicator after the 500 ms presentation delay.
        CancelVideoGestures();
        if (!_showingState) return;
        _showingState = false;
        _state.Visibility = Visibility.Collapsed;
        _progress.IsIndeterminate = false;
        UpdateVideoVisibility();
    }

    private void FitInitialVideoAspect(double? displayAspectRatio)
    {
        if (_initialAspectApplied || displayAspectRatio is not { } aspect || !double.IsFinite(aspect) || aspect is < 0.1 or > 10) return;
        _initialAspectApplied = true;
        if (_userAdjustedWindow || _hasRememberedVideoSize
            || FullscreenGeometry || NativePlayerOverlay.IsZoomed(_window)) return;
        var scale = NativeVideoWindow.GetDpiForWindow(_window) / 96d;
        var work = DisplayArea.GetFromWindowId(AppWindow.Id, DisplayAreaFallback.Primary).WorkArea;
        var margin = (int)Math.Round(24 * scale);
        var frameWidth = Math.Max(0, AppWindow.Size.Width - AppWindow.ClientSize.Width);
        var frameHeight = Math.Max(0, AppWindow.Size.Height - AppWindow.ClientSize.Height);
        var width = AppWindow.ClientSize.Width;
        var height = Math.Max((int)Math.Round(270 * scale), (int)Math.Round(width / aspect));
        var maxHeight = Math.Max(1, work.Height - 2 * margin - frameHeight);
        if (height > maxHeight)
        {
            height = maxHeight;
            width = Math.Max((int)Math.Round(480 * scale), (int)Math.Round(height * aspect));
        }
        width = Math.Min(width, Math.Max(1, work.Width - 2 * margin - frameWidth));
        var outerWidth = width + frameWidth;
        var outerHeight = height + frameHeight;
        var x = AppWindow.Position.X + (AppWindow.Size.Width - outerWidth) / 2;
        var y = AppWindow.Position.Y + (AppWindow.Size.Height - outerHeight) / 2;
        AppWindow.MoveAndResize(new RectInt32(Math.Clamp(x, work.X, work.X + Math.Max(0, work.Width - outerWidth)),
            Math.Clamp(y, work.Y, work.Y + Math.Max(0, work.Height - outerHeight)), outerWidth, outerHeight));
        UpdateBounds();
    }

    private void ShowState(string title, string description, bool loading, bool retry = false)
    {
        _showingState = true;
        _stateTitle.Text = title;
        _stateDescription.Text = description;
        _state.Visibility = Visibility.Visible;
        _progress.Visibility = loading ? Visibility.Visible : Visibility.Collapsed;
        _progress.IsIndeterminate = loading;
        _closeState.Visibility = loading ? Visibility.Collapsed : Visibility.Visible;
        bool retryable = retry && Active && _session.Snapshot is { Origin: not null, Download: null };
        _retryState.Visibility = retryable ? Visibility.Visible : Visibility.Collapsed;
        _retryState.Content = _compatibilityTaskId is null ? "重试播放" : "重试原文件";
        UpdateVideoVisibility();
        if (!loading && _root.XamlRoot is not null && _retryState.FocusState == FocusState.Unfocused && _closeState.FocusState == FocusState.Unfocused)
            (retryable ? _retryState : _closeState).Focus(FocusState.Programmatic);
    }

    public ValueTask SetFullscreenAsync(bool fullscreen, CancellationToken cancellationToken) =>
        SetNativeFullscreenAsync(fullscreen, cancellationToken);

    public ValueTask ShowControlsAsync(CancellationToken cancellationToken) => OnUiAsync(() =>
    {
        cancellationToken.ThrowIfCancellationRequested();
        if (!_detached && !_disposed && !_closing) _overlay.ShowControls();
    });

    private void AddTracks(MenuFlyout menu, PlaybackSnapshot snapshot, MediaTrackKind kind, string label)
    {
        var tracks = snapshot.Tracks.Where(track => track.Kind == kind).ToArray();
        var group = new MenuFlyoutSubItem { Text = label, IsEnabled = tracks.Length > 0 };
        if (kind == MediaTrackKind.Subtitle) AddCommand(group.Items, "关闭字幕", () => _session.SelectTrackAsync(kind, null, _watchCancellation.Token));
        foreach (var track in tracks)
        {
            var name = !string.IsNullOrWhiteSpace(track.Title) ? track.Title : !string.IsNullOrWhiteSpace(track.Language) ? track.Language : $"{label} {track.Id}";
            if (!string.IsNullOrWhiteSpace(track.Codec)) name += " · " + track.Codec;
            var item = new ToggleMenuFlyoutItem { Text = name, IsChecked = track.Selected };
            item.Click += async (_, _) => await RunCommandAsync(() => _session.SelectTrackAsync(kind, track.Id, _watchCancellation.Token));
            group.Items.Add(item);
        }
        menu.Items.Add(group);
    }

    private void AddCommand(IList<MenuFlyoutItemBase> items, string text, Func<Task> command, bool enabled = true)
    {
        var item = new MenuFlyoutItem { Text = text, IsEnabled = enabled };
        item.Click += async (_, _) => await RunCommandAsync(command);
        items.Add(item);
    }

    private async Task TogglePausedAsync()
    {
        var action = PlaybackPausePolicy.GetAction(_session.Snapshot);
        if (action.Restart) await _session.SeekAsync(TimeSpan.Zero, _watchCancellation.Token);
        await _session.SetPausedAsync(action.TargetPaused, _watchCancellation.Token);
    }

    private Task SeekRelativeAsync(double seconds)
    {
        var snapshot = _session.Snapshot;
        var position = Math.Max(0, (snapshot.ConfirmedPosition ?? snapshot.Position).TotalSeconds + seconds);
        if (snapshot.Duration is { } duration) position = Math.Min(duration.TotalSeconds, position);
        return _session.SeekAsync(TimeSpan.FromSeconds(position), _watchCancellation.Token);
    }

    private async void Root_KeyDown(object sender, KeyRoutedEventArgs args)
    {
        if (_detached || _disposed) return;
        CancelVideoGestures();
        if (args.Key == VirtualKey.F10) { args.Handled = true; await RunCommandAsync(() => ShowControlsAsync(_watchCancellation.Token).AsTask()); }
        else if (args.Key == VirtualKey.Escape && FullscreenGeometry) { args.Handled = true; await RunCommandAsync(() => SetFullscreenAsync(false, _watchCancellation.Token).AsTask()); }
        else if (args.Key == VirtualKey.F11)
        {
            args.Handled = true;
            if (args.KeyStatus.WasKeyDown) return;
            await RunCommandAsync(() => SetFullscreenAsync(!DesiredFullscreen, _watchCancellation.Token).AsTask());
        }
        else if (args.Key == VirtualKey.Space && !_showingState) { args.Handled = true; await RunCommandAsync(TogglePausedAsync); }
        else if (args.Key == VirtualKey.Left) { args.Handled = true; await RunCommandAsync(() => SeekRelativeAsync(-10)); }
        else if (args.Key == VirtualKey.Right) { args.Handled = true; await RunCommandAsync(() => SeekRelativeAsync(10)); }
    }

    private async Task RunCommandAsync(Func<Task> command)
    {
        try { await command(); }
        catch (OperationCanceledException) { }
        catch (Exception exception) { if (Active) _overlay.ReportError(MainPage.ErrorMessage(exception)); }
    }

    private void Overlay_AddSubtitleRequested(object? sender, EventArgs args)
    {
        // Finish closing the owned settings HWND before invoking the player's system picker.
        DispatcherQueue.TryEnqueue(() => _ = AddLocalSubtitleAsync());
    }

    private bool IsCurrentSubtitleRequest(long generation, PlaybackSnapshot origin) =>
        !_disposed && !_detached && !_closing
        && SameSource(origin.Origin, _session.Snapshot.Origin)
        && LocalSubtitlePolicy.IsCurrentRequest(generation, Interlocked.Read(ref _subtitlePickerGeneration),
            origin, _session.Snapshot, _watchCancellation.IsCancellationRequested);

    private void Overlay_RemoteSubtitleRequested(object? sender, EventArgs args) => _ = PickRemoteAsync(subtitles: true);

    private void Overlay_QualitySelected(object? sender, string quality) => _ = SwitchCompatibilityQualityAsync(quality);

    private void Overlay_MiniWindowRequested(object? sender, EventArgs args) => ToggleMiniWindow();

    /// <summary>
    /// Compact always-on-top window in the work-area corner; playback, HUD and system media
    /// keys keep working. Fullscreen is unaffected: it takes over and restores the mini state.
    /// </summary>
    private void ToggleMiniWindow()
    {
        if (_disposed || _detached || _closing || FullscreenGeometry) return;
        if (AppWindow.Presenter is not OverlappedPresenter presenter) return;
        var work = DisplayArea.GetFromWindowId(AppWindow.Id, DisplayAreaFallback.Primary).WorkArea;
        var dpi = NativeVideoWindow.GetDpiForWindow(_window);
        var scale = dpi == 0 ? 1 : dpi / 96d;
        if (!_miniMode)
        {
            _sizeBeforeMini = WindowSizeInDips();
            SaveWindowSize();
            _miniMode = true;
            _overlay.SetMiniMode(true);
            _miniWasTopmost = presenter.IsAlwaysOnTop;
            presenter.IsAlwaysOnTop = true;
            presenter.IsResizable = false;
            var minimum = PlaybackWindowBounds.Minimum(dpi, mini: true);
            var width = Math.Min(minimum.Width, work.Width);
            var height = Math.Min(minimum.Height, work.Height);
            var inset = (int)Math.Round(24 * scale);
            AppWindow.MoveAndResize(new RectInt32(
                work.X + Math.Max(0, work.Width - width - inset),
                work.Y + Math.Max(0, work.Height - height - inset), width, height));
        }
        else
        {
            _miniMode = false;
            _overlay.SetMiniMode(false);
            presenter.IsAlwaysOnTop = _miniWasTopmost;
            presenter.IsResizable = true;
            int width = Math.Clamp((int)Math.Round(_sizeBeforeMini.Width * scale), 1, work.Width);
            int height = Math.Clamp((int)Math.Round(_sizeBeforeMini.Height * scale), 1, work.Height);
            AppWindow.MoveAndResize(new RectInt32(
                work.X + Math.Max(0, (work.Width - width) / 2), work.Y + Math.Max(0, (work.Height - height) / 2), width, height));
        }
    }

    private bool Active => !_closing && !_disposed && !_detached && !_watchCancellation.IsCancellationRequested;
    private bool IsCurrentSource(RemoteResourceRef origin) => Active && SameSource(origin, _session.Snapshot.Origin);
    private static bool SameSource(RemoteResourceRef? first, RemoteResourceRef? second) =>
        first is null ? second is null : second is not null && first.Account == second.Account &&
        first.WirePath == second.WirePath && first.SourceVersion == second.SourceVersion;

    private async Task CancelCompatibilityAsync(RemoteResourceRef media, string taskId)
    {
        try { if (_compatibility is not null) await _compatibility.CancelAsync(media, taskId, CancellationToken.None); }
        catch (Exception) { /* A retired server task must not interrupt the current stream. */ }
    }

    private void SetCompatibility(RemoteResourceRef origin, CompatibilityPlaybackSource? opened)
    {
        if (_compatibilityTaskId is { } previous && _compatibilityMedia is { } media)
            _ = CancelCompatibilityAsync(media, previous);
        _compatibilityTaskId = opened?.TaskId;
        _compatibilityMedia = opened is null ? null : origin;
        _overlay.PlayerControls.CompatibilityQuality = opened?.Quality;
    }

    private Task SwitchCompatibilityQualityAsync(string quality)
    {
        if (_compatibility is null || !Active || _switchingNeighbor ||
            _session.Snapshot is not { Origin: { } origin, Download: null }) return Task.CompletedTask;
        return SwitchSourceAsync(origin, origin, quality);
    }

    private async Task SwitchSourceAsync(RemoteResourceRef origin, RemoteResourceRef target, string quality = "source",
        bool automatic = false)
    {
        if (!IsCurrentSource(origin) || origin.Account != target.Account) return;
        var request = ++_sourceRequest;
        _qualityRead?.Cancel();
        bool Latest() => Active && request == _sourceRequest;
        bool neighbor = !SameSource(origin, target);
        bool retrying = _session.Snapshot.Error is not null || _session.Snapshot.Status == PlaybackStatus.Failed;
        var token = _watchCancellation.Token;
        CompatibilityPlaybackSource? opened = null;
        bool accepted = false;
        if (neighbor)
        {
            _switchingNeighbor = true;
            UpdateNextVideoAvailability();
        }
        try
        {
            if (quality != "source")
            {
                _overlay.PlayerControls.ShowNotice($"正在准备 {quality} 兼容播放…", informational: true);
                using var read = CancellationTokenSource.CreateLinkedTokenSource(token);
                _qualityRead = read;
                try { opened = await _compatibility!.OpenAsync(origin, quality, read.Token); }
                finally { if (ReferenceEquals(read, _qualityRead)) _qualityRead = null; }
            }
            if (!Latest() || !IsCurrentSource(origin)) return;
            await _sourceGate.WaitAsync(token);
            try
            {
                if (!Latest() || !IsCurrentSource(origin)) return;
                Interlocked.Increment(ref _subtitlePickerGeneration);
                _pickerRead?.Cancel();
                PlaybackInput input = opened is null ? new RemotePlaybackInput(target) : new HlsPlaybackInput(opened.StreamUri, target);
                await _session.PlayAsync(input, token);
                if (!IsCurrentSource(target)) return;
                // The engine has accepted this stream. Keep it alive while a newer request prepares.
                accepted = true;
                SetCompatibility(target, opened);
                if (!Latest()) return;
                if (neighbor || retrying) await _session.SetPausedAsync(false, token);
                if (!neighbor && Latest() && IsCurrentSource(target) && _session.Snapshot.Error is null)
                    _overlay.PlayerControls.ShowNotice(opened is null ? "正在打开原文件…" : $"已请求 {quality} 兼容播放。", informational: true);
            }
            finally { _sourceGate.Release(); }
        }
        catch (OperationCanceledException) when (!Latest()) { }
        catch (Exception error)
        {
            if (!Latest() || !IsCurrentSource(accepted ? target : origin)) return;
            var message = accepted ? "视频已切换，请按播放键继续。" :
                (automatic ? "自动连播失败。" : neighbor ? "切换视频失败。" : "未能切换播放来源。") + MainPage.ErrorMessage(error);
            if (accepted || !CanRetry((error as FilewayException)?.Error))
                _overlay.ReportError(message);
            else
                _overlay.PlayerControls.ShowNotice(message, () =>
                {
                    if (Latest() && IsCurrentSource(origin)) _ = SwitchSourceAsync(origin, target, quality);
                });
        }
        finally
        {
            if (!accepted && opened is not null)
                _ = CancelCompatibilityAsync(origin, opened.TaskId);
            if (neighbor)
            {
                _switchingNeighbor = false;
                UpdateNextVideoAvailability();
            }
        }
    }

    private static bool CanRetry(ErrorInfo? error) => error?.HttpStatus is not (401 or 403 or 404 or 410) &&
        error?.Code is not (ErrorCode.PermissionDenied or ErrorCode.AuthenticationExpired or ErrorCode.SourceChanged or
            ErrorCode.InvalidRequest or ErrorCode.CapabilityMissing or ErrorCode.CredentialsUnavailable or ErrorCode.OutcomeUnknown);

    private async Task RetryPlaybackAsync()
    {
        if (!Active || _session.Snapshot is not { Origin: { } origin, Download: null }) return;
        _retryState.IsEnabled = false;
        try { await SwitchSourceAsync(origin, origin); }
        finally { if (Active) _retryState.IsEnabled = true; }
    }

    private void Overlay_EpisodeRequested(object? sender, EventArgs args)
    {
        if (_cinemaEpisodes is { EpisodeQueue: { } queue, ActiveVersion: { } current } episodes)
        {
            if (!Active || _switchingNeighbor || _subtitlePickerOpen) return;
            _overlay.PlayerControls.ShowCinemaEpisodes(queue, current, target =>
                _ = SwitchCinemaEpisodeAsync(episodes, current, target, automatic: false));
        }
        else _ = PickRemoteAsync(subtitles: false);
    }

    private async Task SwitchCinemaEpisodeAsync(ICinemaEpisodeSession episodes, CinemaVersion expected,
        CinemaItemRef target, bool automatic)
    {
        if (!Active || _switchingNeighbor || !ReferenceEquals(expected, episodes.ActiveVersion)) return;
        var request = ++_sourceRequest;
        _switchingNeighbor = true;
        Interlocked.Increment(ref _subtitlePickerGeneration);
        UpdateNextVideoAvailability();
        try
        {
            _overlay.PlayerControls.ShowNotice(automatic ? "正在准备下一集…" : "正在切换剧集…", informational: true);
            await episodes.SwitchEpisodeAsync(expected, target, automatic, _watchCancellation.Token);
        }
        catch (OperationCanceledException) { }
        catch (Exception error)
        {
            if (!Active || request != _sourceRequest) return;
            if (ReferenceEquals(expected, episodes.ActiveVersion))
            {
                var message = (automatic ? "自动连播已停止。" : "切集未完成。") + MainPage.ErrorMessage(error);
                if (!CanRetry((error as FilewayException)?.Error)) _overlay.ReportError(message);
                else _overlay.PlayerControls.ShowNotice(message, () =>
                {
                    if (request == _sourceRequest) _ = SwitchCinemaEpisodeAsync(episodes, expected, target, automatic: false);
                });
            }
            else if (episodes.ActiveVersion?.Item == target)
                _overlay.ReportError("已切换剧集，请检查播放状态。");
        }
        finally
        {
            _switchingNeighbor = false;
            UpdateNextVideoAvailability();
        }
    }
    private void Overlay_NextVideoRequested(object? sender, EventArgs args) => _ = PlayEpisodeOffsetAsync(1);

    private void ObserveVideoSequence(RemoteResourceRef? origin)
    {
        if (SameSource(origin, _sequenceOrigin)) return;
        _sequenceRead?.Cancel();
        _sequenceRead?.Dispose();
        _sequenceRead = null;
        _pickerRead?.Cancel();
        _sequenceOrigin = origin;
        _prefetchStarted = false;
        if (origin is not null) Title = origin.DisplayName + " · " + AppBranding.DisplayName;
        _episodeCache = null;
        _episodeRead = null;
        _episodeIndex = -1;
        _advanceAttempted = false;
        UpdateNextVideoAvailability();
        if (Active && origin is not null && _remoteEpisodes is not null)
        {
            _sequenceRead = CancellationTokenSource.CreateLinkedTokenSource(_watchCancellation.Token);
        }
    }

    private async Task PrefetchEpisodesAsync(RemoteResourceRef origin)
    {
        try { await EpisodesAsync(origin); }
        catch (Exception) { /* Optional prefetch. Explicit navigation can retry and report a failure. */ }
    }

    private async Task<IReadOnlyList<RemoteMediaOption>> EpisodesAsync(RemoteResourceRef origin, bool refresh = false)
    {
        if (_remoteEpisodes is null || _sequenceRead is null || !SameSource(origin, _sequenceOrigin))
            throw new OperationCanceledException();
        if (!refresh && _episodeCache is { } cache &&
            TimeProvider.System.GetElapsedTime(_episodeReadAt) < TimeSpan.FromMinutes(1)) return cache;
        var read = _sequenceRead;
        var pending = _episodeRead ??= _remoteEpisodes.ListEpisodesAsync(origin, read.Token);
        try
        {
            var items = await pending;
            if (!ReferenceEquals(read, _sequenceRead) || !IsCurrentSource(origin)) throw new OperationCanceledException();
            _episodeCache = items;
            _episodeReadAt = TimeProvider.System.GetTimestamp();
            _episodeIndex = -1;
            for (int i = 0; i < items.Count; i++)
                if (SameSource(items[i].Resource, origin)) { _episodeIndex = i; break; }
            UpdateNextVideoAvailability();
            return items;
        }
        finally { if (ReferenceEquals(_episodeRead, pending)) _episodeRead = null; }
    }

    private void UpdateNextVideoAvailability()
    {
        if (!Active) return;
        if (_cinemaEpisodes is { EpisodeQueue: { } queue } cinema)
        {
            var current = cinema.ActiveVersion?.Item;
            bool ready = !IsAudioPresentation && !_switchingNeighbor && current is not null;
            bool hasNext = ready && queue.Neighbor(current!, 1) is not null;
            _overlay.SetNextVideoAvailable(hasNext);
            if (_systemMedia is { } controls)
            {
                controls.NextEnabled = hasNext;
                controls.PreviousEnabled = ready && queue.Neighbor(current!, -1) is not null;
            }
            return;
        }
        bool enabled = !IsAudioPresentation && !_switchingNeighbor && _episodeIndex >= 0 &&
            SameSource(_sequenceOrigin, _session.Snapshot.Origin);
        bool next = enabled && _episodeIndex + 1 < (_episodeCache?.Count ?? 0);
        _overlay.SetNextVideoAvailable(next);
        if (_systemMedia is { } system)
        {
            system.NextEnabled = next;
            system.PreviousEnabled = enabled && _episodeIndex > 0;
        }
    }

    private async Task PlayEpisodeOffsetAsync(int offset, bool automatic = false)
    {
        if (_cinemaEpisodes is { EpisodeQueue: { } queue } cinema)
        {
            if (!Active || IsAudioPresentation || _switchingNeighbor || cinema.ActiveVersion is not { } current ||
                !ReferenceEquals(current, _shownCinemaVersion) || queue.Neighbor(current.Item, offset) is not { } card) return;
            if (automatic && (_session.Snapshot is not { Status: PlaybackStatus.Ended, Error: null } snapshot ||
                snapshot.Duration - snapshot.ConfirmedPosition > TimeSpan.FromSeconds(2))) return;
            await SwitchCinemaEpisodeAsync(cinema, current, card.Ref, automatic);
            return;
        }
        if (!Active || IsAudioPresentation || _switchingNeighbor || _sequenceOrigin is not { } origin ||
            _remoteEpisodes is null || !IsCurrentSource(origin)) return;
        var request = ++_sourceRequest;
        _qualityRead?.Cancel();
        try
        {
            IReadOnlyList<RemoteMediaOption> items;
            try { items = await EpisodesAsync(origin); }
            catch (Exception error) when (_episodeCache is not null && IsCurrentSource(origin) && CanRetry((error as FilewayException)?.Error))
            {
                items = _episodeCache;
                _overlay.ReportError("目录刷新失败，正在使用上次读取的列表。");
            }
            if (!IsCurrentSource(origin) || _switchingNeighbor || request != _sourceRequest ||
                automatic && _session.Snapshot.Status != PlaybackStatus.Ended) return;
            int index = _episodeIndex + offset;
            if (_episodeIndex < 0) { _overlay.ReportError("当前视频已不在目录中，请重新选择视频。"); return; }
            if (index < 0 || index >= items.Count) return;
            await SwitchSourceAsync(origin, items[index].Resource, automatic: automatic);
        }
        catch (Exception error)
        {
            if (!IsCurrentSource(origin) || request != _sourceRequest) return;
            var message = (automatic ? "自动连播失败。" : "无法读取同目录视频。") + MainPage.ErrorMessage(error);
            if (!CanRetry((error as FilewayException)?.Error)) _overlay.ReportError(message);
            else _overlay.PlayerControls.ShowNotice(message, () => { if (IsCurrentSource(origin)) _ = PlayEpisodeOffsetAsync(offset); });
        }
    }

    private async Task PickRemoteAsync(bool subtitles)
    {
        if (!Active || _subtitlePickerOpen || _session.Snapshot.Origin is not { } origin ||
            (subtitles ? _remoteSubtitles is null : _remoteEpisodes is null)) return;
        _subtitlePickerOpen = true;
        using var read = CancellationTokenSource.CreateLinkedTokenSource(_watchCancellation.Token);
        _pickerRead = read;
        try
        {
            async Task<IReadOnlyList<RemoteMediaOption>> Load(bool refresh)
            {
                if (!subtitles)
                {
                    try { return await EpisodesAsync(origin, refresh); }
                    catch (Exception error) when (!refresh && _episodeCache is not null && IsCurrentSource(origin) &&
                        !read.IsCancellationRequested && CanRetry((error as FilewayException)?.Error))
                    {
                        _overlay.ReportError("目录刷新失败，正在使用上次读取的列表。");
                        return _episodeCache;
                    }
                }
                var candidates = await _remoteSubtitles!.ListAsync(origin, read.Token);
                return candidates.Select(item => new RemoteMediaOption(item.Resource, item.Size, false)).ToArray();
            }
            var selected = await _overlay.PlayerControls.PickDirectoryItemAsync(subtitles, Load, read.Token);
            if (selected is null || !IsCurrentSource(origin) || read.IsCancellationRequested || selected.Account != origin.Account) return;
            if (subtitles)
            {
                await _session.AddSubtitleAsync(new RemotePlaybackInput(selected), read.Token);
                if (!read.IsCancellationRequested && IsCurrentSource(origin))
                    _overlay.PlayerControls.ShowNotice("已提交字幕文件 · " + selected.DisplayName, informational: true);
            }
            else await SwitchSourceAsync(origin, selected);
        }
        catch (OperationCanceledException) when (read.IsCancellationRequested) { }
        catch (Exception error)
        {
            if (IsCurrentSource(origin)) _overlay.ReportError((subtitles ? "字幕加载失败，请检查字幕格式。" : "同目录视频加载失败。") +
                MainPage.ErrorMessage(error));
        }
        finally
        {
            read.Cancel();
            _pickerRead = null;
            _subtitlePickerOpen = false;
        }
    }

    private async Task AddLocalSubtitleAsync()
    {
        if (_disposed || _detached || _closing || _subtitlePickerOpen || _watchCancellation.IsCancellationRequested) return;
        _subtitlePickerOpen = true;
        var generation = Interlocked.Increment(ref _subtitlePickerGeneration);
        var origin = _session.Snapshot;
        var cancellation = _watchCancellation.Token;
        var failureStage = PlaybackDiagnosticEvent.SubtitlePickerConstructionFailed;
        try
        {
            var picker = new FileOpenPicker();
            failureStage = PlaybackDiagnosticEvent.SubtitlePickerConfigurationFailed;
            picker.CommitButtonText = "添加字幕";
            picker.SuggestedStartLocation = PickerLocationId.VideosLibrary;
            picker.ViewMode = PickerViewMode.List;
            picker.SettingsIdentifier = Environment.GetEnvironmentVariable("FILEWAY_WINDOWS_DATA_ROOT") is null
                ? "Fileway.LocalSubtitle" : "Fileway.LocalSubtitle.Verification";
            WinRT.Interop.InitializeWithWindow.Initialize(picker, _window);
            foreach (var extension in LocalSubtitlePolicy.Extensions) picker.FileTypeFilter.Add(extension);
            failureStage = PlaybackDiagnosticEvent.SubtitlePickerOpenFailed;
            var file = await picker.PickSingleFileAsync().AsTask(cancellation);
            if (file is null || !IsCurrentSubtitleRequest(generation, origin)) return;

            failureStage = PlaybackDiagnosticEvent.SubtitleFileInspectFailed;
            // Validate the path and format before filesystem I/O. The picker
            // returns a path; only its metadata is inspected, never its bytes.
            var rejection = LocalSubtitlePolicy.GetRejection(file.Path, 0);
            (string Name, long Length) properties = ("", 0);
            if (rejection is null)
            {
                properties = await Task.Run(() =>
                {
                    cancellation.ThrowIfCancellationRequested();
                    var localFile = new FileInfo(file.Path);
                    return (localFile.Name, localFile.Length);
                }, cancellation);
                rejection = LocalSubtitlePolicy.GetRejection(file.Path, properties.Length);
            }
            if (!IsCurrentSubtitleRequest(generation, origin)) return;
            if (rejection is not null)
            {
                await OnUiAsync(() => { if (IsCurrentSubtitleRequest(generation, origin)) _overlay.ReportError(rejection); });
                return;
            }

            Task? loading = null;
            failureStage = PlaybackDiagnosticEvent.SubtitleLoadFailed;
            // Recheck on the owner UI thread immediately before dispatch. A
            // completed picker may otherwise outlive closing or a new session.
            await OnUiAsync(() =>
            {
                if (IsCurrentSubtitleRequest(generation, origin))
                    loading = _session.AddSubtitleAsync(new LocalPlaybackInput(file.Path, properties.Name), cancellation);
            });
            if (loading is not null)
            {
                await loading;
                if (IsCurrentSubtitleRequest(generation, origin))
                    _overlay.PlayerControls.ShowNotice("已提交字幕文件 · " + properties.Name, informational: true);
            }
        }
        catch (OperationCanceledException) { }
        catch (Exception error)
        {
            _responsiveness?.Record(failureStage, error.HResult);
            var message = failureStage is PlaybackDiagnosticEvent.SubtitlePickerConstructionFailed or
                PlaybackDiagnosticEvent.SubtitlePickerConfigurationFailed or PlaybackDiagnosticEvent.SubtitlePickerOpenFailed
                ? "文件选择器未能打开，请重试。"
                : "字幕未能加载，请检查文件格式后重试。";
            if (IsCurrentSubtitleRequest(generation, origin))
                await OnUiAsync(() =>
                {
                    if (IsCurrentSubtitleRequest(generation, origin))
                        _overlay.ReportError(message);
                });
        }
        finally
        {
            if (DispatcherQueue.HasThreadAccess) _subtitlePickerOpen = false;
            else DispatcherQueue.TryEnqueue(() => _subtitlePickerOpen = false);
        }
    }

    private void BeginClose()
    {
        if (_closing || _disposed) return;
        SaveWindowSize(); _bufferingTimer.Stop(); _boundsTimer.Stop();
        CancelVideoGestures();
        _closing = true;
        _qualityRead?.Cancel();
        _pickerRead?.Cancel();
        _sequenceRead?.Cancel();
        _snapshotDispatcher.BeginClosing();
        Interlocked.Increment(ref _subtitlePickerGeneration);
        ShowState($"正在关闭{MediaName}", "正在释放播放资源…", loading: true);
        _ = CloseSessionAsync();
    }
    private void SaveWindowSize()
    {
        if (_mediaPresentation != MediaPresentation.Video || _audioAutoSized || _disposed || _miniMode || FullscreenGeometry || NativePlayerOverlay.IsZoomed(_window)) return;
        try
        {
            if (PresentationPreferences.RememberPlayerSize) PresentationPreferences.PlayerSize = WindowSizeInDips();
        }
        catch (Exception) { /* Window geometry is optional; never interfere with close. */ }
    }
    private (int Width, int Height) WindowSizeInDips()
    {
        var dpi = NativeVideoWindow.GetDpiForWindow(_window);
        var scale = dpi == 0 ? 1 : dpi / 96d;
        var size = AppWindow.Size;
        return ((int)Math.Round(size.Width / scale), (int)Math.Round(size.Height / scale));
    }
    private async Task CloseSessionAsync()
    {
        try
        {
            try { await _session.StopAsync(CancellationToken.None); }
            catch (Exception) { /* Disposal still owns native renderer teardown. */ }
            await _session.DisposeAsync();
        }
        catch (Exception exception)
        {
            if (_disposed || _detached) return;
            _closing = false;
            ShowState($"暂时无法关闭{MediaName}", MainPage.ErrorMessage(exception), loading: false);
        }
    }

    public ValueTask DetachAsync(CancellationToken cancellationToken) => OnUiAsync(() =>
    {
        if (_disposed) return;
        CancelVideoGestures();
        _responsiveness?.Dispose();
        _snapshotDispatcher.Stop();
        Interlocked.Increment(ref _subtitlePickerGeneration);
        _detached = true; _watchCancellation.Cancel(); _overlay.Hide(); UpdateVideoVisibility();
    });

    public ValueTask DisposeAsync() => OnUiAsync(() =>
    {
        if (_disposed) return;
        CancelVideoGestures();
        _videoGestureTimer.Tick -= VideoGestureTimer_Tick;
        _responsiveness?.Dispose();
        _snapshotDispatcher.Stop();
        Interlocked.Increment(ref _subtitlePickerGeneration);
        _disposed = true; _detached = true; _watchCancellation.Cancel();
        _overlay.AddSubtitleRequested -= Overlay_AddSubtitleRequested;
        _overlay.Dispose();
        if (_root.XamlRoot is not null) _root.XamlRoot.Changed -= Root_Changed;
        NativeVideoWindow.RemoveWindowSubclass(_window, _windowProcedure, 1);
        if (_child != 0) { NativeVideoWindow.RemoveWindowSubclass(_child, _windowProcedure, 3); NativeVideoWindow.DestroyWindow(_child); _child = 0; }
        _watchCancellation.Dispose();
        Close();
    });

    private ValueTask OnUiAsync(Action action)
    {
        if (DispatcherQueue.HasThreadAccess) { action(); return ValueTask.CompletedTask; }
        var completion = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        if (!DispatcherQueue.TryEnqueue(() => { try { action(); completion.TrySetResult(); } catch (Exception exception) { completion.TrySetException(exception); } })) completion.TrySetException(new InvalidOperationException("播放窗口调度器已关闭。"));
        return new ValueTask(completion.Task);
    }
}

internal static class NativeVideoWindow
{
    [StructLayout(LayoutKind.Sequential)] internal struct FrameMargins { internal int Left, Right, Top, Bottom; }
    [DllImport("dwmapi.dll", ExactSpelling = true)] internal static extern int DwmExtendFrameIntoClientArea(nint window, ref FrameMargins margins);
    internal delegate nint SubclassProc(nint window, uint message, nuint wParam, nint lParam, nuint subclassId, nuint reference);
    [StructLayout(LayoutKind.Sequential)]
    internal struct NativePoint { internal int X; internal int Y; }
    [StructLayout(LayoutKind.Sequential)]
    internal struct MinMaxInfo { internal NativePoint Reserved; internal NativePoint MaximumSize; internal NativePoint MaximumPosition; internal NativePoint MinimumTrackSize; internal NativePoint MaximumTrackSize; }
    [StructLayout(LayoutKind.Sequential)]
    internal struct MonitorInfo { internal int Size; internal NativePlayerOverlay.Rect Monitor; internal NativePlayerOverlay.Rect Work; internal uint Flags; }

    [DllImport("user32.dll", CharSet = CharSet.Unicode, ExactSpelling = true, SetLastError = true)]
    internal static extern nint CreateWindowExW(uint exStyle, string className, string windowName, uint style, int x, int y, int width, int height, nint parent, nint menu, nint instance, nint parameter);
    [DllImport("user32.dll", ExactSpelling = true, SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    internal static extern bool SetWindowPos(nint window, nint insertAfter, int x, int y, int width, int height, uint flags);
    [DllImport("user32.dll", ExactSpelling = true, SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    internal static extern bool ShowWindow(nint window, int command);
    [DllImport("user32.dll", ExactSpelling = true)]
    internal static extern nint GetWindow(nint window, uint command);
    [DllImport("user32.dll", ExactSpelling = true)]
    internal static extern nint SetFocus(nint window);
    [DllImport("user32.dll", ExactSpelling = true)] internal static extern nint SetCapture(nint window);
    [DllImport("user32.dll", ExactSpelling = true)] internal static extern nint GetCapture();
    [DllImport("user32.dll", ExactSpelling = true)] [return: MarshalAs(UnmanagedType.Bool)] internal static extern bool ReleaseCapture();
    [DllImport("user32.dll", ExactSpelling = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    internal static extern bool ClientToScreen(nint window, ref NativePoint point);
    [DllImport("user32.dll", ExactSpelling = true)]
    internal static extern uint GetDoubleClickTime();
    [DllImport("user32.dll", ExactSpelling = true)]
    internal static extern uint GetDpiForWindow(nint window);
    [DllImport("user32.dll", ExactSpelling = true, SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    internal static extern bool DestroyWindow(nint window);
    [DllImport("dwmapi.dll", ExactSpelling = true)]
    internal static extern int DwmSetWindowAttribute(nint window, uint attribute, ref int value, int size);
    [DllImport("comctl32.dll", ExactSpelling = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    internal static extern bool SetWindowSubclass(nint window, SubclassProc procedure, nuint id, nuint reference);
    [DllImport("comctl32.dll", ExactSpelling = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    internal static extern bool RemoveWindowSubclass(nint window, SubclassProc procedure, nuint id);
    [DllImport("comctl32.dll", ExactSpelling = true)]
    internal static extern nint DefSubclassProc(nint window, uint message, nuint wParam, nint lParam);
    [DllImport("user32.dll", ExactSpelling = true)] internal static extern nint MonitorFromWindow(nint window, uint flags);
    [DllImport("user32.dll", ExactSpelling = true)] [return: MarshalAs(UnmanagedType.Bool)]
    internal static extern bool GetMonitorInfoW(nint monitor, ref MonitorInfo info);
    [DllImport("user32.dll", ExactSpelling = true)] internal static extern int GetSystemMetricsForDpi(int index, uint dpi);
}
