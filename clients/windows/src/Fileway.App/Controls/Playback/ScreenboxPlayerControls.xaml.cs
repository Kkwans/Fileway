// Adapted from Screenbox 6870eb0 PlayerControls, SeekBar and PlaybackSpeedControl.
// GPL-3.0; upstream attribution and modification record: licenses/screenbox-ui.md.
using System.Globalization;
using Fileway.App.MediaSurfaces;
using Fileway.Core.Contracts;
using Microsoft.UI.Dispatching;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Automation.Peers;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Animation;
using Microsoft.UI.Xaml.Markup;
using VirtualKey = Windows.System.VirtualKey;
using Windows.UI.ViewManagement;

namespace Fileway.App.Controls.Playback;

public sealed partial class ScreenboxPlayerControls : UserControl, IDisposable
{
    private const double ExpandedControlsMinWidth = 1000;
    private const double AudioControlsMinWidth = 480;
    private readonly IPlaybackSession _session;
    private readonly PlaybackResponsivenessDiagnostics? _responsiveness;
    private readonly CancellationTokenSource _lifetime = new();
    private readonly DispatcherQueueTimer _hideTimer;
    private readonly DispatcherQueueTimer _resumeTimer;
    private readonly HashSet<(Guid SessionId, TimeSpan Position, PlaybackResumeMode Mode)> _shownResumePrompts = [];
    private PlaybackResumePrompt? _visibleResumePrompt;
    private readonly UISettings _uiSettings = new();
    private PlaybackSnapshot _snapshot;
    private SubtitlePreferences _subtitlePreferences = PresentationPreferences.Subtitles;
    private (double Width, double Height, double? Aspect, bool Fullscreen)? _lastSubtitleViewport;
    private (double Width, double Height, bool Fullscreen)? _pendingSubtitleViewport;
    private bool _viewportUpdating;
    private static readonly string[] DefaultFontChoices = ["默认（影片 / 系统字体）"];
    private readonly Dictionary<Microsoft.UI.Input.InputSystemCursorShape, Microsoft.UI.Input.InputSystemCursor> _windowCursors = [];
    private Microsoft.UI.Input.InputSystemCursorShape? _windowCursorShape;
    internal void SetWindowCursor(Microsoft.UI.Input.InputSystemCursorShape shape)
    {
        if (_disposed || _windowCursorShape == shape) return;
        if (!_windowCursors.TryGetValue(shape, out var cursor)) _windowCursors[shape] = cursor = Microsoft.UI.Input.InputSystemCursor.Create(shape);
        ProtectedCursor = cursor; _windowCursorShape = shape;
    }
    private SubtitlePreferences? _pendingSubtitlePreferences;
    private bool _subtitleStyleRunning;
    private double? _seekTarget;
    private double? _queuedSeek;
    private bool _dispatchingSeek;
    private long _seekRequest;
    private long _seekRequestedAt;
    private readonly DispatcherQueueTimer _noticeTimer;
    private bool _applying;
    private bool _painted;
    private string? _layoutState;
    private PlaybackChapter? _displayedChapter;
    private (long Position, long? Duration)? _displayedClock;
    private (bool Loading, bool Seeking, double? Percent) _busyState;
    private long _lastActivity;
    private long _lastHideSettingRead;
    private TimeSpan _hideAfter;
    private bool _seeking;
    private bool _keyboardSeeking;
    private readonly PlaybackSeekEditBuffer _seekEdits = new();
    private bool _menuOpen;
    private bool _fullscreen;
    private bool _audioOnly;
    private bool _windowMaximized;
    private bool _nextVideoAvailable;
    private CinemaVersion? _cinemaVersion;
    internal string? CompatibilityQuality { get; set; }
    private bool _disposed;
    private Storyboard? _fade;
    private ScreenboxSpeedControl? _speedControl;
    private ScreenboxVolumeControl? _volumeControl;
    private readonly ScreenboxVolumeControl _inlineVolumeControl;
    private ScreenboxTrackPicker? _trackPicker;
    private FlyoutBase? _activeFlyout;
    private readonly PlaybackSettingsHandoff _settingsHandoff = new();
    private Flyout? _subtitleStyleFlyout;
    private double? _pendingRate;
    private double? _pendingVolume;
    private bool _rateRunning;
    private bool _volumeRunning;
    private double? _lastQueuedSubtitleSafeArea;
    private double? _pendingSubtitleSafeArea;
    private bool _subtitleSafeAreaRunning;
    private Func<SystemBackdrop?>? _flyoutBackdropFactory;
    private Action<FrameworkElement, FrameworkElement, Style?, Action>? _showNativeSettings;
    private Action? _closeNativeSettings;
    private Action? _activeSettingsClosed;
    private bool _nativeSettingsOpen;
    private Func<bool>? _observeMouseMovement;
    private Action? _synchronizePointerPosition;

    public ScreenboxPlayerControls(IPlaybackSession session) : this(session, null) { }

    internal ScreenboxPlayerControls(IPlaybackSession session, PlaybackResponsivenessDiagnostics? responsiveness)
    {
        _session = session;
        _responsiveness = responsiveness;
        _snapshot = session.Snapshot;
        InitializeComponent();
        _inlineVolumeControl = new ScreenboxVolumeControl(_snapshot.Volume, _snapshot.IsMuted, RequestVolume,
            async muted => await RunAsync(token => _session.SetMutedAsync(muted, token)));
        _inlineVolumeControl.UseInlineLayout();
        InlineVolumeHost.Content = _inlineVolumeControl;
        InitializeTransportToolTips();
        _hideTimer = DispatcherQueue.CreateTimer();
        _hideAfter = TimeSpan.FromSeconds(PresentationPreferences.ControlsHideSeconds);
        _lastHideSettingRead = TimeProvider.System.GetTimestamp();
        _hideTimer.Interval = _hideAfter;
        _hideTimer.IsRepeating = false;
        _hideTimer.Tick += HideTimer_Tick;
        _resumeTimer = DispatcherQueue.CreateTimer();
        _resumeTimer.Interval = TimeSpan.FromSeconds(6);
        _resumeTimer.IsRepeating = false;
        _resumeTimer.Tick += ResumeTimer_Tick;
        _noticeTimer = DispatcherQueue.CreateTimer();
        _noticeTimer.IsRepeating = false;
        _noticeTimer.Tick += (_, _) => { Notice.IsOpen = false; NotifyActivity(); };
        SeekSlider.AddHandler(PointerPressedEvent, new PointerEventHandler(Seek_PointerPressed), true);
        SeekSlider.AddHandler(PointerReleasedEvent, new PointerEventHandler(Seek_PointerReleased), true);
        SeekSlider.AddHandler(PointerCanceledEvent, new PointerEventHandler(Seek_PointerCanceled), true);
        SeekSlider.AddHandler(PointerCaptureLostEvent, new PointerEventHandler(Seek_PointerCaptureLost), true);
        SeekSlider.PreviewKeyDown += Seek_PreviewKeyDown;
        SeekSlider.LostFocus += Seek_LostFocus;
        Loaded += Controls_Loaded;
        Unloaded += Controls_Unloaded;
        SizeChanged += Controls_SizeChanged;
        BottomBar.SizeChanged += BottomBar_SizeChanged;
        ControlsVisibilityChanged += Controls_SafeAreaVisibilityChanged;
        ApplySnapshot(_snapshot);
    }

    public event EventHandler? CloseRequested;
    public event EventHandler? MinimizeRequested;
    public event EventHandler? MaximizeRequested;
    public event EventHandler? ToggleFullscreenRequested;
    public event EventHandler? AddSubtitleRequested;
    public event EventHandler? RemoteSubtitleRequested;
    public event EventHandler? EpisodeRequested;
    internal event EventHandler? NextVideoRequested;
    public event EventHandler<string>? QualitySelected;
    public event EventHandler? MiniWindowRequested;
    internal bool SupportsRemoteSubtitles { get; set; }
    internal bool SupportsEpisodes { get; set; }
    internal bool SupportsCompatibilityPlayback { get; set; }
    public event EventHandler? ControlsVisibilityChanged;
    public event EventHandler? MaterialBoundsChanged;
    public bool ControlsVisible { get; private set; } = true;

    internal void SetPointerActivityObserver(Func<bool> observeMouseMovement, Action synchronizePosition)
    {
        ArgumentNullException.ThrowIfNull(observeMouseMovement);
        ArgumentNullException.ThrowIfNull(synchronizePosition);
        _observeMouseMovement = observeMouseMovement;
        _synchronizePointerPosition = synchronizePosition;
        synchronizePosition();
    }

    internal void SetNativeSettingsHost(Action<FrameworkElement, FrameworkElement, Style?, Action>? show, Action? close)
    {
        if (_disposed) return;
        _settingsHandoff.Invalidate();
        CloseSettingsFlyout();
        _showNativeSettings = show;
        _closeNativeSettings = close;
    }

    public void SetMaterialAvailable(bool available, bool highContrast = false)
    {
        if (_disposed) return;
        var theme = (ResourceDictionary)Resources.ThemeDictionaries[highContrast ? "HighContrast" : "Default"];
        // The signature remains compatible with the host; normal HUD masks
        // are independent of native material support or transparency effects.
        TopBar.Background = (Brush)theme[highContrast ? "PlayerFallbackSurface" : "PlayerTopGradient"];
        BottomBar.Background = (Brush)theme[highContrast ? "PlayerFallbackSurface" : "PlayerBottomGradient"];
    }

    /// <summary>Supplies a fresh native backdrop for each popup. Null restores
    /// the presenter App Acrylic style; toolbar material belongs to the window.</summary>
    public void SetFlyoutBackdropFactory(Func<SystemBackdrop?>? factory)
    {
        if (_disposed) return;
        _flyoutBackdropFactory = factory;
        if (!_nativeSettingsOpen && _activeFlyout is { } flyout) ApplyFlyoutBackdrop(flyout);
    }

    /// <summary>Pure title space in this control's local DIPs, excluding buttons.
    /// The host converts its native pointer coordinates before testing this rect.</summary>
    public Windows.Foundation.Rect GetTitleBarDragBounds()
    {
        if (_disposed || !IsLoaded || !ControlsVisible || _fullscreen) return default;
        return TitleDragRegion.TransformToVisual(this).TransformBounds(
            new Windows.Foundation.Rect(0, 0, TitleDragRegion.ActualWidth, TitleDragRegion.ActualHeight));
    }

