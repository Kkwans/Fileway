using Fileway.App.Controls;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Automation.Peers;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Animation;
using Microsoft.UI.Xaml.Media.Imaging;
using Windows.Storage.Streams;
using Windows.UI;
using Windows.UI.Text;

namespace Fileway.App.Views;

public sealed partial class CinemaWindow
{
    private EventHandler<object>? _advance;

    private static readonly SolidColorBrush Accent = new(Color.FromArgb(255, 23, 103, 232));

    private void StopCarousel()
    {
        _carousel.Stop();
        if (_advance != null) _carousel.Tick -= _advance;
        _advance = null;
        _slideRequest?.Cancel();
        _slideRequest = null;
        _restoreScene = null;
        _heroRequest?.Cancel();
        _heroRequest = null;
        _backdropTransition?.Stop();
        _backdropTransition = null;
        _hovered = false;
    }

    private void LoadVisibleArtwork(Image target, CinemaArtwork? artwork, CancellationToken token, bool decorative = false)
    {
        if (artwork is null) return;
        // A horizontal rail can contain hundreds of episodes. Loaded fires on every
        // element, including the entire off-screen strip. Request visible cells only.
        target.EffectiveViewportChanged += OnViewportChanged;
        void OnViewportChanged(FrameworkElement sender, EffectiveViewportChangedEventArgs args)
        {
            if (!token.IsCancellationRequested)
            {
                var bounds = args.EffectiveViewport;
                if (bounds.Width <= 0 || bounds.Height <= 0 || bounds.Right <= 0 || bounds.Bottom <= 0 ||
                    bounds.Left >= sender.ActualWidth || bounds.Top >= sender.ActualHeight) return;
                _ = SetArtworkAsync(target, artwork, decorative, token);
            }
            sender.EffectiveViewportChanged -= OnViewportChanged;
        }
    }

    private sealed record DecodedArtwork(BitmapSource Image, BitmapSource? Ambient = null, double Contrast = 0,
        BitmapSource? Surround = null);

    private static double RequiredVeil(ImageAmbientSample? sample)
    {
        if (sample is null) return .38;
        // Use the upper tail in the reading area of the existing 48×32 sample.
        // A bright subject at the right edge should not black out a dark title.
        // The selector has its own protection, including during a crossfade.
        Span<int> buckets = stackalloc int[32];
        buckets.Clear();
        int readingWidth = (sample.Width + 1) / 2;
        int total = 0;
        for (int y = 0; y < sample.Height; y++)
        for (int x = 0; x < readingWidth; x++)
        {
            int i = (y * sample.Width + x) * 4;
            var px = sample.Pixels;
            if (px[i + 3] < 176) continue;
            int luma = (54 * px[i + 2] + 183 * px[i + 1] + 19 * px[i]) >> 8;
            buckets[luma >> 3]++;
            total++;
        }
        if (total == 0) return .38;
        int cutoff = (int)Math.Ceiling(total * .04);
        for (int bin = buckets.Length - 1; bin >= 0; bin--)
        {
            cutoff -= buckets[bin];
            if (cutoff <= 0) return Math.Clamp((bin * 8 - 118) / 122d, 0, 1);
        }
        return 0;
    }

    private async Task<DecodedArtwork?> DecodeArtworkAsync(Image target, CinemaArtwork? artwork, CancellationToken token,
        bool portraitCover = false)
    {
        if (artwork == null || artwork.Scope != _scope || (target == Backdrop || portraitCover) && _access.HighContrast) return null;
        await _images.WaitAsync(token);
        try
        {
            token.ThrowIfCancellationRequested();
            using var stream = await _service.OpenArtworkAsync(artwork, token);
            token.ThrowIfCancellationRequested();
            using var memory = new InMemoryRandomAccessStream();
            // The managed adapter buffers the final block. Complete and release a separate
            // output cursor before giving the random-access stream to the image decoder.
            using (var writer = memory.GetOutputStreamAt(0).AsStreamForWrite())
            {
                await stream.CopyToAsync(writer, token);
                await writer.FlushAsync(token);
            }
            token.ThrowIfCancellationRequested();
            memory.Seek(0);
            double width = target == Backdrop ? BackdropViewport.ActualWidth : target.ActualWidth;
            int targetWidth = (int)Math.Ceiling(width * (target.XamlRoot?.RasterizationScale ?? 1));
            if (target == Backdrop || portraitCover)
            {
                try { return await DecodeSceneAsync(memory, targetWidth, portraitCover, token); }
                catch (Exception ex) when (ex is System.Runtime.InteropServices.COMException or ArgumentException)
                {
                    // A codec can display a valid still without exposing its pixels.
                    // Keep the same in-memory stream and a protected neutral backdrop.
                    token.ThrowIfCancellationRequested();
                    memory.Seek(0);
                    var still = new BitmapImage { DecodePixelWidth = portraitCover ? 480 : 1920 };
                    await still.SetSourceAsync(memory).AsTask(token);
                    return new(still, Contrast: 1);
                }
            }
            // Viewport notifications may precede the first layout pass. A 160px decode
            // never recovers when a landscape rail is laid out or the window grows.
            var source = new BitmapImage
            {
                DecodePixelWidth = Math.Clamp(targetWidth, 480, 800),
            };
            await source.SetSourceAsync(memory).AsTask(token);
            token.ThrowIfCancellationRequested();
            return new(source);
        }
        finally { _images.Release(); }
    }

    private static void MarkReady(Image target, string name)
    {
        AutomationProperties.SetAccessibilityView(target, Microsoft.UI.Xaml.Automation.Peers.AccessibilityView.Control);
        AutomationProperties.SetAutomationId(target, name);
    }

    private async Task SetArtworkAsync(Image target, CinemaArtwork artwork, bool decorative, CancellationToken token)
    {
        try
        {
            var result = await DecodeArtworkAsync(target, artwork, token, portraitCover: decorative);
            if (result == null || token.IsCancellationRequested || _closed || artwork.Scope != _scope) return;
            target.Source = result.Image;
            if (!decorative) MarkReady(target, "CinemaArtworkReady");
            else if (_detailScene && target.IsLoaded)
            {
                var colors = result.Ambient;
                _restoreScene = () => Ambient.Source = colors;
                if (!_access.HighContrast) _restoreScene();
            }
        }
        catch (Exception) { /* The tile keeps its local placeholder if artwork is unavailable. */ }
    }

