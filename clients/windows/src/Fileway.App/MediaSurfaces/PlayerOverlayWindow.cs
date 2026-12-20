using System.Runtime.InteropServices;
using Fileway.App.Branding;
using Fileway.App.Controls.Playback;
using Fileway.Core.Contracts;
using Microsoft.UI.Windowing;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Windows.Foundation;
using Windows.Graphics;
using Windows.System;
using Windows.UI.ViewManagement;

namespace Fileway.App.MediaSurfaces;

/// <summary>A complete owned WinUI window, separate from the native video HWND.</summary>
internal sealed class PlayerOverlayWindow : Window, IDisposable
{
    private readonly ScreenboxPlayerControls _controls;
    private readonly PlaybackResponsivenessDiagnostics? _responsiveness;
    private readonly NativeVideoWindow.SubclassProc _procedure;
    private readonly nint _window;
    private readonly nint _owner;
    private readonly PlaybackPointerActivityPolicy _pointerActivity = new();
    private readonly PointerEventHandler _videoPressedHandler;
    private readonly PointerEventHandler _videoReleasedHandler;
    private uint? _videoPointerId;
    private uint? _resizePointerId;
    private Microsoft.UI.Dispatching.DispatcherQueueTimer? _resizeTimer;
    private int _resizeHit;
    private bool _resizeEntered;
    private (int X, int Y) _resizeOrigin;
    private PlaybackWindowBounds _resizeBounds;
    private (int X, int Y)? _lastDragDelta;
    private PlaybackWindowBounds? _lastDragRequest;
    private bool _miniMode;
    private readonly KeyEventHandler _gestureKeyHandler;
    private PlayerSettingsWindow? _settingsWindow;
    private PlayerSettingsWindow? _parkedSettings;
    private readonly UISettings _policySettings = new();
    private readonly AccessibilitySettings _policyAccessibility = new();
    private bool _ownerFullscreen;
    private bool _disposed;
    private bool _activatedOnce;
    private bool _ownerVisible;
    private bool? _windowVisible;
    private bool? _materialHighContrast;
    private (int Width, int Height, int Top, int Bottom, int PreviewLeft, int PreviewTop, int PreviewRight, int PreviewBottom)? _materialRegion;
    private RectInt32? _windowBounds;

    internal PlayerOverlayWindow(IPlaybackSession session, nint owner, PlaybackResponsivenessDiagnostics? responsiveness = null, IVideoSpriteService? sprites = null)
    {
        _owner = owner;
        _responsiveness = responsiveness;
        Title = AppBranding.DisplayName + (AppBranding.IsChinese ? " 播放控制" : " playback controls");
        _window = WinRT.Interop.WindowNative.GetWindowHandle(this);
        _procedure = WindowProcedure;
        _videoPressedHandler = Controls_VideoPointerPressed;
        _videoReleasedHandler = Controls_VideoPointerReleased;
        _gestureKeyHandler = Controls_GestureKeyDown;
        try
        {
            // Bound the HUD to its chrome before any backdrop attaches: a full-window
            // acrylic plate would frost the movie instead of the control bars.
            var initialRegion = NativePlayerOverlay.CreateRectRgn(0, 0, 0, 0);
            if (initialRegion == 0 || NativePlayerOverlay.SetWindowRgn(_window, initialRegion, true) == 0)
            {
                if (initialRegion != 0) NativePlayerOverlay.DeleteObject(initialRegion);
                throw new System.ComponentModel.Win32Exception(Marshal.GetLastWin32Error());
            }
            _controls = new ScreenboxPlayerControls(session, responsiveness);
            _controls.SetSpriteSource(sprites, (session as IPlaybackResourceSource)?.Resource);
            _controls.SetPointerActivityObserver(ObserveMouseMovement, RecordPointerPosition);
            RefreshBackdropState();
            EnableHostBackdrop();
            UpdateBackdropFactory();
            Content = _controls;
            SystemBackdrop = new WinUIEx.TransparentTintBackdrop();
            EnableHostBackdrop();
            if (AppWindow.Presenter is OverlappedPresenter presenter)
            {
                presenter.SetBorderAndTitleBar(false, false);
                presenter.IsResizable = false;
                presenter.IsMinimizable = false;
                presenter.IsMaximizable = false;
            }
            // Ownership, not TopMost: another application's foreground window
            // remains above this whole video/HUD group.
            NativePlayerOverlay.SetWindowLongPtrW(_window, -8, owner);
            var extended = NativePlayerOverlay.GetWindowLongPtrW(_window, -20).ToInt64();
            NativePlayerOverlay.SetWindowLongPtrW(_window, -20, (nint)((extended | 0x80) & ~0x40000L));
            if (NativeVideoWindow.GetWindow(_window, 4) != owner)
                throw new InvalidOperationException("无法绑定播放器控制窗口。");
            NativeVideoWindow.SetWindowSubclass(_window, _procedure, 2, 0);
            _controls.SetNativeSettingsHost(ShowNativeSettings, CloseNativeSettings);
            EnableHostBackdrop();
            _controls.CloseRequested += Controls_CloseRequested;
            _controls.ToggleFullscreenRequested += Controls_ToggleFullscreenRequested;
            _controls.AddSubtitleRequested += Controls_AddSubtitleRequested;
            _controls.RemoteSubtitleRequested += Controls_RemoteSubtitleRequested;
            _controls.EpisodeRequested += Controls_EpisodeRequested;
            _controls.NextVideoRequested += Controls_NextVideoRequested;
            _controls.QualitySelected += Controls_QualitySelected;
            _controls.MiniWindowRequested += Controls_MiniWindowRequested;
            _controls.MinimizeRequested += Controls_MinimizeRequested;
            _controls.MaximizeRequested += Controls_MaximizeRequested;
            _controls.KeyDown += Controls_KeyDown;
            _controls.AddHandler(UIElement.PointerPressedEvent, _videoPressedHandler, true);
            _controls.AddHandler(UIElement.KeyDownEvent, _gestureKeyHandler, true);
            _controls.AddHandler(UIElement.PointerReleasedEvent, _videoReleasedHandler, true);
            _controls.PointerCanceled += Controls_VideoPointerCanceled;
            _controls.PointerMoved += Controls_WindowPointerMoved;
            _controls.PointerCaptureLost += Controls_VideoPointerCanceled;
            _controls.ActualThemeChanged += Controls_ActualThemeChanged;
            _controls.Loaded += Controls_Loaded;
            _controls.MaterialBoundsChanged += Controls_MaterialBoundsChanged;
            _policySettings.AdvancedEffectsEnabledChanged += PolicySettings_Changed;
            Activated += (_, args) =>
            {
                _responsiveness?.Record(PlaybackDiagnosticEvent.OverlayActivation, (int)args.WindowActivationState);
                DispatcherQueue.TryEnqueue(() => { EnableHostBackdrop(); RefreshBackdropState(); });
            };
            AppWindow.Closing += (_, args) =>
            {
                if (_disposed) return;
                args.Cancel = true;
                CloseRequested?.Invoke(this, EventArgs.Empty);
            };
            Controls.PopupMaterials.Changed += UpdatePopupBackdropFactory;
        }
        catch
        {
            _controls?.Dispose();
            Close();
            throw;
        }
    }