    public Windows.Foundation.Rect GetMaximizeButtonBounds()
    {
        if (_disposed || !IsLoaded || !ControlsVisible || _fullscreen) return default;
        return MaximizeButton.TransformToVisual(this).TransformBounds(
            new Windows.Foundation.Rect(0, 0, MaximizeButton.ActualWidth, MaximizeButton.ActualHeight));
    }

    /// <summary>Visible edge regions in control-local DIPs for the native owner's
    /// material mask. A hidden HUD has no material area.</summary>
    public (double Top, double Bottom) GetMaterialInsets() => ControlsVisible
        ? (TopBar.ActualHeight, BottomBar.ActualHeight) : default;

    internal bool AudioOnly => _audioOnly;
    internal (FrameworkElement TopBar, FrameworkElement SeekBar)? SettingsPictureBounds => _audioOnly ? null : (TopBar, SeekSlider);

    // The owned XAML input site can receive the picture click before its parent
    // HWND's hit test. Edge chrome, menus and their controls are never video gestures.
    internal bool IsVideoBackground(Windows.Foundation.Point position) =>
        !_disposed && !_audioOnly && !_menuOpen && _snapshot.Error is null && _snapshot.Status != PlaybackStatus.Failed
        && ControlsVisible && ActualWidth > 0 && ActualHeight > 0
        && position.X >= 0 && position.X < ActualWidth
        && position.Y >= TopBar.ActualHeight && position.Y < ActualHeight - BottomBar.ActualHeight;

    public void SetWindowMaximized(bool maximized)
    {
        if (_windowMaximized == maximized) return;
        _windowMaximized = maximized;
        MaximizeIcon.IconName = maximized ? "copy" : "square";
        UpdateMaximizeAccessibility();
    }

    internal void SetAudioPresentation(bool audioOnly)
    {
        if (_disposed || _audioOnly == audioOnly) return;
        _audioOnly = audioOnly;
        if (audioOnly)
        {
            ResetSpritePreview();
            _lastSubtitleViewport = null;
            _pendingSubtitleViewport = null;
            _lastQueuedSubtitleSafeArea = null;
            _pendingSubtitleSafeArea = null;
        }
        var focused = XamlRoot is null ? null : FocusManager.GetFocusedElement(XamlRoot);
        var videoActionFocused = ReferenceEquals(focused, NextVideoButton) || ReferenceEquals(focused, ResolutionButton) ||
            ReferenceEquals(focused, SubtitleButton) || ReferenceEquals(focused, SubtitleStyleButton);
        CloseSettingsFlyout();
        var media = audioOnly ? "音频" : "视频";
        AutomationProperties.SetName(BackButton, $"关闭{media}并返回文件");
        AutomationProperties.SetName(MinimizeButton, $"最小化{media}窗口");
        AutomationProperties.SetName(CloseButton, $"关闭{media}窗口");
        ToolTipService.SetToolTip(CloseButton, $"关闭{media}");
        UpdateMaximizeAccessibility();
        UpdateBusyAccessibility(_snapshot.Status == PlaybackStatus.Seeking);
        UpdateTitle();
        UpdateVideoActions();
        UpdateDownloadRate();
        UpdateNextVideoVisibility();
        UpdateLayout(ActualWidth);
        if (audioOnly && videoActionFocused) MoreButton.Focus(FocusState.Keyboard);
        NotifyActivity();
        UpdateSubtitleSafeArea();
    }

    private void UpdateMaximizeAccessibility()
    {
        var action = _windowMaximized ? "还原" : "最大化";
        var media = _audioOnly ? "音频" : "视频";
        AutomationProperties.SetName(MaximizeButton, $"{action}{media}窗口");
        ToolTipService.SetToolTip(MaximizeButton, action);
    }

    public void ApplySnapshot(PlaybackSnapshot snapshot)
    {
        if (_disposed) return;
        var previous = _snapshot;
        var cinemaVersion = snapshot.CinemaSource is null ? null : (_session as ICinemaEpisodeSession)?.ActiveVersion;
        bool sourceChanged = !PlaybackSeekEditBuffer.SameSource(previous, _cinemaVersion, snapshot, cinemaVersion);
        if (sourceChanged)
        {
            _cinemaVersion = cinemaVersion;
            if (_session is ICinemaEpisodeSession { EpisodeQueue: not null })
            {
                AutomationProperties.SetName(NextVideoButton, "播放下一集");
                SetTransportToolTipText(NextVideoButton, "播放下一集");
            }
            if (_cinemaPicker is { } picker) CloseSettingsFlyout(picker);
            _seekTarget = _queuedSeek = null;
            ++_seekRequest;
            _seekEdits.Reset();
            _seeking = _keyboardSeeking = false;
            PreviewText.Visibility = Visibility.Collapsed;
            ResetSpritePreview();
            _spriteResource = snapshot.Origin;
            DismissResumePrompt(notifyActivity: false);
            _shownResumePrompts.Clear();
            Notice.IsOpen = false;
        }
        _snapshot = snapshot;
        // A style editor's capabilities belong to the source it was opened for.
        // Close only that editor once the new identity is current; leave the
        // live track picker and unrelated playback settings alone.
        if (sourceChanged && _subtitleStyleFlyout is { } subtitleStyle)
            CloseSettingsFlyout(subtitleStyle);
        bool refresh = !_painted || sourceChanged;
        _painted = true;
        bool statusChanged = refresh || previous.Status != snapshot.Status;
        bool durationChanged = refresh || previous.Duration != snapshot.Duration;
        bool tracksChanged = refresh || !ReferenceEquals(previous.Tracks, snapshot.Tracks);
        bool seekableChanged = refresh || previous.Seekable != snapshot.Seekable;
        if (refresh || previous.DisplayAspectRatio != snapshot.DisplayAspectRatio) UpdateSubtitleViewport();

        _episodePanel?.ApplyPosition(snapshot);
        _applying = true;
        try
        {
            if (refresh || previous.DisplayName != snapshot.DisplayName) UpdateTitle();
            if (statusChanged || previous.IsPaused != snapshot.IsPaused)
            {
                var pauseAction = PlaybackPausePolicy.GetAction(snapshot);
                PlayIcon.IconName = pauseAction.IconName;
                AutomationProperties.SetName(PlayButton, pauseAction.AutomationName);
                PlayButton.IsEnabled = snapshot.Status is PlaybackStatus.Playing or PlaybackStatus.Paused or PlaybackStatus.Ended or PlaybackStatus.Buffering;
            }
            if (durationChanged || seekableChanged)
                SeekSlider.IsEnabled = snapshot.Seekable && snapshot.Duration is { TotalSeconds: > 0 };
            if (_seekTarget is { } pending && _queuedSeek is null)
            {
                if (snapshot.ConfirmedPosition is { } confirmed && snapshot.Status != PlaybackStatus.Seeking &&
                    Math.Abs(confirmed.TotalSeconds - pending) <= 1.5)
                {
                    _responsiveness?.Record(PlaybackDiagnosticEvent.SeekPositionObserved, _seekRequest);
                    _seekTarget = null;
                }
                else if (TimeProvider.System.GetElapsedTime(_seekRequestedAt) > TimeSpan.FromSeconds(15) || snapshot.Error is not null)
                    _seekTarget = null;
            }
            if (!_seeking)
            {
                double maximum = Math.Max(1, snapshot.Duration?.TotalSeconds ?? 1);
                if (SeekSlider.Maximum != maximum) SeekSlider.Maximum = maximum;
                double value = Math.Clamp(_seekEdits.Target ?? _seekTarget ?? (snapshot.ConfirmedPosition ?? snapshot.Position).TotalSeconds, 0, maximum);
                if (SeekSlider.Value != value) SeekSlider.Value = value;
            }
            UpdateTime();
            UpdateChapterProgress();
            if (refresh || !ReferenceEquals(previous.Chapters, snapshot.Chapters))
                ChapterButton.Visibility = snapshot.Chapters is { Count: > 0 } ? Visibility.Visible : Visibility.Collapsed;
            var chapter = CurrentChapter(snapshot);
            if (refresh || !ReferenceEquals(_displayedChapter, chapter))
            {
                _displayedChapter = chapter;
                ChapterTitle.Text = chapter?.Title ?? "章节";
                SetTransportToolTipText(ChapterButton, chapter?.Title ?? "选择章节");
            }
            if (refresh || previous.PlaybackRate != snapshot.PlaybackRate)
            {
                var rate = FormatRate(snapshot.PlaybackRate);
                SpeedButton.Content = rate;
                AutomationProperties.SetName(SpeedButton, "播放速度 " + rate);
                _speedControl?.ApplyConfirmedRate(snapshot.PlaybackRate, _rateRunning);
            }
            if (refresh || previous.Volume != snapshot.Volume || previous.IsMuted != snapshot.IsMuted)
            {
                AutomationProperties.SetName(VolumeButton, $"音量 {snapshot.Volume:0}%");
                VolumeIcon.IconName = ScreenboxVolumeControl.IconFor(snapshot.Volume, snapshot.IsMuted);
                _volumeControl?.ApplyConfirmed(snapshot.Volume, snapshot.IsMuted, _volumeRunning);
                _inlineVolumeControl.ApplyConfirmed(snapshot.Volume, snapshot.IsMuted, _volumeRunning);
            }
            if (refresh || previous.DownloadBytesPerSecond != snapshot.DownloadBytesPerSecond) UpdateDownloadRate();
            UpdateDownloadStatus();
            if (tracksChanged)
            {
                _trackPicker?.ApplyTracks(snapshot.Tracks);
                AudioButton.Visibility = snapshot.Tracks.Any(track => track.Kind == MediaTrackKind.Audio) ? Visibility.Visible : Visibility.Collapsed;
            }
            if (tracksChanged || previous.SubtitleCapabilities != snapshot.SubtitleCapabilities ||
                previous.Diagnostics.VideoWidth != snapshot.Diagnostics.VideoWidth ||
                previous.Diagnostics.VideoHeight != snapshot.Diagnostics.VideoHeight)
                UpdateVideoActions();
            if (refresh || snapshot.Diagnostics.ProgressError != previous.Diagnostics.ProgressError)
            {
                var error = snapshot.Diagnostics.ProgressError;
                ProgressSyncText.Visibility = error is null ? Visibility.Collapsed : Visibility.Visible;
                ToolTipService.SetToolTip(ProgressSyncText, error?.Message);
                AutomationProperties.SetHelpText(ProgressSyncText, error?.Message ?? "");
                if (snapshot.CinemaSource is not null && error is not null) ShowNotice(error.Message, informational: true);
            }
        }
        finally { _applying = false; }
        if (statusChanged || seekableChanged || previous.ResumePrompt != snapshot.ResumePrompt) UpdateResumePrompt();
        if (!statusChanged) return;
        if (snapshot.Status is PlaybackStatus.Preparing or PlaybackStatus.Failed or PlaybackStatus.Ended) ShowControls();
        else if ((previous.Status == PlaybackStatus.Playing) != (snapshot.Status == PlaybackStatus.Playing) ||
            previous.Status == PlaybackStatus.Seeking && snapshot.Status is (PlaybackStatus.Paused or PlaybackStatus.Buffering))
            NotifyActivity();
    }