    private static readonly SolidColorBrush ContinueRailFillBrush = new(Color.FromArgb(255, 21, 129, 255));
    private static readonly SolidColorBrush ContinueRailTrackBrush = new(Color.FromArgb(88, 230, 234, 242));
    // The recent-watch artwork palette is fixed across ordinary themes, like the other cinema overlay brushes.
    private static readonly SolidColorBrush RecentWatchProgressFillBrush = new(Color.FromArgb(255, 130, 185, 255));
    private static readonly SolidColorBrush RecentWatchProgressEdgeBrush = new(Color.FromArgb(255, 9, 16, 26));
    private static readonly SolidColorBrush RecentWatchProgressTrackBrush = new(Color.FromArgb(20, 9, 16, 26));
    private static readonly SolidColorBrush CinemaNavSelectedSurface = new(Color.FromArgb(45, 180, 207, 236));
    private static readonly SolidColorBrush CinemaNavSelectedStroke = new(Color.FromArgb(240, 69, 146, 255));
    private static readonly SolidColorBrush CinemaTransparent = new(Microsoft.UI.Colors.Transparent);
    private bool _homeScene, _detailScene, _immersiveBackdrop, _cinemaContrast;
    private Storyboard? _backdropTransition;
    private CancellationTokenSource? _slideRequest;
    private Action? _restoreScene;
    private double _backdropContrast;

    private bool MotionEnabled => !_access.HighContrast && _ui.AnimationsEnabled && !PresentationPreferences.ReduceMotion;

    private void SetSceneRoute(bool home, bool detail)
    {
        _homeScene = home;
        _detailScene = detail;
        SurroundTransform.ScaleX = SurroundTransform.ScaleY = SurroundScale;
        ResetBackdropArtwork();
        SynchronizeBackdropSurfaces(_access.HighContrast);
    }

    private void SynchronizeBackdropSurfaces(bool highContrast)
    {
        _cinemaContrast = highContrast;
        _immersiveBackdrop = _homeScene && !highContrast;
        var ordinary = highContrast ? Visibility.Collapsed : Visibility.Visible;
        Atmosphere.Visibility = ChromeShade.Visibility = ScrollEdge.Visibility = ordinary;
        Scene.Visibility = _homeScene || _detailScene ? ordinary : Visibility.Collapsed;
        Root.Background = highContrast
            ? new SolidColorBrush(_ui.UIElementColor(Windows.UI.ViewManagement.UIElementType.Window))
            : CinemaTransparent;
    }

    private void RefreshScenePolicy()
    {
        if (_closed || !_ready || _access.HighContrast == _cinemaContrast) return;
        _slideRequest?.Cancel();
        _backdropTransition?.Stop();
        _backdropTransition = null;
        ResetBackdropArtwork();
        SynchronizeBackdropSurfaces(_access.HighContrast);
        foreach (var button in Navigation.Children.Concat(Utilities.Children).OfType<Button>())
            SelectNavigation(button, _page);
        MeasureCinemaContent();
        if (!_cinemaContrast) _restoreScene?.Invoke();
    }

    private void ResetBackdropArtwork()
    {
        PreviousHomeBackdrop.Source = HomeBackdrop.Source = Ambient.Source =
            PreviousAmbient.Source = PreviousSurround.Source = Surround.Source =
            PreviousBackdrop.Source = Backdrop.Source = null;
        AutomationProperties.SetAutomationId(HomeBackdrop, "");
        AutomationProperties.SetAutomationId(Backdrop, "");
        _backdropContrast = BrightReadingShade.Opacity = ReadingField.Opacity = 0;
    }

    private double FeaturedSceneHeight(double contentHeight) =>
        Math.Ceiling(contentHeight) + CaptionContent.Height + Sections.Padding.Top;

    private double StackedArtworkHeight => ContentWidth < 704 && !_access.HighContrast
        ? Math.Clamp((ContentWidth + 32) * 9 / 16, 160, 300) : 0;

    private static double ReadingWidth(double width) => Math.Clamp(width * .345, 328, 580);

    private void LayoutScene(double readingWidth)
    {
        var stacked = StackedArtworkHeight;
        ReadingField.Visibility = stacked > 0 || _cinemaContrast ? Visibility.Collapsed : Visibility.Visible;
        BackdropViewport.VerticalAlignment = stacked > 0 ? VerticalAlignment.Top : VerticalAlignment.Stretch;
        BackdropViewport.Height = stacked > 0 ? stacked : double.NaN;
        // Reserve the entire reading column, title bar and selector row outside
        // the sharp photo. The surrounding light can extend into these gutters.
        var left = Rail.Width.Value + Sections.Padding.Left;
        var available = Math.Max(1, Root.ActualWidth);
        var edge = Math.Clamp((left + readingWidth) / available, .36, .96);
        var photoStart = stacked > 0 ? Rail.Width.Value + 12 : Math.Ceiling(left + readingWidth + 20);
        BackdropViewport.Margin = new Thickness(photoStart, ChromeShade.Height, 12, _homeScene && stacked == 0 ? 36 : 6);
        ReadingStart.Offset = BrightReadingStart.Offset = Math.Max(0, edge - .16);
        ReadingEdge.Offset = BrightReadingEdge.Offset = edge;
        ReadingFalloff.Offset = BrightReadingFalloff.Offset = Math.Min(1, edge + .14);
        PositionScene();
    }

    private void ApplyBackdrop(DecodedArtwork? frame) => ApplyBackdrop(frame, _access.HighContrast);

