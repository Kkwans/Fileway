using System.Globalization;
using Fileway.App.Controls;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Automation.Peers;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;

namespace Fileway.App.Views;

public sealed partial class CinemaWindow
{
    private Action? _refreshDetailEpisodeMode;
    private Action? _retireDetailSeason;
    private sealed class PlaybackNotice
    {
        internal bool Visible;
        internal bool WaitingForPrevious;
    }
    private PlaybackNotice? _playbackNotice;
    private long _playbackRefreshGeneration;
    private CancellationToken? _startingPlaybackRender;
    private bool _choosingPlaybackSource;

    private async Task DetailAsync(CinemaCard selection, CancellationToken token)
    {
        CinemaDetail detail;
        bool fromCache = _pageCache.TryGetDetail(_scope, selection.Ref, out var cachedDetail);
        if (fromCache)
        {
            detail = cachedDetail.Detail;
        }
        else
        {
            detail = await _service.GetDetailAsync(selection.Ref, token);
            token.ThrowIfCancellationRequested();
            if (detail.Card.Ref.Scope != _scope) return;
            _pageCache.SetDetail(_scope, detail);
        }
        var card = detail.Card;
        if (card.Ref.Scope != _scope) return;

        var actions = new DetailActionFlow { Margin = new Thickness(0, 18, 0, 0) };
        var playback = new DetailActionFlow { HorizontalAlignment = HorizontalAlignment.Left };
        actions.Children.Add(playback);
        Border? metadataStatus = null;
        if (detail.HasOfflineMetadata && card.Ref.Kind == "movie" && card.CanPlay)
        {
            metadataStatus = (Border)((DataTemplate)Root.Resources["CinemaDetailOfflineMetadataTemplate"]).LoadContent();
            ((TextBlock)metadataStatus.Child).Text = Localization.IsEnglish
                ? "Some film details are unavailable. Try the refresh button above."
                : "部分影片资料暂不可用，可在顶部选择「刷新本页」。";
        }
        var intro = BuildDetailIntro(card, metadataStatus, out var targetCaption, token);
        AddRelationships(card, actions, token);
        foreach (var action in actions.Children.OfType<Button>())
        {
            StyleDetailAction(action);
            action.Width = 40;
            action.Padding = new Thickness(0);
        }
        intro.Children.Add(actions);
        if (metadataStatus is not null) intro.Children.Add(metadataStatus);
        Sections.Children.Add(ComposeDetailIntro(card, intro, token));

        if (detail.Seasons.Count == 0)
        {
            if (card.ContinueVersion is { } resume)
                playback.Children.Add(DetailAction("继续观看", () => _ = StartAsync(resume, false, token), icon: "play", playbackPrimary: true));
            else if (card.CanPlay)
                playback.Children.Add(DetailAction("播放", () => _ = PlayCardAsync(card, token), icon: "play", playbackPrimary: true));
            if (card.CanPlay)
                playback.Children.Add(DetailAction("选择片源", () => _ = PlayCardAsync(card, token, choose: true)));
            if (CanDownload && detail.CanDownload)
                playback.Children.Add(DetailAction("下载原画", () => _ = ChooseDownloadAsync(card, null, token), "download-simple"));
        }
        else
            await BuildSeasonSectionAsync(detail, selection, playback, targetCaption, detail.Credits.Count > 0, token);

        if (!token.IsCancellationRequested && detail.Seasons.Count == 0 && selection.Ref.Kind == "video" &&
            detail.CanManage && CanManageLibraries && selection.Ref.Scope == _scope && _service is ICinemaManagementService manager)
            playback.Children.Add(DetailAction("归入新剧集", () => _ = ManageCurrentVideoAsync(manager, selection, token)));

        if (!token.IsCancellationRequested && !string.IsNullOrWhiteSpace(card.Overview))
            Sections.Children.Add(BuildDetailSynopsis(card.Overview.Trim(), selection.Ref));
        if (!token.IsCancellationRequested && detail.Credits.Count > 0)
            BuildDetailCredits(detail.Credits, token);
        if (fromCache && !token.IsCancellationRequested)
            _ = RevalidateDetailSilentlyAsync(selection, cachedDetail!.Detail, token);
    }

    private async Task RevalidateDetailSilentlyAsync(CinemaCard selection, CinemaDetail previous, CancellationToken token)
    {
        try
        {
            var fresh = await _service.GetDetailAsync(selection.Ref, token);
            if (_closed || token.IsCancellationRequested || _current?.Token != token || fresh.Card.Ref.Scope != _scope) return;
            _pageCache.SetDetail(_scope, fresh);
            if (CinemaPageCache.AreDetailEquivalent(previous, fresh)) return;
            _page = _page with { Card = fresh.Card, Offset = Scroll.VerticalOffset };
            _ = RenderAsync();
        }
        catch (Exception)
        {
            // Preserve the cached detail view on transient background failure.
        }
    }

    private FrameworkElement ComposeDetailIntro(CinemaCard card, StackPanel intro, CancellationToken token)
    {
        if (card.Backdrop is not null)
        {
            _restoreScene = () => _ = SetDetailBackdropAsync(card, token);
            if (!_access.HighContrast) _restoreScene();
            return intro;
        }
        if (card.Poster is null) return intro;

        var artwork = new Image
        {
            Stretch = Stretch.Uniform,
            Style = (Style)Root.Resources["CinemaDetailCoverStyle"],
            IsHitTestVisible = false,
        };
        AutomationProperties.SetAccessibilityView(artwork, AccessibilityView.Raw);
        // A cold/failed image must not measure text or move the primary action.
        // Compact layouts still use the portrait palette when no landscape exists.
        _restoreScene = () => _ = SetDetailBackdropAsync(card, token, artwork);
        if (!_access.HighContrast) _restoreScene();
        var coverPanel = new DetailCoverPanel(intro, artwork, () => !_access.HighContrast && _ui.TextScaleFactor <= 1.35);
        _measure.Add(_ => coverPanel.InvalidateMeasure());
        return coverPanel;
    }

    private StackPanel BuildDetailIntro(CinemaCard card, Border? metadataStatus,
        out TextBlock targetCaption, CancellationToken token)
    {
        var intro = new StackPanel { UseLayoutRounding = true };
        AutomationProperties.SetAutomationId(intro, "CinemaDetailsIntro");
        var text = new StackPanel { HorizontalAlignment = HorizontalAlignment.Left };
        intro.Children.Add(text);
        var title = Label(card.Title, 50, true, lines: 2);
        title.CharacterSpacing = 23;
        title.FontFamily = new FontFamily("Georgia, STSong, SimSun, Microsoft YaHei UI");
        title.FontWeight = Microsoft.UI.Text.FontWeights.Bold;
        if (!_access.HighContrast) title.Foreground = HeroTitleBrush;
        AutomationProperties.SetHeadingLevel(title, AutomationHeadingLevel.Level1);
        AutomationProperties.SetAutomationId(title, "CinemaDetailTitle");
        HintOverflow(title, card.Title);
        if (card.OriginalTitle is { Length: > 0 } original && !string.Equals(original.Trim(), card.Title.Trim(), StringComparison.OrdinalIgnoreCase))
        {
            var overline = Label(original, 13, true);
            overline.FontFamily = new FontFamily("Georgia, Microsoft YaHei UI");
            overline.CharacterSpacing = 225;
            overline.Margin = new Thickness(1, 0, 0, 4);
            if (!_access.HighContrast) overline.Foreground = HeroAccentBrush;
            HintOverflow(overline, original);
            text.Children.Add(overline);
        }
        text.Children.Add(title);

        bool english = Localization.IsEnglish;
        var metadata = string.Join("  ·  ", new[]
        {
            card.Year?.ToString(CultureInfo.CurrentCulture),
            card.EpisodeCount is > 0 ? english ? $"{card.EpisodeCount} episodes" : $"共 {card.EpisodeCount} 集" :
                card.Duration is { TotalMinutes: >= 1 } duration ? english ? $"{(int)duration.TotalMinutes} min" : $"{(int)duration.TotalMinutes} 分钟" : null,
            card.GenreLabel,
        }.Where(value => !string.IsNullOrWhiteSpace(value)));
        if (metadata.Length > 0 || (_preferences.ShowRatings && card.Rating is > 0))
        {
            var facts = new TextBlock { FontSize = 15, TextWrapping = TextWrapping.Wrap, MaxLines = 2,
                TextTrimming = TextTrimming.CharacterEllipsis, Margin = new Thickness(1, 9, 0, 0) };
            if (!_access.HighContrast) facts.Foreground = HeroSecondaryBrush;
            if (_preferences.ShowRatings && card.Rating is > 0)
            {
                var rating = new Microsoft.UI.Xaml.Documents.Run { Text = $"★ {card.Rating:0.0}" };
                if (!_access.HighContrast) rating.Foreground = HeroRatingBrush;
                facts.Inlines.Add(rating);
                if (metadata.Length != 0)
                    facts.Inlines.Add(new Microsoft.UI.Xaml.Documents.Run { Text = "    " });
            }
            if (metadata.Length != 0) facts.Inlines.Add(new Microsoft.UI.Xaml.Documents.Run { Text = metadata });
            text.Children.Add(facts);
            if (card.GenreLabel is { Length: > 0 } genres)
                AddGenreReader(text, facts, genres, english, token);
        }
        targetCaption = Label("", 12);
        targetCaption.Margin = new Thickness(1, 7, 0, 0);
        targetCaption.Visibility = Visibility.Collapsed;
        if (!_access.HighContrast) targetCaption.Foreground = HeroSecondaryBrush;
        AutomationProperties.SetAutomationId(targetCaption, "CinemaDetailTargetCaption");
        text.Children.Add(targetCaption);

        bool hasBackdrop = card.Backdrop is not null;
        void Size(double width)
        {
            var compact = width < 690;
            var fullBleed = hasBackdrop && !_access.HighContrast && !compact && _ui.TextScaleFactor <= 1.25;
            var height = Root.ActualHeight;
            var spacious = fullBleed && height >= 740;
            var top = spacious ? Math.Clamp(height * .063, 40, 70) : hasBackdrop ? 22 : compact ? 13 : 19;
            var lowerInset = spacious ? Math.Clamp(height * .035, 16, 40) : 0;
            intro.Margin = new Thickness(0, top, 0, lowerInset);
            title.FontSize = spacious ? Math.Clamp(width * .057, 50, 64) : compact ? 36 : hasBackdrop ? 48 : 43;
            text.MaxWidth = Math.Min(width, hasBackdrop ? compact ? 374 : Math.Clamp(width * .49, 468, 610) : 548);
            FitSceneTitle(title, card.Title, text.MaxWidth, _ui.TextScaleFactor);
            if (metadataStatus is not null)
                metadataStatus.MaxWidth = Math.Max(0, text.MaxWidth - metadataStatus.Margin.Left - metadataStatus.Margin.Right);
            Scene.Height = hasBackdrop ? Math.Clamp(height * .63, 360, 620) : 330;
            UpdateDetailShelf();
            // Keep the title and commands at their natural positions. Only the first
            // shelf below them waits for the full-width photograph to fade out.
            intro.MinHeight = hasBackdrop && !_access.HighContrast
                ? Math.Max(0, Scene.Height * DetailShelfStart - CaptionContent.Height -
                    Sections.Padding.Top - top - lowerInset - Sections.Spacing)
                : 0;
        }
        Size(ContentWidth);
        _measure.Add(Size);
        return intro;
    }