    internal event EventHandler? CloseRequested;
    internal event EventHandler? ToggleFullscreenRequested;
    internal event EventHandler? ExitFullscreenRequested;
    internal event EventHandler? AddSubtitleRequested;
    internal event EventHandler? RemoteSubtitleRequested;
    internal event EventHandler? EpisodeRequested;
    internal event EventHandler? NextVideoRequested;
    internal ScreenboxPlayerControls PlayerControls => _controls;
    internal void SetNextVideoAvailable(bool available) => _controls.SetNextVideoAvailable(available);
    internal event EventHandler<string>? QualitySelected;
    internal event EventHandler? MiniWindowRequested;
    internal bool SupportsRemoteSubtitles
    {
        get => _controls.SupportsRemoteSubtitles;
        set => _controls.SupportsRemoteSubtitles = value;
    }
    internal bool SupportsEpisodes
    {
        get => _controls.SupportsEpisodes;
        set => _controls.SupportsEpisodes = value;
    }
    internal bool SupportsCompatibilityPlayback
    {
        get => _controls.SupportsCompatibilityPlayback;
        set => _controls.SupportsCompatibilityPlayback = value;
    }
    internal event EventHandler? MinimizeRequested;
    internal event EventHandler? MaximizeRequested;
    internal event Action<NativeVideoWindow.NativePoint>? VideoPointerPressed;
    internal event Action<NativeVideoWindow.NativePoint>? VideoPointerReleased;
    internal event Action? VideoPointerCanceled;
    internal event Action? VideoKeyboardInput;
    internal event Action? ManualBoundsApplied;

    internal bool OwnsInputWindow(nint window)
    {
        for (var depth = 0; window != 0 && depth < 16; ++depth)
        {
            window = NativePlayerOverlay.GetAncestor(window, 2); // Root of this HWND, not the whole app's root owner.
            if (window == _owner || window == _window) return true;
            window = NativeVideoWindow.GetWindow(window, 4);
        }
        return false;
    }
    internal void ReleaseVideoPointer()
    {
        _videoPointerId = null;
        _controls.ReleasePointerCaptures();
    }

    private bool TryVideoPointer(PointerRoutedEventArgs args, out NativeVideoWindow.NativePoint screenPoint)
    {
        screenPoint = default;
        if (_disposed || _settingsWindow is not null || args.Handled ||
            args.Pointer.PointerDeviceType != Microsoft.UI.Input.PointerDeviceType.Mouse || _controls.XamlRoot is null)
            return false;
        var position = args.GetCurrentPoint(_controls).Position;
        if (!_controls.IsVideoBackground(position)) return false;
        for (DependencyObject? source = args.OriginalSource as DependencyObject; source is not null && source != _controls;
             source = VisualTreeHelper.GetParent(source))
            if (source is ButtonBase or RangeBase or TextBox or PasswordBox or NumberBox or ComboBox or SelectorItem
                or ToggleSwitch or ScrollViewer or MenuFlyoutPresenter) return false;
        var scale = _controls.XamlRoot.RasterizationScale;
        screenPoint = new NativeVideoWindow.NativePoint { X = (int)Math.Round(position.X * scale), Y = (int)Math.Round(position.Y * scale) };
        return NativeVideoWindow.ClientToScreen(_window, ref screenPoint);
    }

    private void Controls_VideoPointerPressed(object sender, PointerRoutedEventArgs args)
    {
        if (args.GetCurrentPoint(_controls).Properties.PointerUpdateKind != Microsoft.UI.Input.PointerUpdateKind.LeftButtonPressed) return;
        if (!args.Handled && !_ownerFullscreen && _settingsWindow is null && TryWindowPointer(args, out var windowPoint, out var hit) && hit != 1)
        {
            args.Handled = true;
            ReleaseVideoPointer();
            _ = NativeVideoWindow.ReleaseCapture();
            NativePlayerOverlay.SetForegroundWindow(_owner);
            BeginWindowPress(hit, windowPoint, args.Pointer.PointerId);
            return;
        }
        if (!TryVideoPointer(args, out var point) || !_controls.CapturePointer(args.Pointer)) return;
        _videoPointerId = args.Pointer.PointerId;
        args.Handled = true;
        VideoPointerPressed?.Invoke(point);
    }

    private void BeginWindowPress(int hit, NativeVideoWindow.NativePoint screen, uint? pointerId = null)
    {
        if (_ownerFullscreen || (_miniMode && hit != 2) || !NativePlayerOverlay.GetWindowRect(_owner, out var bounds)) return;
        _resizeHit = hit;
        _resizeOrigin = (screen.X, screen.Y);
        _resizeBounds = new(bounds.Left, bounds.Top, bounds.Right, bounds.Bottom);
        _lastDragDelta = (0, 0);
        _lastDragRequest = _resizeBounds;
        _resizePointerId = pointerId;
        ResizeTimer.Start();
    }

    private Microsoft.UI.Dispatching.DispatcherQueueTimer ResizeTimer => _resizeTimer ??= CreateResizeTimer();

    private Microsoft.UI.Dispatching.DispatcherQueueTimer CreateResizeTimer()
    {
        var timer = DispatcherQueue.CreateTimer();
        timer.Interval = TimeSpan.FromMilliseconds(16);
        timer.IsRepeating = true;
        timer.Tick += ResizeTimer_Tick;
        return timer;
    }

    private void ResizeTimer_Tick(Microsoft.UI.Dispatching.DispatcherQueueTimer sender, object args)
    {
        if (_disposed || _resizeHit == 0) { sender.Stop(); return; }
        var pressed = (NativePlayerOverlay.GetAsyncKeyState(0x01) & 0x8000) != 0;
        // Native drags can end outside the HUD. Flush the last sample of an
        // active drag, but never turn a completed click into a late move.
        if ((pressed || _resizeEntered) && NativePlayerOverlay.GetPhysicalCursorPos(out var now))
            ApplyResizeDrag(now.X - _resizeOrigin.X, now.Y - _resizeOrigin.Y);
        if (!pressed) FinishResizePress();
    }