    private void ApplyBackdrop(DecodedArtwork? frame, bool highContrast)
    {
        _backdropTransition?.Stop();
        _backdropTransition = null;
        if (highContrast) frame = null;
        if (_cinemaContrast != highContrast)
        {
            ResetBackdropArtwork();
            SynchronizeBackdropSurfaces(highContrast);
        }
        var current = _immersiveBackdrop ? HomeBackdrop : Backdrop;
        var previous = _immersiveBackdrop ? PreviousHomeBackdrop : PreviousBackdrop;
        previous.Source = current.Source;
        PreviousAmbient.Source = Ambient.Source;
        PreviousSurround.Source = Surround.Source;
        Surround.Source = frame?.Surround;
        Ambient.Source = frame?.Ambient;
        current.Source = frame?.Image;
        if (frame == null) AutomationProperties.SetAutomationId(current, "");
        else MarkReady(current, "CinemaBackdropReady");
        bool crossfading = MotionEnabled && frame != null;
        var required = frame?.Contrast ?? 0;
        BrightReadingShade.Opacity = crossfading && previous.Source != null ? Math.Max(_backdropContrast, required) : required;
        _backdropContrast = required;
        PositionScene();
        if (!crossfading)
        {
            PreviousSurround.Source = null;
            previous.Source = PreviousAmbient.Source = null;
            return;
        }

        // Fade both outgoing layers. When the aspect ratio changes, an outgoing
        // edge can otherwise remain visible outside the new picture until completion.
        var storyboard = new Storyboard();
        void Fade(Image image, bool entering)
        {
            if (image.Source == null) return;
            var fade = new DoubleAnimation
            {
                From = entering ? 0 : 1, To = entering ? 1 : 0,
                Duration = TimeSpan.FromMilliseconds(360), FillBehavior = FillBehavior.HoldEnd,
                EasingFunction = new CubicEase { EasingMode = EasingMode.EaseOut },
            };
            Storyboard.SetTarget(fade, image);
            Storyboard.SetTargetProperty(fade, "Opacity");
            storyboard.Children.Add(fade);
        }
        Fade(previous, false);
        Fade(current, true);
        Fade(PreviousSurround, false);
        Fade(Surround, true);
        if (Ambient.Source == null) Fade(PreviousAmbient, false);
        Fade(Ambient, true);
        storyboard.Completed += (_, _) =>
        {
            if (_backdropTransition != storyboard) return;
            PreviousSurround.Source = null;
            previous.Source = PreviousAmbient.Source = null;
            BrightReadingShade.Opacity = _backdropContrast;
            _backdropTransition = null;
            storyboard.Stop();
        };
        _backdropTransition = storyboard;
        storyboard.Begin();
    }

    private async Task SetDetailBackdropAsync(CinemaCard card, CancellationToken token)
    {
        _slideRequest?.Cancel();
        using var load = CancellationTokenSource.CreateLinkedTokenSource(token);
        _slideRequest = load;
        try
        {
            DecodedArtwork? frame = null;
            try { frame = await DecodeArtworkAsync(Backdrop, card.Backdrop, load.Token); }
            catch (Exception) { /* Details remain available without a backdrop. */ }
            if (!_closed && !load.IsCancellationRequested && _slideRequest == load &&
                _detailScene && card.Ref.Scope == _scope) ApplyBackdrop(frame);
        }
        finally
        {
            if (_slideRequest == load) _slideRequest = null;
        }
    }


    private static string Description(CinemaCard card) => string.Join("   ·   ", new string?[]
    {
        card.Rating is > 0 ? $"★ {card.Rating:0.0}" : null, card.Year?.ToString(System.Globalization.CultureInfo.CurrentCulture),
        card.SeasonNumber is int season ? $"第 {season} 季" : null,
        card.EpisodeNumber is int number ? $"第 {number} 集" : card.EpisodeCount is > 0 ? $"共 {card.EpisodeCount} 集" : null,
        card.Duration is { } duration && duration.TotalMinutes >= 1 ? $"{(int)duration.TotalMinutes} 分钟" : null,
    }.Where(x => !string.IsNullOrWhiteSpace(x)));

    private static string? FeaturedDotDistinctName(IReadOnlyList<CinemaCard> featured, int count, int index)
    {
        var title = featured[index].Title;
        if (string.IsNullOrWhiteSpace(title)) return null;
        var normalized = title.Trim();
        for (int other = 0; other < count; other++)
            if (other != index && string.Equals(normalized, featured[other].Title?.Trim(), StringComparison.OrdinalIgnoreCase))
                return $"切换到 {title} · 第 {index + 1} 项";
        return null;
    }