    // MpvPlaybackSession publishes chapters sorted by their start time.
    private static PlaybackChapter? CurrentChapter(PlaybackSnapshot snapshot)
    {
        if (snapshot.Chapters is not { Count: > 0 } chapters) return null;
        var position = snapshot.ConfirmedPosition ?? snapshot.Position;
        int low = 0, high = chapters.Count;
        while (low < high)
        {
            int mid = low + (high - low) / 2;
            if (chapters[mid].Position <= position) low = mid + 1;
            else high = mid;
        }
        return low > 0 ? chapters[low - 1] : null;
    }

    private void UpdateTitle()
    {
        var name = _snapshot.DisplayName;
        var extension = System.IO.Path.GetExtension(name).ToLowerInvariant();
        var showFilename = !_audioOnly && extension is (".mp4" or ".mkv" or ".webm" or ".mov" or ".avi" or ".m4v" or ".ts" or ".m2ts" or ".wmv" or ".flv" or ".mp3" or ".flac" or ".m4a" or ".wav" or ".ogg");
        var series = (_session as ICinemaEpisodeSession)?.EpisodeQueue?.SeriesTitle;
        TitleText.Text = series ?? (showFilename ? name[..^extension.Length] : name);
        SubtitleText.Text = series is not null && series != name ? name : "";
        SubtitleText.Visibility = SubtitleText.Text.Length > 0 ? Visibility.Visible : Visibility.Collapsed;
        ToolTipService.SetToolTip(TitleText, name);
    }

    private void UpdateVideoActions()
    {
        var hasSubtitles = !_audioOnly && _snapshot.Tracks.Any(track => track.Kind == MediaTrackKind.Subtitle);
        var caps = _snapshot.SubtitleCapabilities;
        SubtitleButton.Visibility = _audioOnly ? Visibility.Collapsed : Visibility.Visible;
        SubtitleStyleButton.Visibility = hasSubtitles && (caps.CanScale || caps.CanPosition || caps.CanDelay || caps.CanChangeFont) ? Visibility.Visible : Visibility.Collapsed;
        var resolution = SourceResolution(_snapshot);
        ResolutionButton.Visibility = !_audioOnly && (resolution is not null || SupportsCompatibilityPlayback) ? Visibility.Visible : Visibility.Collapsed;
        ResolutionText.Text = resolution ?? "画质";
        AutomationProperties.SetName(ResolutionButton, "当前视频流 " + ResolutionText.Text);
        SetTransportToolTipText(ResolutionButton, "当前视频流分辨率与播放信息");
    }

    internal void SetTransientLoading(bool loading, bool seeking)
    {
        if (_disposed) return;
        var next = (loading, loading && seeking, loading ? _snapshot.BufferingPercent : null);
        if (_busyState == next) return;
        _busyState = next;
        PlaybackBusyRing.IsActive = loading;
        PlaybackBusyRing.Visibility = loading ? Visibility.Visible : Visibility.Collapsed;
        PlaybackBusyText.Visibility = loading ? Visibility.Visible : Visibility.Collapsed;
        PlaybackBusyText.Text = _snapshot.BufferingPercent is { } percent ? $"正在缓冲 {percent:0}%" : seeking ? "正在跳转" : "正在缓冲";
        UpdateBusyAccessibility(seeking);
    }

    private void UpdateBusyAccessibility(bool seeking) =>
        AutomationProperties.SetName(PlaybackBusyRing, $"正在{(seeking ? "跳转" : "缓冲")}{(_audioOnly ? "音频" : "视频")}");

    public void SetFullscreen(bool fullscreen)
    {
        _fullscreen = fullscreen;
        WindowButtons.Visibility = fullscreen ? Visibility.Collapsed : Visibility.Visible;
        FullscreenIcon.IconName = fullscreen ? "minimize" : "maximize";
        AutomationProperties.SetName(FullscreenButton, fullscreen ? "退出全屏" : "全屏");
        SetTransportToolTipText(FullscreenButton, fullscreen ? "退出全屏（Esc）" : "全屏（F11）");
        UpdateSubtitleSafeArea();
    }

    public void NotifyActivity()
    {
        if (_disposed) return;
        _synchronizePointerPosition?.Invoke();
        ShowControls();
        if (_audioOnly || _snapshot.Status is not (PlaybackStatus.Playing or PlaybackStatus.Paused or PlaybackStatus.Buffering) ||
            _seeking || _menuOpen || _visibleResumePrompt is not null)
        {
            if (_hideTimer.IsRunning) _hideTimer.Stop();
            return;
        }
        _lastActivity = TimeProvider.System.GetTimestamp();
        if (_hideTimer.IsRunning) return;
        // Reading the setting hits the registry or the isolated preferences file. Avoid I/O per mouse move.
        if (TimeProvider.System.GetElapsedTime(_lastHideSettingRead, _lastActivity) >= TimeSpan.FromSeconds(1))
        {
            _hideAfter = TimeSpan.FromSeconds(PresentationPreferences.ControlsHideSeconds);
            _lastHideSettingRead = _lastActivity;
        }
        _hideTimer.Interval = _hideAfter;
        _hideTimer.Start();
    }

    public void ShowControls()
    {
        if (_disposed || ControlsVisible) return;
        // Hidden snapshots retain their data without allocating/rendering
        // buffer geometry. Refresh synchronously before revealing the HUD.
        UpdateChapterProgress(force: true);
        _fade?.Stop();
        Chrome.Opacity = 1;
        Chrome.IsHitTestVisible = true;
        ControlsVisible = true;
        ControlsVisibilityChanged?.Invoke(this, EventArgs.Empty);
    }

    private void Controls_Loaded(object sender, RoutedEventArgs args)
    {
        UpdateLayout(ActualWidth);
        UpdateResumePrompt();
        NotifyActivity(); UpdateSubtitleSafeArea(); NotifyMaterialBoundsChanged();
        RequestSubtitlePreferences(_subtitlePreferences);
    }

    private void Controls_Unloaded(object sender, RoutedEventArgs args)
    {
        _seekEdits.Reset();
        _seeking = _keyboardSeeking = _seekPointerOver = false;
        HideSeekPreview();
        CloseTransportToolTips();
        _settingsHandoff.Invalidate();
        CloseSettingsFlyout();
        _hideTimer.Stop();
        DismissResumePrompt(notifyActivity: false);
    }

    private void UpdateResumePrompt()
    {
        if (!IsLoaded) return;
        var prompt = _snapshot.ResumePrompt;
        if (prompt is null || prompt.Position <= TimeSpan.Zero || _snapshot.Status is PlaybackStatus.Closing or PlaybackStatus.Stopped or PlaybackStatus.Failed)
        {
            if (_visibleResumePrompt is not null) DismissResumePrompt();
            return;
        }
        ResumeActionButton.IsEnabled = _snapshot.Seekable && (prompt.Mode != PlaybackResumeMode.Resume || _session is IPlaybackResumeControl);
        if (_visibleResumePrompt == prompt) return;
        if (_visibleResumePrompt is not null) DismissResumePrompt();
        if (_shownResumePrompts.Contains((_session.Id, prompt.Position, prompt.Mode))) return;
        _visibleResumePrompt = prompt;
        ResumeText.Text = prompt.Mode == PlaybackResumeMode.Resume
            ? "将从 " + Clock(prompt.Position) + " 继续播放"
            : "上次播放至 " + Clock(prompt.Position);
        var action = prompt.Mode == PlaybackResumeMode.Resume ? "从头播放" : "跳转播放";
        ResumeActionButton.Content = action;
        AutomationProperties.SetName(ResumeActionButton, action);
        ResumeToast.Visibility = Visibility.Visible;
        _resumeTimer.Start();
        NotifyActivity();
    }

    private void DismissResumePrompt(bool notifyActivity = true)
    {
        _resumeTimer.Stop();
        if (_visibleResumePrompt is { } prompt) _shownResumePrompts.Add((_session.Id, prompt.Position, prompt.Mode));
        _visibleResumePrompt = null;
        var focused = XamlRoot is null ? null : FocusManager.GetFocusedElement(XamlRoot) as DependencyObject;
        while (focused is not null)
        {
            if (focused == ResumeToast) { PlayButton.Focus(FocusState.Keyboard); break; }
            focused = VisualTreeHelper.GetParent(focused);
        }
        ResumeToast.Visibility = Visibility.Collapsed;
        if (notifyActivity) NotifyActivity();
    }

    private void ResumeTimer_Tick(DispatcherQueueTimer sender, object args) => DismissResumePrompt();
    private void ResumeDismiss_Click(object sender, RoutedEventArgs args) => DismissResumePrompt();
    private async void ResumeAction_Click(object sender, RoutedEventArgs args)
    {
        if (_visibleResumePrompt is not { } prompt) return;
        DismissResumePrompt();
        await RunAsync(async token =>
        {
            if (prompt.Mode == PlaybackResumeMode.Resume)
            {
                if (_session is IPlaybackResumeControl resumeControl) await resumeControl.RestartFromBeginningAsync(token);
                return;
            }
            await _session.SeekAsync(prompt.Position, token);
            await _session.SetPausedAsync(false, token);
        });
    }