    private StackPanel BuildDetailSynopsis(string overview, CinemaItemRef item)
    {
        var section = new StackPanel { Spacing = 8, Margin = new Thickness(0, 0, 0, 6) };
        AutomationProperties.SetAutomationId(section, "CinemaSynopsisSection");
        bool english = Localization.IsEnglish;
        var heading = Label(english ? "Synopsis" : "剧情简介", 20, true);
        AutomationProperties.SetHeadingLevel(heading, AutomationHeadingLevel.Level2);
        AutomationProperties.SetAutomationId(heading, "CinemaSynopsisHeading");
        var synopsis = new DetailSynopsis(overview, english, _expandedSynopsis == item,
            expanded => _expandedSynopsis = expanded ? item : null);
        section.Children.Add(heading);
        section.Children.Add(synopsis);
        void Update(double _)
        {
            if (_access.HighContrast) heading.ClearValue(TextBlock.ForegroundProperty);
            else heading.Foreground = HeroTitleBrush;
            synopsis.UpdateTypography(_ui.TextScaleFactor, _access.HighContrast);
        }
        Update(ContentWidth);
        _measure.Add(Update);
        return section;
    }

    private Button DetailAction(string text, Action action, string? icon = null, bool playbackPrimary = false, string? fullName = null)
    {
        var button = Command(text, action, icon, playbackPrimary);
        StyleDetailAction(button, playbackPrimary);
        if (fullName is not null) Hint(button, fullName);
        if (playbackPrimary)
            AutomationProperties.SetAutomationId(button, "CinemaDetailPrimary");
        if (playbackPrimary && icon == "play" && button.Content is StackPanel content && content.Children.Count > 0)
        {
            // Match the rendered icon's optical center to the Chinese command,
            // not the bounding box of the original outlined play asset.
            var play = new Microsoft.UI.Xaml.Shapes.Path
            {
                Data = new PathGeometry { Figures =
                {
                    new PathFigure { StartPoint = new Windows.Foundation.Point(1, 0), IsClosed = true, Segments =
                    {
                        new LineSegment { Point = new Windows.Foundation.Point(11, 6) },
                        new LineSegment { Point = new Windows.Foundation.Point(1, 12) },
                    } },
                } },
                Stretch = Stretch.Uniform, Width = 13, Height = 14, VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(0, 1, 0, 0), IsHitTestVisible = false,
            };
            Microsoft.UI.Xaml.Data.Binding PlaybackForeground() =>
                new() { Source = button, Path = new PropertyPath(nameof(Control.Foreground)) };
            play.SetBinding(Microsoft.UI.Xaml.Shapes.Shape.FillProperty, PlaybackForeground());
            AutomationProperties.SetAccessibilityView(play, AccessibilityView.Raw);
            content.Children[0] = play;
            // Keep both the glyph and label on the same theme pair, including high contrast.
            if (content.Children[content.Children.Count - 1] is TextBlock label)
                label.SetBinding(TextBlock.ForegroundProperty, PlaybackForeground());
        }
        return button;
    }

    private void StyleDetailAction(Button button, bool playback = false)
    {
        button.Style = (Style)Root.Resources[playback ? "CinemaDetailPlaybackButtonStyle" : "CinemaDetailActionButtonStyle"];
        button.MinHeight = 40;
        button.CornerRadius = new CornerRadius(8);
        button.Padding = new Thickness(12, 0, 12, 0);
        // Command normally writes a local primary fill. The detail resource is
        // theme-aware and must have precedence, including high contrast.
        if (playback)
        {
            button.ClearValue(Control.BackgroundProperty);
            button.ClearValue(Control.ForegroundProperty);
            button.MinWidth = 148;
            PaneMotion.AttachTactilePress(button, 0.976f);
        }
    }

    private sealed class DetailCoverPanel : Panel
    {
        private readonly FrameworkElement _content;
        private readonly Image _cover;
        private readonly Func<bool> _allowCover;

        internal DetailCoverPanel(FrameworkElement content, Image cover, Func<bool> allowCover)
        {
            _content = content;
            _cover = cover;
            _allowCover = allowCover;
            UseLayoutRounding = true;
            Children.Add(cover);
            Children.Add(content);
        }

        protected override Windows.Foundation.Size MeasureOverride(Windows.Foundation.Size availableSize)
        {
            _content.Measure(availableSize);
            var bounds = PlaceDetailCover(availableSize.Width, _content.DesiredSize.Width, _content.DesiredSize.Height, _allowCover());
            _cover.Measure(new Windows.Foundation.Size(bounds.Width, bounds.Height));
            return _content.DesiredSize;
        }

        protected override Windows.Foundation.Size ArrangeOverride(Windows.Foundation.Size finalSize)
        {
            // Use no more width than was already available to the complete text/command block.
            // The right-hand art never participates in its measure, even when it decodes.
            var bounds = PlaceDetailCover(finalSize.Width, _content.DesiredSize.Width,
                Math.Min(finalSize.Height, _content.DesiredSize.Height), _allowCover());
            _cover.Arrange(bounds);
            _content.Arrange(new Windows.Foundation.Rect(0, 0, finalSize.Width, finalSize.Height));
            return finalSize;
        }
    }

    private static Windows.Foundation.Rect PlaceDetailCover(double width, double readingWidth, double introHeight, bool enabled)
    {
        const double gap = 28, minimumCoverWidth = 92, maximumCoverWidth = 132;
        if (!enabled || !double.IsFinite(width) || width < 760 ||
            !double.IsFinite(readingWidth) || !double.IsFinite(introHeight)) return new(0, 0, 0, 0);
        // Keep the art outside the entire left reading/action block. Reserve at
        // least the widest text measure even while the title or metadata is short.
        double rightField = Math.Max(readingWidth, 548) + gap;
        double available = width - rightField;
        double coverWidth = Math.Floor(Math.Min(maximumCoverWidth, Math.Min(available, (introHeight - 8) * 2 / 3)));
        if (coverWidth < minimumCoverWidth) return new(0, 0, 0, 0);
        double coverHeight = coverWidth * 1.5;
        return new(rightField + (available - coverWidth) / 2, Math.Min(12, (introHeight - coverHeight) / 2),
            coverWidth, coverHeight);
    }

    // This panel is local to the detail header. A width that fits never changes
    // the display order, and reflow never recreates a focused native control.
    private sealed class DetailActionFlow : Panel
    {
        private const double Gap = 8;
        internal bool KeepLeadingActionSeparateWhenNeeded { get; init; }

        protected override Windows.Foundation.Size MeasureOverride(Windows.Foundation.Size availableSize)
        {
            var limit = new Windows.Foundation.Size(availableSize.Width, double.PositiveInfinity);
            foreach (var child in Children) child.Measure(limit);
            return ArrangeRows(availableSize.Width, arrange: false);
        }

        protected override Windows.Foundation.Size ArrangeOverride(Windows.Foundation.Size finalSize)
        {
            ArrangeRows(finalSize.Width, arrange: true);
            return finalSize;
        }

        private Windows.Foundation.Size ArrangeRows(double width, bool arrange)
        {
            double y = 0, x = 0, height = 0, requiredWidth = 0;
            var row = new List<UIElement>(4);
            var visible = Children.Where(child => child.Visibility == Visibility.Visible &&
                child.DesiredSize.Width > 0 && child.DesiredSize.Height > 0).ToArray();
            bool keepPrimaryOnItsOwnRow = KeepLeadingActionSeparateWhenNeeded && visible.Length > 1 &&
                visible.Sum(child => child.DesiredSize.Width) + Gap * (visible.Length - 1) > width + .01;
            for (var index = 0; index < visible.Length; index++)
            {
                var child = visible[index];
                double next = child.DesiredSize.Width;
                if (row.Count != 0 && (keepPrimaryOnItsOwnRow && index == 1 || x + Gap + next > width + .01))
                    FinishRow();
                if (row.Count != 0) x += Gap;
                x += next;
                height = Math.Max(height, child.DesiredSize.Height);
                row.Add(child);
            }
            if (row.Count != 0) FinishRow();
            return new Windows.Foundation.Size(requiredWidth, Math.Max(0, y - Gap));

            void FinishRow()
            {
                if (arrange)
                {
                    double left = 0;
                    foreach (var child in row)
                    {
                        double childWidth = child.DesiredSize.Width;
                        child.Arrange(new Windows.Foundation.Rect(left, y, childWidth, height));
                        left += childWidth + Gap;
                    }
                }
                requiredWidth = Math.Max(requiredWidth, x);
                y += height + Gap;
                x = height = 0;
                row.Clear();
            }
        }
    }