    private void ShowFeatured(IReadOnlyList<CinemaCard> featured, CancellationToken token)
    {
        int count = Math.Min(featured.Count, 5);
        if (count == 0) return;
        // Reserve the selector column on the action line. It is a sibling of the
        // scene content so a slide swap never drops keyboard focus.
        var box = new Grid { Background = CinemaTransparent };
        box.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        box.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        var hero = new Grid { VerticalAlignment = VerticalAlignment.Center };
        var dots = new StackPanel { Style = (Style)Root.Resources["CinemaHeroDotStripStyle"],
            HorizontalAlignment = HorizontalAlignment.Right, VerticalAlignment = VerticalAlignment.Bottom,
            Orientation = Orientation.Horizontal };
        AutomationProperties.SetName(dots, "切换精选作品");
        box.Children.Add(hero);
        box.Children.Add(dots);
        int current = -1, backdropIndex = -1;
        var extras = new Dictionary<CinemaItemRef, HeroExtras>();
        HeroContent? active = null;
        double? measuredHeight = null;
        bool compactEmpty = featured.Take(count).All(item => item is { Backdrop: null, Poster: null });
        for (int i = 0; count > 1 && i < count; i++)
        {
            int index = i;
            var dot = new Button
            {
                Content = new Border { Width = 6, Height = 6, CornerRadius = new CornerRadius(3),
                    Style = (Style)Root.Resources["CinemaHeroDotMarkStyle"] },
                Style = (Style)Root.Resources["CinemaHeroDotButtonStyle"], Width = 28, Height = 30,
            };
            Hint(dot, "切换到 " + featured[i].Title);
            if (FeaturedDotDistinctName(featured, count, i) is { } distinctName)
                AutomationProperties.SetName(dot, distinctName);
            dot.Click += (_, _) => _ = ShowAsync(index, automatic: false);
            dots.Children.Add(dot);
        }
        void Present(int index)
        {
            var card = featured[index];
            var content = BuildHero(card, token);
            active = content;
            Resize(ContentWidth);
            hero.Children.Clear();
            hero.Children.Add(content.Panel);
            bool OwnsSlide() => !_closed && !token.IsCancellationRequested && card.Ref.Scope == _scope &&
                ReferenceEquals(active, content) && ReferenceEquals(VisualTreeHelper.GetParent(content.Panel), hero) &&
                ReferenceEquals(VisualTreeHelper.GetParent(box), Sections);
            _ = ShowHeroExtrasAsync(card, content, extras, OwnsSlide, token);
            current = index;
            for (int i = 0; i < dots.Children.Count; i++)
            {
                var button = (Button)dots.Children[i];
                var mark = (Border)button.Content;
                mark.Width = i == index ? 18 : 4;
                mark.Height = i == index ? 4 : 5;
                if (i == index) mark.Opacity = 1;
                else mark.ClearValue(UIElement.OpacityProperty);
                AutomationProperties.SetItemStatus(button, i == index ? "当前推荐" : "");
            }
        }
        // A native flyout has its own visual tree. Its focus and pointer can
        // leave the hero while the menu still needs the current slide's anchor.
        bool IsHeroMenuOpen() => active?.Actions.Children.OfType<Button>()
            .Any(static button => button.Flyout?.IsOpen == true) == true;
        bool CanAdvance() => _rotationWindowActive && MotionEnabled && !_hovered && !_starting && Scroll.VerticalOffset < 10 &&
            AppWindow.IsVisible && AppWindow.Presenter is not Microsoft.UI.Windowing.OverlappedPresenter
                { State: Microsoft.UI.Windowing.OverlappedPresenterState.Minimized } &&
            !IsKeyboardInside(box) && !IsHeroMenuOpen();
        async Task ShowAsync(int index, bool automatic)
        {
            if (_closed || token.IsCancellationRequested) return;
            _carousel.Stop();
            _slideRequest?.Cancel();
            using var load = CancellationTokenSource.CreateLinkedTokenSource(token);
            _slideRequest = load;
            try
            {
                var card = featured[index];
                // Clicking the displayed recommendation can cancel another slide's
                // pending load, but must not re-fetch or restart its ready artwork.
                // A failed first image or a contrast/route change still needs the normal path.
                if (!automatic && current == index && backdropIndex == index && card.Ref.Scope == _scope &&
                    _homeScene && _immersiveBackdrop && !_access.HighContrast && HomeBackdrop.Source is not null) return;
                // Never pair one film's buttons with another film's artwork. Keep the
                // displayed slide interactive until the new image (or fallback) is ready.
                if (current < 0) Present(index);
                DecodedArtwork? frame = null;
                try { frame = await DecodeArtworkAsync(Backdrop, card.Backdrop ?? card.Poster, load.Token); }
                catch (Exception) { /* One broken or unavailable image must not stall rotation. */ }
                if (_closed || load.IsCancellationRequested || _slideRequest != load ||
                    card.Ref.Scope != _scope || automatic && !CanAdvance()) return;
                if (current != index)
                {
                    if (IsKeyboardInside(hero) || IsHeroMenuOpen()) return;
                    if (frame is null && featured[current].Ref != card.Ref)
                    {
                        // A text-only recommendation must not inherit the other item's photo.
                        var outgoing = _backdropTransition;
                        _backdropTransition = null;
                        outgoing?.Stop();
                        ResetBackdropArtwork();
                    }
                    Present(index);
                }
                backdropIndex = -1;
                ApplyBackdrop(frame);
                if (frame is not null && _immersiveBackdrop && HomeBackdrop.Source is not null) backdropIndex = index;
            }
            finally
            {
                if (_slideRequest == load)
                {
                    _slideRequest = null;
                    if (!_closed && !token.IsCancellationRequested && _advance != null) _carousel.Start();
                }
            }
        }
        box.PointerEntered += (_, _) => _hovered = true;
        box.PointerExited += (_, _) => _hovered = false;
        void UpdateSceneHeight()
        {
            // Equal-size slides keep their measurement. Existing layout and
            // slide callbacks still sample the current route and contrast offset.
            var height = FeaturedSceneHeight(measuredHeight ?? box.MinHeight);
            if (Scene.Height != height) Scene.Height = height;
            PositionScene();
        }
        void Resize(double width)
        {
            var height = Root.ActualHeight;
            if (!double.IsFinite(height) || height <= 1) height = 820;
            var compact = width < 760 || height < 705;
            bool wrapSelectors = count > 1 && (width < 460 || _ui.TextScaleFactor > 1.35);
            // Reserve the same space across slides. Keep the first rail within
            // reach on a short desktop and allow two measured title lines.
            box.MinHeight = compactEmpty || _access.HighContrast ? 142 :
                Math.Clamp(height * (compact ? .55 : .60) - CaptionContent.Height - Sections.Padding.Top, 220, 720);
            hero.HorizontalAlignment = HorizontalAlignment.Left;
            hero.MinWidth = 0;
            // Keep the real buttons inside a measured selector row, not translated
            // across the next section. A wide row still shares the artwork's right rail.
            Grid.SetRow(dots, wrapSelectors ? 1 : 0);
            dots.Margin = wrapSelectors ? new Thickness(0, 6, 0, 0) : new Thickness(0);
            UpdateSceneHeight();
            if (active is not { } content) return;
            var contentMax = StackedArtworkHeight > 0 ? width : ReadingWidth(width);
            var reserved = wrapSelectors || count == 1 ? 8 : count * 28 + 16;
            content.Panel.MaxWidth = Math.Min(width - reserved, contentMax);
            LayoutScene(content.Panel.MaxWidth);
            content.Panel.Margin = new Thickness(0, compactEmpty ? 2 : Math.Max(14, StackedArtworkHeight + 10), 0, compact ? 12 : 24);
            content.Title.FontSize = Math.Floor(Math.Clamp(Math.Min(width * .071, height * .092), 39, 84));
            WrapHeroTitle(content, _ui.TextScaleFactor);
            content.Overview.MaxLines = width < 496 ? 1 : 2;
        }
        box.SizeChanged += (_, args) =>
        {
            // Text-size changes and two-line content can exceed the design floor.
            // Extend the fade to the actual measured hero instead of cutting across it.
            if (box.Parent is not null && !token.IsCancellationRequested && args.NewSize.Height > 0)
            {
                measuredHeight = args.NewSize.Height;
                UpdateSceneHeight();
            }
        };
        Resize(ContentWidth);
        _measure.Add(Resize);
        Sections.Children.Insert(0, box);
        _restoreScene = () => _ = ShowAsync(Math.Max(0, current), automatic: false);
        if (count > 1 && _preferences.Rotate)
        {
            _advance = (_, _) =>
            {
                if (!_closed && !token.IsCancellationRequested && CanAdvance()) _ = ShowAsync((current + 1) % count, automatic: true);
            };
            _carousel.Tick += _advance;
        }
        _ = ShowAsync(0, automatic: false);
    }