    private void ApplyResizeDrag(int dx, int dy)
    {
        if (_lastDragDelta == (dx, dy)) return;
        _lastDragDelta = (dx, dy);
        if (!_resizeEntered)
        {
            _resizeEntered = true;
            _ = NativePlayerOverlay.PostMessageW(_owner, 0x0231, 0, 0); // WM_ENTERSIZEMOVE
        }
        if (_resizeHit == 2)
        {
            if (NativePlayerOverlay.IsZoomed(_owner))
            {
                var previousWidth = Math.Max(1, _resizeBounds.Right - _resizeBounds.Left);
                var horizontalAnchor = Math.Clamp((double)(_resizeOrigin.X - _resizeBounds.Left) / previousWidth, 0, 1);
                var current = (_resizeOrigin.X + dx, _resizeOrigin.Y + dy);
                NativeVideoWindow.ShowWindow(_owner, 9); // Restore a maximized window under the pointer.
                if (!NativePlayerOverlay.GetWindowRect(_owner, out var restored)) return;
                int width = restored.Right - restored.Left;
                int restoredLeft = current.Item1 - (int)Math.Round(width * horizontalAnchor);
                int restoredTop = current.Item2 - Math.Min(32, Math.Max(0, _resizeOrigin.Y - _resizeBounds.Top));
                if (!NativeVideoWindow.SetWindowPos(_owner, 0, restoredLeft, restoredTop, 0, 0, 0x0015))
                {
                    restoredLeft = restored.Left;
                    restoredTop = restored.Top;
                }
                _resizeBounds = new(restoredLeft, restoredTop, restoredLeft + width, restoredTop + restored.Bottom - restored.Top);
                _resizeOrigin = current;
                _lastDragDelta = (0, 0);
                ManualBoundsApplied?.Invoke();
                return;
            }
            if (!NativeVideoWindow.SetWindowPos(_owner, 0, _resizeBounds.Left + dx, _resizeBounds.Top + dy, 0, 0, 0x0015))
                _lastDragDelta = null;
            else ManualBoundsApplied?.Invoke();
            return;
        }
        var requested = _resizeBounds.Resize(_resizeHit, dx, dy, NativeVideoWindow.GetDpiForWindow(_owner));
        if (_lastDragRequest == requested) return;
        var (left, top, right, bottom) = requested;
        if (NativeVideoWindow.SetWindowPos(_owner, 0, left, top, right - left, bottom - top, 0x0014))
        {
            _lastDragRequest = requested;
            ManualBoundsApplied?.Invoke();
        }
        else _lastDragDelta = null;
    }

    private void FinishResizePress(bool persistSize = true)
    {
        if (_resizeTimer is { } timer) timer.Stop();
        _resizePointerId = null;
        _resizeHit = 0;
        if (!_resizeEntered) return;
        _resizeEntered = false;
        if (persistSize) _ = NativePlayerOverlay.PostMessageW(_owner, 0x0232, 0, 0); // WM_EXITSIZEMOVE: persists the size.
    }

    private bool TryWindowPointer(PointerRoutedEventArgs args, out NativeVideoWindow.NativePoint screen, out int hit)
    {
        screen = default; hit = 1;
        if (_disposed || _controls.XamlRoot is null || args.Pointer.PointerDeviceType != Microsoft.UI.Input.PointerDeviceType.Mouse) return false;
        var point = args.GetCurrentPoint(_controls).Position;
        var scale = _controls.XamlRoot.RasterizationScale;
        screen = new NativeVideoWindow.NativePoint { X = (int)Math.Round(point.X * scale), Y = (int)Math.Round(point.Y * scale) };
        if (!NativeVideoWindow.ClientToScreen(_window, ref screen)) return false;
        if (_ownerFullscreen) return true;
        if (!_miniMode) hit = NativePlayerOverlay.HitTestResize(_owner, screen);
        if (hit == 1 && _controls.GetTitleBarDragBounds().Contains(point)) hit = 2;
        return true;
    }

    private void Controls_WindowPointerMoved(object sender, PointerRoutedEventArgs args)
    {
        if (!TryWindowPointer(args, out _, out var hit)) return;
        _controls.SetWindowCursor(hit switch
        {
            10 or 11 => Microsoft.UI.Input.InputSystemCursorShape.SizeWestEast,
            12 or 15 => Microsoft.UI.Input.InputSystemCursorShape.SizeNorthSouth,
            13 or 17 => Microsoft.UI.Input.InputSystemCursorShape.SizeNorthwestSoutheast,
            14 or 16 => Microsoft.UI.Input.InputSystemCursorShape.SizeNortheastSouthwest,
            _ => Microsoft.UI.Input.InputSystemCursorShape.Arrow,
        });
    }

    private void Controls_VideoPointerReleased(object sender, PointerRoutedEventArgs args)
    {
        if (_resizePointerId == args.Pointer.PointerId)
        {
            if (args.GetCurrentPoint(_controls).Properties.IsLeftButtonPressed) return;
            if (TryWindowPointer(args, out var end, out _))
                ApplyResizeDrag(end.X - _resizeOrigin.X, end.Y - _resizeOrigin.Y);
            FinishResizePress();
            args.Handled = true;
            return;
        }
        if (_videoPointerId != args.Pointer.PointerId || args.GetCurrentPoint(_controls).Properties.IsLeftButtonPressed) return;
        var position = args.GetCurrentPoint(_controls).Position;
        var scale = _controls.XamlRoot?.RasterizationScale ?? 1;
        var point = new NativeVideoWindow.NativePoint { X = (int)Math.Round(position.X * scale), Y = (int)Math.Round(position.Y * scale) };
        _videoPointerId = null;
        args.Handled = true;
        if (NativeVideoWindow.ClientToScreen(_window, ref point)) VideoPointerReleased?.Invoke(point);
        else VideoPointerCanceled?.Invoke();
        _controls.ReleasePointerCapture(args.Pointer);
    }

    private void Controls_VideoPointerCanceled(object sender, PointerRoutedEventArgs args)
    {
        if (_resizePointerId == args.Pointer.PointerId) FinishResizePress();
        if (_videoPointerId != args.Pointer.PointerId) return;
        _videoPointerId = null; VideoPointerCanceled?.Invoke();
    }
    private void Controls_GestureKeyDown(object sender, KeyRoutedEventArgs args)
    {
        if (!_controls.AudioOnly) VideoKeyboardInput?.Invoke();
    }