    private void AddGenreReader(StackPanel column, TextBlock facts, string genres, bool english, CancellationToken token)
    {
        var caption = english ? "Genres" : "影片分类";
        var button = new Button
        {
            Content = caption, Style = (Style)Root.Resources["CinemaDetailSynopsisLinkButtonStyle"],
            HorizontalAlignment = HorizontalAlignment.Left, Visibility = Visibility.Collapsed,
            MinHeight = 32, Padding = new Thickness(6, 0, 6, 1),
        };
        AutomationProperties.SetAutomationId(button, "CinemaReadGenres");
        Hint(button, english ? "Read all genres" : "查看完整影片分类");
        // A separate vertical sibling adds no width to the facts line. Its visibility
        // must not create the very overflow that causes it to appear.
        column.Children.Add(button);
        bool reading = false;
        void UpdateVisibility()
        {
            if (token.IsCancellationRequested) return;
            var visibility = facts.IsTextTrimmed || reading || button.FocusState != FocusState.Unfocused
                ? Visibility.Visible : Visibility.Collapsed;
            if (button.Visibility != visibility) button.Visibility = visibility;
        }
        facts.IsTextTrimmedChanged += (_, _) => UpdateVisibility();
        button.Loaded += (_, _) => UpdateVisibility();
        button.LostFocus += (_, _) => UpdateVisibility();
        button.Click += async (_, _) =>
        {
            if (reading || _closed || token.IsCancellationRequested || !button.IsLoaded ||
                !button.IsEnabled || button.XamlRoot is not { } root) return;
            reading = true;
            bool completed = false;
            var restore = button.FocusState == FocusState.Pointer ? FocusState.Programmatic : FocusState.Keyboard;
            try
            {
                await ReadDetailTextAsync(caption, genres,
                    english ? "Full genre list" : "完整影片分类", "CinemaGenres", english, token);
                completed = true;
            }
            catch (OperationCanceledException) when (token.IsCancellationRequested) { }
            catch (System.Runtime.InteropServices.COMException)
            {
                if (!_closed && !token.IsCancellationRequested)
                    Warn(english ? "Close the open dialog to read the genres." : "请先关闭当前弹窗，再查看影片分类。");
            }
            finally
            {
                reading = false;
                if (!_closed && !token.IsCancellationRequested && button.IsLoaded && button.IsEnabled &&
                    button.Visibility == Visibility.Visible && ReferenceEquals(button.XamlRoot, root) &&
                    ReferenceEquals(Root.XamlRoot, root))
                {
                    if (completed) button.Focus(restore);
                    UpdateVisibility();
                }
            }
        };
    }

    private async Task ReadDetailTextAsync(string caption, string body,
        string readerName, string automationPrefix, bool english, CancellationToken token)
    {
        var text = Label(body, 15, lines: 0);
        text.TextTrimming = TextTrimming.None;
        text.IsTextSelectionEnabled = true;
        AutomationProperties.SetAutomationId(text, automationPrefix + "Text");
        var content = new StackPanel { Spacing = 14, Padding = new Thickness(0, 0, 12, 2) };
        content.Children.Add(text);
        var scroll = new ScrollViewer
        {
            Content = content, IsTabStop = true, HorizontalScrollMode = ScrollMode.Disabled,
            HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled, VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
        };
        AutomationProperties.SetAutomationId(scroll, automationPrefix + "Scroll");
        AutomationProperties.SetName(scroll, readerName);

        void Size()
        {
            scroll.Width = Math.Clamp(Root.ActualWidth - 96, 180, 460);
            scroll.MaxHeight = DialogOrdering.ContentMaxHeight(Root, 400, reserved: 220, minimum: 110);
        }
        void Resize(object sender, SizeChangedEventArgs args) => Size();
        Size();
        var dialog = new ContentDialog
        {
            XamlRoot = Root.XamlRoot, Title = caption, RequestedTheme = ElementTheme.Dark,
            Content = scroll, CloseButtonText = english ? "Close" : "关闭",
        };
        DialogOrdering.FocusCloseButton(dialog);
        Root.SizeChanged += Resize;
        try { await dialog.ShowAsync().AsTask(token); }
        finally { Root.SizeChanged -= Resize; }
    }

    private async Task BuildSeasonSectionAsync(CinemaDetail detail, CinemaCard selection, Panel playback, TextBlock targetCaption, bool showCredits, CancellationToken token)
    {
        const int previewCount = 12;
        var card = detail.Card;
        var current = detail.Seasons.FirstOrDefault(s => s.Id == _page.Season) ??
            detail.SeriesDetailCheckpointSeason ??
            detail.Seasons.FirstOrDefault(s => s.Number == (card.SeasonNumber ?? selection.SeasonNumber)) ?? detail.Seasons[0];
        var panel = new StackPanel { Spacing = 9, Margin = new Thickness(0, 7, 0, 0) };
        AutomationProperties.SetAutomationId(panel, "CinemaSeasonSection");
        var toolbar = new Grid { ColumnSpacing = 10, RowSpacing = 8 };
        AutomationProperties.SetAutomationId(toolbar, "CinemaEpisodeToolbar");
        toolbar.ColumnDefinitions.Add(new ColumnDefinition());
        toolbar.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        toolbar.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        toolbar.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        panel.Children.Add(toolbar);

        bool english = Localization.IsEnglish;
        var left = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 10, VerticalAlignment = VerticalAlignment.Center };
        toolbar.Children.Add(left);
        var heading = Label(english ? "Episodes" : "剧集", 20, true);
        if (!_access.HighContrast) heading.Foreground = HeroTitleBrush;
        AutomationProperties.SetHeadingLevel(heading, AutomationHeadingLevel.Level2);
        left.Children.Add(heading);
        var seasons = (ComboBox)((DataTemplate)Root.Resources["CinemaDetailSeasonChooser"]).LoadContent();
        AutomationProperties.SetAutomationId(seasons, "CinemaSeasonSelector");
        Hint(seasons, english ? "Choose season" : "选择季");
        foreach (var season in detail.Seasons) seasons.Items.Add(season.Label);
        seasons.SelectedIndex = detail.Seasons.ToList().IndexOf(current);
        left.Children.Add(seasons);
        var count = Label("", 12);
        if (!_access.HighContrast) count.Foreground = HeroSecondaryBrush;
        left.Children.Add(count);

