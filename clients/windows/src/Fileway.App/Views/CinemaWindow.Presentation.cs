using Fileway.App.Controls;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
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
        _heroRequest?.Cancel();
        _heroRequest = null;
        _backdropTransition?.Stop();
        _backdropTransition = null;
        _hovered = false;
    }

    private void LoadVisibleArtwork(Image target, CinemaArtwork? artwork, CancellationToken token)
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
                _ = SetArtworkAsync(target, artwork, token);
            }
            sender.EffectiveViewportChanged -= OnViewportChanged;
        }
    }

    private sealed record DecodedArtwork(BitmapImage Image, BitmapImage? Ambient);

    private async Task<DecodedArtwork?> DecodeArtworkAsync(Image target, CinemaArtwork? artwork, CancellationToken token)
    {
        if (artwork == null || artwork.Scope != _scope || target == Backdrop && _access.HighContrast) return null;
        await _images.WaitAsync(token);
        try
        {
            token.ThrowIfCancellationRequested();
            using var stream = await _service.OpenArtworkAsync(artwork, token);
            token.ThrowIfCancellationRequested();
            using var memory = new InMemoryRandomAccessStream();
            await stream.CopyToAsync(memory.AsStreamForWrite(), token);
            memory.Seek(0);
            BitmapImage? ambient = null;
            if (target == Backdrop)
            {
                var decoder = await Windows.Graphics.Imaging.BitmapDecoder.CreateAsync(memory).AsTask(token);
                var swatch = await ImagePreviewDecoder.ReadAmbientAsync(decoder, token);
                token.ThrowIfCancellationRequested();
                if (swatch != null) ambient = await swatch.CreateBackdropAsync(dark: true);
                memory.Seek(0);
            }
            token.ThrowIfCancellationRequested();
            int targetWidth = (int)Math.Ceiling(target.ActualWidth * (target.XamlRoot?.RasterizationScale ?? 1));
            // Viewport notifications may precede the first layout pass. A 160px decode
            // never recovers when a landscape rail is laid out or the window grows.
            var source = new BitmapImage
            {
                DecodePixelWidth = target == Backdrop ? Math.Clamp(targetWidth, 1920, 2560) : Math.Clamp(targetWidth, 480, 800),
            };
            await source.SetSourceAsync(memory).AsTask(token);
            token.ThrowIfCancellationRequested();
            return new(source, ambient);
        }
        finally { _images.Release(); }
    }

    private static void MarkReady(Image target, string name)
    {
        AutomationProperties.SetAccessibilityView(target, Microsoft.UI.Xaml.Automation.Peers.AccessibilityView.Control);
        AutomationProperties.SetAutomationId(target, name);
    }

    private async Task SetArtworkAsync(Image target, CinemaArtwork artwork, CancellationToken token)
    {
        try
        {
            var result = await DecodeArtworkAsync(target, artwork, token);
            if (result == null || token.IsCancellationRequested || _closed || artwork.Scope != _scope) return;
            target.Source = result.Image;
            MarkReady(target, "CinemaArtworkReady");
        }
        catch (Exception) { /* The tile keeps its local placeholder if artwork is unavailable. */ }
    }

    private Storyboard? _backdropTransition;
    private CancellationTokenSource? _slideRequest;

    private bool MotionEnabled => _ui.AnimationsEnabled && !PresentationPreferences.ReduceMotion;

    private void ApplyBackdrop(DecodedArtwork? frame)
    {
        _backdropTransition?.Stop();
        _backdropTransition = null;
        PreviousBackdrop.Source = Backdrop.Source;
        if (_access.HighContrast) frame = null;
        Ambient.Source = frame?.Ambient;
        Backdrop.Source = frame?.Image;
        if (frame == null)
        {
            PreviousBackdrop.Source = null;
            AutomationProperties.SetAutomationId(Backdrop, "");
            return;
        }

        MarkReady(Backdrop, "CinemaBackdropReady");
        if (!MotionEnabled)
        {
            PreviousBackdrop.Source = null;
            return;
        }
        var fade = new DoubleAnimation { From = 0, To = 1, Duration = TimeSpan.FromMilliseconds(360), FillBehavior = FillBehavior.Stop };
        Storyboard.SetTarget(fade, Backdrop);
        Storyboard.SetTargetProperty(fade, "Opacity");
        var storyboard = new Storyboard();
        storyboard.Children.Add(fade);
        storyboard.Completed += (_, _) =>
        {
            if (_backdropTransition != storyboard) return;
            PreviousBackdrop.Source = null;
            _backdropTransition = null;
        };
        _backdropTransition = storyboard;
        storyboard.Begin();
    }

    private async Task SetDetailBackdropAsync(CinemaCard card, CancellationToken token)
    {
        DecodedArtwork? frame = null;
        try { frame = await DecodeArtworkAsync(Backdrop, card.Backdrop ?? card.Poster, token); }
        catch (Exception) { /* Details remain available without a backdrop. */ }
        if (!_closed && !token.IsCancellationRequested && card.Ref.Scope == _scope) ApplyBackdrop(frame);
    }


    private static string Description(CinemaCard card) => string.Join("   ·   ", new string?[]
    {
        card.Rating is > 0 ? $"★ {card.Rating:0.0}" : null, card.Year?.ToString(System.Globalization.CultureInfo.CurrentCulture),
        card.SeasonNumber is int season ? $"第 {season} 季" : null,
        card.EpisodeNumber is int number ? $"第 {number} 集" : card.EpisodeCount is > 0 ? $"共 {card.EpisodeCount} 集" : null,
        card.Duration is { } duration && duration.TotalMinutes >= 1 ? $"{(int)duration.TotalMinutes} 分钟" : null,
    }.Where(x => !string.IsNullOrWhiteSpace(x)));

    private StackPanel Feature(CinemaCard card, CancellationToken token, bool detail = false)
    {
        if (detail) _ = SetDetailBackdropAsync(card, token);
        var panel = new StackPanel { Spacing = 12, VerticalAlignment = VerticalAlignment.Center, HorizontalAlignment = HorizontalAlignment.Left, MaxWidth = 570 };
        var title = Label(card.Title, 44, true, lines: 2);
        title.FontFamily = new FontFamily("Segoe UI Variable Display, Microsoft YaHei UI");
        panel.Children.Add(title);
        if (Description(card) is { Length: > 0 } info) panel.Children.Add(Label(info, 15));
        if (card.Overview is { Length: > 0 } overview) panel.Children.Add(Label(overview, 15, muted: true, lines: detail ? 3 : 2));
        return panel;
    }

    private void ShowFeatured(IReadOnlyList<CinemaCard> featured, CancellationToken token)
    {
        int count = Math.Min(featured.Count, 5);
        if (count == 0) return;
        var box = new Grid { Padding = new Thickness(0, 10, 0, 0) };
        var hero = new Grid();
        var dots = new StackPanel { HorizontalAlignment = HorizontalAlignment.Right, VerticalAlignment = VerticalAlignment.Bottom,
            Orientation = Orientation.Horizontal };
        box.Children.Add(hero);
        box.Children.Add(dots);
        int current = -1;
        var extras = new Dictionary<CinemaItemRef, HeroExtras>();
        HeroContent? active = null;
        for (int i = 0; count > 1 && i < count; i++)
        {
            int index = i;
            var dot = new Button
            {
                Content = new Border { Width = 6, Height = 6, CornerRadius = new CornerRadius(3),
                    Background = new SolidColorBrush(_access.HighContrast ? _ui.UIElementColor(Windows.UI.ViewManagement.UIElementType.WindowText) : Microsoft.UI.Colors.White) },
                Style = (Style)Application.Current.Resources["FwIconButtonStyle"], Width = 30, Height = 32,
            };
            Hint(dot, "切换到 " + featured[i].Title);
            dot.Click += (_, _) => _ = ShowAsync(index, automatic: false);
            dots.Children.Add(dot);
        }
        void Present(int index)
        {
            var card = featured[index];
            active = BuildHero(card, token);
            Resize(ContentWidth);
            hero.Children.Clear();
            hero.Children.Add(active.Panel);
            _ = ShowHeroExtrasAsync(card, active, extras, token);
            current = index;
            for (int i = 0; i < dots.Children.Count; i++)
            {
                var button = (Button)dots.Children[i];
                var mark = (Border)button.Content;
                mark.Width = i == index ? 19 : 5;
                mark.Opacity = i == index || _access.HighContrast ? 1 : .56;
                AutomationProperties.SetItemStatus(button, i == index ? "当前推荐" : "");
            }
        }
        bool CanAdvance() => MotionEnabled && !_hovered && !_starting && Scroll.VerticalOffset < 10 &&
            AppWindow.IsVisible && AppWindow.Presenter is not Microsoft.UI.Windowing.OverlappedPresenter
                { State: Microsoft.UI.Windowing.OverlappedPresenterState.Minimized } && !IsKeyboardInside(box);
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
                    if (IsKeyboardInside(hero)) return;
                    Present(index);
                }
                ApplyBackdrop(frame);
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
        void Resize(double width)
        {
            box.MinHeight = Math.Clamp(Root.ActualHeight * .45 - 80, 215, 480);
            Scene.Height = box.MinHeight + 128;
            if (active is not { } content) return;
            var compact = width < 780 || Root.ActualHeight < 685;
            content.Panel.MaxWidth = Math.Min(width - 24, Math.Clamp(width * .56, 440, 780));
            content.Panel.Margin = new Thickness(compact ? 2 : 16, 0, 0, compact ? 32 : 30);
            var size = Math.Clamp(Math.Min(width * .068, Root.ActualHeight * .084), 38, 84);
            if (content.Title.Text.Length > 10) size *= .76;
            content.Title.FontSize = Math.Floor(size);
            content.Title.CharacterSpacing = content.Title.Text.Length > 7 ? 4 : 100;
        }
        Resize(ContentWidth);
        _measure.Add(Resize);
        Sections.Children.Add(box);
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

    private FrameworkElement Tile(CinemaCard card, bool landscape, CancellationToken token, CinemaEpisodeSequence? queue = null)
    {
        var image = new Image { Stretch = Stretch.UniformToFill };
        var visual = new Grid { Background = new SolidColorBrush(Color.FromArgb(255, 30, 41, 54)), CornerRadius = new CornerRadius(9) };
        visual.Children.Add(new LucideIcon { IconName = "film-strip", Width = 26, Height = 26, Opacity = .4,
            HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center });
        visual.Children.Add(image);
        visual.SizeChanged += (_, args) =>
        {
            var target = Math.Round(args.NewSize.Width * (landscape ? 9d / 16 : 1.48));
            if (target > 0 && visual.Height != target) visual.Height = target;
        };
        LoadVisibleArtwork(image, landscape ? card.Backdrop ?? card.Poster : card.Poster ?? card.Backdrop, token);
        if (_preferences.ShowRatings && !landscape && card.Rating is > 0)
        {
            var score = Label($"★ {card.Rating:0.0}", 13, true);
            score.Foreground = new SolidColorBrush(Color.FromArgb(255, 255, 200, 98));
            visual.Children.Add(new Border { Child = score, HorizontalAlignment = HorizontalAlignment.Right,
                VerticalAlignment = VerticalAlignment.Bottom, Padding = new Thickness(6, 2, 6, 3), Margin = new Thickness(6),
                Background = new SolidColorBrush(Color.FromArgb(192, 12, 15, 21)), CornerRadius = new CornerRadius(5) });
        }
        if (card.Progress is > 0 and <= 1)
        {
            var progress = new ProgressBar
            {
                Height = 4, Maximum = 1, Value = card.Progress.Value,
                VerticalAlignment = VerticalAlignment.Bottom, Margin = new Thickness(9, 0, 9, 7),
                IsHitTestVisible = false,
            };
            AutomationProperties.SetName(progress, card.Title + " · 观看进度");
            if (!_access.HighContrast)
            {
                progress.Foreground = Accent;
                progress.Background = new SolidColorBrush(Color.FromArgb(108, 227, 235, 246));
            }
            visual.Children.Add(progress);
        }
        bool continuing = landscape && queue is null && card.ContinueVersion != null;
        var title = continuing ? card.ContinueCaption?.SeriesTitle ?? card.Title :
            card.EpisodeNumber is { } number ? $"第 {number} 集  {card.Title}" : card.Title;
        var accessibleTitle = continuing ? card.Title : title;
        var tile = new StackPanel { Spacing = 3 };
        tile.Children.Add(visual);
        var caption = Label(title, 15, true);
        caption.Margin = new Thickness(4, 1, 4, 0);
        tile.Children.Add(caption);
        string info = card.Position is { } position && card.Duration is { } duration && duration > position
            ? $"剩余 {Math.Ceiling((duration - position).TotalMinutes)} 分钟" : Description(card with { Rating = null, EpisodeNumber = null, SeasonNumber = null });
        if (continuing && (card.ContinueCaption?.Number ?? card.EpisodeNumber) is > 0 and int episode)
            info = $"第 {episode} 集" + (info.Length == 0 ? "" : "  ·  " + info);
        if (queue != null && string.IsNullOrWhiteSpace(info))
            info = card.Progress is >= .99 ? "已看完" : card.Progress is > 0 ? $"进度 {card.Progress:P0}" : card.Overview ?? "";
        var secondary = Label(info, 13, muted: true);
        secondary.Margin = new Thickness(4, 0, 4, 0);
        tile.Children.Add(secondary);
        var button = new Button { Content = tile, Padding = new Thickness(0), BorderThickness = new Thickness(0),
            Background = new SolidColorBrush(Microsoft.UI.Colors.Transparent), HorizontalContentAlignment = HorizontalAlignment.Stretch,
            VerticalContentAlignment = VerticalAlignment.Top, HorizontalAlignment = HorizontalAlignment.Stretch };
        Hint(button, (queue == null ? "查看详情 · " : card.CanPlay ? "播放 · " : "暂无可用片源 · ") + accessibleTitle);
        if (queue != null) button.IsEnabled = card.CanPlay;
        if (queue != null) button.Click += (_, _) => _ = PlayCardAsync(card, token, queue: queue);
        else button.Click += (_, _) => Go(new(Card: card));
        if (queue == null && (card.CanPlay || card.ContinueVersion != null))
        {
            var play = Command(card.ContinueVersion == null ? "播放" : "继续播放", () => _ = PlayCardAsync(card, token), "play", true);
            play.VerticalAlignment = VerticalAlignment.Center;
            play.HorizontalAlignment = HorizontalAlignment.Center;
            play.Visibility = Visibility.Collapsed;
            Hint(play, (card.ContinueVersion == null ? "播放 · " : "继续播放 · ") + accessibleTitle);
            var region = new Grid();
            region.Children.Add(button);
            play.Margin = new Thickness(0, 0, 0, 48);
            region.Children.Add(play);
            region.PointerEntered += (_, _) => play.Visibility = Visibility.Visible;
            region.PointerExited += (_, _) => { if (!IsKeyboardInside(region)) play.Visibility = Visibility.Collapsed; };
            region.GotFocus += (_, _) => play.Visibility = Visibility.Visible;
            region.LostFocus += (_, _) => { if (!IsKeyboardInside(region)) play.Visibility = Visibility.Collapsed; };
            return region;
        }
        return button;
    }

    private StackPanel RailSection(string title, IReadOnlyList<CinemaCard> cards, bool landscape, Action viewAll, CancellationToken token)
    {
        var section = new StackPanel { Spacing = 8 };
        var heading = Command(title, viewAll);
        var header = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 6 };
        header.Children.Add(Label(title, 20, true));
        header.Children.Add(new LucideIcon { IconName = "caret-down", Width = 18, Height = 18,
            VerticalAlignment = VerticalAlignment.Center, RenderTransformOrigin = new Windows.Foundation.Point(.5, .5),
            RenderTransform = new RotateTransform { Angle = -90 } });
        heading.Content = header;
        heading.MinHeight = heading.Height = 32;
        heading.Padding = new Thickness(0);
        Hint(heading, "查看全部" + title);
        section.Children.Add(heading);
        var strip = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 12 };
        foreach (var card in cards.Take(12)) strip.Children.Add(Tile(card, landscape, token));
        void Resize(double width)
        {
            double pitch = landscape ? Math.Clamp(width / 4, 220, 345) : Math.Clamp(_previewPosterWidth ?? _preferences.PosterWidth, 150, 250);
            int count = Math.Max(2, (int)Math.Round((width + strip.Spacing) / pitch, MidpointRounding.AwayFromZero));
            double itemWidth = (width + strip.Spacing) / count - strip.Spacing;
            foreach (var child in strip.Children.OfType<FrameworkElement>()) child.Width = itemWidth;
        }
        Resize(ContentWidth);
        _measure.Add(Resize);
        section.Children.Add(new ScrollViewer { Content = strip, HorizontalScrollBarVisibility = ScrollBarVisibility.Auto,
            VerticalScrollBarVisibility = ScrollBarVisibility.Disabled, HorizontalScrollMode = ScrollMode.Enabled, VerticalScrollMode = ScrollMode.Disabled });
        return section;
    }

    private async Task AppendPageAsync(Destination route, string? cursor, CancellationToken token)
    {
        if (route.Kind != SearchKind.Works)
        {
            await AppendSubjectsAsync(route, cursor, token);
            return;
        }
        var result = await CatalogPageAsync(route, cursor, token);
        token.ThrowIfCancellationRequested();
        if (result.Items.Count == 0 && cursor == null) ShowMessage("没有匹配的影视", "请尝试其他关键词或媒体库。");
        var grid = new Grid { RowSpacing = 20, ColumnSpacing = 16 };
        foreach (var card in result.Items) grid.Children.Add(Tile(card, false, token));
        void Arrange(double width)
        {
            var columns = Math.Max(2, (int)((width + 16) / Math.Clamp(_previewPosterWidth ?? _preferences.PosterWidth, 150, 250)));
            if (columns == grid.ColumnDefinitions.Count) return;
            grid.ColumnDefinitions.Clear();
            grid.RowDefinitions.Clear();
            for (var i = 0; i < columns; i++) grid.ColumnDefinitions.Add(new ColumnDefinition());
            for (var i = 0; i < grid.Children.Count; i++)
            {
                if (i % columns == 0) grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
                Grid.SetRow((FrameworkElement)grid.Children[i], i / columns);
                Grid.SetColumn((FrameworkElement)grid.Children[i], i % columns);
            }
        }
        Arrange(ContentWidth);
        _measure.Add(Arrange);
        Sections.Children.Add(grid);
        if (result.NextCursor == null) return;
        var more = new Button { Content = "加载更多", HorizontalAlignment = HorizontalAlignment.Center };
        more.Click += async (_, _) =>
        {
            if (!more.IsEnabled || token.IsCancellationRequested) return;
            more.IsEnabled = false;
            try
            {
                await AppendPageAsync(route, result.NextCursor, token);
                if (!token.IsCancellationRequested) Sections.Children.Remove(more);
            }
            catch (Exception e) { if (!token.IsCancellationRequested) { Warn(Explain(e)); more.IsEnabled = true; } }
        };
        Sections.Children.Add(more);
    }
}