    private void Controls_CloseRequested(object? sender, EventArgs args) => CloseRequested?.Invoke(this, EventArgs.Empty);
    private void Controls_ToggleFullscreenRequested(object? sender, EventArgs args) => ToggleFullscreenRequested?.Invoke(this, EventArgs.Empty);
    private void Controls_RemoteSubtitleRequested(object? sender, EventArgs args)
    {
        if (!_disposed) RemoteSubtitleRequested?.Invoke(this, EventArgs.Empty);
    }

    private void Controls_EpisodeRequested(object? sender, EventArgs args)
    {
        if (!_disposed) EpisodeRequested?.Invoke(this, EventArgs.Empty);
    }

    private void Controls_NextVideoRequested(object? sender, EventArgs args)
    {
        if (!_disposed) NextVideoRequested?.Invoke(this, EventArgs.Empty);
    }

    private void Controls_QualitySelected(object? sender, string quality)
    {
        if (!_disposed) QualitySelected?.Invoke(this, quality);
    }

    private void Controls_MiniWindowRequested(object? sender, EventArgs args)
    {
        if (!_disposed) MiniWindowRequested?.Invoke(this, EventArgs.Empty);
    }

    private void Controls_AddSubtitleRequested(object? sender, EventArgs args)
    {
        if (!_disposed) AddSubtitleRequested?.Invoke(this, EventArgs.Empty);
    }
    private void Controls_MinimizeRequested(object? sender, EventArgs args) => MinimizeRequested?.Invoke(this, EventArgs.Empty);
    private void Controls_MaximizeRequested(object? sender, EventArgs args) => MaximizeRequested?.Invoke(this, EventArgs.Empty);

    private void ShowNativeSettings(FrameworkElement content, FrameworkElement anchor, Style? style, Action onClosed)
    {
        if (_disposed) { onClosed(); return; }
        CloseNativeSettings();
        PlayerSettingsWindow? popup = null;
        bool completed = false;
        void Complete()
        {
            if (completed) return;
            completed = true;
            if (ReferenceEquals(_settingsWindow, popup)) _settingsWindow = null;
            if (!_disposed && popup is { IsParked: true }) _parkedSettings = popup;
            onClosed();
        }
        try
        {
            _responsiveness?.Record(PlaybackDiagnosticEvent.SettingsCreateBegin);
            if (_parkedSettings is { IsParked: true } shell && content is ScreenboxSpeedControl or ScreenboxTrackPicker)
            {
                _parkedSettings = null;
                popup = shell;
                popup.Reuse(content, Complete);
            }
            else popup = new PlayerSettingsWindow(_window, content, style, Complete, _responsiveness);
            _responsiveness?.Record(PlaybackDiagnosticEvent.SettingsCreateEnd);
            _settingsWindow = popup;
            popup.ShowAt(anchor, pictureBounds: _controls.SettingsPictureBounds);
        }
        catch (Exception exception)
        {
            if (ReferenceEquals(_settingsWindow, popup)) _settingsWindow = null;
            popup?.Dispose();
            Complete();
            _controls.ReportError("设置窗口未能打开，请关闭后重试。");
            System.Diagnostics.Trace.TraceError($"Playback settings host failed: {exception.GetType().Name}; HRESULT=0x{exception.HResult:X8}");
        }
    }

    private void CloseNativeSettings()
    {
        var popup = _settingsWindow;
        _settingsWindow = null;
        if (_disposed) popup?.Dispose();
        else popup?.Dismiss();
    }

    internal void SetWindowMaximized(bool maximized)
    {
        if (!_disposed) _controls.SetWindowMaximized(maximized);
    }

    internal bool IsTitleDragPoint(NativeVideoWindow.NativePoint screenPoint)
    {
        if (_disposed || _controls.XamlRoot is null) return false;
        NativePlayerOverlay.ScreenToClient(_window, ref screenPoint);
        var scale = _controls.XamlRoot.RasterizationScale;
        return _controls.GetTitleBarDragBounds().Contains(new Point(screenPoint.X / scale, screenPoint.Y / scale));
    }

    internal void ReportError(string message)
    {
        if (!_disposed) _controls.ReportError(message);
    }

    private void Controls_ActualThemeChanged(FrameworkElement sender, object args)
    {
        _materialHighContrast = null;
        RefreshBackdropState();
    }
    private void Controls_Loaded(object sender, RoutedEventArgs args)
    {
        _materialHighContrast = null;
        UpdateMaterialVisibility();
        DispatcherQueue.TryEnqueue(Microsoft.UI.Dispatching.DispatcherQueuePriority.Low, RecordIconDiagnostics);
    }

    private void Controls_MaterialBoundsChanged(object? sender, EventArgs args) => UpdateMaterialVisibility();

    private void UpdateMaterialVisibility()
    {
        if (_disposed) return;
        var visible = _controls.ControlsVisible && _ownerVisible
            && !NativePlayerOverlay.IsIconic(_owner) && NativePlayerOverlay.IsWindowVisible(_owner);
        if (!visible)
        {
            SetMaterialVisible(false);
            return;
        }
        // Never expose an unbounded acrylic window. A failed mask is retried on the next update.
        if (UpdateMaterialRegion()) SetMaterialVisible(true);
        var highContrast = _policyAccessibility.HighContrast;
        if (_materialHighContrast == highContrast) return;
        _materialHighContrast = highContrast;
        _controls.SetMaterialAvailable(true, highContrast);
    }

    private void SetMaterialVisible(bool visible)
    {
        // ShowWindow can send synchronous layout/activation messages even when
        // the HWND is already visible. Verify state on restore and on retries.
        if (_windowVisible == visible && NativePlayerOverlay.IsWindowVisible(_window) == visible) return;
        SynchronizePointerPosition();
        if (!visible)
        {
            _controls.CloseTransportToolTips();
            if (NativePlayerOverlay.GetForegroundWindow() == _window)
                NativePlayerOverlay.SetForegroundWindow(_owner);
        }
        NativeVideoWindow.ShowWindow(_window, visible ? 4 : 0);
        _windowVisible = NativePlayerOverlay.IsWindowVisible(_window);
        _responsiveness?.Record(PlaybackDiagnosticEvent.OverlayVisibility, _windowVisible == true ? 1 : 0);
    }