    private void HideTimer_Tick(DispatcherQueueTimer sender, object args)
    {
        if (_audioOnly || _snapshot.Status is not (PlaybackStatus.Playing or PlaybackStatus.Paused or PlaybackStatus.Buffering) || _seeking || _seekPointerOver || _menuOpen || Notice.IsOpen || _visibleResumePrompt is not null) return;
        var remaining = _hideAfter - TimeProvider.System.GetElapsedTime(_lastActivity);
        if (remaining > TimeSpan.FromMilliseconds(1))
        {
            sender.Interval = remaining;
            sender.Start();
            return;
        }
        ControlsVisible = false;
        Chrome.IsHitTestVisible = false;
        ControlsVisibilityChanged?.Invoke(this, EventArgs.Empty);
        var animations = true;
        try { animations = !PresentationPreferences.ReduceMotion && _uiSettings.AnimationsEnabled; } catch (System.Runtime.InteropServices.COMException) { animations = false; }
        if (!animations) { Chrome.Opacity = 0; return; }
        _fade = new Storyboard();
        var animation = new DoubleAnimation { To = 0, Duration = TimeSpan.FromMilliseconds(280), EasingFunction = new CubicEase { EasingMode = EasingMode.EaseOut } };
        Storyboard.SetTarget(animation, Chrome); Storyboard.SetTargetProperty(animation, "Opacity");
        _fade.Children.Add(animation); _fade.Begin();
    }

    private void Seek_PointerPressed(object sender, PointerRoutedEventArgs args)
    {
        if (_disposed || !SeekSlider.IsEnabled ||
            (args.Pointer.PointerDeviceType == Microsoft.UI.Input.PointerDeviceType.Mouse &&
                !args.GetCurrentPoint(SeekSlider).Properties.IsLeftButtonPressed) ||
            !_seekEdits.BeginPointer(args.Pointer.PointerId)) return;
        _keyboardSeeking = false;
        _seeking = true;
        ShowSeekPreview(SeekSlider.Value);
        NotifyActivity();
    }
    private async void Seek_PointerReleased(object sender, PointerRoutedEventArgs args)
    {
        if (_disposed ||
            (args.Pointer.PointerDeviceType == Microsoft.UI.Input.PointerDeviceType.Mouse &&
                args.GetCurrentPoint(SeekSlider).Properties.IsLeftButtonPressed) ||
            !_seekEdits.EndPointer(args.Pointer.PointerId)) return;
        var target = SeekSlider.Value;
        _seeking = false;
        PreviewText.Visibility = Visibility.Collapsed;
        if (!_seekPointerOver) HideSeekPreview();
        await CommitSeekAsync(target); NotifyActivity();
    }
    private void Seek_PointerCanceled(object sender, PointerRoutedEventArgs args) =>
        CancelSeekPointer(args.Pointer.PointerId);

    private void Seek_PointerCaptureLost(object sender, PointerRoutedEventArgs args)
    {
        var pointer = args.Pointer.PointerId;
        if (_disposed || _seekEdits.CaptureToken(pointer) is not { } token) return;
        // Slider may release capture inside its routed PointerReleased handler.
        // Let a normal release commit first. An interrupted drag must not leave
        // auto-hide or keyboard seeking locked, even if mouse IDs are reused.
        DispatcherQueue.TryEnqueue(DispatcherQueuePriority.Low, () => CancelSeekPointer(pointer, token));
    }

    private void CancelSeekPointer(uint pointer, long? token = null)
    {
        if (_disposed || !_seekEdits.EndPointer(pointer, token)) return;
        _seeking = false;
        _seekPointerOver = false;
        PreviewText.Visibility = Visibility.Collapsed;
        HideSeekPreview();
        ApplySnapshot(_session.Snapshot);
        NotifyActivity();
    }
    private void Seek_ValueChanged(object sender, RangeBaseValueChangedEventArgs args)
    {
        if (_disposed || _applying || !double.IsFinite(args.NewValue) || args.NewValue < 0) return;
        var target = args.NewValue;
        if (_seeking) ShowSeekPreview(target);
        UpdateClock(TimeSpan.FromSeconds(target));
        UpdateChapterProgress(edit: target);
        if (_seeking || !_seekEdits.Offer(target)) return;
        // A native UIA range edit has no release. Let the routed input finish,
        // then drain one latest value instead of posting a callback per change.
        if (!DispatcherQueue.TryEnqueue(DispatcherQueuePriority.Low, DrainSeekEdit))
            _seekEdits.Drain();
    }

    private async void DrainSeekEdit()
    {
        if (_seekEdits.Drain() is { } target && !_disposed && !_seeking)
            await CommitSeekAsync(target);
    }
    private void Seek_PreviewKeyDown(object sender, KeyRoutedEventArgs args)
    {
        if (_disposed || _seekEdits.HasPointer || !SeekSlider.IsEnabled || !IsSeekKey(args.Key)) return;
        _seekEdits.Cancel();
        _keyboardSeeking = true; _seeking = true; ShowSeekPreview(SeekSlider.Value); NotifyActivity();
    }
    private void Seek_LostFocus(object sender, RoutedEventArgs args)
    {
        if (!_keyboardSeeking) return;
        var focus = XamlRoot is null ? null : FocusManager.GetFocusedElement(XamlRoot) as DependencyObject;
        while (focus is not null) { if (focus == SeekSlider) return; focus = VisualTreeHelper.GetParent(focus); }
        _keyboardSeeking = false; _seeking = false; _seekEdits.Cancel();
        PreviewText.Visibility = Visibility.Collapsed; ApplySnapshot(_session.Snapshot); NotifyActivity();
        if (!_seekPointerOver) HideSeekPreview();
    }
    private async void Seek_KeyUp(object sender, KeyRoutedEventArgs args)
    {
        if (_disposed) return;
        if (IsSeekKey(args.Key) && _keyboardSeeking)
        {
            var target = SeekSlider.Value;
            _keyboardSeeking = false; _seeking = false; _seekEdits.Cancel(); PreviewText.Visibility = Visibility.Collapsed;
            if (!_seekPointerOver) HideSeekPreview();
            await CommitSeekAsync(target);
        }
        NotifyActivity();
    }
    private static bool IsSeekKey(VirtualKey key) => key is VirtualKey.Left or VirtualKey.Right or VirtualKey.Home or VirtualKey.End or VirtualKey.PageUp or VirtualKey.PageDown;
    private void UpdateTime()
    {
        var position = _seeking ? TimeSpan.FromSeconds(SeekSlider.Value)
            : (_seekEdits.Target ?? _seekTarget) is { } target ? TimeSpan.FromSeconds(target)
            : _snapshot.ConfirmedPosition ?? _snapshot.Position;
        UpdateClock(position);
    }

    private void UpdateClock(TimeSpan position)
    {
        var clock = (position.Ticks / TimeSpan.TicksPerSecond, _snapshot.Duration?.Ticks / TimeSpan.TicksPerSecond);
        if (_displayedClock == clock) return;
        _displayedClock = clock;
        TimeText.Text = Clock(position) + " / " + (_snapshot.Duration is { } duration ? Clock(duration) : "--:--");
        AutomationProperties.SetHelpText(SeekSlider, "当前位置 " + TimeText.Text);
    }
    private void UpdateChapterProgress(bool force = false, double? edit = null)
    {
        if (!ControlsVisible && !force) return;
        var duration = _snapshot.Duration?.TotalSeconds ?? 0;
        var position = edit ?? (_seeking ? SeekSlider.Value
            : _seekEdits.Target ?? _seekTarget ?? (_snapshot.ConfirmedPosition ?? _snapshot.Position).TotalSeconds);
        SeekSlider.ApplyTimeline(duration, position, _snapshot.BufferedRanges, _snapshot.Chapters);
    }

    private async Task CommitSeekAsync(double target)
    {
        _seekTarget = _queuedSeek = target;
        ++_seekRequest;
        if (_dispatchingSeek) return;
        _dispatchingSeek = true;
        try
        {
            // Preserve the current in-flight exact seek. During a burst, the next
            // command needs only the most recent requested position.
            while (!_disposed && _queuedSeek is { } next)
            {
                // A source switch can outrun the low-priority UI snapshot or an
                // in-flight seek. Do not seek the newly selected episode by mistake.
                var current = _session.Snapshot;
                var version = current.CinemaSource is null ? null : (_session as ICinemaEpisodeSession)?.ActiveVersion;
                if (!PlaybackSeekEditBuffer.SameSource(_snapshot, _cinemaVersion, current, version) ||
                    !current.Seekable || current.Duration is not { TotalSeconds: > 0 })
                {
                    _queuedSeek = _seekTarget = null;
                    ApplySnapshot(current);
                    break;
                }
                var request = _seekRequest;
                _queuedSeek = null;
                _seekRequestedAt = TimeProvider.System.GetTimestamp();
                _responsiveness?.Record(PlaybackDiagnosticEvent.SeekDispatched, request);
                try
                {
                    await _session.SeekAsync(TimeSpan.FromSeconds(next), _lifetime.Token);
                    _responsiveness?.Record(PlaybackDiagnosticEvent.SeekCommandAccepted, request);
                }
                catch (Exception error)
                {
                    if (_disposed || request != _seekRequest) continue;
                    _seekTarget = null;
                    if (error is not OperationCanceledException) ShowError(MainPage.ErrorMessage(error));
                }
                if (!_disposed && request == _seekRequest) ApplySnapshot(_session.Snapshot);
            }
        }
        finally { _dispatchingSeek = false; }
    }

    private void UpdateDownloadRate()
    {
        var rate = _snapshot.DownloadBytesPerSecond / 1_000_000;
        var known = rate is { } value && double.IsFinite(value) && value >= 0 && (!_audioOnly || Math.Round(value, 2) > 0);
        DownloadRateText.Visibility = known ? Visibility.Visible : Visibility.Collapsed;
        DownloadRateText.Text = known ? $"预加载 {rate!.Value:0.00} MB/s" : "";
        AutomationProperties.SetName(DownloadRateText, "上游网络" + DownloadRateText.Text);
        AutomationProperties.SetHelpText(DownloadRateText, "MB/s 使用每秒一百万字节；不包含磁盘缓存命中或交付速度。");
    }

