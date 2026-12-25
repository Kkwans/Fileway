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
    private MenuFlyout? _openCardMenu;

    private static readonly SolidColorBrush Accent = new(Color.FromArgb(255, 23, 103, 232));

    private void StopCarousel()
    {
        _carousel.Stop();
        _openCardMenu?.Hide();
        _openCardMenu = null;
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

    private const int ArtworkCacheCapacity = 120;
    private readonly record struct ArtworkCacheKey(CinemaScope Scope, string Id, bool IsScene, bool PortraitCover);
    private sealed class ArtworkCacheNode(ArtworkCacheKey key, DecodedArtwork artwork)
    {
        internal ArtworkCacheKey Key { get; } = key;
        internal DecodedArtwork Artwork { get; set; } = artwork;
    }
    private readonly Dictionary<ArtworkCacheKey, LinkedListNode<ArtworkCacheNode>> _artworkCache = [];
    private readonly LinkedList<ArtworkCacheNode> _artworkLru = new();

    private void ClearArtworkCache()
    {
        _artworkCache.Clear();
        _artworkLru.Clear();
    }

    private bool TryGetCachedArtwork(CinemaArtwork? artwork, bool isScene, bool portraitCover, out DecodedArtwork cached)
    {
        if (artwork is null || artwork.Scope != _scope)
        {
            cached = default!;
            return false;
        }
        var key = new ArtworkCacheKey(artwork.Scope, artwork.Id, isScene, portraitCover);
        if (_artworkCache.TryGetValue(key, out var node))
        {
            if (!ReferenceEquals(_artworkLru.First, node))
            {
                _artworkLru.Remove(node);
                _artworkLru.AddFirst(node);
            }
            cached = node.Value.Artwork;
            return true;
        }
        cached = default!;
        return false;
    }

    private void StoreCachedArtwork(CinemaArtwork artwork, bool isScene, bool portraitCover, DecodedArtwork decoded)
    {
        if (artwork.Scope != _scope || _closed) return;
        var key = new ArtworkCacheKey(artwork.Scope, artwork.Id, isScene, portraitCover);
        if (_artworkCache.TryGetValue(key, out var existing))
        {
            existing.Value.Artwork = decoded;
            if (!ReferenceEquals(_artworkLru.First, existing))
            {
                _artworkLru.Remove(existing);
                _artworkLru.AddFirst(existing);
            }
            return;
        }
        while (_artworkCache.Count >= ArtworkCacheCapacity && _artworkLru.Last is { } oldest)
        {
            _artworkLru.RemoveLast();
            _artworkCache.Remove(oldest.Value.Key);
        }
        var node = _artworkLru.AddFirst(new ArtworkCacheNode(key, decoded));
        _artworkCache.Add(key, node);
    }

    private void LoadVisibleArtwork(Image target, CinemaArtwork? artwork, CancellationToken token, Action? onApplied = null)
    {
        if (artwork is null) return;
        if (TryGetCachedArtwork(artwork, isScene: false, portraitCover: false, out var cached))
        {
            target.Source = cached.Image;
            onApplied?.Invoke();
            MarkReady(target, "CinemaArtworkReady");
            return;
        }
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
                _ = SetArtworkAsync(target, artwork, onApplied, token);
            }
            sender.EffectiveViewportChanged -= OnViewportChanged;
        }
    }

    private sealed record DecodedArtwork(BitmapSource Image, BitmapSource? Ambient = null, double Contrast = 0,
        ImageAmbientSample? Sample = null);

    private static double RequiredVeil(ImageAmbientSample? sample)
    {
        if (sample is null) return .38;
        // Use the upper tail in the reading area of the existing 48×32 sample.
        // A bright subject at the right edge should not black out a dark title.
        // The selector has its own protection, including during a crossfade.
        Span<int> buckets = stackalloc int[32];
        buckets.Clear();
        int readingWidth = (sample.Width * 3 + 3) / 4;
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
        int cutoff = (int)Math.Ceiling(total * .12);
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
        bool isScene = target == Backdrop;
        if (TryGetCachedArtwork(artwork, isScene, portraitCover, out var cached)) return cached;
        await _images.WaitAsync(token);
        try
        {
            token.ThrowIfCancellationRequested();
            if (TryGetCachedArtwork(artwork, isScene, portraitCover, out cached)) return cached;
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
            double width = _homeScene && target == Backdrop ? BackdropViewport.ActualWidth : target.ActualWidth;
            int targetWidth = (int)Math.Ceiling(width * (target.XamlRoot?.RasterizationScale ?? 1));
            if (target == Backdrop || portraitCover)
            {
                try
                {
                    var decoded = await DecodeSceneAsync(memory, targetWidth, portraitCover, token);
                    StoreCachedArtwork(artwork, isScene, portraitCover, decoded);
                    return decoded;
                }
                catch (Exception ex) when (ex is System.Runtime.InteropServices.COMException or ArgumentException)
                {
                    // A codec can display a valid still without exposing its pixels.
                    // Keep the same in-memory stream and a protected neutral backdrop.
                    token.ThrowIfCancellationRequested();
                    memory.Seek(0);
                    var still = new BitmapImage { DecodePixelWidth = portraitCover ? 480 : 1920 };
                    await still.SetSourceAsync(memory).AsTask(token);
                    var fallback = new DecodedArtwork(still, Contrast: 1);
                    StoreCachedArtwork(artwork, isScene, portraitCover, fallback);
                    return fallback;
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
            var result = new DecodedArtwork(source);
            StoreCachedArtwork(artwork, isScene, portraitCover, result);
            return result;
        }
        finally { _images.Release(); }
    }

    private static void MarkReady(Image target, string name)
    {
        AutomationProperties.SetAccessibilityView(target, Microsoft.UI.Xaml.Automation.Peers.AccessibilityView.Control);
        AutomationProperties.SetAutomationId(target, name);
    }

    private async Task SetArtworkAsync(Image target, CinemaArtwork artwork, Action? onApplied, CancellationToken token)
    {
        try
        {
            var result = await DecodeArtworkAsync(target, artwork, token);
            if (result == null || token.IsCancellationRequested || _closed || artwork.Scope != _scope) return;
            if (onApplied != null && (_current?.Token != token || target.Source != null)) return;
            target.Source = result.Image;
            onApplied?.Invoke();
            MarkReady(target, "CinemaArtworkReady");
        }
        catch (Exception) { /* The tile keeps its local placeholder if artwork is unavailable. */ }
    }

    private static readonly SolidColorBrush ContinueRailFillBrush = new(Color.FromArgb(255, 21, 129, 255));
    private static readonly SolidColorBrush ContinueRailTrackBrush = new(Color.FromArgb(88, 230, 234, 242));
    // The recent-watch artwork palette is fixed across ordinary themes, like the other cinema overlay brushes.
    private static readonly SolidColorBrush RecentWatchProgressFillBrush = new(Color.FromArgb(255, 130, 185, 255));
    private static readonly SolidColorBrush RecentWatchProgressEdgeBrush = new(Color.FromArgb(255, 9, 16, 26));
    private static readonly SolidColorBrush RecentWatchProgressTrackBrush = new(Color.FromArgb(20, 9, 16, 26));
    private static readonly SolidColorBrush CinemaNavSelectedSurface = new(Color.FromArgb(59, 125, 148, 174));
    private static readonly SolidColorBrush CinemaNavSelectedStroke = new(Color.FromArgb(45, 153, 177, 201));
    private static readonly SolidColorBrush CinemaNavSurface = new(Color.FromArgb(138, 10, 17, 28));
    private static readonly SolidColorBrush CinemaTransparent = new(Microsoft.UI.Colors.Transparent);
    private bool _homeScene, _detailScene, _immersiveBackdrop, _cinemaContrast;
    private Action? _restoreScene;

    private void SetSceneRoute(bool home, bool detail)
    {
        _homeScene = home;
        _detailScene = detail;
        ResetBackdropArtwork();
        SynchronizeBackdropSurfaces(_access.HighContrast);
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

    private void SynchronizeBackdropSurfaces(bool highContrast)
    {
        _cinemaContrast = highContrast;
        Scene.Visibility = highContrast ? Visibility.Collapsed : Visibility.Visible;
        bool immersive = _homeScene && !highContrast;
        bool detail = _detailScene && !highContrast;
        _immersiveBackdrop = immersive;
        var homeLayer = immersive ? Visibility.Visible : Visibility.Collapsed;
        var detailLayer = detail ? Visibility.Visible : Visibility.Collapsed;
        var normalLayer = immersive ? Visibility.Collapsed : Visibility.Visible;
        var standardShade = immersive || detail ? Visibility.Collapsed : Visibility.Visible;
        BackdropViewport.Visibility = homeLayer;
        PreviousBackdrop.Visibility = Backdrop.Visibility = normalLayer;
        HomeReadingShade.Visibility = HomeBrightReadingShade.Visibility = HomeChromeShade.Visibility = HomeShelfShade.Visibility = homeLayer;
        StandardReadingShade.Visibility = ContrastVeil.Visibility = StandardBottomShade.Visibility = standardShade;
        DetailReadingShade.Visibility = DetailBrightReadingShade.Visibility = DetailChromeShade.Visibility =
            DetailShelfShade.Visibility = detailLayer;
        NavigationSurface.Background = immersive || detail || highContrast ? CinemaTransparent : CinemaNavSurface;
    }

    private void ResetBackdropArtwork()
    {
        PreviousHomeBackdrop.Source = HomeBackdrop.Source = Ambient.Source =
            PreviousBackdrop.Source = Backdrop.Source = null;
        AutomationProperties.SetAutomationId(HomeBackdrop, "");
        AutomationProperties.SetAutomationId(Backdrop, "");
        _homeBackdropContrast = 0;
        HomeBrightReadingShade.Opacity = DetailBrightReadingShade.Opacity = ContrastVeil.Opacity = 0;
        ApplyDetailPalette(null);
    }

    private double FeaturedSceneHeight(double contentHeight) =>
        Math.Ceiling(contentHeight) + (_homeScene && !_access.HighContrast ? 139 : 119);

    private double _homeBackdropContrast;

    private void BackdropViewportChanged(object sender, SizeChangedEventArgs args) =>
        LayoutBackdrops(args.NewSize.Width, args.NewSize.Height);

    private void LayoutBackdrops(double width, double height)
    {
        if (width <= 0 || height <= 0) return;
        BackdropClip.Rect = new Windows.Foundation.Rect(0, 0, width, height);
        FrameBackdrop(PreviousHomeBackdrop, PreviousHomeFrame, PreviousHomeCrop, width, height);
        FrameBackdrop(HomeBackdrop, HomeFrame, HomeCrop, width, height);
    }

    // A narrow artwork viewport is also the reading/action area. Keep shallow
    // overflow where the art provider framed it; use more of the vertical surplus
    // only when enough is available, without putting faces against the title bar.
    private static double HomeBackdropTop(double height, double overflow)
    {
        var strength = Math.Clamp((overflow / height - .36) / .37, 0, 1);
        return -overflow * .39 * strength;
    }

    private static void FrameBackdrop(Image image, Grid frame, Canvas crop, double width, double height)
    {
        var artworkHeight = image.Source is BitmapSource { PixelWidth: > 0, PixelHeight: > 0 } bitmap
            ? Math.Max(height, width * bitmap.PixelHeight / bitmap.PixelWidth) : height;
        var offset = HomeBackdropTop(height, artworkHeight - height);
        // Native arrangement is the visual baseline when no deliberate crop is needed.
        // Wrap only the overfilled artwork so WinUI does not clip to its arranged height
        // before applying the offset. The shared scene viewport applies the single clip.
        bool cropped = offset != 0;
        Panel parent = cropped ? crop : frame;
        if (VisualTreeHelper.GetParent(image) is Panel existing && existing != parent)
        {
            existing.Children.Remove(image);
            parent.Children.Insert(0, image);
        }
        image.Width = cropped ? width : double.NaN;
        image.Height = cropped ? artworkHeight : double.NaN;
        Canvas.SetTop(image, offset);
    }

    private Storyboard? _backdropTransition;
    private CancellationTokenSource? _slideRequest;

    private bool MotionEnabled => !_access.HighContrast && _ui.AnimationsEnabled && !PresentationPreferences.ReduceMotion;

    private void ApplyBackdrop(DecodedArtwork? frame) => ApplyBackdrop(frame, _access.HighContrast);

    private void ApplyBackdrop(DecodedArtwork? frame, bool highContrast)
    {
        _backdropTransition?.Stop();
        _backdropTransition = null;
        if (highContrast) frame = null;
        bool immersive = _homeScene && !highContrast;
        bool detail = _detailScene && !highContrast;
        // The system contrast can change while the current route stays open.
        // Reconcile visibility before publishing so an inactive layer cannot keep showing stale art.
        if (_cinemaContrast != highContrast)
        {
            RefreshScenePolicy();
            return;
        }
        var current = immersive ? HomeBackdrop : Backdrop;
        var previous = immersive ? PreviousHomeBackdrop : PreviousBackdrop;
        previous.Source = current.Source;
        Ambient.Source = frame?.Ambient;
        if (detail) ApplyDetailPalette(frame?.Sample);
        var required = frame?.Contrast ?? 0;
        bool crossfading = MotionEnabled && (frame != null || immersive && previous.Source is not null);
        ContrastVeil.Opacity = _homeScene || detail ? 0 : required;
        DetailBrightReadingShade.Opacity = detail ? required : 0;
        // Leave the stronger protection in place until the brighter outgoing frame is gone.
        HomeBrightReadingShade.Opacity = !immersive ? 0 :
            crossfading && previous.Source is not null ? Math.Max(_homeBackdropContrast, required) : required;
        _homeBackdropContrast = immersive ? required : 0;
        current.Source = frame?.Image;
        // The two home frames can have different proportions. Lay each out before fading;
        // the detail scene uses its original two native Grid images and framing.
        if (immersive) LayoutBackdrops(BackdropViewport.ActualWidth, BackdropViewport.ActualHeight);
        if (frame == null) AutomationProperties.SetAutomationId(current, "");
        else MarkReady(current, "CinemaBackdropReady");
        if (!crossfading)
        {
            previous.Source = null;
            return;
        }
        bool fadeOut = frame == null;
        var fade = new DoubleAnimation { From = fadeOut ? 1 : 0, To = fadeOut ? 0 : 1,
            Duration = TimeSpan.FromMilliseconds(360), FillBehavior = FillBehavior.Stop };
        // The title and actions already belong to the incoming work. Bring its
        // photo forward promptly, then settle without shifting the artwork.
        if (immersive && !fadeOut) fade.EasingFunction = new CubicEase { EasingMode = EasingMode.EaseOut };
        Storyboard.SetTarget(fade, fadeOut ? previous : current);
        Storyboard.SetTargetProperty(fade, "Opacity");
        var storyboard = new Storyboard();
        storyboard.Children.Add(fade);
        storyboard.Completed += (_, _) =>
        {
            if (_backdropTransition != storyboard) return;
            previous.Source = null;
            if (immersive) HomeBrightReadingShade.Opacity = _homeBackdropContrast;
            _backdropTransition = null;
        };
        _backdropTransition = storyboard;
        storyboard.Begin();
    }

    private async Task SetDetailBackdropAsync(CinemaCard card, CancellationToken token, Image? portrait = null)
    {
        var targetArt = portrait is null ? card.Backdrop : card.Poster;
        if (!_access.HighContrast && TryGetCachedArtwork(targetArt, isScene: portrait is null, portraitCover: portrait is not null, out var cached))
        {
            if (portrait is null) ApplyBackdrop(cached);
            else
            {
                portrait.Source = cached.Image;
                ApplyDetailPalette(cached.Sample);
            }
            return;
        }
        _slideRequest?.Cancel();
        using var load = CancellationTokenSource.CreateLinkedTokenSource(token);
        _slideRequest = load;
        try
        {
            DecodedArtwork? frame = null;
            try
            {
                frame = portrait is null
                    ? await DecodeArtworkAsync(Backdrop, card.Backdrop, load.Token)
                    : await DecodeArtworkAsync(portrait, card.Poster, load.Token, portraitCover: true);
            }
            catch (Exception) { /* Details remain available without a backdrop. */ }
            if (_closed || load.IsCancellationRequested || _slideRequest != load ||
                !_detailScene || card.Ref.Scope != _scope || _access.HighContrast) return;
            if (portrait is null) ApplyBackdrop(frame);
            else
            {
                portrait.Source = frame?.Image;
                ApplyDetailPalette(frame?.Sample);
            }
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
            !IsKeyboardInside(box) && !IsHeroMenuOpen() && _openCardMenu == null;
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
        }
        void Resize(double width)
        {
            var height = Root.ActualHeight;
            if (!double.IsFinite(height) || height <= 1) height = 820;
            var compact = width < 760 || height < 705;
            bool wrapSelectors = count > 1 && (width < 460 || _ui.TextScaleFactor > 1.35);
            // The title bar and section gap sit outside the hero. Keep the first
            // shelf near 45% of the viewport and preserve room on short windows.
            box.MinHeight = compactEmpty ? 142 : Math.Clamp(height * .43 - 55, 206, 418);
            hero.HorizontalAlignment = HorizontalAlignment.Left;
            hero.MinWidth = 0;
            // Keep the real buttons inside a measured selector row, not translated
            // across the next section. A wide row still shares the artwork's right rail.
            Grid.SetRow(dots, wrapSelectors ? 1 : 0);
            dots.Margin = wrapSelectors ? new Thickness(0, 6, 0, 0) : new Thickness(0);
            UpdateSceneHeight();
            if (active is not { } content) return;
            var contentMax = Math.Clamp(width * .54, 410, 672);
            var reserved = wrapSelectors || count == 1 ? 8 : count * 28 + 16;
            content.Panel.MaxWidth = Math.Min(width - reserved, contentMax);
            // Protect the last words on bright frames as the reading column grows
            // from about 60% of a normal window to 75% of a compact one.
            var textRight = Rail.Width.Value + Sections.Padding.Left + content.Panel.MaxWidth;
            var edge = Math.Clamp(textRight / Math.Max(1, Root.ActualWidth), .49, .96);
            HomeReadingEdge.Offset = edge;
            HomeReadingFalloff.Offset = Math.Min(1, edge + .20);
            content.Panel.Margin = new Thickness(0, compactEmpty ? 2 : 10, 0, compact ? 9 : 13);
            var size = Math.Clamp(Math.Min(width * .07, height * .084), 39, 84);
            int titleLength = content.OriginalTitle.Length;
            if (titleLength > 10) size *= .78;
            content.Title.FontSize = Math.Floor(size);
            content.Title.CharacterSpacing = titleLength > 7 ? 4 : 42;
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

    private Button Tile(CinemaCard card, bool landscape, CancellationToken token, CinemaEpisodeSequence? queue = null,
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
        var tile = new StackPanel { Spacing = 5 };
        tile.Children.Add(visual);
        var footer = new StackPanel { Spacing = 2, Margin = new Thickness(1, 0, 1, 0) };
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
            VerticalAlignment = VerticalAlignment.Top, VerticalContentAlignment = VerticalAlignment.Top, HorizontalAlignment = HorizontalAlignment.Stretch,
            CornerRadius = new CornerRadius(10) };
        button.Style = (Style)Root.Resources["CinemaEpisodeArtworkButtonStyle"];
        if (isEpisode) BindArtworkOutline(button, visual);
        else
        {
            // Keep the native keyboard focus visual. Only tint the inherited title
            // foreground on hover, without painting a panel behind the poster.
            button.Resources.ThemeDictionaries["Default"] = new ResourceDictionary
            {
                ["ButtonBackgroundPointerOver"] = CinemaTransparent,
                ["ButtonBackgroundPressed"] = CinemaTransparent,
                ["ButtonForegroundPointerOver"] = HeroAccentBrush,
            };
            button.Resources.ThemeDictionaries["HighContrast"] = new ResourceDictionary();
        }
        var detailsName = (queue == null ? "查看详情 · " : card.CanPlay ? "播放 · " : "暂无可用片源 · ") + accessibleTitle;
        AutomationProperties.SetName(button, detailsName);
        if ((homeRail || continueGallery) && continuing && !string.IsNullOrWhiteSpace(supplementary)
            && (remaining is null || card.Position is { Ticks: > 0 }))
        {
            AutomationProperties.SetHelpText(button, supplementary);
        }
        if (queue != null) button.IsEnabled = card.CanPlay;
        if (queue != null) button.Click += (_, _) => _ = PlayCardAsync(card, token, queue: queue);
        else
        {
            button.Click += (_, _) =>
            {
                if (_openCardMenu == null && IsCurrentCard(button, card, token)) Go(new(Card: card));
            };
            if (card.ContinueVersion != null || card.CanPlay && card.Ref.Kind != "series")
                AttachCardPlaybackMenu(button, card, accessibleTitle, token);
        }
        return button;
    }

    private bool IsCurrentCard(Button button, CinemaCard card, CancellationToken token) =>
        !_closed && !token.IsCancellationRequested && _current?.Token == token &&
        card.Ref.Scope == _scope && CanVisit(_page) && button.IsLoaded && button.XamlRoot == Root.XamlRoot;

    private void AttachCardPlaybackMenu(Button button, CinemaCard card, string title, CancellationToken token)
    {
        // ContextFlyout handles right-click, Shift+F10, the menu key and focus
        // restoration on dismissal. No extra tab stop or tooltip on the card.
        var menu = new MenuFlyout();
        var play = new MenuFlyoutItem
        {
            Text = card.ContinueVersion == null ? "播放" : "继续播放",
            Icon = LucideIcon.Action("play"),
        };
        AutomationProperties.SetName(play, play.Text + " · " + title);
        AutomationProperties.SetAutomationId(play, "CinemaCardPlay");
        play.Click += (_, _) =>
        {
            if (IsCurrentCard(button, card, token)) _ = PlayCardAsync(card, token);
        };
        menu.Items.Add(play);
        menu.Opening += (_, _) =>
        {
            play.IsEnabled = IsCurrentCard(button, card, token);
            if (play.IsEnabled) _openCardMenu = menu;
        };
        menu.Closed += (_, _) =>
        {
            if (ReferenceEquals(_openCardMenu, menu)) _openCardMenu = null;
        };
        button.Unloaded += (_, _) =>
        {
            if (!ReferenceEquals(_openCardMenu, menu)) return;
            _openCardMenu = null;
            menu.Hide();
        };
        button.ContextFlyout = menu;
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
            var cacheKey = CatalogRouteKey(route);
            CinemaPageCache.CatalogSnapshot? cachedCatalog = null;
            if (next == null && _pageCache.TryGetCatalog(scope, cacheKey, out var hit))
            {
                cachedCatalog = hit;
                var cachedCards = hit.Items.Select(card => Tile(card, false, token, catalog: true,
                    continueGallery: route.Row == "continue")).ToArray();
                foreach (var card in cachedCards) grid.Children.Add(card);
                Arrange(ContentWidth);
                loaded = grid.Children.Count;
                cursor = hit.NextCursor;
                grid.Visibility = loaded > 0 ? Visibility.Visible : Visibility.Collapsed;
                header.Count.Visibility = grid.Visibility;
                header.Count.Text = $"已加载 {loaded} 部";
                state.Visibility = Visibility.Collapsed;
                more.Visibility = cursor != null ? Visibility.Visible : Visibility.Collapsed;
                loading = false;
                _ = RevalidateCatalogFirstPageAsync(hit);
                return;
            }
            async Task RevalidateCatalogFirstPageAsync(CinemaPageCache.CatalogSnapshot previous)
            {
                try
                {
                    var page = await ReadCatalogPageAsync(route, () => CatalogPageAsync(route, null, token), token);
                    if (_closed || token.IsCancellationRequested || !ReferenceEquals(route, _page) || scope != _scope) return;
                    _pageCache.SetCatalog(scope, cacheKey, page.Items, page.NextCursor);
                    if (CinemaPageCache.AreCardsEquivalent(previous.Items, page.Items) &&
                        string.Equals(previous.NextCursor, page.NextCursor, StringComparison.Ordinal))
                        return;
                    // Only swap in place if the user has not already appended extra pages.
                    if (loaded != previous.Items.Count) return;
                    var offset = Scroll.VerticalOffset;
                    grid.Children.Clear();
                    loaded = 0;
                    var cards = page.Items.Select(card => Tile(card, false, token, catalog: true,
                        continueGallery: route.Row == "continue")).ToArray();
                    foreach (var card in cards) grid.Children.Add(card);
                    Arrange(ContentWidth);
                    loaded = grid.Children.Count;
                    cursor = page.NextCursor;
                    grid.Visibility = loaded > 0 ? Visibility.Visible : Visibility.Collapsed;
                    header.Count.Visibility = grid.Visibility;
                    header.Count.Text = $"已加载 {loaded} 部";
                    more.Visibility = cursor != null ? Visibility.Visible : Visibility.Collapsed;
                    if (offset > 0)
                        DispatcherQueue.TryEnqueue(() =>
                        {
                            if (!token.IsCancellationRequested) Scroll.ChangeView(null, offset, null, true);
                        });
                }
                catch (Exception)
                {
                    // Keep cached catalog visible on transient background failures.
                }
            }
            // This synchronous first-page path replaces only the centered visual,
            // not RenderAsync's window-wide Busy.IsActive or cleanup.
            bool firstPageStatus = next == null && cachedCatalog is null && OwnsInitialStatus();
            if (firstPageStatus || cachedCatalog is not null) Busy.Visibility = Visibility.Collapsed;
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
                if (next == null)
                {
                    _pageCache.SetCatalog(scope, cacheKey, page.Items, page.NextCursor);
                    if (cachedCatalog is not null)
                    {
                        if (CinemaPageCache.AreCardsEquivalent(cachedCatalog.Items, page.Items) &&
                            string.Equals(cachedCatalog.NextCursor, page.NextCursor, StringComparison.Ordinal))
                            return;
                        grid.Children.Clear();
                        loaded = 0;
                    }
                }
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
                    Control? target = cards.FirstOrDefault();
                    if (target == null && cursor == null)
                        target = grid.Children.OfType<Button>().LastOrDefault()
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