    private bool UpdateMaterialRegion()
    {
        if (_disposed || _controls.XamlRoot is null || !NativePlayerOverlay.GetClientRect(_window, out var bounds)) return false;
        var scale = _controls.XamlRoot.RasterizationScale;
        var (top, bottom) = _controls.GetMaterialInsets();
        var width = Math.Max(0, bounds.Right - bounds.Left);
        var height = Math.Max(0, bounds.Bottom - bounds.Top);
        var topPixels = Math.Clamp((int)Math.Ceiling(top * scale), 0, height);
        var bottomPixels = Math.Clamp((int)Math.Ceiling(bottom * scale), 0, height);
        var preview = _controls.GetSeekPreviewBounds();
        var previewLeft = preview is { } card ? Math.Clamp((int)Math.Floor(card.Left * scale), 0, width) : 0;
        var previewTop = preview is { } cardTop ? Math.Clamp((int)Math.Floor(cardTop.Top * scale), 0, height) : 0;
        var previewRight = preview is { } cardRight ? Math.Clamp((int)Math.Ceiling(cardRight.Right * scale), 0, width) : 0;
        var previewBottom = preview is { } cardBottom ? Math.Clamp((int)Math.Ceiling(cardBottom.Bottom * scale), 0, height) : 0;
        var regionKey = (width, height, topPixels, bottomPixels, previewLeft, previewTop, previewRight, previewBottom);
        if (_materialRegion == regionKey) return true;
        var region = NativePlayerOverlay.CreateRectRgn(0, 0, width, topPixels);
        var footer = NativePlayerOverlay.CreateRectRgn(0, height - bottomPixels, width, height);
        var hasPreview = previewRight > previewLeft && previewBottom > previewTop;
        var previewRegion = hasPreview ? NativePlayerOverlay.CreateRectRgn(previewLeft, previewTop, previewRight, previewBottom) : 0;
        if (region == 0 || footer == 0 || (hasPreview && previewRegion == 0))
        {
            if (region != 0) NativePlayerOverlay.DeleteObject(region);
            if (footer != 0) NativePlayerOverlay.DeleteObject(footer);
            if (previewRegion != 0) NativePlayerOverlay.DeleteObject(previewRegion);
            SetMaterialVisible(false);
            return false;
        }
        try
        {
            if (NativePlayerOverlay.CombineRgn(region, region, footer, 2) == 0
                || (hasPreview && NativePlayerOverlay.CombineRgn(region, region, previewRegion, 2) == 0)
                || NativePlayerOverlay.SetWindowRgn(_window, region, true) == 0)
            {
                SetMaterialVisible(false);
                return false;
            }
            region = 0; // A successful SetWindowRgn transfers ownership to USER32.
            _materialRegion = regionKey;
            return true;
        }
        finally
        {
            NativePlayerOverlay.DeleteObject(footer);
            if (previewRegion != 0) NativePlayerOverlay.DeleteObject(previewRegion);
            if (region != 0) NativePlayerOverlay.DeleteObject(region);
        }
    }

    private void RecordIconDiagnostics()
    {
        if (_disposed) return;
        try
        {
            var root = Environment.GetEnvironmentVariable("FILEWAY_WINDOWS_DATA_ROOT");
            if (string.IsNullOrEmpty(root)) return;
            var errors = new List<string>();
            void Collect(DependencyObject element)
            {
                if (element is Controls.LucideIcon { IconName: { } name } &&
                    !File.Exists(Path.Combine(AppContext.BaseDirectory, "Assets", "Lucide", "light", name + ".png")))
                    errors.Add("Missing player icon: " + name);
                for (var index = 0; index < VisualTreeHelper.GetChildrenCount(element); index++)
                    Collect(VisualTreeHelper.GetChild(element, index));
            }
            Collect(_controls);
            var directory = Path.Combine(root, "diagnostics");
            Directory.CreateDirectory(directory);
            File.WriteAllText(Path.Combine(directory, "player-icons.json"), System.Text.Json.JsonSerializer.Serialize(errors));
        }
        catch (Exception) { }
    }

    private void UpdateBackdropFactory()
    {
        if (_disposed) return;
        UpdatePopupBackdropFactory();
        UpdateMaterialVisibility();
    }

    private void UpdatePopupBackdropFactory()
    {
        if (_disposed) return;
        _controls.SetFlyoutBackdropFactory(Controls.PopupMaterials.NativeBackdrop);
    }

    private void PolicySettings_Changed(UISettings sender, object args) => DispatcherQueue.TryEnqueue(UpdateBackdropFactory);

    private void EnableHostBackdrop()
    {
        if (_disposed) return;
        // Official DWMWA_USE_HOSTBACKDROPBRUSH (17), Windows 11 22000+.
        // Only the owned HUD HWND is changed; never the video/HDR HWND.
        var enabled = 1;
        _ = NativeVideoWindow.DwmSetWindowAttribute(_window, 17, ref enabled, sizeof(int));
        var noBorder = unchecked((int)0xfffffffeu);
        _ = NativeVideoWindow.DwmSetWindowAttribute(_window, 34, ref noBorder, sizeof(int));
        var dark = 1;
        _ = NativeVideoWindow.DwmSetWindowAttribute(_window, 20, ref dark, sizeof(int));
        var margins = new NativeVideoWindow.FrameMargins { Left = -1, Right = -1, Top = -1, Bottom = -1 };
        _ = NativeVideoWindow.DwmExtendFrameIntoClientArea(_window, ref margins);
        var dc = NativePlayerOverlay.GetDC(_window);
        if (dc != 0)
        {
            try { ClearBackground(dc); }
            finally { _ = NativePlayerOverlay.ReleaseDC(_window, dc); }
        }
    }

    private bool ClearBackground(nint dc)
    {
        if (!NativePlayerOverlay.GetClientRect(_window, out var rectangle)) return false;
        return NativePlayerOverlay.FillRect(dc, ref rectangle, NativePlayerOverlay.GetStockObject(4)) != 0;
    }

    internal void RefreshBackdropState()
    {
        if (_disposed) return;
        var current = NativePlayerOverlay.GetForegroundWindow();
        var active = false;
        for (var depth = 0; current != 0 && depth < 16; depth++)
        {
            var root = NativePlayerOverlay.GetAncestor(current, 2); // GA_ROOT.
            if (current == _window || current == _owner || root == _window || root == _owner)
            {
                active = true;
                break;
            }
            current = NativeVideoWindow.GetWindow(root == 0 ? current : root, 4); // GW_OWNER.
        }
        if (!active) _controls.CloseTransportToolTips();
        UpdateMaterialVisibility();
    }