    private PlaybackDownloadState? _displayedDownload;

    private void UpdateDownloadStatus()
    {
        // Position/volume frames often carry unchanged download evidence. Avoid
        // rebuilding text, accessibility help and tooltip objects on every frame.
        if (Equals(_displayedDownload, _snapshot.Download)) return;
        _displayedDownload = _snapshot.Download;
        var view = PlaybackDownloadPresentation.Create(_snapshot.Download);
        DownloadStatusRow.Visibility = view is null ? Visibility.Collapsed : Visibility.Visible;
        DownloadStatusText.Text = view?.StatusText ?? "";
        DownloadBytesText.Text = view?.BytesText ?? "";
        DownloadByteProgress.Visibility = view?.ShowProgress == true ? Visibility.Visible : Visibility.Collapsed;
        DownloadByteProgress.IsIndeterminate = view?.IsIndeterminate == true;
        DownloadByteProgress.Value = view?.ProgressValue ?? 0;
        ToolTipService.SetToolTip(DownloadStatusRow, view?.HelpText);
        AutomationProperties.SetHelpText(DownloadBytesText, view?.HelpText ?? "");
        AutomationProperties.SetHelpText(DownloadByteProgress, view?.HelpText ?? "");
        // No notification or activity reset: byte ticks must not keep the HUD open.
    }

    private void Chapter_Click(object sender, RoutedEventArgs args)
    {
        _responsiveness?.Record(PlaybackDiagnosticEvent.SettingsInput, 7);
        if (_snapshot.Chapters is not { Count: > 0 } chapters) return;
        var menu = new MenuFlyout();
        var current = chapters.LastOrDefault(chapter => chapter.Position <= (_snapshot.ConfirmedPosition ?? _snapshot.Position));
        foreach (var chapter in chapters)
        {
            var item = new RadioMenuFlyoutItem { Text = Clock(chapter.Position) + "  " + chapter.Title, GroupName = "Chapter", IsChecked = chapter == current, IsEnabled = _snapshot.Seekable };
            item.Click += async (_, _) => await RunAsync(token => _session.SeekAsync(chapter.Position, token));
            menu.Items.Add(item);
        }
        ShowFlyout(menu, ChapterContainer.Visibility == Visibility.Collapsed ? MoreButton : ChapterButton);
    }
    private async void Play_Click(object sender, RoutedEventArgs args) => await TogglePlayAsync();
    private async Task TogglePlayAsync() => await RunAsync(async token =>
    {
        var action = PlaybackPausePolicy.GetAction(_session.Snapshot);
        if (action.Restart) await _session.SeekAsync(TimeSpan.Zero, token);
        await _session.SetPausedAsync(action.TargetPaused, token);
    });
    private void NextVideo_Click(object sender, RoutedEventArgs args) => NextVideoRequested?.Invoke(this, EventArgs.Empty);
    internal void SetNextVideoAvailable(bool available)
    {
        _nextVideoAvailable = available;
        UpdateNextVideoVisibility();
    }

    private void UpdateNextVideoVisibility() =>
        NextVideoButton.Visibility = !_audioOnly && _nextVideoAvailable ? Visibility.Visible : Visibility.Collapsed;
    private void Close_Click(object sender, RoutedEventArgs args) => CloseRequested?.Invoke(this, EventArgs.Empty);
    private void Minimize_Click(object sender, RoutedEventArgs args) => MinimizeRequested?.Invoke(this, EventArgs.Empty);
    private void Maximize_Click(object sender, RoutedEventArgs args)
    {
        NotifyActivity();
        MaximizeRequested?.Invoke(this, EventArgs.Empty);
    }
    private void Fullscreen_Click(object sender, RoutedEventArgs args)
    {
        _responsiveness?.Record(PlaybackDiagnosticEvent.FullscreenInput);
        ToggleFullscreenRequested?.Invoke(this, EventArgs.Empty);
    }

    private void Audio_Click(object sender, RoutedEventArgs args) { _responsiveness?.Record(PlaybackDiagnosticEvent.SettingsInput, 1); ShowTracks(AudioButton, MediaTrackKind.Audio); }
    private void Subtitle_Click(object sender, RoutedEventArgs args) { _responsiveness?.Record(PlaybackDiagnosticEvent.SettingsInput, 2); ShowTracks(SubtitleButton, MediaTrackKind.Subtitle); }
    private string? SourceResolution(PlaybackSnapshot snapshot)
    {
        if (_audioOnly || snapshot.Diagnostics is not { VideoWidth: > 0, VideoHeight: > 0 } d) return null;
        return (d.VideoWidth.Value, d.VideoHeight.Value) switch
        {
            (7680, 4320) => "8K",
            (3840 or 4096, 2160) => "4K",
            (2560, 1440) => "1440p",
            (1920, 1080) => "1080p",
            (1280, 720) => "720p",
            var (width, height) => $"{width}×{height}",
        };
    }

    private static MenuFlyoutItem SourceResolutionItem(string resolution) =>
        new() { Text = "当前视频流 · " + resolution, IsEnabled = false };

    private void Resolution_Click(object sender, RoutedEventArgs args)
    {
        _responsiveness?.Record(PlaybackDiagnosticEvent.SettingsInput, 8);
        if (_disposed || _audioOnly) return;
        var menu = new MenuFlyout();
        if (SourceResolution(_snapshot) is { } resolution)
        {
            menu.Items.Add(SourceResolutionItem(resolution));
            menu.Items.Add(new MenuFlyoutSeparator());
        }
        if (SupportsCompatibilityPlayback)
        {
            foreach (var (label, quality) in new[] { ("播放原文件", "source"), ("兼容播放 · 2160p", "2160p"),
                ("兼容播放 · 1080p", "1080p"), ("兼容播放 · 720p", "720p"), ("兼容播放 · 480p", "480p") })
            {
                bool requested = quality == (CompatibilityQuality ?? "source");
                var item = new MenuFlyoutItem { Text = requested ? label + "  ·  当前请求" : label };
                item.Click += (_, _) =>
                {
                    CloseSettingsFlyout(menu);
                    if (!_audioOnly && !_disposed)
                        QualitySelected?.Invoke(this, quality);
                };
                menu.Items.Add(item);
            }
            menu.Items.Add(new MenuFlyoutSeparator());
        }
        var info = new MenuFlyoutItem { Text = "媒体信息…" };
        info.Click += (_, _) => QueueSettingsHandoff(menu, audioOnly: false, ShowMediaInformation);
        menu.Items.Add(info);
        ShowFlyout(menu, ResolutionButton.Visibility == Visibility.Visible ? ResolutionButton : MoreButton);
    }
    internal static string PlaybackOriginLabel(CinemaSource? source, bool download, bool remote) => source switch
    {
        CinemaSource.UGreen => "绿联影视",
        CinemaSource.Fileway => Localization.IsEnglish ? "Fileway Cinema" : "栖卷影视",
        _ => download ? "下载任务" : remote ? "服务器文件" : "本地文件",
    };

    private void ShowMediaInformation()
    {
        if (_disposed || _audioOnly) return;
        var d = _snapshot.Diagnostics;
        var panel = new StackPanel { Width = 300, Margin = new Thickness(20), Spacing = 16 };
        panel.Children.Add(new TextBlock { Text = "媒体信息", FontSize = 16, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold });
        panel.Children.Add(new TextBlock { Text = _cinemaVersion?.DisplayName ?? _snapshot.DisplayName, TextWrapping = TextWrapping.Wrap, IsTextSelectionEnabled = true });
        var origin = PlaybackOriginLabel(_snapshot.CinemaSource, _snapshot.Download is not null, _snapshot.Origin is not null);
        var mode = CompatibilityQuality is { } quality ? $"兼容播放（请求 {quality}）" : "直接播放";
        var dimensions = d is { VideoWidth: > 0, VideoHeight: > 0 } ? $"{d.VideoWidth} × {d.VideoHeight}" : "未知";
        var range = d.SourceDynamicRange?.ToLowerInvariant() switch
        {
            "pq" => "PQ（HDR 信号）",
            "hlg" => "HLG（HDR 信号）",
            "sdr" => "SDR",
            _ => "未知",
        };
        var systemHdr = d.DisplayHdrEnabled switch { true => "已开启", false => "未开启", null => "尚未确认" };
        void Section(string label, string body)
        {
            var group = new StackPanel { Spacing = 6 };
            group.Children.Add(new TextBlock { Text = label, Opacity = .76, FontSize = 12 });
            group.Children.Add(new TextBlock { Text = body, TextWrapping = TextWrapping.Wrap, LineHeight = 23,
                IsTextSelectionEnabled = true });
            panel.Children.Add(group);
        }
        Section("播放来源", $"{origin}  ·  {mode}");
        Section("当前视频流", $"{dimensions}  ·  {range}\n视频  {d.VideoCodec ?? "未知"}    音频  {d.AudioCodec ?? "未知"}\n解码方式  {d.Decoder ?? "未知"}");
        Section("显示与输出", $"渲染接口  {d.ActualOutputMode ?? "未知"}\n系统 HDR  {systemHdr}\n输出色彩空间  {d.SwapChainColorSpace ?? "尚未确认"}");
        ShowFlyout(new Flyout { Content = panel }, ResolutionButton.Visibility == Visibility.Visible ? ResolutionButton : MoreButton);
    }