    private bool IsKeyboardInside(DependencyObject panel)
    {
        for (var item = FocusManager.GetFocusedElement(Root.XamlRoot) as DependencyObject; item != null; item = VisualTreeHelper.GetParent(item))
            if (ReferenceEquals(item, panel)) return true;
        return false;
    }

    private static void Hint(FrameworkElement element, string name)
    {
        AutomationProperties.SetName(element, name);
        ToolTipService.SetToolTip(element, name);
    }

    private FrameworkElement Tile(CinemaCard card, bool landscape, CancellationToken token, CinemaEpisodeSequence? queue = null,
        bool showResume = false, bool catalog = false, bool homeRail = false, bool continueGallery = false)
    {
        // A full Continue list uses the same watch semantics even with poster-shaped artwork.
        bool continuing = (landscape || continueGallery) && queue is null && card.ContinueVersion != null;
        var image = new Image { Stretch = Stretch.Uniform };
        var visual = new Grid { CornerRadius = new CornerRadius(10), UseLayoutRounding = true };
        if (!_access.HighContrast) visual.Background = FilmPlaceholderBrush;
        var placeholder = new LucideIcon { IconName = "film-strip", Width = 24, Height = 24, Opacity = _access.HighContrast ? 1 : .54,
            HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center };
        visual.Children.Add(placeholder);
        image.ImageOpened += (_, _) => placeholder.Visibility = Visibility.Collapsed;
        visual.Children.Add(image);
        visual.SizeChanged += (_, args) =>
        {
            var target = Math.Round(args.NewSize.Width * (landscape ? 9d / 16 : 1.5));
            if (target > 0 && visual.Height != target) visual.Height = target;
        };
        LoadVisibleArtwork(image, landscape ? card.Backdrop ?? card.Poster : card.Poster ?? card.Backdrop, token);
        if (_preferences.ShowRatings && !landscape && card.Rating is > 0)
        {
            var score = Label($"★ {card.Rating:0.0}", 13, true);
            if (!_access.HighContrast) score.Foreground = HeroRatingBrush;
            visual.Children.Add(new Border { Child = score, HorizontalAlignment = HorizontalAlignment.Right,
                VerticalAlignment = VerticalAlignment.Bottom, Padding = new Thickness(6, 2, 6, 3), Margin = new Thickness(6),
                Background = _access.HighContrast
                    ? new SolidColorBrush(_ui.UIElementColor(Windows.UI.ViewManagement.UIElementType.Window)) : HeroSurfaceBrush,
                CornerRadius = new CornerRadius(6) });
        }
        bool isEpisode = queue != null;
        bool completedEpisode = isEpisode && !showResume && card.CanPlay && card.Progress is 1;
        bool edgeTrack = (continuing || isEpisode) && !_access.HighContrast;
        if (card.Progress is > 0 and <= 1 && !completedEpisode)
        {
            var progress = new ProgressBar
            {
                Height = 4, Maximum = 1, Value = card.Progress.Value,
                VerticalAlignment = VerticalAlignment.Bottom,
                IsHitTestVisible = false,
            };
            if (continuing) progress.Style = (Style)Root.Resources["CinemaRecentWatchNativeProgressStyle"];
            else progress.Margin = edgeTrack ? new Thickness(0) : new Thickness(10, 0, 10, 8);
            AutomationProperties.SetName(progress, card.Title + " · 观看进度");
            if (continuing || !_access.HighContrast)
            {
                // A continuing tile keeps a single native value and switches painter
                // in place through the theme without rebuilding its playback affordances.
                if (!continuing) progress.Opacity = 0;
                // Keep the native UIA value. Resume cards paint to the edge of the
                // same rounded artwork host, not as a second pill above its bottom.
                var fill = new Grid
                {
                    Height = progress.Height, Margin = continuing ? new Thickness(0) : progress.Margin,
                    CornerRadius = continuing || edgeTrack ? new CornerRadius(0) : new CornerRadius(2),
                    Background = continuing ? RecentWatchProgressTrackBrush : edgeTrack ? ContinueRailTrackBrush : FilmTrackBrush,
                    VerticalAlignment = VerticalAlignment.Bottom, IsHitTestVisible = false,
                };
                if (continuing)
                    fill.Style = (Style)Root.Resources["CinemaRecentWatchArtworkProgressStyle"];
                if (continuing || edgeTrack) AutomationProperties.SetAccessibilityView(fill, AccessibilityView.Raw);
                fill.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(card.Progress.Value, GridUnitType.Star) });
                fill.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1 - card.Progress.Value, GridUnitType.Star) });
                if (continuing)
                {
                    // One fill border shares the 4-DIP track and exact progress endpoint.
                    // Its bottom edge takes 1 DIP from the fill, rather than adding height.
                    var completed = new Border
                    {
                        Background = RecentWatchProgressFillBrush,
                        BackgroundSizing = BackgroundSizing.InnerBorderEdge,
                        BorderBrush = RecentWatchProgressEdgeBrush,
                        BorderThickness = new Thickness(0, 0, 0, 1),
                        IsHitTestVisible = false,
                    };
                    AutomationProperties.SetAccessibilityView(completed, AccessibilityView.Raw);
                    fill.Children.Add(completed);
                }
                else fill.Children.Add(new Border { Background = edgeTrack ? ContinueRailFillBrush : HeroAccentBrush });
                visual.Children.Add(fill);
            }
            visual.Children.Add(progress);
        }
        if (showResume || completedEpisode)
        {
            var resumeLabel = Label(showResume ? EpisodeResumeText : Localization.IsEnglish ? "✓ Watched" : "✓ 已看完", 12, true);
            AutomationProperties.SetAccessibilityView(resumeLabel, AccessibilityView.Raw);
            if (!_access.HighContrast) resumeLabel.Foreground = HeroTitleBrush;
            visual.Children.Add(new Border { Child = resumeLabel, Padding = new Thickness(7, 2, 7, 3),
                Background = _access.HighContrast
                    ? new SolidColorBrush(_ui.UIElementColor(Windows.UI.ViewManagement.UIElementType.Window))
                    : BrightSelectorBrush,
                CornerRadius = new CornerRadius(5), Margin = new Thickness(8),
                HorizontalAlignment = HorizontalAlignment.Left, VerticalAlignment = VerticalAlignment.Top, IsHitTestVisible = false });
        }
        var title = continuing ? card.ContinueCaption?.SeriesTitle ?? card.Title :
            card.UsesEpisodeOrdinalTitle ? EpisodeDisplayOrdinal(card, Localization.IsEnglish) :
            card.EpisodeNumber is { } number ? $"第 {number} 集  {card.Title}" : card.Title;
        var accessibleTitle = continuing ? card.Title : title;
        bool hasShortcut = queue == null && (card.ContinueVersion != null || card.CanPlay && card.Ref.Kind != "series");
        var tile = new StackPanel { Spacing = 5 };
        tile.Children.Add(visual);
        // Reserve a stable hit target beside the title, outside of the image.
        // The title never reflows when its independent command appears.
        var footer = new StackPanel { Spacing = 2, MinHeight = hasShortcut ? 36 : 0,
            Margin = new Thickness(1, 0, hasShortcut ? 36 : 1, 0) };
        tile.Children.Add(footer);
        var caption = Label(title, 15, true, lines: isEpisode ? 2 : 1);
        if (catalog || card.Poster == null && card.Backdrop == null) caption.MaxLines = 2;
        else if (!isEpisode) caption.TextWrapping = TextWrapping.NoWrap;
        footer.Children.Add(caption);
        TimeSpan? remaining = card.Position is { } position && card.Duration is { } duration && duration > position
            ? duration - position : null;
        string info = remaining is { } left ? $"剩余 {Math.Ceiling(left.TotalMinutes)} 分钟" :
            ContinueTileWatchTime(card, continuing, Localization.IsEnglish) ??
            Description(card with { Rating = null, EpisodeNumber = null, SeasonNumber = null });
        // Preserve the complete button name; supplement the readable metadata
        // without adding the separately rendered episode prefix.
        string supplementary = info;
        if (continuing && (card.ContinueCaption?.Number ?? card.EpisodeNumber) is > 0 and int episode)
            info = $"第 {episode} 集" + (info.Length == 0 ? "" : "  ·  " + info);
        if (queue != null) info = EpisodeMetadata(card, showResume);
        var secondary = Label(info, 13);
        if (!_access.HighContrast) secondary.Foreground = HeroSecondaryBrush;
        secondary.TextWrapping = TextWrapping.NoWrap;
        if (!string.IsNullOrWhiteSpace(info)) footer.Children.Add(secondary);
        var button = new Button { Content = tile, Padding = new Thickness(0), BorderThickness = new Thickness(0),
            Background = new SolidColorBrush(Microsoft.UI.Colors.Transparent), HorizontalContentAlignment = HorizontalAlignment.Stretch,
            VerticalContentAlignment = VerticalAlignment.Top, HorizontalAlignment = HorizontalAlignment.Stretch,
            CornerRadius = new CornerRadius(10) };
        button.Style = (Style)Root.Resources["CinemaEpisodeArtworkButtonStyle"];
        BindArtworkOutline(button, visual);
        var detailsName = (queue == null ? "查看详情 · " : card.CanPlay ? "播放 · " : "暂无可用片源 · ") + accessibleTitle;
        AutomationProperties.SetName(button, detailsName);
        if ((homeRail || continueGallery) && continuing && !string.IsNullOrWhiteSpace(supplementary)
            && (remaining is null || card.Position is { Ticks: > 0 }))
        {
            AutomationProperties.SetHelpText(button, supplementary);
        }
        if (queue != null) button.IsEnabled = card.CanPlay;
        if (queue != null) button.Click += (_, _) => _ = PlayCardAsync(card, token, queue: queue);
        else button.Click += (_, _) => Go(new(Card: card));
        if (hasShortcut)
        {
            var play = new Button
            {
                Style = (Style)Root.Resources["CinemaDetailTextButtonStyle"],
                Content = new LucideIcon { IconName = "play", Width = 16, Height = 16 },
                Width = 32, Height = 32, MinHeight = 32, Padding = new Thickness(0),
                HorizontalAlignment = HorizontalAlignment.Right, VerticalAlignment = VerticalAlignment.Bottom,
                CornerRadius = new CornerRadius(16), Visibility = Visibility.Collapsed,
                Margin = new Thickness(0, 0, 0, 2),
            };
            play.Click += (_, _) => _ = PlayCardAsync(card, token);
            Hint(play, (card.ContinueVersion == null ? "播放 · " : "继续播放 · ") + accessibleTitle);
            var region = new Grid { VerticalAlignment = VerticalAlignment.Top };
            region.Children.Add(button);
            region.Children.Add(play);
            BindHomeRailShortcut(region, button, play, token);
            return region;
        }
        return button;
    }

    private static void BindHomeRailShortcut(Grid region, Button details, Button play, CancellationToken token)
    {
        bool mouseInside = false;
        void Refresh()
        {
            if (!region.IsLoaded || region.XamlRoot is not { } root || token.IsCancellationRequested) return;
            bool show = mouseInside;
            // GotFocus/LostFocus may run after another focus change. Read the live
            // target, and never collapse the shortcut while it actually has focus.
            for (var target = FocusManager.GetFocusedElement(root) as DependencyObject;
                 !show && target is not null && !ReferenceEquals(target, region);
                 target = VisualTreeHelper.GetParent(target))
            {
                if (ReferenceEquals(target, play) ||
                    ReferenceEquals(target, details) && details.FocusState == FocusState.Keyboard)
                    show = true;
            }
            var visibility = show ? Visibility.Visible : Visibility.Collapsed;
            if (play.Visibility != visibility) play.Visibility = visibility;
        }

        void ChangeMouse(PointerRoutedEventArgs args, bool inside)
        {
            if (args.Pointer.PointerDeviceType != Microsoft.UI.Input.PointerDeviceType.Mouse ||
                !region.IsLoaded || token.IsCancellationRequested) return;
            mouseInside = inside;
            Refresh();
        }
        region.PointerEntered += (_, args) => ChangeMouse(args, true);
        region.PointerExited += (_, args) => ChangeMouse(args, false);
        region.PointerCanceled += (_, args) => ChangeMouse(args, false);
        region.GotFocus += (_, _) => Refresh();
        region.LostFocus += (_, _) => Refresh();
        region.Loaded += (_, _) => Refresh();
        region.Unloaded += (_, _) =>
        {
            mouseInside = false;
            play.Visibility = Visibility.Collapsed;
        };
    }

    private static string? ContinueTileWatchTime(CinemaCard card, bool continuing, bool english)
    {
        // The server may know the exact resume position without yet knowing
        // the duration. Keep that verified time rather than inventing a ratio.
        if (continuing && card.Duration is null && card.Progress is null &&
            card.Position is { TotalSeconds: >= 1 } watched &&
            card.ContinueVersion is { Duration: null, Position: { } verified } version &&
            version.Item == card.Ref && watched == verified)
            return english ? $"Watched {(int)watched.TotalMinutes}:{watched.Seconds:00}"
                : $"已看 {(int)watched.TotalMinutes}:{watched.Seconds:00}";
        return null;
    }

    private static string EpisodeResumeText => Localization.IsEnglish ? "Last watched" : "上次观看";

    private static string PartialEpisodeProgress(double progress, bool english)
    {
        // A fraction below 1 may round to 100% with P0. Only a completed episode may show completion.
        return english ? $"Progress {Math.Min(progress, .99):P0}" : $"进度 {Math.Min(progress, .99):P0}";
    }

    private static string EpisodeMetadata(CinemaCard card, bool resume)
    {
        bool english = Localization.IsEnglish;
        var duration = card.Duration is { TotalMinutes: >= 1 } episodeLength
            ? english ? $"{(int)episodeLength.TotalMinutes} min" : $"{(int)episodeLength.TotalMinutes} 分钟" : "";
        var progress = !card.CanPlay ? english ? "No available source" : "暂无可用片源" :
            !resume && card.Progress is 1 ? english ? "Watched" : "已看完" :
            card.Position is { TotalSeconds: > 0 } watched && card.Duration is { } length && watched < length
                ? english ? $"Watched {(int)watched.TotalMinutes}:{watched.Seconds:00}" : $"已看 {(int)watched.TotalMinutes}:{watched.Seconds:00}" :
            card.Progress is > 0 and < 1 and double partial ? PartialEpisodeProgress(partial, english) : "";
        return string.Join("  ·  ", new[] { duration, progress }.Where(value => value.Length > 0));
    }

    private StackPanel RailSection(string title, IReadOnlyList<CinemaCard> cards, bool landscape, Action viewAll,
        CancellationToken token, bool homeRail = false)
    {
        var section = new StackPanel { Spacing = 8 };
        var strip = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 12 };
        // Preserve the service's order and observations, including repeated references.
        foreach (var card in cards.Take(12))
            strip.Children.Add(Tile(card, landscape, token, homeRail: homeRail));
        var header = new Grid { ColumnSpacing = 8 };
        header.ColumnDefinitions.Add(new ColumnDefinition());
        header.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var label = Label(title, 21, true);
        header.Children.Add(label);
        var arrow = new LucideIcon
        {
            IconName = "caret-down", Width = 16, Height = 16, VerticalAlignment = VerticalAlignment.Center,
            RenderTransformOrigin = new Windows.Foundation.Point(.5, .5),
            RenderTransform = new RotateTransform { Angle = -90 },
        };
        Grid.SetColumn(arrow, 1);
        header.Children.Add(arrow);
        var view = Command("查看全部" + title, viewAll);
        view.Content = header;
        view.HorizontalAlignment = HorizontalAlignment.Left;
        view.Height = double.NaN;
        view.MinHeight = 32;
        view.Padding = new Thickness(0, 0, 6, 0);
        view.CornerRadius = new CornerRadius(8);
        AutomationProperties.SetHeadingLevel(view, AutomationHeadingLevel.Level2);
        AttachCinemaRail(section, view, title, strip, width =>
        {
            double pitch = landscape ? Math.Clamp(width / 4, 220, 360)
                : Math.Clamp(_previewPosterWidth ?? _preferences.PosterWidth, 150, 250);
            int slots = Math.Max(1, (int)Math.Round((width + strip.Spacing) / pitch, MidpointRounding.AwayFromZero));
            return landscape ? Math.Min(4, slots) : slots;
        }, token);
        return section;
    }

    private async Task ShowCatalogAsync(Destination route, Button? focusAnchor, CancellationToken token)
    {
        var header = BuildCatalogHeader(route, token);
        if (route.Kind != SearchKind.Works)
        {
            await AppendSubjectsAsync(route, token);
            return;
        }

        var grid = new Grid { RowSpacing = 20, ColumnSpacing = 16, Visibility = Visibility.Collapsed };
        var state = new StackPanel { Spacing = 10, Margin = new Thickness(0, 24, 0, 0), Visibility = Visibility.Collapsed };
        const int initialStatusDelayMilliseconds = 250;
        var scope = _scope;
        string? cursor = null;
        bool loading = false;
        var more = new Button
        {
            Style = (Style)Root.Resources["CinemaDetailActionButtonStyle"],
            Content = "加载更多", MinHeight = 34, MinWidth = 112, Padding = new Thickness(14, 0, 14, 0),
            HorizontalAlignment = HorizontalAlignment.Center, Visibility = Visibility.Collapsed,
        };
        int loaded = 0;
        AutomationProperties.SetName(more, "加载更多");
        more.Click += (_, _) =>
        {
            if (cursor is { } next) _ = LoadPageAsync(next);
        };
        Sections.Children.Add(grid);
        Sections.Children.Add(state);
        Sections.Children.Add(more);

        void Arrange(double width)
        {
            var columns = Math.Max(2, (int)((width + 16) / Math.Clamp(_previewPosterWidth ?? _preferences.PosterWidth, 150, 250)));
            bool reflow = columns != grid.ColumnDefinitions.Count;
            if (reflow)
            {
                grid.ColumnDefinitions.Clear();
                grid.RowDefinitions.Clear();
                for (var i = 0; i < columns; i++) grid.ColumnDefinitions.Add(new ColumnDefinition());
            }
            for (var i = reflow ? 0 : loaded; i < grid.Children.Count; i++)
            {
                if (i / columns >= grid.RowDefinitions.Count) grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
                Grid.SetRow((FrameworkElement)grid.Children[i], i / columns);
                Grid.SetColumn((FrameworkElement)grid.Children[i], i % columns);
            }
        }

        void ShowState(string title, string body, Button? action = null)
        {
            state.Children.Clear();
            var heading = Label(title, 19, true, lines: 2);
            AutomationProperties.SetHeadingLevel(heading, AutomationHeadingLevel.Level2);
            state.Children.Add(heading);
            state.Children.Add(Label(body, muted: true, lines: 4));
            if (action != null)
            {
                action.HorizontalAlignment = HorizontalAlignment.Left;
                state.Children.Add(action);
            }
            state.Visibility = Visibility.Visible;
        }

        bool OwnsInitialStatus() => !_closed && !token.IsCancellationRequested && ReferenceEquals(route, _page) &&
            scope == _scope && Sections.Children.Contains(state) && CanVisit(route);

        async Task LoadPageAsync(string? next)
        {
            if (loading || token.IsCancellationRequested || !CanVisit(route)) return;
            loading = true;
            // This synchronous first-page path replaces only the centered visual,
            // not RenderAsync's window-wide Busy.IsActive or cleanup.
            bool firstPageStatus = next == null && OwnsInitialStatus();
            if (firstPageStatus) Busy.Visibility = Visibility.Collapsed;
            if (next != null)
            {
                more.Content = "正在加载…";
                AutomationProperties.SetItemStatus(more, "正在加载");
            }
            try
            {
                var read = ReadCatalogPageAsync(route, () => CatalogPageAsync(route, next, token), token);
                if (firstPageStatus && !read.IsCompleted)
                {
                    using var delayCancellation = CancellationTokenSource.CreateLinkedTokenSource(token);
                    var delay = Task.Delay(initialStatusDelayMilliseconds, delayCancellation.Token);
                    if (await Task.WhenAny(read, delay) == read) delayCancellation.Cancel();
                    else if (!read.IsCompleted && OwnsInitialStatus())
                    {
                        var pending = Label("正在读取影视内容…", 19, true, lines: 2);
                        AutomationProperties.SetAutomationId(pending, "CinemaCatalogInitialStatus");
                        AutomationProperties.SetLiveSetting(pending, AutomationLiveSetting.Polite);
                        state.Children.Add(pending);
                        state.Visibility = Visibility.Visible;
                    }
                }
                var page = await read;
                token.ThrowIfCancellationRequested();
                var cards = page.Items.Select(card => Tile(card, false, token, catalog: true,
                    continueGallery: route.Row == "continue")).ToArray();
                foreach (var card in cards) grid.Children.Add(card);
                Arrange(ContentWidth);
                loaded = grid.Children.Count;
                cursor = page.NextCursor;
                grid.Visibility = loaded > 0 ? Visibility.Visible : Visibility.Collapsed;
                header.Count.Visibility = grid.Visibility;
                header.Count.Text = $"已加载 {loaded} 部";
                state.Visibility = Visibility.Collapsed;
                if (loaded == 0 && cursor != null)
                    ShowState("暂未加载到作品", "此目录还有内容可继续读取。");
                else if (loaded == 0 && header.HasFilters)
                    ShowState("没有匹配的影视", "可用上方的“清除筛选”返回当前目录。");
                else if (loaded == 0 && route.Query != null)
                    ShowState("没有匹配的影视", header.HasSearchModes ? "试试其他作品名，或切换搜索类型。" : "试试其他作品名。");
                else if (loaded == 0 && route.Filter?.FavoritesOnly == true)
                    ShowState("暂无收藏", "收藏的作品会显示在这里。");
                else if (loaded == 0)
                    ShowState("这里还没有作品", "可以切换其他媒体库，或稍后刷新。",
                        CatalogAction("刷新本页", () => _ = RenderAsync()));

                // Move only a still-focused keyboard footer, and do so before hiding it.
                if (more.FocusState == FocusState.Keyboard && ReferenceEquals(FocusManager.GetFocusedElement(Root.XamlRoot), more))
                {
                    Control? target = cards.Length > 0 ? DetailButton(cards[0]) : null;
                    if (target == null && cursor == null)
                        target = grid.Children.OfType<FrameworkElement>().Select(DetailButton).LastOrDefault(button => button != null)
                            ?? state.Children.OfType<Button>().FirstOrDefault() ?? header.FilterButton ?? (Control)Search;
                    target?.Focus(FocusState.Keyboard);
                }
                more.Visibility = cursor != null ? Visibility.Visible : Visibility.Collapsed;
            }
            catch (Exception error)
            {
                if (token.IsCancellationRequested) return;
                if (route.RequiresSearch && !CanVisit(route))
                {
                    ShowSearchRecovery();
                    return;
                }
                if (next == null)
                {
                    ShowState("暂时无法读取影视内容", Explain(error),
                        CatalogAction("重新加载", () => _ = RenderAsync()));
                }
                else Warn(Explain(error));
            }
            finally
            {
                loading = false;
                if (!token.IsCancellationRequested && next != null)
                {
                    more.Content = "加载更多";
                    AutomationProperties.SetItemStatus(more, "");
                }
            }
        }

        Arrange(ContentWidth);
        _measure.Add(Arrange);
        bool stillOwnsFocus = focusAnchor != null;
        void CancelFocus(object sender, LosingFocusEventArgs args) => stillOwnsFocus = false;
        if (focusAnchor != null) focusAnchor.LosingFocus += CancelFocus;
        try
        {
            await LoadPageAsync(null);
            if (stillOwnsFocus && !token.IsCancellationRequested && !_closed && ReferenceEquals(route, _page) &&
                route.Filter?.Scope == _scope && ReferenceEquals(FocusManager.GetFocusedElement(Root.XamlRoot), focusAnchor) &&
                header.FilterButton is { IsLoaded: true, IsEnabled: true, Visibility: Visibility.Visible } filter)
                filter.Focus(FocusState.Keyboard);
        }
        finally
        {
            if (focusAnchor != null) focusAnchor.LosingFocus -= CancelFocus;
        }
    }
}
