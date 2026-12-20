using Fileway.App.Controls;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Automation.Peers;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Data;
using Microsoft.UI.Xaml.Media;
using Windows.UI;
using Windows.UI.Text;

namespace Fileway.App.Views;

public sealed partial class CinemaWindow
{
    private CancellationTokenSource? _heroRequest;

    private sealed record HeroExtras(string? Overview, CinemaHeroResume? Resume);
    private sealed record HeroContent(StackPanel Panel, TextBlock Title, string OriginalTitle, TextBlock Overview,
        Action<CinemaHeroResume> OfferResume, Panel Actions);

    private static readonly SolidColorBrush HeroTitleBrush = new(Color.FromArgb(255, 248, 244, 235));
    private static readonly SolidColorBrush HeroSecondaryBrush = new(Color.FromArgb(255, 197, 209, 223));
    private static readonly SolidColorBrush HeroSynopsisBrush = new(Color.FromArgb(255, 224, 231, 239));
    private static readonly SolidColorBrush HeroAccentBrush = new(Color.FromArgb(255, 137, 193, 255));
    private static readonly SolidColorBrush BrightSelectorBrush = new(Color.FromArgb(177, 12, 21, 32));
    private static readonly SolidColorBrush HeroRatingBrush = new(Color.FromArgb(255, 255, 194, 71));
    private static readonly SolidColorBrush HeroSurfaceBrush = new(Color.FromArgb(112, 24, 37, 52));
    private static readonly SolidColorBrush FilmTrackBrush = new(Color.FromArgb(154, 16, 25, 36));
    private static readonly SolidColorBrush FilmStrokeBrush = new(Color.FromArgb(24, 224, 235, 248));
    private static readonly SolidColorBrush FilmPlaceholderBrush = new(Color.FromArgb(255, 22, 32, 45));

    private HeroContent BuildHero(CinemaCard card, CancellationToken token)
    {
        var panel = new StackPanel
        {
            VerticalAlignment = VerticalAlignment.Top, HorizontalAlignment = HorizontalAlignment.Left,
        };
        if (card.OriginalTitle is { Length: > 0 } original &&
            !string.Equals(original, card.Title.Trim(), StringComparison.OrdinalIgnoreCase))
        {
            // Preserve non-Latin original titles as supplied; case and tracking do not
            // change stored text or the accessible name.
            var overline = Label(original, 13);
            overline.FontFamily = new FontFamily("Georgia, Microsoft YaHei UI");
            overline.FontStyle = FontStyle.Italic;
            overline.CharacterSpacing = original.Length > 24 ? 56 : 210;
            overline.Margin = new Thickness(1, 0, 0, 6);
            if (!_access.HighContrast) overline.Foreground = HeroTitleBrush;
            HintOverflow(overline, original);
            panel.Children.Add(overline);
        }
        var title = Label(card.Title, 56, true, lines: 2);
        title.FontFamily = new FontFamily("Georgia, STSong, SimSun, Microsoft YaHei UI");
        title.FontWeight = Microsoft.UI.Text.FontWeights.Bold;
        title.CharacterSpacing = 20;
        if (!_access.HighContrast) title.Foreground = HeroTitleBrush;
        AutomationProperties.SetHeadingLevel(title, AutomationHeadingLevel.Level1);
        HintOverflow(title, card.Title);
        panel.Children.Add(title);

        var metadata = new Grid { ColumnSpacing = 12, Margin = new Thickness(0, 10, 0, 0) };
        metadata.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        metadata.ColumnDefinitions.Add(new ColumnDefinition());
        if (_preferences.ShowRatings && card.Rating is > 0)
        {
            var rating = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 5 };
            var star = Label("★", 15);
            var value = Label($"{card.Rating:0.0}", 15, true);
            if (!_access.HighContrast) star.Foreground = HeroRatingBrush;
            rating.Children.Add(star);
            rating.Children.Add(value);
            AutomationProperties.SetName(rating, $"评分 {card.Rating:0.0}");
            metadata.Children.Add(rating);
        }
        else metadata.ColumnSpacing = 0;
        var info = string.Join("  ·  ", new string?[]
        {
            card.Year?.ToString(System.Globalization.CultureInfo.CurrentCulture),
            card.GenreLabel,
            card.EpisodeCount is > 0 ? $"共 {card.EpisodeCount} 集" :
                card.EpisodeNumber is > 0 ? $"第 {card.EpisodeNumber} 集" :
                card.Duration is { } duration && duration.TotalMinutes >= 1 ? $"{(int)duration.TotalMinutes} 分钟" : null,
        }.Where(x => !string.IsNullOrWhiteSpace(x)));
        if (info.Length > 0)
        {
            var label = Label(info, 15);
            if (!_access.HighContrast) label.Foreground = HeroSynopsisBrush;
            AutomationProperties.SetName(label, info);
            Grid.SetColumn(label, 1);
            metadata.Children.Add(label);
        }
        if (metadata.Children.Count != 0) panel.Children.Add(metadata);