    private void More_Click(object sender, RoutedEventArgs args)
    {
        _responsiveness?.Record(PlaybackDiagnosticEvent.SettingsInput, 6);
        var menu = new MenuFlyout();
        var audioOnly = _audioOnly;
        var adaptiveToolsHidden = AdaptiveTools.Visibility == Visibility.Collapsed;
        if (SourceResolution(_snapshot) is { } resolution)
        {
            menu.Items.Add(SourceResolutionItem(resolution));
            menu.Items.Add(new MenuFlyoutSeparator());
        }
        if ((!audioOnly || adaptiveToolsHidden) && _snapshot.Tracks.Any(track => track.Kind == MediaTrackKind.Audio))
            Add("音轨", "audio-lines", () => ShowTracks(MoreButton, MediaTrackKind.Audio), opensSettings: true);
        if (!audioOnly)
        {
            Add("字幕", "captions", () => ShowTracks(MoreButton, MediaTrackKind.Subtitle), opensSettings: true);
            if (SupportsEpisodes) Add(_snapshot.CinemaSource is null ? "同目录视频…" : "选集…", "list-video",
                () => EpisodeRequested?.Invoke(this, EventArgs.Empty));
        }
        if (!audioOnly) Add("媒体信息…", "info", ShowMediaInformation, opensSettings: true);
        Add("小窗模式", "picture-in-picture", () => MiniWindowRequested?.Invoke(this, EventArgs.Empty));
        if (!audioOnly)
        {
            if (SupportsCompatibilityPlayback) Add("切换画质…", "film-strip", () => Resolution_Click(MoreButton, args), opensSettings: true);
            if (SupportsRemoteSubtitles) Add("从服务器加载字幕…", "cloud-download", () => RemoteSubtitleRequested?.Invoke(this, EventArgs.Empty));
            if (SubtitleStyleButton.Visibility == Visibility.Visible) Add("字幕样式", "type", () => SubtitleStyle_Click(MoreButton, args), opensSettings: true);
        }
        if (!audioOnly || adaptiveToolsHidden) Add("播放速度 · " + FormatRate(_snapshot.PlaybackRate), "gauge", () => Speed_Click(MoreButton, args), opensSettings: true);
        if (_snapshot.Chapters is { Count: > 0 }) Add("章节", "book-open", () => Chapter_Click(MoreButton, args), opensSettings: true);
        menu.Items.Add(new MenuFlyoutSeparator());
        Add(audioOnly ? "提示时长" : "控件与提示", "type", ShowPresentationSettings, opensSettings: true);
        ShowFlyout(menu, MoreButton);

        void Add(string label, string iconName, Action action, bool opensSettings = false)
        {
            var icon = LucideIcon.Action(iconName);
            icon.Foreground = ThemePalette.Brush("FwTextPrimaryBrush", ElementTheme.Dark);
            var item = new MenuFlyoutItem { Text = label, Icon = icon };
            // Let native MenuFlyout light-dismiss finish before showing its child.
            if (opensSettings)
                item.Click += (_, _) => QueueSettingsHandoff(menu, audioOnly, action);
            else
                item.Click += (_, _) => DispatcherQueue.TryEnqueue(DispatcherQueuePriority.Low, () => { if (!_disposed && _audioOnly == audioOnly) action(); });
            menu.Items.Add(item);
        }
    }

    private void QueueSettingsHandoff(FlyoutBase menu, bool audioOnly, Action action)
    {
        if (_disposed || _audioOnly != audioOnly) return;
        _settingsHandoff.TryQueue(menu, callback => DispatcherQueue.TryEnqueue(DispatcherQueuePriority.Low, () => callback()), () =>
        {
            if (!_disposed && _audioOnly == audioOnly) action();
        });
    }

    private void ShowPresentationSettings()
    {
        var panel = new StackPanel { Width = 288, Margin = new Thickness(20), Spacing = 20 };
        panel.Children.Add(new TextBlock { Text = _audioOnly ? "提示时长" : "控件与提示", FontSize = 16, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold });
        if (!_audioOnly)
        {
            var controls = new Slider { Header = "控件自动隐藏（秒）", Minimum = 2, Maximum = 30, StepFrequency = 1, Value = PresentationPreferences.ControlsHideSeconds };
            controls.ValueChanged += (_, _) => { try { PresentationPreferences.ControlsHideSeconds = (int)controls.Value; _hideAfter = TimeSpan.FromSeconds(controls.Value); NotifyActivity(); } catch (Exception) { ShowError("无法保存控件隐藏偏好。"); } };
            panel.Children.Add(controls);
        }
        var toast = new Slider { Header = "提示自动消失（秒）", Minimum = 2, Maximum = 30, StepFrequency = 1, Value = PresentationPreferences.ToastSeconds };
        toast.ValueChanged += (_, _) => { try { PresentationPreferences.ToastSeconds = (int)toast.Value; } catch (Exception) { ShowError("无法保存提示时长。"); } };
        panel.Children.Add(toast);
        if (!_audioOnly)
            panel.Children.Add(new TextBlock { Text = "播放和暂停时均会隐藏；打开菜单时保留，键盘操作时重新显示。", FontSize = 12, Opacity = 0.7, TextWrapping = TextWrapping.Wrap });
        ShowFlyout(new Flyout { Content = panel }, MoreButton);
    }
    private void ShowTracks(FrameworkElement anchor, MediaTrackKind kind)
    {
        if (_audioOnly && kind == MediaTrackKind.Subtitle) return;
        Flyout? flyout = null;
        _trackPicker = new ScreenboxTrackPicker(kind, _snapshot.Tracks,
            async id => await RunAsync(token => _session.SelectTrackAsync(kind, id, token)),
            () => { CloseSettingsFlyout(flyout); AddSubtitleRequested?.Invoke(this, EventArgs.Empty); },
            SupportsRemoteSubtitles ? () =>
            {
                CloseSettingsFlyout(flyout);
                DispatcherQueue.TryEnqueue(DispatcherQueuePriority.Low, () =>
                {
                    if (!_disposed && !_audioOnly) RemoteSubtitleRequested?.Invoke(this, EventArgs.Empty);
                });
            } : null);
        flyout = new Flyout { Content = _trackPicker };
        ShowFlyout(flyout, anchor);
    }

    private void Speed_Click(object sender, RoutedEventArgs args)
    {
        _responsiveness?.Record(PlaybackDiagnosticEvent.SettingsInput, 3);
        _speedControl = new ScreenboxSpeedControl(_snapshot.PlaybackRate, RequestRate);
        var flyout = new Flyout { Content = _speedControl };
        ShowFlyout(flyout, SpeedButton);
    }

    private void Volume_Click(object sender, RoutedEventArgs args)
    {
        _responsiveness?.Record(PlaybackDiagnosticEvent.SettingsInput, 4);
        _volumeControl = new ScreenboxVolumeControl(_snapshot.Volume, _snapshot.IsMuted, RequestVolume,
            async muted => await RunAsync(token => _session.SetMutedAsync(muted, token)));
        var flyout = new Flyout { Content = _volumeControl };
        ShowFlyout(flyout, VolumeButton);
    }

    // Coalesce continuous native slider edits; keep engine commands ordered while
    // the UI remains responsive. Confirmed values still come from snapshots.
    private async void RequestRate(double rate)
    {
        _pendingRate = rate;
        if (_rateRunning) return;
        _rateRunning = true;
        try
        {
            while (!_disposed && _pendingRate is { } next)
            {
                _pendingRate = null;
                await RunAsync(async token =>
                {
                    await _session.SetRateAsync(next, token);
                    if (!_disposed) Announce(SpeedButton, "播放速度 " + FormatRate(_session.Snapshot.PlaybackRate));
                });
            }
        }
        finally { _rateRunning = false; if (!_disposed) _speedControl?.ApplyConfirmedRate(_session.Snapshot.PlaybackRate); }
    }

    private async void RequestVolume(double volume)
    {
        _pendingVolume = volume;
        if (_volumeRunning) return;
        _volumeRunning = true;
        try
        {
            while (!_disposed && _pendingVolume is { } next)
            {
                _pendingVolume = null;
                await RunAsync(token => _session.SetVolumeAsync(next, token));
            }
        }
        finally
        {
            _volumeRunning = false;
            if (!_disposed)
            {
                _volumeControl?.ApplyConfirmed(_session.Snapshot.Volume, _session.Snapshot.IsMuted);
                _inlineVolumeControl.ApplyConfirmed(_session.Snapshot.Volume, _session.Snapshot.IsMuted);
            }
        }
    }