    internal void ApplySnapshot(PlaybackSnapshot snapshot, bool transientLoading = false)
    {
        if (!_disposed)
        {
            _controls.ApplySnapshot(snapshot);
            _controls.SetTransientLoading(transientLoading, snapshot.Status == PlaybackStatus.Seeking);
        }
    }

    internal void SetAudioPresentation(bool audioOnly)
    {
        if (_disposed || _controls.AudioOnly == audioOnly) return;
        if (audioOnly && _videoPointerId is not null)
        {
            ReleaseVideoPointer();
            VideoPointerCanceled?.Invoke();
        }
        _controls.SetAudioPresentation(audioOnly);
        Title = AppBranding.DisplayName + (audioOnly
            ? AppBranding.IsChinese ? " 音频播放控制" : " audio playback controls"
            : AppBranding.IsChinese ? " 播放控制" : " playback controls");
    }

    internal void SetMiniMode(bool miniMode)
    {
        if (_disposed) return;
        FinishResizePress();
        _miniMode = miniMode;
    }

    internal void SetFullscreen(bool fullscreen)
    {
        if (_disposed) return;
        FinishResizePress();
        SynchronizeFullscreenPresentation(fullscreen);
    }

    // Recovery stops a stale drag without posting WM_EXITSIZEMOVE, which could
    // persist a failed window geometry. Real user resize completion is unchanged.
    internal void ReconcileFullscreenPresentation(bool fullscreen)
    {
        if (_disposed) return;
        FinishResizePress(persistSize: false);
        SynchronizeFullscreenPresentation(fullscreen);
    }

    private void SynchronizeFullscreenPresentation(bool fullscreen)
    {
        // Only the video owner has a fullscreen presenter. The HUD follows its
        // actual physical bounds; a second fullscreen presenter competes with it.
        _windowBounds = null;
        _ownerFullscreen = fullscreen;
        _controls.SetFullscreen(fullscreen);
    }

    internal void NotifyActivity()
    {
        if (!_disposed)
        {
            _controls.NotifyActivity();
        }
    }

    private bool ObserveMouseMovement() => !_disposed && NativePlayerOverlay.GetPhysicalCursorPos(out var point) &&
        _pointerActivity.ObserveMouseMove(point.X, point.Y);

    private void RecordPointerPosition()
    {
        if (!_disposed && NativePlayerOverlay.GetPhysicalCursorPos(out var point))
            _pointerActivity.SynchronizePosition(point.X, point.Y);
    }

    // Initial visibility or owned-window focus transfer is synchronization, not user activity.
    // Retain an established baseline so a queued physical move is still recognized afterwards.
    internal void SynchronizePointerPosition()
    {
        if (!_disposed && NativePlayerOverlay.GetPhysicalCursorPos(out var point))
            _pointerActivity.InitializePosition(point.X, point.Y);
    }

    internal void NotifyPointerMoved()
    {
        if (ObserveMouseMovement()) _controls.NotifyActivity();
    }

    internal void ShowControls()
    {
        if (_disposed) return;
        _controls.ShowControls();
        if (!_ownerVisible) return;
        _activatedOnce = true;
        Activate();
        _windowVisible = true;
        UpdateMaterialVisibility();
        FocusFirstControl(_controls);
    }

    private static bool FocusFirstControl(DependencyObject parent)
    {
        if (parent is Control { IsEnabled: true, IsTabStop: true, Visibility: Visibility.Visible } control
            && control is not UserControl && control.Focus(FocusState.Keyboard)) return true;
        for (int i = 0; i < VisualTreeHelper.GetChildrenCount(parent); i++)
            if (FocusFirstControl(VisualTreeHelper.GetChild(parent, i))) return true;
        return false;
    }

    internal void SyncBounds(NativePlayerOverlay.Rect bounds, bool visible) => SyncBoundsCore(bounds, visible, allowInitialActivation: true);

    /// <summary>A motion frame changes geometry without introducing focus or activation side effects.</summary>
    internal void SyncMotionBounds(NativePlayerOverlay.Rect bounds, bool visible) => SyncBoundsCore(bounds, visible, allowInitialActivation: false);

    private void SyncBoundsCore(NativePlayerOverlay.Rect bounds, bool visible, bool allowInitialActivation)
    {
        if (_disposed) return;
        _ownerVisible = visible && !NativePlayerOverlay.IsIconic(_owner) && NativePlayerOverlay.IsWindowVisible(_owner);
        if (!_ownerVisible)
        {
            UpdateMaterialVisibility();
            return;
        }
        // All values are physical pixels from the owner's actual video HWND.
        // Preserve z-order while moving, especially when the owner is inactive.
        var windowBounds = new RectInt32(bounds.Left, bounds.Top, Math.Max(1, bounds.Right - bounds.Left), Math.Max(1, bounds.Bottom - bounds.Top));
        if (_windowBounds is { } old && old.Width == windowBounds.Width && old.Height == windowBounds.Height &&
            !old.Equals(windowBounds) && _activatedOnce)
        {
            // Translation alone does not require resizing the XAML content island. Keep
            // the cached bounds invalid if a synchronous DPI transition changes the size.
            _windowBounds = windowBounds;
            var begin = _responsiveness?.Timestamp ?? 0;
            if (!NativeVideoWindow.SetWindowPos(_window, 0, windowBounds.X, windowBounds.Y, 0, 0, 0x0215))
                AppWindow.MoveAndResize(windowBounds);
            _responsiveness?.RecordDuration(PlaybackDiagnosticEvent.HudMoveDuration, begin);
            // Region coordinates are local to the HWND. Translation cannot
            // change them. WM_DPICHANGED invalidates _windowBounds synchronously;
            // material and preview changes have their own invalidations.
            if (_windowBounds is not null && _materialRegion is not null && _materialHighContrast is not null
                && _windowVisible == _controls.ControlsVisible
                && NativePlayerOverlay.IsWindowVisible(_window) == _controls.ControlsVisible) return;
        }
        else if (_windowBounds is not { } previous || !previous.Equals(windowBounds))
        {
            _windowBounds = windowBounds;
            // AppWindow also updates the XAML content island. SetWindowPos alone
            // can leave the controls arranged at their old windowed dimensions.
            var begin = _responsiveness?.Timestamp ?? 0;
            AppWindow.MoveAndResize(windowBounds);
            _responsiveness?.RecordDuration(PlaybackDiagnosticEvent.HudResizeDuration, begin);
        }
        if (allowInitialActivation && !_activatedOnce && NativePlayerOverlay.GetForegroundWindow() == _owner)
        {
            // WinUI's first Activate completes the content lifetime. Only do
            // this while the owner is already foreground, then restore it.
            _activatedOnce = true;
            Activate();
            _windowVisible = true;
            NativePlayerOverlay.SetForegroundWindow(_owner);
        }
        UpdateMaterialVisibility();
    }

