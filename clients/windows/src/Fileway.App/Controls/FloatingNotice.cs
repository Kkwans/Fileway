using Microsoft.UI.Dispatching;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Animation;
using System.Runtime.InteropServices;
using Windows.UI.ViewManagement;

namespace Fileway.App.Controls;

/// <summary>Applies notice styling and dismissal without changing the owner's layout.</summary>
internal static class FloatingNotice
{
    private static readonly System.Runtime.CompilerServices.ConditionalWeakTable<InfoBar, State> States = new();
    internal static void Attach(InfoBar bar, bool automatic = true, bool survivesReparenting = false) =>
        States.GetValue(bar, item => new State(item, automatic, survivesReparenting));

    internal static void Show(InfoBar bar)
    {
        Attach(bar);
        Show(bar, bar.Title + "\n" + bar.Message, repeat: true);
    }

    internal static bool Show(InfoBar bar, string key, bool repeat, bool compact = false) =>
        States.TryGetValue(bar, out var state) && state.Show(key, repeat, compact);

    // Only the explicitly migrated main-window notices opt in. Transfer
    // queues and notices hosted by other controls keep their original policy.
    internal static bool ShowRefined(InfoBar bar, string key, bool repeat, bool compact, bool keepOpen) =>
        States.TryGetValue(bar, out var state) && state.Show(key, repeat, compact, keepOpen);

    internal static bool IsCompact(InfoBar bar) =>
        States.TryGetValue(bar, out var state) && state.Compact;

    internal static bool IsInteracting(InfoBar bar) =>
        States.TryGetValue(bar, out var state) && state.IsInteracting;

    internal static void Reset(InfoBar bar)
    {
        if (States.TryGetValue(bar, out var state)) state.Reset();
    }

    internal static void Detach(InfoBar bar)
    {
        if (States.TryGetValue(bar, out var state) && States.Remove(bar)) state.Dispose();
    }

    private sealed class State : IDisposable
    {
        private readonly InfoBar _bar;
        private readonly DispatcherQueueTimer _timer;
        private readonly bool _automatic;
        private readonly bool _survivesReparenting;
        private readonly long _openCallback;
        private readonly long _severityCallback;
        private readonly long _messageCallback;
        private readonly long _titleCallback;
        private string? _lastKey;
        private bool _pointerOver;
        private bool? _refinedKeepOpen;
        private bool _timerArmed;
        private long _dismissalStarted;
        private TimeSpan _dismissalDelay;
        private Storyboard? _entrance;
        private UISettings? _motionSettings;
        private AccessibilitySettings? _accessibility;
        internal bool Compact { get; private set; }
        internal bool IsInteracting => _pointerOver || HasFocus();
        private bool Routine => _bar.Severity is InfoBarSeverity.Success or InfoBarSeverity.Informational;
        private bool Timed => _refinedKeepOpen is { } keepOpen ? !keepOpen && Routine : Compact || Routine;

        internal State(InfoBar bar, bool automatic, bool survivesReparenting)
        {
            _bar = bar;
            _automatic = automatic;
            _survivesReparenting = survivesReparenting;
            bar.IsClosable = true;
            _timer = bar.DispatcherQueue.CreateTimer(); _timer.IsRepeating = false;
            _timer.Tick += TimerTick;
            _openCallback = bar.RegisterPropertyChangedCallback(InfoBar.IsOpenProperty, (_, _) => OpenChanged());
            _severityCallback = bar.RegisterPropertyChangedCallback(InfoBar.SeverityProperty, (_, _) =>
            {
                if (_bar.IsOpen) RestartTimer();
            });
            if (automatic)
            {
                _messageCallback = bar.RegisterPropertyChangedCallback(InfoBar.MessageProperty, (_, _) => OpenChanged());
                _titleCallback = bar.RegisterPropertyChangedCallback(InfoBar.TitleProperty, (_, _) => OpenChanged());
            }
            bar.Unloaded += Unloaded;
            bar.Loaded += Loaded;
            bar.ActualThemeChanged += ActualThemeChanged;
            bar.PointerEntered += PointerEntered;
            bar.PointerExited += PointerExited;
            if (bar.IsLoaded) ObserveMaterial();
        }

        private void TimerTick(DispatcherQueueTimer sender, object args)
        {
            if (_refinedKeepOpen is null)
            {
                if (!Timed) return;
                if (IsInteracting) { _timer.Start(); return; }
                _bar.IsOpen = false;
                return;
            }
            if (!_bar.IsOpen || !_timerArmed || !Timed) return;
            var remaining = _dismissalDelay - TimeProvider.System.GetElapsedTime(_dismissalStarted);
            if (remaining > TimeSpan.Zero)
            {
                // An already-queued tick from an earlier presentation cannot
                // close this one before its own monotonic deadline.
                sender.Interval = remaining;
                sender.Start();
                return;
            }
            if (IsInteracting)
            {
                RestartTimer();
                return;
            }
            _bar.IsOpen = false;
        }

        private bool HasFocus()
        {
            if (_bar.XamlRoot is not { } root) return false;
            for (var element = FocusManager.GetFocusedElement(root) as DependencyObject;
                 element is not null; element = VisualTreeHelper.GetParent(element))
                if (ReferenceEquals(element, _bar)) return true;
            return false;
        }