    private async void SubtitleStyle_Click(object sender, RoutedEventArgs args)
    {
        if (_audioOnly) return;
        _responsiveness?.Record(PlaybackDiagnosticEvent.SettingsInput, 5);
        var caps = _snapshot.SubtitleCapabilities;
        var panel = new StackPanel { Spacing = 16, Width = 288, Margin = new Thickness(20) };
        panel.Children.Add(new TextBlock { Text = "字幕样式", FontSize = 16, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold });
        var position = new Slider { Header = "垂直位置（100 以上仅全屏生效）", Minimum = 0, Maximum = 150, Value = _subtitlePreferences.VerticalPositionPercent, StepFrequency = 1, IsEnabled = caps.CanPosition };
        var size = new Slider { Header = "字号", Minimum = 16, Maximum = 96, Value = _subtitlePreferences.FontSize, StepFrequency = 1, IsEnabled = caps.CanChangeFont };
        var scale = new Slider { Header = "大小比例", Minimum = 0.5, Maximum = 2, Value = _subtitlePreferences.Scale, StepFrequency = 0.05, IsEnabled = caps.CanScale };
        var delay = new NumberBox { Header = "字幕延迟（秒）", Minimum = -60, Maximum = 60,
            Value = _subtitlePreferences.Delay.TotalSeconds, SmallChange = 0.1, IsEnabled = caps.CanDelay,
            SpinButtonPlacementMode = NumberBoxSpinButtonPlacementMode.Inline };
        var delaySlider = new Slider { Minimum = -60, Maximum = 60, StepFrequency = .1, SmallChange = .1,
            Value = delay.Value, IsEnabled = caps.CanDelay };
        AutomationProperties.SetName(delaySlider, "字幕延迟（秒）");
        delaySlider.ValueChanged += (_, _) =>
        {
            if (!double.IsFinite(delay.Value) || Math.Abs(delay.Value - delaySlider.Value) >= .05)
                delay.Value = Math.Round(delaySlider.Value, 1);
        };
        delay.ValueChanged += (_, _) => { if (double.IsFinite(delay.Value)) delaySlider.Value = delay.Value; };
        var font = new Fileway.App.Controls.ChoiceBox { Header = "字体", HorizontalAlignment = HorizontalAlignment.Stretch, IsEnabled = caps.CanChangeFont, PlaceholderText = "正在读取系统字体…", MaxDropDownHeight = 280 };
        font.ItemsSource = string.IsNullOrEmpty(_subtitlePreferences.FontFamily) ? DefaultFontChoices : new[] { DefaultFontChoices[0], _subtitlePreferences.FontFamily };
        font.SelectedIndex = string.IsNullOrEmpty(_subtitlePreferences.FontFamily) ? 0 : 1;
        var margins = new ToggleSwitch { Header = "使用上下黑边放置字幕", IsOn = _subtitlePreferences.UseWindowArea, IsEnabled = caps.CanPosition, OnContent = "整个窗口", OffContent = "视频画面内" };
        var preserve = new CheckBox { Content = "保留 ASS 原始排版", IsChecked = !_subtitlePreferences.OverrideScriptStyle, Visibility = caps.PreservesScriptStyle ? Visibility.Visible : Visibility.Collapsed };
        panel.Children.Add(preserve); panel.Children.Add(position); panel.Children.Add(margins); panel.Children.Add(font); panel.Children.Add(size); panel.Children.Add(scale); panel.Children.Add(delay); panel.Children.Add(delaySlider);
        panel.Children.Add(new TextBlock { Text = caps.PreservesScriptStyle ? "保留影片字体与特效，位置可独立调整；移位可能影响特效与画面对齐。" : "窗口模式会保持字幕在可见范围内，全屏时可向下调整到黑边。", TextWrapping = TextWrapping.Wrap, Opacity = 0.7, FontSize = 12 });
        var flyout = new Flyout { Content = new ScrollViewer { Content = panel, MaxHeight = 560 } };
        void Apply()
        {
            ShowSliderValues();
            if (!ReferenceEquals(_subtitleStyleFlyout, flyout) || !double.IsFinite(delay.Value)) return;
            var editable = !caps.PreservesScriptStyle || preserve.IsChecked != true;
            position.IsEnabled = margins.IsEnabled = caps.CanPosition;
            size.IsEnabled = font.IsEnabled = caps.CanChangeFont && editable;
            scale.IsEnabled = caps.CanScale && editable;
            RequestSubtitlePreferences(new SubtitlePreferences(scale.Value, position.Value,
                font.SelectedIndex <= 0 ? null : font.SelectedItem as string, TimeSpan.FromSeconds(Math.Clamp(delay.Value, -60, 60)),
                caps.PreservesScriptStyle && preserve.IsChecked != true, margins.IsOn, size.Value));
        }
        void ShowSliderValues()
        {
            position.Header = $"垂直位置  ·  {position.Value:0}%" + (position.Value > 100 ? "（仅全屏）" : "");
            size.Header = $"字号  ·  {size.Value:0}";
            scale.Header = $"大小比例  ·  {scale.Value:P0}";
        }
        ShowSliderValues();
        var authorStyle = caps.PreservesScriptStyle && preserve.IsChecked == true;
        position.IsEnabled = margins.IsEnabled = caps.CanPosition;
        size.IsEnabled = font.IsEnabled = caps.CanChangeFont && !authorStyle;
        scale.IsEnabled = caps.CanScale && !authorStyle;
        position.ValueChanged += (_, _) => Apply(); size.ValueChanged += (_, _) => Apply(); scale.ValueChanged += (_, _) => Apply();
        delay.ValueChanged += (_, _) => Apply(); margins.Toggled += (_, _) => Apply();
        preserve.Checked += (_, _) => Apply(); preserve.Unchecked += (_, _) => Apply();
        _subtitleStyleFlyout = flyout;
        ShowFlyout(flyout, sender as FrameworkElement ?? SubtitleStyleButton, () =>
        {
            if (ReferenceEquals(_subtitleStyleFlyout, flyout)) _subtitleStyleFlyout = null;
        });
        var families = await InstalledFonts.GetAsync();
        if (_disposed || _activeFlyout != flyout) return;
        var names = DefaultFontChoices.Concat(families).ToArray();
        font.ItemsSource = names;
        font.SelectedItem = names.Contains(_subtitlePreferences.FontFamily) ? _subtitlePreferences.FontFamily : names[0];
        font.SelectionChanged += (_, _) => Apply();
    }

    private async void RequestSubtitlePreferences(SubtitlePreferences preferences)
    {
        _pendingSubtitlePreferences = preferences;
        if (_subtitleStyleRunning) return;
        _subtitleStyleRunning = true;
        try
        {
            while (!_disposed && _pendingSubtitlePreferences is { } next)
            {
                _pendingSubtitlePreferences = null;
                await RunAsync(async token =>
                {
                    await _session.SetSubtitlesAsync(next, token);
                    _subtitlePreferences = next;
                    UpdateSubtitleSafeArea();
                    await Task.Run(() => PresentationPreferences.Subtitles = next, token);
                }, notifyActivity: false);
            }
        }
        finally { _subtitleStyleRunning = false; }
    }

    private void ShowFlyout(FlyoutBase flyout, FrameworkElement anchor, Action? onClosed = null)
    {
        _responsiveness?.Record(PlaybackDiagnosticEvent.SettingsPresentBegin);
        _settingsHandoff.Begin(flyout);
        CloseTransportToolTips();
        CloseSettingsFlyout();
        _activeFlyout = flyout;
        var component = (flyout as Flyout)?.Content as FrameworkElement;
        Action? releaseNativeMenu = null;
        void CompleteClose()
        {
            onClosed?.Invoke();
            if (_speedControl == component) _speedControl = null;
            if (_trackPicker == component) _trackPicker = null;
            if (_volumeControl == component) _volumeControl = null;
            if (_activeFlyout != flyout) return;
            releaseNativeMenu?.Invoke();
            _activeFlyout = null;
            _activeSettingsClosed = null;
            _nativeSettingsOpen = false;
            _menuOpen = false;
            if (_disposed) return;
            ApplySnapshot(_session.Snapshot); NotifyActivity();
        }
        _activeSettingsClosed = CompleteClose;
        var resolvedAnchor = AdaptiveTools.Visibility == Visibility.Collapsed && anchor != VolumeButton ? MoreButton : anchor;
        if (_showNativeSettings is { } show)
        {
            FrameworkElement? content = component;
            Style? presenterStyle = (Style)Resources["PlayerHostFlyoutStyle"];
            if (flyout is Flyout contentFlyout && content is not null)
                contentFlyout.Content = null;
            else if (flyout is MenuFlyout menu)
            {
                var presenter = new MenuFlyoutPresenter { Style = (Style)Resources["PlayerHostMenuFlyoutStyle"] };
                var items = menu.Items.ToArray();
                menu.Items.Clear();
                RoutedEventHandler closeOnClick = (_, _) => CloseSettingsFlyout(flyout);
                foreach (var item in items)
                {
                    if (item is MenuFlyoutItem command) command.Click += closeOnClick;
                    presenter.Items.Add(item);
                }
                releaseNativeMenu = () =>
                {
                    foreach (var item in items)
                        if (item is MenuFlyoutItem command) command.Click -= closeOnClick;
                    presenter.Items.Clear();
                };
                content = presenter;
                presenterStyle = null; // Already a styled MenuFlyoutPresenter.
            }
            if (content is not null)
            {
                _nativeSettingsOpen = true;
                _menuOpen = true;
                NotifyActivity();
                try { show(content, resolvedAnchor, presenterStyle, CompleteClose); }
                catch (Exception exception)
                {
                    CloseSettingsFlyout(flyout);
                    if (!_disposed) ShowError(MainPage.ErrorMessage(exception));
                }
                return;
            }
        }
        flyout.Placement = FlyoutPlacementMode.TopEdgeAlignedRight;
        ApplyFlyoutBackdrop(flyout);
        flyout.Opening += (_, _) => { _menuOpen = true; NotifyActivity(); };
        flyout.Closed += (_, _) => CompleteClose();
        flyout.ShowAt(resolvedAnchor);
    }

    private void CloseSettingsFlyout(FlyoutBase? expected = null)
    {
        var active = _activeFlyout;
        if (active is null || expected is not null && active != expected) return;
        if (!_nativeSettingsOpen) { active.Hide(); return; }
        var complete = _activeSettingsClosed;
        try { _closeNativeSettings?.Invoke(); }
        finally { complete?.Invoke(); }
    }
    private void ApplyFlyoutBackdrop(FlyoutBase flyout)
    {
        var backdrop = _flyoutBackdropFactory?.Invoke();
        if (backdrop is PopupMaterials.NativePopupBackdrop soft)
        {
            soft.ConnectionFailed += () => DispatcherQueue.TryEnqueue(() =>
            {
                if (_activeFlyout != flyout || !ReferenceEquals(flyout.SystemBackdrop, soft)) return;
                flyout.SystemBackdrop = null;
                ApplyFlyoutBackgroundStyle(flyout, hostBackdrop: false);
            });
        }
        flyout.SystemBackdrop = backdrop;
        ApplyFlyoutBackgroundStyle(flyout, backdrop is not null);
    }

    private void ApplyFlyoutBackgroundStyle(FlyoutBase flyout, bool hostBackdrop)
    {
        if (flyout is Flyout contentFlyout)
            contentFlyout.FlyoutPresenterStyle = (Style)Resources[hostBackdrop ? "PlayerHostFlyoutStyle" : "PlayerFlyoutStyle"];
        if (flyout is MenuFlyout menuFlyout)
            menuFlyout.MenuFlyoutPresenterStyle = (Style)Resources[hostBackdrop ? "PlayerHostMenuFlyoutStyle" : "PlayerMenuFlyoutStyle"];
    }
    private async Task RunAsync(Func<CancellationToken, Task> command, bool notifyActivity = true)
    {
        if (_disposed) return;
        if (notifyActivity) NotifyActivity();
        try { await command(_lifetime.Token); }
        catch (OperationCanceledException) { }
        catch (Exception exception) { if (!_disposed) ShowError(MainPage.ErrorMessage(exception)); }
        finally { if (!_disposed) ApplySnapshot(_session.Snapshot); }
    }
    private void ShowError(string message) => ShowNotice(message);