    internal void Hide()
    {
        if (_disposed) return;
        _ownerVisible = false;
        UpdateMaterialVisibility();
    }

    private nint WindowProcedure(nint window, uint message, nuint wParam, nint lParam, nuint id, nuint reference)
    {
        if (_responsiveness is not { } diagnostics || message != 0x0084)
            return WindowProcedureCore(window, message, wParam, lParam, id, reference);
        var started = diagnostics.Timestamp;
        try { return WindowProcedureCore(window, message, wParam, lParam, id, reference); }
        finally { diagnostics.RecordDuration(PlaybackDiagnosticEvent.HitTestDuration, started); }
    }

    private nint WindowProcedureCore(nint window, uint message, nuint wParam, nint lParam, nuint id, nuint reference)
    {
        if (!_disposed && _resizeHit != 0)
        {
            if (message == 0x001f || (message == 0x001c && wParam == 0)) FinishResizePress(); // Cancel mode or app deactivation.
            else if (message == 0x00a2) // WM_NCLBUTTONUP carries exact release coordinates.
            {
                var end = NativePlayerOverlay.PointFromLParam(lParam);
                ApplyResizeDrag(end.X - _resizeOrigin.X, end.Y - _resizeOrigin.Y);
                FinishResizePress();
                return 0;
            }
        }
        if (!_disposed && message == 0x00a3 && wParam == 2 && !_ownerFullscreen)
        {
            FinishResizePress();
            MaximizeRequested?.Invoke(this, EventArgs.Empty);
            return 0;
        }
        if (!_disposed && message == 0x00a1 && (wParam == 2 || wParam is >= 10 and <= 17))
        {
            _ = NativeVideoWindow.ReleaseCapture();
            NativePlayerOverlay.SetForegroundWindow(_owner);
            BeginWindowPress((int)wParam, NativePlayerOverlay.PointFromLParam(lParam));
            return 0;
        }
        if (!_disposed && message == 0x0020 && ((long)lParam & 0xffff) == 1)
        {
            _ = NativePlayerOverlay.SetCursor(NativePlayerOverlay.LoadCursorW(0, (nint)32512));
            return 1;
        }
        if (!_disposed && message == 0x0083) return 0; // Entire owned window is client content.
        if (!_disposed && message == 0x0085) return 0; // No classic nonclient border paint.
        if (!_disposed && message == 0x0086)
            return NativeVideoWindow.DefSubclassProc(window, message, wParam, (nint)(-1));
        if (!_disposed && message == 0x0014 && ClearBackground((nint)wParam)) return 1;
        if (!_disposed && (message is 0x0006 or 0x001c)) DispatcherQueue.TryEnqueue(RefreshBackdropState);
        if (!_disposed && message == 0x001c && wParam == 0) VideoPointerCanceled?.Invoke();
        // AccessibilitySettings.HighContrastChanged has no usable event source
        // in this unpackaged desktop runtime (0x80070490). Native setting/theme
        // broadcasts still refresh the material and its high-contrast fallback.
        if (!_disposed && (message is 0x0015 or 0x001a or 0x031a))
            DispatcherQueue.TryEnqueue(UpdateBackdropFactory);
        if (message == 0x0084 && !_disposed && _controls.XamlRoot is not null)
        {
            var point = new NativeVideoWindow.NativePoint
            {
                X = unchecked((short)(lParam.ToInt64() & 0xffff)),
                Y = unchecked((short)((lParam.ToInt64() >> 16) & 0xffff)),
            };
            if (!_ownerFullscreen && !_miniMode)
            {
                var hit = NativePlayerOverlay.HitTestResize(_owner, point);
                if (hit != 1) return hit;
            }
            NativePlayerOverlay.ScreenToClient(window, ref point);
            var scale = _controls.XamlRoot.RasterizationScale;
            var position = new Point(point.X / scale, point.Y / scale);
            foreach (var element in VisualTreeHelper.FindElementsInHostCoordinates(position, _controls))
            {
                if (element is Control { IsEnabled: true, IsHitTestVisible: true, Visibility: Visibility.Visible }
                    && (element is ButtonBase or RangeBase or TextBox or PasswordBox or ComboBox or SelectorItem or ToggleSwitch or ScrollViewer))
                    return 1; // HTCLIENT: native controls retain keyboard/IME.
            }
            if (!_ownerFullscreen && _controls.GetTitleBarDragBounds().Contains(position)) return 2;
            if (_controls.IsVideoBackground(position)) return 1; // One HUD input path owns picture press/release.
            return -1; // HTTRANSPARENT: same UI-thread video container receives input.
        }
        var result = NativeVideoWindow.DefSubclassProc(window, message, wParam, lParam);
        if (!_disposed && message == 0x0018)
        {
            // The system can hide/show owned HWNDs on minimize/restore without
            // going through our explicit visibility transitions.
            _windowVisible = wParam != 0;
            if (lParam != 0) DispatcherQueue.TryEnqueue(RefreshBackdropState);
        }
        if (!_disposed && message == 0x02e0) _windowBounds = null; // WM_DPICHANGED may reposition this HWND.
        if (!_disposed && message == 0x031e) EnableHostBackdrop(); // WM_DWMCOMPOSITIONCHANGED.
        return result;
    }

    private void Controls_KeyDown(object sender, KeyRoutedEventArgs args)
    {
        if (_disposed || args.Handled) return;
        for (DependencyObject? source = args.OriginalSource as DependencyObject; source is not null; source = VisualTreeHelper.GetParent(source))
            if (source is TextBox or PasswordBox or NumberBox or MenuFlyoutPresenter) return;
        if (args.Key == VirtualKey.F11)
        {
            args.Handled = true;
            if (args.KeyStatus.WasKeyDown) return;
            ToggleFullscreenRequested?.Invoke(this, EventArgs.Empty);
        }
        else if (args.Key == VirtualKey.F10) { args.Handled = true; ShowControls(); }
        else if (args.Key == VirtualKey.Escape) { args.Handled = true; ExitFullscreenRequested?.Invoke(this, EventArgs.Empty); }
    }