        var commands = new DetailActionFlow { HorizontalAlignment = HorizontalAlignment.Right,
            VerticalAlignment = VerticalAlignment.Center };
        toolbar.Children.Add(commands);
        var (graphic, graphicMark) = Mode("CinemaGraphicEpisodeMode", english ? "Artwork episode view" : "图文选集", english ? "Artwork" : "图文");
        var (numeric, numericMark) = Mode("CinemaNumericEpisodeMode", english ? "Numbered episode view" : "编号选集", english ? "Numbers" : "编号");
        var layout = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 4, VerticalAlignment = VerticalAlignment.Center };
        layout.Children.Add(graphic);
        layout.Children.Add(numeric);
        var segment = new Border { Child = layout, Style = (Style)Root.Resources["CinemaDetailSegmentStyle"],
            VerticalAlignment = VerticalAlignment.Center };
        var downloads = new ContentControl();
        commands.Children.Add(downloads);
        commands.Children.Add(segment);
        var content = new StackPanel { Spacing = 8 };
        panel.Children.Add(content);
        Sections.Children.Add(panel);
        List<CinemaCard>? episodes = null;
        CancellationTokenSource? load = null;
        CinemaEpisodeSequence? queue = null;
        CinemaCard? lastWatchedEpisode = null;
        CancellationToken episodeToken = token;
        int shown = previewCount;
        int artworkCount = previewCount;
        bool showingNumbers = false;
        var grid = new Grid { ColumnSpacing = 12, RowSpacing = 14 };
        bool expanded = false;
        Button? more = null;
        AutomationProperties.SetAutomationId(grid, "CinemaEpisodeGrid");
        double width = ContentWidth;
        bool syncingMode = false;
        bool noEpisodeArtwork = false;
        bool? compactCards = null;
        var episodePresentations = new List<Action<bool>>();
        var titleCells = new HashSet<FrameworkElement>();

        var locateResume = new Button
        {
            Style = (Style)Root.Resources["CinemaDetailTextButtonStyle"],
            MinHeight = 30, Padding = new Thickness(6, 0, 6, 0), Visibility = Visibility.Collapsed,
            Content = english ? "Find last watched" : "定位上次观看",
        };
        AutomationProperties.SetAutomationId(locateResume, "CinemaLocateResume");
        Hint(locateResume, english ? "Find last watched" : "定位上次观看");

        var seeAll = new Button
        {
            Style = (Style)Root.Resources["CinemaDetailTextButtonStyle"],
            MinHeight = 30, Padding = new Thickness(6, 0, 6, 0), HorizontalAlignment = HorizontalAlignment.Right,
            VerticalAlignment = VerticalAlignment.Center, Visibility = Visibility.Collapsed,
        };
        commands.Children.Insert(0, seeAll);
        commands.Children.Insert(0, locateResume);
        AutomationProperties.SetAutomationId(seeAll, "CinemaAllEpisodes");
        seeAll.Click += (_, _) =>
        {
            if (token.IsCancellationRequested) return;
            expanded = !expanded;
            Layout(width);
        };

        locateResume.Click += (_, _) =>
        {
            if (token.IsCancellationRequested || lastWatchedEpisode is null || episodes is null) return;
            int index = episodes.IndexOf(lastWatchedEpisode);
            if (index < 0) return;
            expanded = true;
            if (index >= grid.Children.Count)
            {
                shown = Math.Min(episodes.Count, Math.Max(shown, index + 1));
                ShowEpisodes();
            }
            else Layout(width);
            if (index >= grid.Children.Count || grid.Children[index] is not Control target) return;
            target.Focus(FocusState.Keyboard);
            target.StartBringIntoView();
        };

        (ToggleButton Button, FrameworkElement Mark) Mode(string id, string hint, string caption)
        {
            var item = (ToggleButton)((DataTemplate)Root.Resources["CinemaEpisodeModeButton"]).LoadContent();
            var selected = new FontIcon { Glyph = "\uE73E", FontSize = 10, MinWidth = 10, Opacity = 0 };
            var label = Label(caption, 13);
            label.HorizontalAlignment = HorizontalAlignment.Center;
            var face = new Grid { ColumnSpacing = 3 };
            face.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(10) });
            face.ColumnDefinitions.Add(new ColumnDefinition());
            face.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(10) });
            face.Children.Add(selected);
            Grid.SetColumn(label, 1);
            face.Children.Add(label);
            item.Content = face;
            item.IsEnabled = false;
            AutomationProperties.SetAccessibilityView(selected, AccessibilityView.Raw);
            AutomationProperties.SetAutomationId(item, id);
            Hint(item, hint);
            return (item, selected);
        }

        void Layout(double actualWidth)
        {
            width = actualWidth;
            bool tight = actualWidth < (english ? 730 : 620) * _ui.TextScaleFactor || _ui.TextScaleFactor > 1.35;
            var numberMode = _preferences.Numbers;
            var textFirst = !numberMode && noEpisodeArtwork;
            if (compactCards != textFirst)
            {
                compactCards = textFirst;
                foreach (var present in episodePresentations) present(textFirst);
            }
            grid.RowSpacing = textFirst || numberMode ? 8 : 14;
            grid.ColumnSpacing = numberMode ? 8 : 12;
            var rowWidth = numberMode ? 62d : textFirst ? 244d : 182d;
            int columns = Math.Max(1, (int)Math.Floor((actualWidth + grid.ColumnSpacing) / (rowWidth + grid.ColumnSpacing)));
            if (!numberMode)
            {
                if (actualWidth >= 460) columns = Math.Max(2, columns);
                columns = Math.Min(columns, 4);
            }
            // Series with credits get a focused first row; all others can show
            // two rows before the explicit disclosure. No items are re-created.
            int preview = columns * (showCredits ? 1 : 2);
            int total = episodes?.Count ?? 0;
            // A compact overview may never claim recent history while hiding the
            // corresponding control before a long empty-cast section. Keep the
            // prior row in natural order. Later resume points use a named route.
            int lastIndex = !numberMode && lastWatchedEpisode is not null
                ? episodes?.IndexOf(lastWatchedEpisode) ?? -1 : -1;
            if (textFirst && lastIndex >= preview && lastIndex < 2 * columns) preview = 2 * columns;
            bool collapsible = !numberMode && total > preview;
            bool showingAll = expanded || !collapsible;
            var visibleRows = showingAll ? grid.Children.Count : Math.Min(grid.Children.Count, preview);
            // Resizing may reduce the overview from four cards to two. Never
            // hide the focused control due to a breakpoint.
            if (visibleRows < grid.Children.Count && FocusManager.GetFocusedElement(Root.XamlRoot) is DependencyObject focused)
            {
                for (var node = focused; node is not null && !ReferenceEquals(node, grid); node = VisualTreeHelper.GetParent(node))
                {
                    if (node is UIElement element && grid.Children.IndexOf(element) >= visibleRows)
                    {
                        expanded = true;
                        showingAll = true;
                        visibleRows = grid.Children.Count;
                        break;
                    }
                }
            }
            // A focus-preserving expansion must publish the same toolbar state
            // as a manual expansion, including the location shortcut and row.
            seeAll.Visibility = collapsible ? Visibility.Visible : Visibility.Collapsed;
            bool showLocation = collapsible && !expanded && lastIndex >= preview;
            locateResume.Visibility = showLocation ? Visibility.Visible : Visibility.Collapsed;
            // Put disclosure on the same visual line when the tools really fit. Retain
            // tree/Tab order (selector, disclosure, download, view) when they wrap.
            bool toolsOnSecondLine = tight || showLocation && actualWidth < (english ? 880 : 740) * _ui.TextScaleFactor;
            Grid.SetRow(commands, toolsOnSecondLine ? 1 : 0);
            Grid.SetColumn(commands, toolsOnSecondLine ? 0 : 1);
            commands.HorizontalAlignment = toolsOnSecondLine ? HorizontalAlignment.Left : HorizontalAlignment.Right;
            SetDisclosure(seeAll, expanded, total);
            if (more is not null) more.Visibility = showingAll ? Visibility.Visible : Visibility.Collapsed;
            grid.ColumnDefinitions.Clear();
            grid.RowDefinitions.Clear();
            for (var index = 0; index < columns; index++)
                grid.ColumnDefinitions.Add(new ColumnDefinition());
            var nextColumn = 0;
            var nextRow = 0;
            for (var index = 0; index < grid.Children.Count; index++)
            {
                var item = (FrameworkElement)grid.Children[index];
                item.Visibility = index < visibleRows ? Visibility.Visible : Visibility.Collapsed;
                if (index >= visibleRows) continue;
                // Specials without episode numbers need a readable title. Keep
                // numeric cells, ordered keyboard traversal and playback IDs intact.
                int span = numberMode && titleCells.Contains(item) ? Math.Min(3, columns) : 1;
                if (nextColumn + span > columns) { nextRow++; nextColumn = 0; }
                if (nextColumn == 0) grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
                Grid.SetColumnSpan(item, span);
                Grid.SetColumn(item, nextColumn);
                Grid.SetRow(item, nextRow);
                nextColumn += span;
            }
        }

        void ShowEpisodes() => PublishEpisodes(null);

        void PublishEpisodes(Button? retainedMore)
        {
            SyncMode();
            if (episodes is null || queue is null || episodeToken.IsCancellationRequested) return;
            // A short season of text buttons fits in the space of a single
            // artwork row. Avoid an extra full-width paging action for its tail.
            if (showingNumbers != _preferences.Numbers)
            {
                showingNumbers = _preferences.Numbers;
                if (showingNumbers)
                {
                    artworkCount = shown;
                    shown = Math.Max(shown, Math.Min(36, episodes.Count));
                }
                else shown = artworkCount;
            }
            var activeQueue = queue;
            var activeToken = episodeToken;
            var activeSeason = current;
            if (retainedMore is null)
            {
                grid.Children.Clear();
                episodePresentations.Clear();
                titleCells.Clear();
                if (more is not null) content.Children.Remove(more);
                more = null;
            }
            compactCards = null;
            // A keyboard paging click keeps the old items and footer attached until
            // focus has a local destination, even before the new items can take focus.
            foreach (var episode in episodes.Skip(grid.Children.Count).Take(shown - grid.Children.Count))
            {
                bool resume = ReferenceEquals(episode, lastWatchedEpisode);
                if (!_preferences.Numbers)
                {
                    var tile = Tile(episode, true, activeToken, activeQueue, resume);
                    AttachEpisodeDownload(tile, episode, activeSeason, activeToken);
                    AutomationProperties.SetItemStatus(tile, EpisodeStatus(episode, resume));
                    if (noEpisodeArtwork)
                    {
                        var standard = tile.Content;
                        var text = BuildTextEpisode(episode, resume);
                        var normalAlignment = tile.VerticalAlignment;
                        var normalContentAlignment = tile.VerticalContentAlignment;
                        episodePresentations.Add(useText =>
                        {
                            tile.Content = useText ? text : standard;
                            tile.VerticalAlignment = useText ? VerticalAlignment.Stretch : normalAlignment;
                            tile.VerticalContentAlignment = useText ? VerticalAlignment.Stretch : normalContentAlignment;
                        });
                    }
                    grid.Children.Add(tile);
                    continue;
                }

                var label = episode.EpisodeNumber?.ToString(CultureInfo.CurrentCulture) ?? episode.Title;
                var number = Command(label, () => _ = PlayCardAsync(episode, activeToken, queue: activeQueue));
                number.Style = (Style)Root.Resources["CinemaDetailNumberButtonStyle"];
                number.IsEnabled = episode.CanPlay;
                number.Padding = new Thickness(8, 0, 8, 0);
                number.MinHeight = 38;
                number.Height = double.NaN;
                var name = episode.UsesEpisodeOrdinalTitle ? EpisodeDisplayOrdinal(episode, english) :
                    episode.EpisodeNumber is { } episodeNumber
                        ? english ? $"Episode {episodeNumber} · {episode.Title}" : $"第 {episodeNumber} 集 · {episode.Title}"
                        : episode.Title;
                Hint(number, name);
                var status = EpisodeStatus(episode, resume);
                AutomationProperties.SetItemStatus(number, status);
                if (resume) ToolTipService.SetToolTip(number, name + " · " + status);
                var numberLabel = Label(label, 14, resume);
                bool special = episode.EpisodeNumber is null;
                if (special)
                {
                    titleCells.Add(number);
                    numberLabel.MaxLines = 2;
                    number.Padding = new Thickness(10, 6, 10, 6);
                }
                numberLabel.TextAlignment = special ? TextAlignment.Left : TextAlignment.Center;
                var numberBody = new Grid { ColumnSpacing = resume ? 4 : 0, HorizontalAlignment = special ? HorizontalAlignment.Stretch : HorizontalAlignment.Center };
                if (resume)
                {
                    var mark = new LucideIcon { IconName = "clock", Width = 12, Height = 12, VerticalAlignment = VerticalAlignment.Center };
                    // A clock is distinct from the mode's check mark. The spoken status above is explicit.
                    AutomationProperties.SetAccessibilityView(mark, AccessibilityView.Raw);
                    numberBody.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                    numberBody.ColumnDefinitions.Add(new ColumnDefinition());
                    numberBody.Children.Add(mark);
                    Grid.SetColumn(numberLabel, 1);
                    if (!_access.HighContrast)
                    {
                        number.Background = CinemaNavSelectedSurface;
                        number.BorderBrush = CinemaNavSelectedStroke;
                        number.BorderThickness = new Thickness(1);
                    }
                }
                numberBody.Children.Add(numberLabel);
                number.HorizontalContentAlignment = HorizontalAlignment.Stretch;
                number.Content = numberBody;
                AttachEpisodeDownload(number, episode, activeSeason, activeToken);
                grid.Children.Add(number);
            }
            if (episodes.Count > shown && more is null)
            {
                Button? nextPage = null;
                nextPage = DetailAction(english ? "More episodes" : "显示更多剧集", () => LoadMoreEpisodes(nextPage!));
                more = nextPage;
                content.Children.Add(nextPage);
            }
            Layout(width);
        }

        void AttachEpisodeDownload(Button origin, CinemaCard episode, CinemaSeason season, CancellationToken activeToken)
        {
            if (!CanDownload || !origin.IsEnabled) return;
            bool Current() => !_closed && !activeToken.IsCancellationRequested && CanDownload && CanVisit(_page) &&
                _scope == episode.Ref.Scope && _page.Card?.Ref == selection.Ref && _page.Season == season.Id &&
                origin.IsLoaded && origin.XamlRoot == Root.XamlRoot && origin.Visibility == Visibility.Visible &&
                grid.Children.Contains(origin);
            var menu = new MenuFlyout();
            var download = new MenuFlyoutItem
            {
                Text = episode.EpisodeNumber is > 0
                    ? english ? $"Download episode {episode.EpisodeNumber}" : $"下载第 {episode.EpisodeNumber} 集"
                    : english ? "Download episode" : "下载本集",
                Icon = LucideIcon.Action("download-simple"),
            };
            var heading = EpisodeDownloadActionName($"{card.Title} · {season.Label}", episode, english);
            AutomationProperties.SetName(download, download.Text + " · " + heading);
            AutomationProperties.SetAutomationId(download, "CinemaEpisodeDownload");
            menu.Items.Add(download);
            bool requested = false;
            menu.Opening += (_, _) =>
            {
                requested = false;
                download.IsEnabled = Current() && !_choosingDownload;
                if (download.IsEnabled) _openCardMenu = menu;
            };
            download.Click += (_, _) => requested = Current();
            // Let the native context menu restore focus before opening a modal picker.
            menu.Closed += (_, _) =>
            {
                if (ReferenceEquals(_openCardMenu, menu)) _openCardMenu = null;
                if (requested && Current()) _ = ChooseDownloadAsync(episode, null, activeToken, episodeHeading: heading);
                requested = false;
            };
            origin.Unloaded += (_, _) =>
            {
                requested = false;
                if (ReferenceEquals(_openCardMenu, menu)) menu.Hide();
            };
            origin.ContextFlyout = menu;
        }

        void LoadMoreEpisodes(Button origin)
        {
            if (_closed || token.IsCancellationRequested || episodeToken.IsCancellationRequested ||
                !ReferenceEquals(more, origin) || episodes is null || shown >= episodes.Count) return;
            var root = origin.XamlRoot;
            bool OwnsFocus() => root is not null && ReferenceEquals(Root.XamlRoot, root) &&
                ReferenceEquals(FocusManager.GetFocusedElement(root), origin);
            bool keyboard = origin.FocusState == FocusState.Keyboard && OwnsFocus();
            bool pointer = origin.FocusState == FocusState.Pointer && OwnsFocus();
            int firstNew = shown;
            shown += previewCount;
            PublishEpisodes(keyboard ? origin : null);

            if (!keyboard)
            {
                // Retain the existing pointer handoff, but not for an unfocused invocation.
                if (pointer && firstNew < grid.Children.Count && grid.Children[firstNew] is Control next)
                    next.Focus(FocusState.Keyboard);
                return;
            }

            bool TryFocus(UIElement item) => !_closed && !token.IsCancellationRequested &&
                !episodeToken.IsCancellationRequested && OwnsFocus() &&
                item is Control { IsEnabled: true, Visibility: Visibility.Visible, IsTabStop: true } target &&
                ReferenceEquals(target.XamlRoot, root) && target.Focus(FocusState.Keyboard);

            try
            {
                for (int index = firstNew; index < grid.Children.Count; index++)
                    if (TryFocus(grid.Children[index])) return;
                // An intermediate page still has the same focused More button. On the
                // last page it is about to go away; fall back within this episode section.
                if (shown < episodes.Count) return;
                for (int index = firstNew - 1; index >= 0; index--)
                    if (TryFocus(grid.Children[index])) return;
                TryFocus(_preferences.Numbers ? numeric : graphic);
            }
            finally
            {
                if (shown >= episodes.Count && ReferenceEquals(more, origin))
                {
                    more = null;
                    content.Children.Remove(origin);
                }
            }
        }

        void SetDisclosure(Button button, bool open, int total)
        {
            string caption = open
                ? english ? "Show fewer episodes" : "收起剧集"
                : english ? $"All {total} episodes" : $"全部剧集 · {total}";
            if (!Equals(button.Content, caption)) button.Content = caption;
            Hint(button, caption);
            AutomationProperties.SetItemStatus(button, open ? english ? "Expanded" : "已展开" : english ? "Collapsed" : "已收起");
        }

        string EpisodeStatus(CinemaCard episode, bool resume)
        {
            if (!episode.CanPlay) return english ? "No available source" : "暂无可用片源";
            if (resume) return EpisodeResumeText;
            return episode.Progress is 1 ? (english ? "Watched" : "已看完") : "";
        }

        void RetireSeason()
        {
            var prior = load;
            load = null;
            if (prior is null) return;
            try { prior.Cancel(); }
            finally { prior.Dispose(); }
        }

        async Task ReadSeasonAsync(CinemaSeason season)
        {
            RetireSeason();
            var request = CancellationTokenSource.CreateLinkedTokenSource(token);
            load = request;
            var selectedToken = request.Token;
            _page = _page with { Season = season.Id, Offset = Scroll.VerticalOffset };
            current = season;
            playback.Children.Clear();
            expanded = false;
            more = null;
            seeAll.Visibility = locateResume.Visibility = Visibility.Collapsed;
            targetCaption.Visibility = Visibility.Collapsed;
            downloads.Content = null;
            content.Children.Clear();
            grid.Children.Clear();
            episodes = null;
            queue = null;
            lastWatchedEpisode = null;
            episodePresentations.Clear();
            titleCells.Clear();
            compactCards = null;
            noEpisodeArtwork = false;
            count.Text = "";
            graphic.IsEnabled = numeric.IsEnabled = false;
            IReadOnlyList<CinemaCard>? cachedSeason = null;
            if (_pageCache.TryGetDetail(_scope, card.Ref, out var cachedDetailForSeason) &&
                cachedDetailForSeason.Seasons.TryGetValue(season.Id, out var seasonHit))
            {
                cachedSeason = seasonHit;
            }
            if (cachedSeason is not null)
            {
                ApplySeasonEpisodes(cachedSeason);
                _ = FetchSeasonAsync(cachedSeason);
                return;
            }
            content.Children.Add(Label("正在读取本季剧集…", 14, muted: true));
            await FetchSeasonAsync(null);

            async Task FetchSeasonAsync(IReadOnlyList<CinemaCard>? cached)
            {
                try
                {
                    var pageItems = new List<CinemaCard>();
                    var seen = new HashSet<string>(StringComparer.Ordinal);
                    string? cursor = null;
                    do
                    {
                        var data = await _service.GetEpisodesAsync(season, cursor, selectedToken);
                        selectedToken.ThrowIfCancellationRequested();
                        pageItems.AddRange(data.Items.Where(entry => entry.Ref.Scope == card.Ref.Scope));
                        cursor = data.NextCursor;
                    } while (cursor != null && seen.Add(cursor));
                    if (!CanPublish()) return;
                    _pageCache.SetSeasonEpisodes(_scope, card.Ref, season.Id, pageItems);
                    if (cached is not null && CinemaPageCache.AreCardsEquivalent(cached, pageItems))
                        return;
                    var offset = cached is not null ? Scroll.VerticalOffset : 0;
                    ApplySeasonEpisodes(pageItems);
                    if (cached is not null && offset > 0)
                        DispatcherQueue.TryEnqueue(() =>
                        {
                            if (!selectedToken.IsCancellationRequested && CanPublish())
                                Scroll.ChangeView(null, offset, null, true);
                        });
                }
                catch (OperationCanceledException) when (selectedToken.IsCancellationRequested) { }
                catch (Exception error)
                {
                    if (!CanPublish()) return;
                    if (cached is not null) return;
                    content.Children.Clear();
                    content.Children.Add(Label(Explain(error), 14, muted: true, lines: 3));
                    content.Children.Add(Command("重试读取本季", () => _ = ReadSeasonAsync(season)));
                }
            }

            void ApplySeasonEpisodes(IReadOnlyList<CinemaCard> sourceItems)
            {
                var pageItems = sourceItems.ToList();
                playback.Children.Clear();
                content.Children.Clear();
                grid.Children.Clear();
                CinemaVersion? resume;
                CinemaCard? match;
                if (detail.HasSeriesDetailCheckpointField)
                {
                    match = detail.MatchSeriesDetailCheckpoint(season, pageItems);
                    resume = match is not null ? card.ContinueVersion : null;
                    // Keep playback controls on the exact current row, not a
                    // different version from an older history page.
                    for (int i = 0; i < pageItems.Count; i++)
                    {
                        var entry = pageItems[i];
                        if (ReferenceEquals(entry, match) && resume is not null)
                        {
                            match = entry with { ContinueVersion = resume, Position = resume.Position, Progress = card.Progress };
                            pageItems[i] = match;
                        }
                        else if (entry.ContinueVersion is not null)
                            pageItems[i] = entry.WithoutCachedEpisodeResume();
                    }
                }
                else
                {
                    // UGreen reads the full title again for each season. A cleared,
                    // moved or no longer verified position supersedes the detail.
                    resume = pageItems.FirstOrDefault(x => x.ContinueVersion != null && x.CanPlay)?.ContinueVersion;
                    if (card.Ref.Scope.Source == CinemaSource.Fileway) resume ??= card.ContinueVersion;
                    match = pageItems.FirstOrDefault(x => x.Ref == resume?.Item && x.CanPlay);
                }
                var activeQueue = new CinemaEpisodeSequence(_service, pageItems, card.Title);
                bool unresolved = !detail.HasSeriesDetailCheckpointField && match == null && resume != null &&
                    (card.SeasonNumber == null || card.SeasonNumber == season.Number);
                var target = unresolved ? null : match ?? pageItems.FirstOrDefault(x => x.CanPlay);
                episodes = pageItems;
                noEpisodeArtwork = pageItems.All(episode => episode.Backdrop is null && episode.Poster is null);
                queue = activeQueue;
                // Preserve the same scoped version through episode actions until the season retires.
                episodeToken = selectedToken;
                // The first playable fallback is only the primary action's target, not history.
                lastWatchedEpisode = match;
                count.Text = pageItems.Count == 0 ? "" : english ? $"{pageItems.Count} episodes" : $"共 {pageItems.Count} 集";
                graphic.IsEnabled = numeric.IsEnabled = pageItems.Count != 0;
                if (CanDownload && pageItems.Count > 0)
                    downloads.Content = DetailAction(english ? "Download episodes" : "下载剧集",
                        () => _ = ChooseDownloadAsync(card, season, selectedToken, pageItems), "download-simple",
                        fullName: english ? $"Download episodes · {season.Label} · Select one, several or all"
                            : $"下载剧集 · {season.Label} · 可选单集、多集或全季");
                if (target != null)
                {
                    targetCaption.Visibility = target.EpisodeNumber.HasValue ? Visibility.Collapsed : Visibility.Visible;
                    targetCaption.Text = (match != null ? english ? "Resume · " : "上次观看 · " :
                        english ? "Episode · " : "本集 · ") + target.Title;
                    AutomationProperties.SetName(targetCaption, targetCaption.Text);
                    var verb = match != null ? english ? "Resume" : "继续观看" : english ? "Play" : "播放";
                    string primaryLabel = target.EpisodeNumber is { } number
                        ? english ? $"{verb} episode {number}" : $"{verb} 第 {number} 集" : verb;
                    string primaryName = target.EpisodeNumber.HasValue ? primaryLabel : verb + " · " + target.Title;
                    var primary = DetailAction(primaryLabel,
                        () => _ = match != null && resume != null ? StartAsync(resume, false, selectedToken, activeQueue) : PlayCardAsync(target, selectedToken, queue: activeQueue),
                        "play", playbackPrimary: true, fullName: primaryName);
                    playback.Children.Add(primary);
                    playback.Children.Add(DetailAction(english ? "Choose source" : "选择片源",
                        () => _ = PlayCardAsync(target, selectedToken, choose: true, queue: activeQueue), "list-video"));
                    if (CanDownload)
                    {
                        string downloadLabel = english ? "Download episode" : "下载本集";
                        var heading = EpisodeDownloadActionName($"{card.Title} · {season.Label}", target, english);
                        playback.Children.Add(DetailAction(downloadLabel,
                            () => _ = ChooseDownloadAsync(target, null, selectedToken, episodeHeading: heading), "download-simple",
                            fullName: downloadLabel + " · " + heading));
                    }
                }
                else playback.Children.Add(Label(unresolved ? "上次的片源不可用，请重新选集。" : "本季暂无可播放的剧集", muted: true, lines: 2));
                if (pageItems.Count > 0)
                {
                    showingNumbers = false;
                    artworkCount = shown = previewCount;
                    content.Children.Add(grid);
                    ShowEpisodes();
                }
                else content.Children.Add(Label("本季还没有剧集。", 14, muted: true));
            }

            bool CanPublish() => !selectedToken.IsCancellationRequested && !_closed && ReferenceEquals(load, request) &&
                _scope == card.Ref.Scope && _page.Card?.Ref == selection.Ref && current.Id == season.Id;
        }

        graphic.Checked += (_, _) => ChangeMode(false);
        numeric.Checked += (_, _) => ChangeMode(true);
        graphic.Unchecked += (_, _) => { if (!syncingMode) SyncMode(); };
        numeric.Unchecked += (_, _) => { if (!syncingMode) SyncMode(); };
        void SyncMode()
        {
            syncingMode = true;
            try
            {
                graphic.IsChecked = !_preferences.Numbers;
                numeric.IsChecked = _preferences.Numbers;
                graphicMark.Opacity = graphic.IsChecked == true ? 1 : 0;
                numericMark.Opacity = numeric.IsChecked == true ? 1 : 0;
            }
            finally { syncingMode = false; }
        }

        void ChangeMode(bool requested)
        {
            if (syncingMode || token.IsCancellationRequested || _preferences.Numbers == requested) return;
            // A successful no-op may not broadcast when the startup preference
            // read was unavailable. Adopt the confirmed stored value either way.
            if (UiPreferences.SetCinemaNumbers(_preferencesKey, requested))
                OnCinemaNumbersChanged(_preferencesKey, requested);
            else
            {
                SyncMode();
                Warn("选集样式未保存，请检查本机设置后重试。");
            }
        }

        seasons.SelectionChanged += (_, _) =>
        {
            if (!token.IsCancellationRequested && seasons.SelectedIndex >= 0 &&
                detail.Seasons[seasons.SelectedIndex].Id != current.Id)
                _ = ReadSeasonAsync(detail.Seasons[seasons.SelectedIndex]);
        };
        Layout(width);
        _measure.Add(Layout);
        _refreshDetailEpisodeMode = ShowEpisodes;
        _retireDetailSeason = RetireSeason;
        await ReadSeasonAsync(current);
    }

    private static string EpisodeDisplayOrdinal(CinemaCard episode, bool english) =>
        episode.EpisodeNumber is not (> 0 and int number) ? episode.Title :
        english ? $"Episode {number}" : $"第 {number} 集";

    private static string EpisodeDownloadActionName(string label, CinemaCard episode, bool english)
    {
        // Give the short button an exact, already-authorized target without showing the long title in the toolbar.
        string title = episode.UsesEpisodeOrdinalTitle ? "" : episode.Title.Trim();
        string? ordinal = episode.EpisodeNumber is > 0 ? EpisodeDisplayOrdinal(episode, english) : null;
        if (ordinal is null) return title.Length == 0 ? label : $"{label} · {title}";
        if (title.Length == 0 || string.Equals(title, ordinal, StringComparison.OrdinalIgnoreCase))
            return $"{label} · {ordinal}";
        return $"{label} · {ordinal} · {title}";
    }

    private Grid BuildTextEpisode(CinemaCard episode, bool resume)
    {
        var row = new Grid { Padding = new Thickness(10, 6, 10, 6), ColumnSpacing = 8, MinHeight = 58,
            CornerRadius = new CornerRadius(8), UseLayoutRounding = true };
        AutomationProperties.SetAutomationId(row, "CinemaTextEpisode");
        if (!_access.HighContrast)
        {
            row.Background = resume ? CinemaNavSelectedSurface : HeroSurfaceBrush;
            row.BorderBrush = resume ? CinemaNavSelectedStroke : FilmStrokeBrush;
            row.BorderThickness = new Thickness(1);
        }
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        row.ColumnDefinitions.Add(new ColumnDefinition());
        FrameworkElement marker = episode.EpisodeNumber is { } number
            ? Label(number.ToString(CultureInfo.CurrentCulture), 13, true)
            : new LucideIcon { IconName = "film-strip", Width = 16, Height = 16 };
        // Keep the marker's measured slot but only show the generated ordinal in the heading.
        if (episode.UsesEpisodeOrdinalTitle) marker.Opacity = 0;
        marker.MinWidth = 25;
        marker.HorizontalAlignment = HorizontalAlignment.Center;
        marker.VerticalAlignment = VerticalAlignment.Center;
        if (marker is TextBlock label)
        {
            label.TextAlignment = TextAlignment.Center;
            if (resume && !_access.HighContrast) label.Foreground = HeroTitleBrush;
        }
        AutomationProperties.SetAccessibilityView(marker, AccessibilityView.Raw);
        row.Children.Add(marker);

        var text = new StackPanel { VerticalAlignment = VerticalAlignment.Center, Spacing = 3 };
        Grid.SetColumn(text, 1);
        row.Children.Add(text);
        var heading = Label(episode.UsesEpisodeOrdinalTitle ? EpisodeDisplayOrdinal(episode, Localization.IsEnglish) :
            episode.Title, 15, true, lines: 2);
        text.Children.Add(heading);
        var details = EpisodeMetadata(episode, resume);
        var status = Label(resume ? EpisodeResumeText + (details.Length == 0 ? "" : "  ·  " + details) : details, 12, lines: 2);
        status.Visibility = status.Text.Length == 0 ? Visibility.Collapsed : Visibility.Visible;
        if (!_access.HighContrast) status.Foreground = HeroSecondaryBrush;
        text.Children.Add(status);
        return row;
    }

    private void BuildDetailCredits(IReadOnlyList<CinemaCredit> credits, CancellationToken token)
    {
        var heading = Label(Localization.IsEnglish ? "Cast and crew" : "演职人员", 20, true);
        if (!_access.HighContrast) heading.Foreground = HeroTitleBrush;
        AutomationProperties.SetHeadingLevel(heading, AutomationHeadingLevel.Level2);
        AutomationProperties.SetAutomationId(heading, "CinemaCastHeading");
        var cast = new StackPanel { Spacing = 10 };
        var people = new StackPanel { Orientation = Orientation.Horizontal };
        var visibleCredits = credits.Take(32).ToArray();
        bool hasPortraits = visibleCredits.Any(credit => credit.Portrait is not null);
        foreach (var credit in visibleCredits)
        {
            var person = new StackPanel { Spacing = 3 };
            var portrait = PersonPortrait(credit.Name, credit.Portrait, token, castSlot: true);
            if (hasPortraits)
            {
                portrait.SizeChanged += (_, args) =>
                {
                    double height = Math.Round(args.NewSize.Width * 1.5);
                    if (height > 0 && portrait.Height != height) portrait.Height = height;
                };
            }
            else portrait.Height = 64;
            person.Children.Add(portrait);
            var name = Label(credit.Name, strong: true);
            AutomationProperties.SetAutomationId(name, "CinemaCastName");
            name.Margin = new Thickness(0, 3, 0, 0);
            HintTruncatedText(name);
            if (!hasPortraits) name.HorizontalAlignment = HorizontalAlignment.Center;
            person.Children.Add(name);
            if (!string.IsNullOrWhiteSpace(credit.Role))
            {
                var role = Label(credit.Role, 13, muted: true);
                if (!hasPortraits) role.HorizontalAlignment = HorizontalAlignment.Center;
                HintTruncatedText(role);
                person.Children.Add(role);
            }
            if (_service is ICinemaDiscoveryService discovery && discovery.GetPerson(credit) is { } reference)
            {
                var profile = new Button { Content = person, Padding = new Thickness(0), BorderThickness = new Thickness(0),
                    Style = (Style)Root.Resources["CinemaEpisodeArtworkButtonStyle"], CornerRadius = new CornerRadius(9),
                    HorizontalContentAlignment = HorizontalAlignment.Stretch, HorizontalAlignment = HorizontalAlignment.Stretch,
                    Background = CinemaTransparent, VerticalAlignment = VerticalAlignment.Top };
                AutomationProperties.SetName(profile, "查看人物作品 · " + reference.Name);
                if (credit.Portrait != null) BindArtworkOutline(profile, portrait);
                if (!string.IsNullOrWhiteSpace(credit.Role)) AutomationProperties.SetHelpText(profile, credit.Role);
                profile.Click += (_, _) => Go(new(Person: reference));
                people.Children.Add(profile);
            }
            else people.Children.Add(person);
        }
        AttachCinemaRail(cast, heading, heading.Text, people, width =>
            Math.Max(1, (int)Math.Round((width + people.Spacing) / (hasPortraits ? 158 : 124), MidpointRounding.AwayFromZero)), token);
        Sections.Children.Add(cast);
    }

    private static readonly SolidColorBrush CastPlaceholderBrush = new(Windows.UI.Color.FromArgb(16, 255, 255, 255));

    private Grid PersonPortrait(string name, CinemaArtwork? artwork, CancellationToken token, bool castSlot = false)
    {
        var portrait = new Grid { CornerRadius = new CornerRadius(9), UseLayoutRounding = true };
        double diameter = castSlot ? 54 : 42;
        var initials = Label(string.IsNullOrWhiteSpace(name) ? "·" : StringInfo.GetNextTextElement(name.Trim()), castSlot ? 22 : 18, true);
        if (castSlot) initials.TextAlignment = TextAlignment.Center;
        initials.HorizontalAlignment = HorizontalAlignment.Center;
        initials.VerticalAlignment = VerticalAlignment.Center;
        var medallion = new Border { Width = diameter, Height = diameter, CornerRadius = new CornerRadius(diameter / 2),
            HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center, Child = initials };
        if (!_access.HighContrast)
        {
            if (castSlot) portrait.Background = CastPlaceholderBrush;
            else if (artwork != null) portrait.Background = FilmPlaceholderBrush;
            medallion.Background = castSlot ? FilmStrokeBrush : HeroSurfaceBrush;
            initials.Foreground = HeroSecondaryBrush;
        }
        AutomationProperties.SetAccessibilityView(medallion, AccessibilityView.Raw);
        portrait.Children.Add(medallion);
        if (artwork != null)
        {
            var image = new Image { Stretch = Stretch.Uniform };
            portrait.Children.Add(image);
            if (castSlot)
            {
                // The bitmap has already decoded when Source is assigned. ImageOpened
                // need not fire again, so retire the fallback at the assignment itself.
                LoadVisibleArtwork(image, artwork, token, onApplied: () =>
                {
                    medallion.Visibility = Visibility.Collapsed;
                    if (!_access.HighContrast) portrait.Background = FilmPlaceholderBrush;
                    else portrait.ClearValue(Panel.BackgroundProperty);
                });
            }
            else
            {
                image.ImageOpened += (_, _) => medallion.Visibility = Visibility.Collapsed;
                LoadVisibleArtwork(image, artwork, token);
            }
        }
        return portrait;
    }

    private static void HintTruncatedText(TextBlock label)
    {
        label.TextWrapping = TextWrapping.NoWrap;
        HintOverflow(label, label.Text);
    }

    private async Task PlayCardAsync(CinemaCard card, CancellationToken token, bool choose = false, CinemaEpisodeSequence? queue = null)
    {
        if (!CanStartPlayback(card.Ref.Scope, token)) return;
        if (card.ContinueVersion != null && !choose) { await StartAsync(card.ContinueVersion, false, token, queue); return; }
        if (card.Ref.Kind == "series") { Go(new(Card: card)); return; }
        _starting = true;
        _startingPlaybackRender = _current?.Token;
        ++_playbackRefreshGeneration;
        PlaybackNotice? preparation = null;
        try
        {
            preparation = QueuePlaybackNotice(card.Ref.Scope, token);
            CinemaVersion? version = null;
            bool fromStart = false;
            var options = new List<CinemaVersion>();
            var versionIds = new HashSet<string>(StringComparer.Ordinal);
            var cursors = new HashSet<string>(StringComparer.Ordinal);
            string? cursor = null;
            do
            {
                var data = await _service.GetVersionsAsync(card.Ref, cursor, token);
                token.ThrowIfCancellationRequested();
                foreach (var option in data.Items)
                {
                    if (option.Item != card.Ref || string.IsNullOrWhiteSpace(option.Id) || !versionIds.Add(option.Id))
                        throw new FilewayException(new(ErrorCode.SourceChanged, "片源与当前作品不一致，请刷新后重新选择。"));
                    options.Add(option);
                }
                cursor = data.NextCursor;
                if (cursor != null && (!cursors.Add(cursor) || cursors.Count > 128))
                    throw new FilewayException(new(ErrorCode.ProtocolMismatch, "片源列表未能完整读取。"));
            } while (cursor != null);
            if (!options.Any(v => v.Availability == "available")) { Warn("当前作品暂无可用片源。"); return; }
            if (options.Count == 1 && !choose) version = options[0];
            else
            {
                bool cinemaDetail = _detailScene;
                // UGreen versions carry a fresh file binding and verified position.
                // Only Fileway needs the separate opaque checkpoint for admission.
                var resume = card.Ref.Scope.Source == CinemaSource.UGreen
                    ? options.SingleOrDefault(v => v.Availability == "available" && v.Position > TimeSpan.Zero)
                    : card.ContinueVersion is { Availability: "available", Position.Ticks: > 0 } checkpoint &&
                        checkpoint.Item == card.Ref ? checkpoint : null;
                // The entry point may change the dialog shell, not how the same
                // single selected playback source is presented.
                var list = (ListView)((DataTemplate)Root.Resources["CinemaDetailSourceList"]).LoadContent();
                var marks = new List<FontIcon>();
                foreach (var option in options)
                {
                    var row = new StackPanel { Spacing = 4, Padding = new Thickness(6) };
                    row.Children.Add(Label(option.DisplayName, 14, true, lines: 2));
                    var facts = string.Join(" · ", new[] { option.EditionName, option.SourceLabel, option.Resolution,
                        option.Size is long bytes ? DownloadPresentationPolicy.FormatBytes(bytes) : null }.Where(t => !string.IsNullOrWhiteSpace(t)));
                    row.Children.Add(Label(facts, 12, muted: true));
                    string? resumeText = null;
                    if (option.Availability != "available") row.Children.Add(Label("当前不可用", 12, muted: true));
                    else if (option.Id == resume?.Id && resume.Position is { } at)
                    {
                        resumeText = $"上次观看 · {(int)at.TotalMinutes}:{at.Seconds:00}";
                        row.Children.Add(Label(resumeText, 13, true));
                    }
                    var item = new ListViewItem { Content = row, IsEnabled = option.Availability == "available" };
                    item.Style = (Style)Root.Resources["CinemaDetailSourceItemStyle"];
                    var face = new Grid { ColumnSpacing = 16 };
                    face.ColumnDefinitions.Add(new ColumnDefinition());
                    face.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(18) });
                    face.Children.Add(row);
                    var mark = new FontIcon { Glyph = "\uE73E", FontSize = 12, Opacity = 0,
                        VerticalAlignment = VerticalAlignment.Center, HorizontalAlignment = HorizontalAlignment.Center };
                    Grid.SetColumn(mark, 1);
                    AutomationProperties.SetAccessibilityView(mark, AccessibilityView.Raw);
                    face.Children.Add(mark);
                    item.Content = face;
                    AutomationProperties.SetName(item, !cinemaDetail && facts.Length != 0
                        ? option.DisplayName + " · " + facts : option.DisplayName);
                    if (!cinemaDetail && resumeText is not null) AutomationProperties.SetHelpText(item, resumeText);
                    if (!item.IsEnabled) AutomationProperties.SetItemStatus(item, "当前不可用");
                    marks.Add(mark);
                    list.Items.Add(item);
                }
                var selected = options.FindIndex(v => v.Availability == "available" && v.Id == resume?.Id);
                if (selected < 0) selected = options.FindIndex(v => v.Availability == "available" && v.IsDefault);
                list.SelectedIndex = selected < 0 ? options.FindIndex(v => v.Availability == "available") : selected;
                var dialog = cinemaDetail
                    ? (ContentDialog)((DataTemplate)Root.Resources["CinemaDetailSourceDialog"]).LoadContent()
                    : new ContentDialog { RequestedTheme = ElementTheme.Dark };
                dialog.XamlRoot = Root.XamlRoot;
                dialog.Title = "选择片源";
                dialog.PrimaryButtonText = "播放";
                dialog.CloseButtonText = "取消";
                dialog.Content = list;
                void UpdateChoice()
                {
                    for (int i = 0; i < marks.Count; i++)
                        marks[i].Opacity = i == list.SelectedIndex ? 1 : 0;
                    bool resumable = list.SelectedIndex >= 0 && options[list.SelectedIndex].Id == resume?.Id;
                    dialog.IsPrimaryButtonEnabled = list.SelectedIndex >= 0;
                    dialog.PrimaryButtonText = resumable ? "继续播放" : "播放";
                    dialog.SecondaryButtonText = resumable ? "从头播放" : "";
                }
                list.SelectionChanged += (_, _) => UpdateChoice();
                UpdateChoice();
                // The picker itself now explains what is happening. Do not cover it
                // with a preparation notice, or resume the notice without confirmation.
                CompletePlaybackNotice(preparation);
                preparation = null;
                _choosingPlaybackSource = true;
                ContentDialogResult result;
                try { result = await dialog.ShowAsync().AsTask(token); }
                finally { _choosingPlaybackSource = false; }
                if (result != ContentDialogResult.None && list.SelectedIndex >= 0)
                {
                    version = options[list.SelectedIndex];
                    fromStart = result == ContentDialogResult.Secondary;
                    if (version.Availability != "available") return;
                    if (version.Item.Scope.Source == CinemaSource.Fileway && version.Id == resume?.Id) version = resume;
                }
            }
            if (version is not null && CanPreparePlayback(version.Item.Scope, token))
            {
                preparation ??= QueuePlaybackNotice(version.Item.Scope, token);
                await OpenPlaybackCoreAsync(version, fromStart, queue, token);
            }
        }
        catch (Exception e) { if (CanPreparePlayback(card.Ref.Scope, token)) Warn(Explain(e)); }
        finally
        {
            CompletePlaybackNotice(preparation);
            _startingPlaybackRender = null;
            _starting = false;
        }
    }

    private async Task StartAsync(CinemaVersion version, bool fromStart, CancellationToken token, CinemaEpisodeSequence? queue = null)
    {
        if (!CanStartPlayback(version.Item.Scope, token)) return;
        _starting = true;
        _startingPlaybackRender = _current?.Token;
        ++_playbackRefreshGeneration;
        PlaybackNotice? preparation = null;
        try
        {
            preparation = QueuePlaybackNotice(version.Item.Scope, token);
            await OpenPlaybackCoreAsync(version, fromStart, queue, token);
        }
        catch (Exception error) { if (CanPreparePlayback(version.Item.Scope, token)) Warn(Explain(error)); }
        finally
        {
            CompletePlaybackNotice(preparation);
            _startingPlaybackRender = null;
            _starting = false;
        }
    }

    private async Task OpenPlaybackCoreAsync(CinemaVersion version, bool fromStart, CinemaEpisodeSequence? queue, CancellationToken token)
    {
        var visit = _page;
        var renderToken = _current?.Token;
        var generation = _playbackRefreshGeneration;
        var lease = await _service.OpenPlaybackAsync(version, fromStart, token);
        if (!CanPreparePlayback(version.Item.Scope, token)) { await lease.DisposeAsync(); return; }
        if (!ReferenceEquals(lease.Version, version))
        {
            await lease.DisposeAsync();
            throw new FilewayException(new(ErrorCode.SourceChanged, "播放授权与选定片源不一致，请刷新后重新选择。"));
        }
        // OpenAsync takes ownership even on failure. Page changes must not cancel accepted playback.
        var session = await _player.OpenAsync(new PlaybackOpenRequest(new CinemaPlaybackInput(lease, queue), lease.ResumePosition), CancellationToken.None);
        if (!_closed && renderToken is { } origin)
            _ = RefreshAfterPlaybackAsync(session, version.Item, queue, visit, generation,
                renderToken: origin, preparationToken: token, lifetime: _lifetime.Token);
    }

    private bool CanPreparePlayback(CinemaScope scope, CancellationToken token) =>
        !_closed && !token.IsCancellationRequested && scope == _scope;

    private bool CanStartPlayback(CinemaScope scope, CancellationToken token)
    {
        if (!CanPreparePlayback(scope, token)) return false;
        if (!_starting) return true;

        // Do not free this admission while the retired page's request may still
        // hold a playback lease. Only acknowledge a valid click on the new page.
        if (_startingPlaybackRender is { IsCancellationRequested: true } previous &&
            _current?.Token is { IsCancellationRequested: false } current && current != previous &&
            !_choosingPlaybackSource && !_closePrompt && !_filterOpen && !_managementOperationActive && _download is null && !Notice.IsOpen)
        {
            _playbackNotice = new PlaybackNotice { Visible = true, WaitingForPrevious = true };
            Notice.Severity = InfoBarSeverity.Informational;
            Notice.Title = Localization.IsEnglish
                ? "The previous playback request hasn't finished. Try again shortly."
                : "上一项播放操作尚未结束，请稍后重试。";
            FloatingNotice.Show(Notice);
        }
        return false;
    }

    private PlaybackNotice QueuePlaybackNotice(CinemaScope scope, CancellationToken token)
    {
        // Admission has succeeded. Replace only the owned acknowledgement from a blocked click.
        if (_playbackNotice is { WaitingForPrevious: true } waiting)
            CompletePlaybackNotice(waiting);
        var owner = _playbackNotice = new PlaybackNotice();
        // Give already-completed calls a chance to retire their notice before paint.
        DispatcherQueue.TryEnqueue(Microsoft.UI.Dispatching.DispatcherQueuePriority.Low, () =>
        {
            if (!ReferenceEquals(_playbackNotice, owner) || !CanPreparePlayback(scope, token) || Notice.IsOpen) return;
            owner.Visible = true;
            Notice.Severity = InfoBarSeverity.Informational;
            Notice.Title = Localization.IsEnglish ? "Preparing playback…" : "正在准备播放…";
            FloatingNotice.Show(Notice);
        });
        return owner;
    }

    private void CompletePlaybackNotice(PlaybackNotice? owner)
    {
        if (owner is null || !ReferenceEquals(_playbackNotice, owner)) return;
        _playbackNotice = null;
        if (owner.Visible && Notice.IsOpen) Notice.IsOpen = false;
    }

    private async Task RefreshAfterPlaybackAsync(IPlaybackSession session, CinemaItemRef played, CinemaEpisodeSequence? queue,
        Destination visit, long generation,
        CancellationToken renderToken, CancellationToken preparationToken, CancellationToken lifetime)
    {
        // Playback owns its lease after handoff; its optional UI reconciliation does not
        // own a newer route, season, source activation, notice, or ongoing operation.
        bool CanRefresh() => !_closed && !lifetime.IsCancellationRequested && !preparationToken.IsCancellationRequested &&
            !renderToken.IsCancellationRequested && _current?.Token == renderToken &&
            ReferenceEquals(visit, _page) && played.Scope == _scope && generation == _playbackRefreshGeneration &&
            !_managementOperationActive && _download is null && !Busy.IsActive &&
            (!Notice.IsOpen || _playbackNotice is { Visible: true, WaitingForPrevious: false } && Notice.Severity == InfoBarSeverity.Informational);

        bool home = (visit with { Offset = 0 }) == new Destination();
        var card = visit.Card;
        bool playedDetail = card != null && (card.Ref == played ||
            (card.Ref.Kind == "series" && played.Kind == "episode" && visit.Season != null &&
                queue?.Find(played) is { CanPlay: true, Availability: "available" } &&
                card.Ref.Scope == played.Scope && card.Ref.LibraryId == played.LibraryId &&
                (played.Scope.Source != CinemaSource.UGreen || card.Ref.ItemId == played.ItemId) &&
                card.Ref.ConnectionRevision == played.ConnectionRevision));
        if (!home && !playedDetail) return;

        try
        {
            // The last progress acknowledgement precedes completion of the session stream.
            await foreach (var _ in session.WatchAsync(lifetime)) { }
            if (!CanRefresh()) return;
            if (card is not null)
            {
                if (played.Scope.Source == CinemaSource.Fileway)
                {
                    try { await _service.GetHomeAsync(played.Scope, renderToken); }
                    catch (FilewayException) { /* Detail stays available if one row is offline. */ }
                }
                if (!CanRefresh()) return;
                _page = visit with { Card = card with { ContinueVersion = null }, Offset = Scroll.VerticalOffset };
            }
            else
                _page = visit with { Offset = Scroll.VerticalOffset };
            await RenderAsync();
        }
        catch (OperationCanceledException) { }
        catch (Exception) { if (CanRefresh()) Warn("请刷新当前页面以查看最新进度。"); }
    }

    private static readonly string[] DefaultRows = ["continue", "recently-added", "recently-updated-series"];
    private int RowOrder(string id)
    {
        var index = Array.IndexOf(_preferences.HomeOrder ?? DefaultRows, id);
        return index < 0 ? int.MaxValue : index;
    }

    private bool RowHidden(string id) => _preferences.HiddenRows?.Contains(id, StringComparer.Ordinal) == true;

    private async void Settings_Click(object sender, RoutedEventArgs args)
    {
        var initial = _preferences;
        var options = new StackPanel { Spacing = 16, MinWidth = 310 };
        var rotate = new CheckBox { Content = "自动轮播推荐", IsChecked = _preferences.Rotate };
        var numbers = new CheckBox { Content = "使用编号选集", IsChecked = _preferences.Numbers };
        var width = new Slider { Header = "海报宽度", Minimum = 150, Maximum = 250, Value = _preferences.PosterWidth, StepFrequency = 2 };
        width.ValueChanged += (_, change) =>
        {
            _previewPosterWidth = (int)change.NewValue;
            foreach (var measure in _measure) measure(ContentWidth);
        };
        var ratings = new CheckBox { Content = "显示卡片评分", IsChecked = _preferences.ShowRatings };
        var featured = new CheckBox { Content = "显示首页精选", IsChecked = !RowHidden("hero") };
        options.Children.Add(featured);
        options.Children.Add(rotate);
        options.Children.Add(numbers);
        options.Children.Add(ratings);
        options.Children.Add(width);
        var originalOrder = DefaultRows.OrderBy(RowOrder).ToArray();
        var order = originalOrder.ToList();
        var hidden = (_preferences.HiddenRows ?? []).ToHashSet(StringComparer.Ordinal);
        if (_scope.Source == CinemaSource.Fileway)
        {
            options.Children.Add(Label("首页区块 · 显示与顺序", 13, muted: true));
            var rows = new StackPanel { Spacing = 4 };
            void Display()
            {
                rows.Children.Clear();
                foreach (string id in order)
                {
                    var row = new Grid();
                    var check = new CheckBox { Content = RowName(id), IsChecked = !hidden.Contains(id) };
                    check.Checked += (_, _) => hidden.Remove(id);
                    check.Unchecked += (_, _) => hidden.Add(id);
                    row.Children.Add(check);
                    var buttons = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right };
                    foreach (var delta in new[] { -1, 1 })
                    {
                        int i = order.IndexOf(id);
                        var action = Command(delta < 0 ? "上移" : "下移", () =>
                        {
                            (order[i], order[i + delta]) = (order[i + delta], order[i]);
                            Display();
                        });
                        action.IsEnabled = i + delta >= 0 && i + delta < order.Count;
                        Hint(action, (delta < 0 ? "上移" : "下移") + RowName(id));
                        buttons.Children.Add(action);
                    }
                    row.Children.Add(buttons);
                    rows.Children.Add(row);
                }
            }
            Display();
            options.Children.Add(rows);
        }
        var dialog = new ContentDialog
        {
            XamlRoot = Root.XamlRoot, RequestedTheme = ElementTheme.Dark, Title = "显示设置",
            Content = new ScrollViewer { Content = options, MaxHeight = Math.Clamp(Root.ActualHeight - 220, 220, 540) },
            PrimaryButtonText = "保存", CloseButtonText = "取消",
        };
        try
        {
            if (await dialog.ShowAsync() != ContentDialogResult.Primary || _closed) return;
            if (featured.IsChecked == true) hidden.Remove("hero"); else hidden.Add("hero");
            var edited = initial with
            {
                Rotate = rotate.IsChecked == true, Numbers = numbers.IsChecked == true,
                PosterWidth = (int)width.Value, ShowRatings = ratings.IsChecked == true,
                HiddenRows = hidden.SetEquals(initial.HiddenRows ?? []) ? initial.HiddenRows : hidden.ToArray(),
                HomeOrder = order.SequenceEqual(originalOrder) ? initial.HomeOrder : order.ToArray(),
            };
            _savingDisplay = true;
            if (!UiPreferences.SaveCinemaDisplay(_preferencesKey, initial, edited, out var saved) || saved is null)
            {
                Warn("显示设置未保存，已保留上次设置。请检查本机设置后重试。");
                return;
            }
            // Reconcile the actual saved display values, not stale defaults from a failed
            // startup read. A display edit must never switch the active library or window.
            _preferences = saved with { Green = _preferences.Green, Bounds = _preferences.Bounds, Maximized = _preferences.Maximized };
        }
        catch (System.Runtime.InteropServices.COMException) { return; }
        finally
        {
            _savingDisplay = false;
            _previewPosterWidth = null;
            if (!_closed) foreach (var measure in _measure) measure(ContentWidth);
        }
        if (_closed) return;
        _page = _page with { Offset = Scroll.VerticalOffset };
        await RenderAsync();
    }
}