    internal void ShowNotice(string message, Action? retry = null, bool informational = false)
    {
        if (_disposed) return;
        Notice.Title = informational ? "" : "播放操作未完成";
        Notice.Severity = informational ? InfoBarSeverity.Informational : InfoBarSeverity.Error;
        Notice.ActionButton = null;
        if (retry is not null)
        {
            var button = new Button { Content = "重试" };
            button.Click += (_, _) => { Notice.IsOpen = false; retry(); };
            Notice.ActionButton = button;
        }
        Notice.Message = message; Notice.IsOpen = true; ShowControls();
        _noticeTimer.Stop(); _noticeTimer.Interval = TimeSpan.FromSeconds(PresentationPreferences.ToastSeconds); _noticeTimer.Start();
    }
    public void ReportError(string message) { if (!_disposed) ShowError(message); }
    private void Notice_Closed(InfoBar sender, InfoBarClosedEventArgs args) => NotifyActivity();
    private void Root_PointerMoved(object sender, PointerRoutedEventArgs args)
    {
        if (_disposed) return;
        // Mouse coordinates are shared with native child/nonclient messages. Touch and pen
        // activity, keyboard input and button presses retain their unconditional activity path.
        if (args.Pointer.PointerDeviceType != Microsoft.UI.Input.PointerDeviceType.Mouse ||
            _observeMouseMovement?.Invoke() != false) NotifyActivity();
    }
    private void Root_PointerPressed(object sender, PointerRoutedEventArgs args)
    {
        _responsiveness?.Record(PlaybackDiagnosticEvent.PointerPressed);
        NotifyActivity();
    }
    private async void Root_KeyDown(object sender, KeyRoutedEventArgs args)
    {
        NotifyActivity();
        // Leave editable text, NumberBox and IME composition to native controls.
        var element = args.OriginalSource as DependencyObject;
        while (element is not null)
        {
            if (element is TextBox or PasswordBox or NumberBox) return;
            element = VisualTreeHelper.GetParent(element);
        }
        if (_menuOpen) return;
        if (args.Key == VirtualKey.Space && args.OriginalSource is not Button) { args.Handled = true; await TogglePlayAsync(); }
        else if (args.Key == VirtualKey.F11)
        {
            args.Handled = true;
            if (args.KeyStatus.WasKeyDown) return;
            _responsiveness?.Record(PlaybackDiagnosticEvent.FullscreenInput);
            ToggleFullscreenRequested?.Invoke(this, EventArgs.Empty);
        }
        else if (args.Key == VirtualKey.Escape && _fullscreen) { args.Handled = true; ToggleFullscreenRequested?.Invoke(this, EventArgs.Empty); }
    }
    private void Controls_SizeChanged(object sender, SizeChangedEventArgs args)
    {
        UpdateLayout(args.NewSize.Width);
        PlaceSeekPreview(force: true);
        UpdateSubtitleSafeArea();
        NotifyMaterialBoundsChanged();
    }

    private void UpdateLayout(double width)
    {
        var expanded = !_audioOnly && width >= ExpandedControlsMinWidth;
        var audioCompact = _audioOnly && width >= AudioControlsMinWidth;
        var state = expanded ? "Expanded" : audioCompact ? "AudioCompact" : "AdaptiveHidden";
        if (_layoutState == state) return;
        var focused = XamlRoot is null ? null : FocusManager.GetFocusedElement(XamlRoot) as DependencyObject;
        var moveFocus = false;
        var moveVolumeFocus = false;
        while (focused is not null)
        {
            if (focused == InlineVolumeHost) { moveVolumeFocus = !expanded; break; }
            if (focused == AdaptiveTools) { moveFocus = !expanded && !audioCompact; break; }
            if (focused == ChapterContainer) { moveFocus = !expanded; break; }
            focused = VisualTreeHelper.GetParent(focused);
        }
        if (VisualStateManager.GoToState(this, state, false)) _layoutState = state;
        if (moveFocus) MoreButton.Focus(FocusState.Keyboard);
        if (moveVolumeFocus) VolumeButton.Focus(FocusState.Keyboard);
    }
    private void BottomBar_SizeChanged(object sender, SizeChangedEventArgs args) { UpdateSubtitleSafeArea(); NotifyMaterialBoundsChanged(); }
    private void Controls_SafeAreaVisibilityChanged(object? sender, EventArgs args)
    {
        if (!ControlsVisible) CloseTransportToolTips();
        UpdateSubtitleSafeArea(); NotifyMaterialBoundsChanged();
    }

    private void NotifyMaterialBoundsChanged()
    {
        if (_disposed) return;
        RefreshOpenTransportToolTips();
        MaterialBoundsChanged?.Invoke(this, EventArgs.Empty);
    }

    private async void UpdateSubtitleSafeArea()
    {
        if (_audioOnly) return;
        UpdateSubtitleViewport();
        if (_disposed || !IsLoaded || ActualHeight <= 0 || _session.Snapshot.Status is PlaybackStatus.Closing or PlaybackStatus.Stopped) return;
        var fraction = ControlsVisible ? Math.Clamp((BottomBar.ActualHeight + 24) / ActualHeight, 0, 0.4) : 0;
        if (_lastQueuedSubtitleSafeArea == fraction) return;
        _lastQueuedSubtitleSafeArea = fraction;
        _pendingSubtitleSafeArea = fraction;
        if (_subtitleSafeAreaRunning) return;
        _subtitleSafeAreaRunning = true;
        try
        {
            while (!_disposed && !_audioOnly && _session.Snapshot.Status is not (PlaybackStatus.Closing or PlaybackStatus.Stopped)
                && _pendingSubtitleSafeArea is { } next)
            {
                _pendingSubtitleSafeArea = null;
                // Layout maintenance must not show chrome or restart its timer.
                try { await _session.SetSubtitleSafeAreaAsync(next, _lifetime.Token); }
                catch (Exception) when (_pendingSubtitleSafeArea is not null) { } // A newer layout supersedes this one.
            }
        }
        catch (OperationCanceledException) { _lastQueuedSubtitleSafeArea = null; }
        catch (Exception error)
        {
            _lastQueuedSubtitleSafeArea = null;
            if (!_disposed) ShowError(MainPage.ErrorMessage(error));
        }
        finally { _subtitleSafeAreaRunning = false; }
    }
    private async void UpdateSubtitleViewport()
    {
        if (_disposed || _audioOnly || !IsLoaded || ActualWidth <= 0 || ActualHeight <= 0 || _session is not ISubtitleViewportControl control) return;
        var shape = (ActualWidth, ActualHeight, _snapshot.DisplayAspectRatio, _fullscreen);
        if (_lastSubtitleViewport == shape) return;
        _lastSubtitleViewport = shape; _pendingSubtitleViewport = (ActualWidth, ActualHeight, _fullscreen);
        if (_viewportUpdating) return;
        _viewportUpdating = true;
        try
        {
            while (!_disposed && !_audioOnly && _pendingSubtitleViewport is { } next)
            {
                _pendingSubtitleViewport = null;
                try
                {
                    await control.SetSubtitleFullscreenAsync(next.Fullscreen, _lifetime.Token);
                    if (_pendingSubtitleViewport is null)
                        await control.SetSubtitleViewportAsync(next.Width, next.Height, _lifetime.Token);
                }
                catch (Exception) when (_pendingSubtitleViewport is not null) { }
            }
        }
        catch (OperationCanceledException) { _lastSubtitleViewport = null; }
        catch (Exception error)
        {
            _lastSubtitleViewport = null;
            if (!_disposed) ShowError(MainPage.ErrorMessage(error));
        }
        finally { _viewportUpdating = false; }
    }
    private static void Announce(FrameworkElement source, string message)
    {
        var peer = FrameworkElementAutomationPeer.FromElement(source) ?? FrameworkElementAutomationPeer.CreatePeerForElement(source);
        peer?.RaiseNotificationEvent(AutomationNotificationKind.ActionCompleted, AutomationNotificationProcessing.CurrentThenMostRecent, message, "FilewayPlaybackSetting");
    }
    private static string FormatRate(double rate) => rate.ToString("0.###", CultureInfo.CurrentCulture) + "×";
    private static string Clock(TimeSpan time) => time.TotalHours >= 1 ? time.ToString(@"h\:mm\:ss", CultureInfo.InvariantCulture) : time.ToString(@"mm\:ss", CultureInfo.InvariantCulture);
    public void Dispose()
    {
        if (_disposed) return;
        _disposed = true; _pendingSubtitleSafeArea = null; BottomBar.SizeChanged -= BottomBar_SizeChanged;
        _settingsHandoff.Invalidate();
        _seekEdits.Reset();
        SeekSlider.RemoveHandler(PointerPressedEvent, new PointerEventHandler(Seek_PointerPressed));
        SeekSlider.RemoveHandler(PointerReleasedEvent, new PointerEventHandler(Seek_PointerReleased));
        SeekSlider.RemoveHandler(PointerCanceledEvent, new PointerEventHandler(Seek_PointerCanceled));
        SeekSlider.RemoveHandler(PointerCaptureLostEvent, new PointerEventHandler(Seek_PointerCaptureLost));
        SeekSlider.PreviewKeyDown -= Seek_PreviewKeyDown;
        SeekSlider.LostFocus -= Seek_LostFocus;
        _episodePanel?.Dispose();
        _episodePanel = null;
        SeekSlider.RemoveHandler(PointerEnteredEvent, new PointerEventHandler(Sprite_PointerEntered));
        SeekSlider.RemoveHandler(PointerMovedEvent, new PointerEventHandler(Sprite_PointerMoved));
        SeekSlider.RemoveHandler(PointerExitedEvent, new PointerEventHandler(Sprite_PointerExited));
        DetachTransportToolTips();
        ResetSpritePreview();
        _resumeTimer.Stop(); _resumeTimer.Tick -= ResumeTimer_Tick;
        _noticeTimer.Stop();
        ProtectedCursor = null;
        foreach (var cursor in _windowCursors.Values) cursor.Dispose();
        _windowCursors.Clear();
        Loaded -= Controls_Loaded; Unloaded -= Controls_Unloaded;
        SizeChanged -= Controls_SizeChanged;
        ControlsVisibilityChanged -= Controls_SafeAreaVisibilityChanged;
        CloseSettingsFlyout(); _activeFlyout = null; _activeSettingsClosed = null;
        _showNativeSettings = null; _closeNativeSettings = null;
        _observeMouseMovement = null; _synchronizePointerPosition = null;
        _hideTimer.Stop(); _hideTimer.Tick -= HideTimer_Tick; _fade?.Stop(); _lifetime.Cancel(); _lifetime.Dispose();
    }
}
