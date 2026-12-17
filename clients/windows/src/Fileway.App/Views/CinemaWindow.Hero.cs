using Fileway.App.Controls;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;
using Windows.UI;
using Windows.UI.Text;

namespace Fileway.App.Views;

public sealed partial class CinemaWindow
{
    private CancellationTokenSource? _heroRequest;

    private sealed record HeroExtras(string? Overview, CinemaHeroResume? Resume);
    private sealed record HeroContent(StackPanel Panel, TextBlock Title, TextBlock Overview, Action<CinemaHeroResume> OfferResume);

    private HeroContent BuildHero(CinemaCard card, CancellationToken token)
    {
        var panel = new StackPanel
        {
            VerticalAlignment = VerticalAlignment.Center, HorizontalAlignment = HorizontalAlignment.Left,
            Margin = new Thickness(16, 0, 0, 22),
        };
        if (card.OriginalTitle is { Length: > 0 } original &&
            !string.Equals(original, card.Title.Trim(), StringComparison.OrdinalIgnoreCase))
        {
            var overline = Label(original, 14);
            overline.FontFamily = new FontFamily("Georgia, Microsoft YaHei UI");
            overline.FontStyle = FontStyle.Italic;
            overline.CharacterSpacing = 385;
            overline.Margin = new Thickness(3, 0, 0, 2);
            panel.Children.Add(overline);
        }
        var title = Label(card.Title, 56, true, lines: 2);
        title.FontFamily = new FontFamily("Georgia, STSong, SimSun, Microsoft YaHei UI");
        title.FontWeight = Microsoft.UI.Text.FontWeights.Bold;
        title.CharacterSpacing = 66;
        title.Margin = new Thickness(-2, 0, 0, 0);
        if (!_access.HighContrast) title.Foreground = new SolidColorBrush(Color.FromArgb(255, 251, 247, 239));
        ToolTipService.SetToolTip(title, card.Title);
        panel.Children.Add(title);

        var metadata = new Grid { ColumnSpacing = 16, Margin = new Thickness(0, 8, 0, 0) };
        metadata.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        metadata.ColumnDefinitions.Add(new ColumnDefinition());
        if (_preferences.ShowRatings && card.Rating is > 0)
        {
            var rating = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 5 };
            var star = Label("★", 17);
            if (!_access.HighContrast) star.Foreground = new SolidColorBrush(Color.FromArgb(255, 255, 197, 62));
            rating.Children.Add(star);
            rating.Children.Add(Label($"{card.Rating:0.0}", 15));
            AutomationProperties.SetName(rating, $"评分 {card.Rating:0.0}");
            metadata.Children.Add(rating);
        }
        else metadata.ColumnSpacing = 0;
        var info = string.Join("   ·   ", new string?[]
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
            ToolTipService.SetToolTip(label, info);
            Grid.SetColumn(label, 1);
            metadata.Children.Add(label);
        }
        if (metadata.Children.Count != 0) panel.Children.Add(metadata);

        var overview = Label("", 15);
        overview.Margin = new Thickness(0, 12, 0, 0);
        overview.Visibility = Visibility.Collapsed;
        panel.Children.Add(overview);
        var actions = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 12, Margin = new Thickness(0, 18, 0, 0) };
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
        primary.Height = 42;
        primary.MinWidth = 126;
        primary.Padding = new Thickness(20, 0, 20, 0);
        primary.CornerRadius = new CornerRadius(7);
        var labelPanel = (StackPanel)primary.Content;
        labelPanel.Spacing = 10;
        labelPanel.Children.Insert(0, playable
            ? new FontIcon { Glyph = "\uF5B0", FontSize = 17, VerticalAlignment = VerticalAlignment.Center }
            : new LucideIcon { IconName = card.Ref.Kind == "series" ? "list-video" : "info",
                Width = 18, Height = 18, VerticalAlignment = VerticalAlignment.Center });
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
            labelPanel.Children[0] = new FontIcon { Glyph = "\uF5B0", FontSize = 17, VerticalAlignment = VerticalAlignment.Center };
            ((TextBlock)labelPanel.Children[1]).Text = text;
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
        return new(panel, title, overview, offer => { pending = offer; ApplyOffer(); });
    }

    private Button HeroButton(string icon, string name)
    {
        var button = new Button
        {
            Content = new LucideIcon { IconName = icon, Width = 19, Height = 19 },
            Style = (Style)Application.Current.Resources["FwIconButtonStyle"],
            Width = 44, Height = 42, CornerRadius = new CornerRadius(7), BorderThickness = new Thickness(1),
        };
        if (!_access.HighContrast)
            button.Background = new SolidColorBrush(Color.FromArgb(84, 14, 28, 41));
        Hint(button, name);
        return button;
    }

    private static void SetSynopsis(TextBlock target, string? text)
    {
        if (string.IsNullOrWhiteSpace(text)) return;
        target.Text = text.Trim().ReplaceLineEndings(" ");
        target.Visibility = Visibility.Visible;
        ToolTipService.SetToolTip(target, target.Text);
    }

    private async Task ShowHeroExtrasAsync(CinemaCard card, HeroContent target,
        Dictionary<CinemaItemRef, HeroExtras> cache, CancellationToken token)
    {
        _heroRequest?.Cancel();
        _heroRequest = null;
        if (card.Ref.Scope != _scope || token.IsCancellationRequested) return;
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
        bool Current() => !_closed && _heroRequest == request && !token.IsCancellationRequested && card.Ref.Scope == _scope;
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
                SetSynopsis(target.Overview, overview);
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