        private void PointerEntered(object sender, PointerRoutedEventArgs args) => _pointerOver = true;
        private void PointerExited(object sender, PointerRoutedEventArgs args) => _pointerOver = false;
        private void Unloaded(object sender, RoutedEventArgs args)
        {
            _pointerOver = false;
            StopEntrance();
            // The main page owns these notices across the move to its window layer
            // and releases them explicitly with Detach.
            if (_survivesReparenting) return;
            StopTimer();
            PopupMaterials.Changed -= Material;
        }
        private void Loaded(object sender, RoutedEventArgs args)
        {
            ObserveMaterial();
            if (_bar.IsOpen) OpenChanged();
        }
        private void ObserveMaterial()
        {
            PopupMaterials.Changed -= Material;
            PopupMaterials.Changed += Material;
            Material();
        }
        private void ActualThemeChanged(FrameworkElement sender, object args) => Material();

        internal bool Show(string key, bool repeat, bool compact, bool? refinedKeepOpen = null)
        {
            if (!repeat && _lastKey == key && Compact == compact && _refinedKeepOpen == refinedKeepOpen) return false;
            var entering = refinedKeepOpen is not null && compact && !_bar.IsOpen;
            if (Compact != compact || (_refinedKeepOpen is null) != (refinedKeepOpen is null))
            {
                StopEntrance();
                Compact = compact;
                _refinedKeepOpen = refinedKeepOpen;
                if (_bar.IsLoaded) Material();
            }
            _refinedKeepOpen = refinedKeepOpen;
            _lastKey = key;
            RestartTimer();
            _bar.IsOpen = true;
            if (entering) StartEntrance();
            return true;
        }

        private void StartEntrance()
        {
            if (!_bar.IsLoaded || _bar.XamlRoot is null || IsInteracting || PresentationPreferences.ReduceMotion) return;
            try
            {
                if (!(_motionSettings ??= new UISettings()).AnimationsEnabled ||
                    (_accessibility ??= new AccessibilitySettings()).HighContrast) return;
                // Keep the blurred surface fully drawn, including the first frame.
                // Fading the bar itself would expose sharp text from the title strip.
                _bar.ApplyTemplate();
                if (SurfaceStyles.FindDescendant<Grid>(_bar, "NoticeContent") is not { } content) return;
                var fade = new DoubleAnimation
                {
                    From = .82, To = 1,
                    Duration = TimeSpan.FromMilliseconds(150),
                    FillBehavior = FillBehavior.Stop,
                    EasingFunction = new CubicEase { EasingMode = EasingMode.EaseOut },
                };
                Storyboard.SetTarget(fade, content);
                Storyboard.SetTargetProperty(fade, "Opacity");
                var entrance = new Storyboard();
                entrance.Children.Add(fade);
                entrance.Completed += (_, _) => { if (_entrance == entrance) _entrance = null; };
                entrance.Begin();
                _entrance = entrance;
            }
            catch (COMException)
            {
                // Feedback remains visible if this host cannot start a storyboard.
            }
        }

        private void StopEntrance()
        {
            var entrance = _entrance;
            _entrance = null;
            entrance?.Stop();
        }

        private void RestartTimer()
        {
            StopTimer();
            if (!Timed) return;
            _timer.Interval = TimeSpan.FromSeconds(PresentationPreferences.ToastSeconds);
            if (_refinedKeepOpen is not null)
            {
                _dismissalDelay = _timer.Interval;
                _dismissalStarted = TimeProvider.System.GetTimestamp();
                _timerArmed = true;
            }
            _timer.Start();
        }

        private void StopTimer()
        {
            _timerArmed = false;
            _timer.Stop();
        }

        internal void Reset()
        {
            StopTimer();
            StopEntrance();
            _lastKey = null;
        }

        public void Dispose()
        {
            PopupMaterials.Changed -= Material;
            StopTimer();
            StopEntrance();
            _timer.Tick -= TimerTick;
            _bar.Unloaded -= Unloaded;
            _bar.UnregisterPropertyChangedCallback(InfoBar.IsOpenProperty, _openCallback);
            _bar.UnregisterPropertyChangedCallback(InfoBar.SeverityProperty, _severityCallback);
            if (_automatic)
            {
                _bar.UnregisterPropertyChangedCallback(InfoBar.MessageProperty, _messageCallback);
                _bar.UnregisterPropertyChangedCallback(InfoBar.TitleProperty, _titleCallback);
            }
            _bar.Loaded -= Loaded;
            _bar.ActualThemeChanged -= ActualThemeChanged;
            _bar.PointerEntered -= PointerEntered;
            _bar.PointerExited -= PointerExited;
        }
        private void Material()
        {
            StopEntrance();
            var theme = _bar.ActualTheme;
            _bar.Foreground = ThemePalette.Brush("FwTextPrimaryBrush", theme);
            _bar.BorderBrush = ThemePalette.Brush(Compact ? "FwStrokeStrongBrush" : "FwStrokeBrush", theme);
            _bar.BorderThickness = new Thickness(1);
            _bar.CornerRadius = new CornerRadius(Compact ? 12 : 10);
            _bar.Background = Compact ? PopupMaterials.NoticeBrush(theme) : ThemePalette.Brush("FwSurfaceRaisedBrush", theme);
        }
        private void OpenChanged()
        {
            if (!_bar.IsOpen)
            {
                StopTimer();
                StopEntrance();
                return;
            }
            if (!_automatic) return;
            var key = _bar.Title + "\n" + _bar.Message;
            if (_lastKey == key)
            {
                if (Timed && !_timer.IsRunning) _bar.IsOpen = false;
                return;
            }
            Show(key, repeat: true, compact: false);
        }
    }
}