        var overview = Label("", 15, lines: 2);
        overview.Margin = new Thickness(0, 10, 0, 0);
        if (!_access.HighContrast) overview.Foreground = HeroSynopsisBrush;
        overview.Visibility = Visibility.Collapsed;
        panel.Children.Add(overview);
        // The primary reads first. If all actions no longer fit, the secondary
        // buttons flow onto a following line within the same live control tree.
        var actions = new DetailActionFlow { KeepLeadingActionSeparateWhenNeeded = true,
            HorizontalAlignment = HorizontalAlignment.Left, Margin = new Thickness(0, 0, 0, 0) };
        SetHeroActionGap(actions, overview);
        overview.RegisterPropertyChangedCallback(UIElement.VisibilityProperty, (_, _) => SetHeroActionGap(actions, overview));
        CinemaHeroResume? verified = null;
        bool playable = card.ContinueVersion != null || card.CanPlay;
        string caption = card.ContinueVersion != null ? "继续播放" : card.CanPlay ? "播放" :
            card.Ref.Kind == "series" ? "查看选集" : "查看详情";
        if (playable && card.EpisodeNumber is { } episode) caption += $" 第 {episode} 集";
        var primary = Command(caption, () =>
        {
            if (token.IsCancellationRequested) return;
            if (verified != null) _ = StartAsync(verified.Version, false, token, verified.Queue);
            else if (playable) _ = PlayCardAsync(card, token);
            else Go(new(Card: card));
        }, primary: true);
        primary.Style = (Style)Root.Resources["CinemaHeroPrimaryButtonStyle"];
        // Command supplies an application accent locally. This one button uses
        // its own complete surface/foreground pair in every theme and state.
        primary.ClearValue(Control.BackgroundProperty);
        primary.ClearValue(Control.ForegroundProperty);
        AutomationProperties.SetAutomationId(primary, "CinemaHeroPrimary");
        primary.Height = double.NaN;
        primary.MinHeight = 42;
        primary.MinWidth = 142;
        primary.Padding = new Thickness(17, 9, 17, 9);
        primary.CornerRadius = new CornerRadius(10);
        var labelPanel = (StackPanel)primary.Content;
        labelPanel.Spacing = 10;
        Binding HeroForeground() => new() { Source = primary, Path = new PropertyPath(nameof(Control.Foreground)) };
        FrameworkElement PrimaryIcon(bool plays)
        {
            if (plays)
            {
                var icon = new FontIcon { Glyph = "\uF5B0", FontSize = 17, VerticalAlignment = VerticalAlignment.Center };
                icon.SetBinding(IconElement.ForegroundProperty, HeroForeground());
                return icon;
            }
            var route = new LucideIcon { IconName = card.Ref.Kind == "series" ? "list-video" : "info",
                Width = 18, Height = 18, VerticalAlignment = VerticalAlignment.Center };
            route.SetBinding(Control.ForegroundProperty, HeroForeground());
            return route;
        }
        var primaryLabel = (TextBlock)labelPanel.Children[0];
        primaryLabel.FontSize = 15;
        primaryLabel.SetBinding(TextBlock.ForegroundProperty, HeroForeground());
        labelPanel.Children.Insert(0, PrimaryIcon(playable));
        // A late response must never change the meaning of a press or focused action.
        bool over = false;
        CinemaHeroResume? pending = null;
        void ApplyOffer()
        {
            if (pending is null || over || primary.IsPressed || primary.FocusState != FocusState.Unfocused ||
                token.IsCancellationRequested || _closed || card.Ref.Scope != _scope) return;
            verified = pending;
            pending = null;
            var text = verified.EpisodeNumber is > 0 ? $"继续播放 第 {verified.EpisodeNumber} 集" : "继续播放";
            labelPanel.Children[0] = PrimaryIcon(true);
            primaryLabel.Text = text;
            Hint(primary, text);
        }
        primary.PointerEntered += (_, _) => over = true;
        primary.PointerExited += (_, _) => { over = false; ApplyOffer(); };
        primary.LostFocus += (_, _) => ApplyOffer();
        actions.Children.Add(primary);
        AddRelationships(card, actions, token, hero: true);
        if (playable || card.Ref.Kind == "series")
        {
            var view = HeroButton("info", "查看详情");
            view.Click += (_, _) => { if (!token.IsCancellationRequested) Go(new(Card: card)); };
            actions.Children.Add(view);
        }
        panel.Children.Add(actions);
        return new(panel, title, card.Title, overview, offer => { pending = offer; ApplyOffer(); }, actions);
    }

    private static void SetHeroActionGap(Panel actions, TextBlock overview)
    {
        // A collapsed synopsis leaves no hole, and a populated one still reads
        // as a separate introduction. Existing synopsis publication owns focus safety.
        actions.Margin = new Thickness(0, overview.Visibility == Visibility.Visible ? 16 : 12, 0, 0);
    }

    private static void WrapHeroTitle(HeroContent content, double textScale) =>
        FitSceneTitle(content.Title, content.OriginalTitle, content.Panel.MaxWidth, textScale);

    private static void FitSceneTitle(TextBlock title, string text, double columnWidth, double textScale)
    {
        title.MaxLines = textScale > 1.35 || text.Length > 80 ? 3 : 2;
        title.CharacterSpacing = text.Length > 7 ? 4 : 36;
        if (text.Length > 80) title.FontSize = 30;
        if (text.Length > 180 || text.Any(char.IsControl) || !double.IsFinite(columnWidth))
        {
            title.Text = text;
            return;
        }
        var measure = new TextBlock
        {
            FontFamily = title.FontFamily, FontWeight = title.FontWeight, FontSize = title.FontSize,
            CharacterSpacing = title.CharacterSpacing, TextWrapping = TextWrapping.NoWrap, IsTextScaleFactorEnabled = false,
        };
        double Width(string value)
        {
            measure.Text = value;
            measure.Measure(new Windows.Foundation.Size(double.PositiveInfinity, double.PositiveInfinity));
            return measure.DesiredSize.Width * Math.Max(1, textScale);
        }
        double maximum = Math.Max(1, columnWidth - 4);
        double width = Width(text);
        // Retain the display size for short names. Shrink a near-fit slightly
        // or aim for two even lines. Respect system text scaling at the floor.
        if (width > maximum)
        {
            var target = width < maximum * 1.12 ? maximum : maximum * 1.82;
            if (width > target)
            {
                title.FontSize = measure.FontSize = Math.Max(30, Math.Floor(title.FontSize * target / width));
                width = Width(text);
            }
        }
        if (width <= maximum || width > maximum * 2 || text.Length > 80)
        {
            if (width > maximum * 2) title.MaxLines = textScale > 1.35 ? 4 : 3;
            title.Text = text;
            return;
        }

        // Rebalance a title only when it really needs two lines. Prefer punctuation
        // or word boundaries; never leave an orphan glyph or split a surrogate pair.
        var boundaries = System.Globalization.StringInfo.ParseCombiningCharacters(text);
        double best = double.PositiveInfinity;
        string? result = null;
        foreach (int i in boundaries)
        {
            if (i < 2 || i > text.Length - 2) continue;
            char previous = text[i - 1], next = text[i];
            if ("、，。：；？！）》】」』,.:;?!)]·".Contains(next, StringComparison.Ordinal) ||
                "《【「『（([·".Contains(previous, StringComparison.Ordinal)) continue;
            if (char.IsAsciiLetterOrDigit(previous) && char.IsAsciiLetterOrDigit(next)) continue;
            var left = text[..i].TrimEnd();
            var right = text[i..].TrimStart();
            if (left.Length < 2 || right.Length < 2) continue;
            var first = Width(left);
            if (first > maximum) break;
            var second = Width(right);
            if (second > maximum) continue;
            bool breakBetweenWords = char.IsWhiteSpace(previous) || char.IsWhiteSpace(next);
            bool afterClause = "：，；。！？,:;.!?".Contains(previous, StringComparison.Ordinal);
            // A short enumerating pause (“、”) is intentionally less desirable than a
            // nearby natural break. Boundaries win only within a narrow balance range.
            var score = Math.Abs(first - second) - (breakBetweenWords || afterClause ? maximum * .08 : 0)
                + (previous == '、' ? maximum * .14 : 0);
            if (score >= best) continue;
            best = score;
            result = left + "\n" + right;
        }
        if (result == null) title.MaxLines = 3;
        title.Text = result ?? text;
    }

    private Button HeroButton(string icon, string name)
    {
        var button = new Button
        {
            Content = new LucideIcon { IconName = icon, Width = 19, Height = 19 },
            Style = (Style)Root.Resources["CinemaDetailActionButtonStyle"],
            Width = 42, Height = 42, Padding = new Thickness(0),
        };
        Hint(button, name);
        return button;
    }

    private static void HintOverflow(TextBlock label, string fullText)
    {
        AutomationProperties.SetName(label, fullText);
        void Update()
        {
            if (label.IsTextTrimmed) ToolTipService.SetToolTip(label, fullText);
            else label.ClearValue(ToolTipService.ToolTipProperty);
        }
        label.IsTextTrimmedChanged += (_, _) => Update();
        label.Loaded += (_, _) => Update();
    }

    private static void SetSynopsis(TextBlock target, string? text)
    {
        if (string.IsNullOrWhiteSpace(text)) return;
        target.Text = text.Trim().ReplaceLineEndings(" ");
        target.Visibility = Visibility.Visible;
        AutomationProperties.SetName(target, target.Text);
    }

    // Only observe the existing action row. Wait until routed input/focus
    // settles, then use actual WinUI state rather than saving pointer IDs or
    // guessing whether each native popup completed its Opening/Closed cycle.
    private Action<string?> DeferSynopsisAcrossActions(Panel actions, TextBlock target, Func<bool> ownsSlide)
    {
        var publication = new HeroSynopsisPublication();
        var buttons = actions.Children.OfType<Button>().ToArray();
        var registrations = new List<(DependencyObject Owner, DependencyProperty Property, long Token)>();
        bool stopped = false, scheduled = false;
        void QueueDrain()
        {
            if (stopped || scheduled || !publication.HasPending) return;
            scheduled = true;
            if (!actions.DispatcherQueue.TryEnqueue(Microsoft.UI.Dispatching.DispatcherQueuePriority.Low, () =>
            {
                scheduled = false;
                bool current = !stopped && ownsSlide();
                var busy = current && buttons.Any(button => HeroSynopsisPublication.ActionBusy(
                    button.IsPointerOver, button.IsPressed,
                    button.FocusState is FocusState.Keyboard or FocusState.Programmatic,
                    button.Flyout?.IsOpen == true));
                SetSynopsis(target, publication.Take(current, busy));
                if (!publication.HasPending) Stop();
            }))
            {
                scheduled = false;
                Stop();
            }
        }
        void Observe(DependencyObject owner, DependencyProperty property) =>
            registrations.Add((owner, property, owner.RegisterPropertyChangedCallback(property, (_, _) => QueueDrain())));
        void Unloaded(object sender, RoutedEventArgs args) => Stop();
        void Stop()
        {
            if (stopped) return;
            stopped = true;
            publication.Take(false, false);
            actions.Unloaded -= Unloaded;
            foreach (var (owner, property, token) in registrations)
                owner.UnregisterPropertyChangedCallback(property, token);
            registrations.Clear();
        }
        // Register only after content actually exists. An event missed before
        // registration cannot matter: the drain reads current control state.
        return value =>
        {
            if (stopped || !ownsSlide() || string.IsNullOrWhiteSpace(value)) return;
            publication.Offer(value);
            actions.Unloaded += Unloaded;
            foreach (var button in buttons)
            {
                Observe(button, Button.IsPointerOverProperty);
                Observe(button, Button.IsPressedProperty);
                Observe(button, UIElement.FocusStateProperty);
                if (button.Flyout is { } menu) Observe(menu, FlyoutBase.IsOpenProperty);
            }
            QueueDrain();
        };
    }

    private async Task ShowHeroExtrasAsync(CinemaCard card, HeroContent target,
        Dictionary<CinemaItemRef, HeroExtras> cache, Func<bool> ownsSlide, CancellationToken token)
    {
        _heroRequest?.Cancel();
        _heroRequest = null;
        if (!ownsSlide()) return;
        SetSynopsis(target.Overview, card.Overview);
        if (_scope.Source != CinemaSource.Fileway || _service is not ICinemaHeroService reader) return;
        if (cache.TryGetValue(card.Ref, out var prior))
        {
            SetSynopsis(target.Overview, prior.Overview);
            if (prior.Resume != null) target.OfferResume(prior.Resume);
            return;
        }

        using var request = CancellationTokenSource.CreateLinkedTokenSource(token);
        _heroRequest = request;
        bool Current() => _heroRequest == request && ownsSlide();
        var offerSynopsis = DeferSynopsisAcrossActions(target.Actions, target.Overview, ownsSlide);
        string? overview = card.Overview;
        CinemaHeroResume? resume = null;
        try
        {
            // Yield to the initial artwork and rails. Never fetch an entire catalog or run
            // background transactions for a recommendation the viewer already left.
            request.CancelAfter(TimeSpan.FromSeconds(4));
            await Task.Delay(150, request.Token);
            if (string.IsNullOrWhiteSpace(overview))
            {
                try { overview = await reader.GetSynopsisAsync(card.Ref, request.Token); }
                catch (FilewayException) { /* A missing synopsis does not invalidate a checkpoint. */ }
                if (!Current() || request.IsCancellationRequested) return;
                offerSynopsis(overview);
            }
            if (card.ContinueVersion is null && (card.CanPlay || card.Ref.Kind == "series"))
            {
                var offer = await reader.GetHeroResumeAsync(card, request.Token);
                if (!Current() || request.IsCancellationRequested) return;
                if (offer != null && offer.Version.Item.Scope == _scope && offer.Version.Item.LibraryId == card.Ref.LibraryId &&
                    (offer.Version.Item == card.Ref || card.Ref.Kind == "series" &&
                        ReferenceEquals(offer.Queue?.Find(offer.Version.Item)?.ContinueVersion, offer.Version)))
                {
                    resume = offer;
                    target.OfferResume(offer);
                }
            }
        }
        catch (Exception) { /* The initial image, title and exact available actions are independent. */ }
        finally
        {
            // One attempt per displayed work, including negative results. Cancelled slides
            // are not cached unless the request expired while the slide remained visible.
            if (Current()) cache[card.Ref] = new(overview, resume);
            if (_heroRequest == request) _heroRequest = null;
        }
    }
}