    public void Dispose()
    {
        if (_disposed) return;
        _disposed = true;
        Controls.PopupMaterials.Changed -= UpdatePopupBackdropFactory;
        _resizeTimer?.Stop();
        CloseNativeSettings();
        _parkedSettings?.Dispose();
        _parkedSettings = null;
        NativeVideoWindow.ShowWindow(_window, 0);
        NativeVideoWindow.RemoveWindowSubclass(_window, _procedure, 2);
        _controls.CloseRequested -= Controls_CloseRequested;
        _controls.ToggleFullscreenRequested -= Controls_ToggleFullscreenRequested;
        _controls.AddSubtitleRequested -= Controls_AddSubtitleRequested;
        _controls.RemoteSubtitleRequested -= Controls_RemoteSubtitleRequested;
        _controls.EpisodeRequested -= Controls_EpisodeRequested;
        _controls.NextVideoRequested -= Controls_NextVideoRequested;
        _controls.QualitySelected -= Controls_QualitySelected;
        _controls.MiniWindowRequested -= Controls_MiniWindowRequested;
        _controls.MinimizeRequested -= Controls_MinimizeRequested;
        _controls.MaximizeRequested -= Controls_MaximizeRequested;
        _controls.KeyDown -= Controls_KeyDown;
        _controls.RemoveHandler(UIElement.PointerPressedEvent, _videoPressedHandler);
        _controls.RemoveHandler(UIElement.KeyDownEvent, _gestureKeyHandler);
        _controls.RemoveHandler(UIElement.PointerReleasedEvent, _videoReleasedHandler);
        _controls.PointerCanceled -= Controls_VideoPointerCanceled;
        _controls.PointerMoved -= Controls_WindowPointerMoved;
        _controls.PointerCaptureLost -= Controls_VideoPointerCanceled;
        _controls.ActualThemeChanged -= Controls_ActualThemeChanged;
        _controls.Loaded -= Controls_Loaded;
        _controls.MaterialBoundsChanged -= Controls_MaterialBoundsChanged;
        _policySettings.AdvancedEffectsEnabledChanged -= PolicySettings_Changed;
        _controls.Dispose();
        Close();
    }
}

internal static class NativePlayerOverlay
{
    [DllImport("user32.dll")] [return: MarshalAs(UnmanagedType.Bool)] internal static extern bool PostMessageW(nint window, uint message, nuint wParam, nint lParam);
    [DllImport("user32.dll")] internal static extern short GetAsyncKeyState(int virtualKey);
    [DllImport("user32.dll", ExactSpelling = true)] internal static extern nint LoadCursorW(nint instance, nint cursor);
    [DllImport("user32.dll")] internal static extern nint SetCursor(nint cursor);
    [DllImport("user32.dll", ExactSpelling = true)] [return: MarshalAs(UnmanagedType.Bool)]
    internal static extern bool GetPhysicalCursorPos(out NativeVideoWindow.NativePoint point);
    [DllImport("user32.dll", ExactSpelling = true)] internal static extern nint GetDC(nint window);
    [DllImport("user32.dll", ExactSpelling = true)] internal static extern int ReleaseDC(nint window, nint dc);
    [DllImport("user32.dll", ExactSpelling = true)] [return: MarshalAs(UnmanagedType.Bool)]
    internal static extern bool GetClientRect(nint window, out Rect rectangle);
    [DllImport("user32.dll", ExactSpelling = true)] internal static extern int FillRect(nint dc, ref Rect rectangle, nint brush);
    [DllImport("gdi32.dll", ExactSpelling = true)] internal static extern nint GetStockObject(int index);
    internal static int HitTestResize(nint owner, NativeVideoWindow.NativePoint point)
    {
        if (IsZoomed(owner) || !GetWindowRect(owner, out var bounds)) return 1;
        var dpi = NativeVideoWindow.GetDpiForWindow(owner);
        var edge = Math.Max(1, NativeVideoWindow.GetSystemMetricsForDpi(32, dpi) + NativeVideoWindow.GetSystemMetricsForDpi(92, dpi));
        var frame = new PlaybackWindowBounds(bounds.Left, bounds.Top, bounds.Right, bounds.Bottom);
        return frame.HitTestResize(point.X, point.Y, edge);
    }

    internal static NativeVideoWindow.NativePoint PointFromLParam(nint value) => new()
    {
        X = unchecked((short)(value.ToInt64() & 0xffff)),
        Y = unchecked((short)((value.ToInt64() >> 16) & 0xffff)),
    };
    [StructLayout(LayoutKind.Sequential)] internal struct Rect { internal int Left, Top, Right, Bottom; }
    [DllImport("user32.dll", ExactSpelling = true, SetLastError = true)]
    internal static extern nint SetWindowLongPtrW(nint window, int index, nint value);
    [DllImport("user32.dll", ExactSpelling = true)]
    internal static extern nint GetWindowLongPtrW(nint window, int index);
    [DllImport("user32.dll", ExactSpelling = true)] [return: MarshalAs(UnmanagedType.Bool)]
    internal static extern bool GetWindowRect(nint window, out Rect rect);
    [DllImport("user32.dll", ExactSpelling = true)] [return: MarshalAs(UnmanagedType.Bool)]
    internal static extern bool ScreenToClient(nint window, ref NativeVideoWindow.NativePoint point);
    [DllImport("user32.dll", ExactSpelling = true)] [return: MarshalAs(UnmanagedType.Bool)]
    internal static extern bool IsIconic(nint window);
    [DllImport("user32.dll", ExactSpelling = true)] [return: MarshalAs(UnmanagedType.Bool)]
    internal static extern bool IsWindowVisible(nint window);
    [DllImport("user32.dll", ExactSpelling = true)] internal static extern nint GetForegroundWindow();
    [DllImport("user32.dll", ExactSpelling = true)] internal static extern nint GetAncestor(nint window, uint flags);
    [DllImport("user32.dll", ExactSpelling = true)] [return: MarshalAs(UnmanagedType.Bool)]
    internal static extern bool SetForegroundWindow(nint window);
    [DllImport("user32.dll", ExactSpelling = true)] [return: MarshalAs(UnmanagedType.Bool)]
    internal static extern bool IsZoomed(nint window);
    [DllImport("gdi32.dll", ExactSpelling = true)] internal static extern nint CreateRectRgn(int left, int top, int right, int bottom);
    [DllImport("gdi32.dll", ExactSpelling = true)] internal static extern int CombineRgn(nint dest, nint src1, nint src2, int mode);
    [DllImport("user32.dll", ExactSpelling = true, SetLastError = true)] internal static extern int SetWindowRgn(nint window, nint region, [MarshalAs(UnmanagedType.Bool)] bool redraw);
    [DllImport("gdi32.dll", ExactSpelling = true)] [return: MarshalAs(UnmanagedType.Bool)] internal static extern bool DeleteObject(nint handle);
}
