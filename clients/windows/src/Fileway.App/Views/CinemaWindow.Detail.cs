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

    private async Task DetailAsync(CinemaCard selection, CancellationToken token)
    {
        var detail = await _service.GetDetailAsync(selection.Ref, token);
        token.ThrowIfCancellationRequested();
        var card = detail.Card;
        if (card.Ref.Scope != _scope) return;

        var actions = new DetailActionFlow { Margin = new Thickness(0, 12, 0, 2) };
        var playback = new DetailActionFlow { HorizontalAlignment = HorizontalAlignment.Left };
        actions.Children.Add(playback);
        var intro = BuildDetailIntro(card, actions, token);
        AddRelationships(card, actions, token);
        intro.Children.Add(actions);
        Sections.Children.Add(intro);

        if (detail.Seasons.Count == 0)
        {
            if (card.ContinueVersion is { } resume)
                playback.Children.Add(Command("继续观看", () => _ = StartAsync(resume, false, token), "play", true));
            else if (card.CanPlay)
                playback.Children.Add(Command("播放", () => _ = PlayCardAsync(card, token), "play", true));
            if (card.CanPlay)
                playback.Children.Add(Command("选择片源", () => _ = PlayCardAsync(card, token, choose: true)));
            if (CanDownload && detail.CanDownload)
                playback.Children.Add(Command("下载原画", () => _ = ChooseDownloadAsync(card, null, token), "download-simple"));
        }
        else
            await BuildSeasonSectionAsync(detail, selection, playback, token);

        if (!token.IsCancellationRequested && detail.Credits.Count > 0)
            BuildDetailCredits(detail.Credits, token);
    }

    private StackPanel BuildDetailIntro(CinemaCard card, Panel actions, CancellationToken token)
    {
        _ = SetDetailBackdropAsync(card, token);
        var intro = new StackPanel { Spacing = 8, Margin = new Thickness(0, 34, 0, 5) };
        AutomationProperties.SetAutomationId(intro, "CinemaDetailsIntro");
        var text = new StackPanel { Spacing = 8, HorizontalAlignment = HorizontalAlignment.Left };
        intro.Children.Add(text);
        var title = Label(card.Title, 54, true, lines: 2);
        title.FontFamily = new FontFamily("Georgia, STSong, SimSun, Microsoft YaHei UI");
        title.FontWeight = Microsoft.UI.Text.FontWeights.Bold;
        if (!_access.HighContrast) title.Foreground = HeroTitleBrush;
        AutomationProperties.SetHeadingLevel(title, AutomationHeadingLevel.Level1);
        Hint(title, card.Title);
        if (card.OriginalTitle is { Length: > 0 } original && !string.Equals(original, card.Title, StringComparison.OrdinalIgnoreCase))
        {
            var overline = Label(original, 12);
            overline.FontFamily = new FontFamily("Georgia, Microsoft YaHei UI");
            overline.CharacterSpacing = 160;
            if (!_access.HighContrast) overline.Foreground = HeroAccentBrush;
            text.Children.Add(overline);
        }
        text.Children.Add(title);
        TextBlock? synopsis = null;
        var metadata = string.Join("  ·  ", new[]
        {
            _preferences.ShowRatings && card.Rating is > 0 ? $"★ {card.Rating:0.0}" : null,
            card.Year?.ToString(CultureInfo.CurrentCulture), card.GenreLabel,
            card.EpisodeCount is > 0 ? $"共 {card.EpisodeCount} 集" : card.Duration is { TotalMinutes: >= 1 } duration ? $"{(int)duration.TotalMinutes} 分钟" : null,
        }.Where(value => !string.IsNullOrWhiteSpace(value)));
        if (metadata.Length > 0)
        {
            var info = Label(metadata, 14, lines: 2);
            if (!_access.HighContrast) info.Foreground = HeroSecondaryBrush;
            text.Children.Add(info);
        }
        if (!string.IsNullOrWhiteSpace(card.Overview))
        {
            var overview = card.Overview.Trim();
            synopsis = Label(overview, 15, lines: 3);
            if (!_access.HighContrast) synopsis.Foreground = HeroSynopsisBrush;
            text.Children.Add(synopsis);
            AddSynopsisReader(actions, synopsis, card.Title, overview, token);
        }

        void Size(double width)
        {
            var compact = width < 660;
            bool textFirst = compact && card.Backdrop is null && card.Poster is null;
            intro.Margin = new Thickness(0, textFirst ? 15 : compact ? 20 : 36, 0, 3);
            if (synopsis is not null) synopsis.MaxLines = textFirst ? 2 : 3;
            title.FontSize = compact ? 39 : 54;
            title.MaxLines = _ui.TextScaleFactor > 1.35 ? 3 : 2;
            text.MaxWidth = Math.Max(280, Math.Min(width, 650));
            // End the atmospheric artwork above the later episode rows. The
            // existing contrast veil/picture pipeline is shared and unchanged.
            Scene.Height = Math.Clamp(Root.ActualHeight * .56, 310, 580);
        }
        Size(ContentWidth);
        _measure.Add(Size);
        return intro;
    }

    // This panel is local to the detail header. A width that fits never changes
    // the display order, and reflow never recreates a focused native control.
    private sealed class DetailActionFlow : Panel
    {
        private const double Gap = 8;
        public Button? Synopsis { get; set; }
        private (Button Button, StackPanel Content, TextBlock Text, string Full, string Short)? _unboundedPrimary;

        public void FitPrimary(Button button, string fallback)
        {
            if (button.Content is StackPanel content &&
                content.Children.OfType<TextBlock>().FirstOrDefault() is { } text)
                _unboundedPrimary = (button, content, text, text.Text, fallback);
        }

        public void ClearPrimary() => _unboundedPrimary = null;

        private void FitPrimaryLabel(double width)
        {
            if (_unboundedPrimary is not { } primary || !Children.Contains(primary.Button)) return;
            var label = primary.Text;
            var button = primary.Button;
            var extra = button.Padding.Left + button.Padding.Right + button.BorderThickness.Left + button.BorderThickness.Right;
            foreach (var child in primary.Content.Children)
            {
                if (child == label || child.Visibility != Visibility.Visible) continue;
                child.Measure(new Windows.Foundation.Size(double.PositiveInfinity, double.PositiveInfinity));
                extra += child.DesiredSize.Width + primary.Content.Spacing;
            }
            var full = NaturalLabelWidth(label, primary.Full) + extra;
            // Preserve the stable button Name, tooltip and click target. Only the
            // arbitrary unnumbered title may yield to a readable action label.
            var text = full <= width + .01 ? primary.Full : primary.Short;
            if (label.Text != text) label.Text = text;
        }
        public string? SynopsisFullLabel { get; set; }
        public string? SynopsisShortLabel { get; set; }

        protected override Windows.Foundation.Size MeasureOverride(Windows.Foundation.Size availableSize)
        {
            FitPrimaryLabel(availableSize.Width);
            var limit = new Windows.Foundation.Size(availableSize.Width, double.PositiveInfinity);
            if (Synopsis is { Visibility: Visibility.Visible } synopsis)
            {
                // Measure stable, distinct native text with the same typography;
                // choose the shorter rendered label only when it avoids a wrap.
                // Keep the in-tree button and its accessible name in either form.
                var full = SynopsisFullLabel ?? "";
                var shortLabel = SynopsisShortLabel ?? "";
                double fullLength = LabelWidth(synopsis, full);
                double shortLength = LabelWidth(synopsis, shortLabel);
                foreach (var child in Children)
                    if (child != synopsis)
                        child.Measure(limit);
                double required = 0;
                int present = 0;
                foreach (var child in Children)
                {
                    if (child == synopsis || child.Visibility != Visibility.Visible || child.DesiredSize.Width <= 0) continue;
                    required += child.DesiredSize.Width;
                    present++;
                }
                double room = availableSize.Width - required - present * Gap;
                var caption = room + .5 < fullLength && room + .5 >= shortLength ? shortLabel : full;
                if (!Equals(synopsis.Content, caption)) synopsis.Content = caption;
                synopsis.Measure(limit);
            }
            else
                foreach (var child in Children)
                    child.Measure(limit);
            return ArrangeRows(availableSize.Width, arrange: false);
        }

        private static double LabelWidth(Button button, string caption) =>
            Math.Max(button.MinWidth, Math.Ceiling(NaturalLabelWidth(button, caption) + button.Padding.Left +
                button.Padding.Right + button.BorderThickness.Left + button.BorderThickness.Right));

        private static double NaturalLabelWidth(Control control, string caption)
        {
            var sample = new TextBlock
            {
                Text = caption, FontFamily = control.FontFamily, FontSize = control.FontSize, FontWeight = control.FontWeight,
                FontStretch = control.FontStretch, FontStyle = control.FontStyle,
                IsTextScaleFactorEnabled = control.IsTextScaleFactorEnabled,
            };
            sample.Measure(new Windows.Foundation.Size(double.PositiveInfinity, double.PositiveInfinity));
            return sample.DesiredSize.Width;
        }

        private static double NaturalLabelWidth(TextBlock text, string caption)
        {
            var sample = new TextBlock
            {
                Text = caption, FontFamily = text.FontFamily, FontSize = text.FontSize, FontWeight = text.FontWeight,
                FontStretch = text.FontStretch, FontStyle = text.FontStyle, CharacterSpacing = text.CharacterSpacing,
                IsTextScaleFactorEnabled = text.IsTextScaleFactorEnabled, TextWrapping = TextWrapping.NoWrap,
            };
            sample.Measure(new Windows.Foundation.Size(double.PositiveInfinity, double.PositiveInfinity));
            return sample.DesiredSize.Width;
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
            foreach (var child in Children)
            {
                if (child.Visibility != Visibility.Visible || child.DesiredSize.Width <= 0 || child.DesiredSize.Height <= 0) continue;
                double next = child.DesiredSize.Width;
                if (row.Count != 0 && x + Gap + next > width + .01) FinishRow();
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


    private void AddSynopsisReader(Panel actions, TextBlock synopsis, string title, string overview, CancellationToken token)
    {
        var english = Localization.IsEnglish;
        var label = english ? "Read full synopsis" : "阅读完整简介";
        bool reading = false;
        var button = new Button
        {
            Content = label, Style = SurfaceGeometry.Style("FwTextIconButtonStyle"),
            Visibility = Visibility.Collapsed, HorizontalAlignment = HorizontalAlignment.Left,
            VerticalAlignment = VerticalAlignment.Center, Height = double.NaN,
            Padding = new Thickness(10, 5, 10, 5),
        };
        AutomationProperties.SetAutomationId(button, "CinemaReadSynopsis");
        AutomationProperties.SetName(button, label);
        actions.Children.Add(button);
        if (actions is DetailActionFlow flow)
        {
            flow.Synopsis = button;
            flow.SynopsisFullLabel = label;
            flow.SynopsisShortLabel = english ? "Synopsis" : "完整简介";
            ToolTipService.SetToolTip(button, label);
        }

        void UpdateVisibility()
        {
            // Do not drop a focused command on resize, nor its dialog's return target.
            button.Visibility = synopsis.IsTextTrimmed || reading || button.FocusState != FocusState.Unfocused
                ? Visibility.Visible : Visibility.Collapsed;
        }
        synopsis.IsTextTrimmedChanged += (_, _) => UpdateVisibility();
        button.LostFocus += (_, _) => UpdateVisibility();
        button.Click += async (_, _) =>
        {
            if (reading || _closed || token.IsCancellationRequested || button.XamlRoot is null) return;
            reading = true;
            var restore = button.FocusState == FocusState.Pointer ? FocusState.Programmatic : FocusState.Keyboard;
            try
            {
                await ShowSynopsisAsync(title, overview, english, token);
            }
            catch (OperationCanceledException) when (token.IsCancellationRequested) { }
            finally
            {
                reading = false;
                if (!_closed && !token.IsCancellationRequested && button.IsLoaded)
                {
                    button.Focus(restore);
                    UpdateVisibility();
                }
            }
        };
    }

    private async Task ShowSynopsisAsync(string title, string overview, bool english, CancellationToken token)
    {
        var heading = Label(title, 15, strong: true, lines: 0);
        heading.TextTrimming = TextTrimming.None;
        var text = Label(overview, 15, lines: 0);
        text.TextTrimming = TextTrimming.None;
        text.IsTextSelectionEnabled = true;
        AutomationProperties.SetAutomationId(text, "CinemaSynopsisText");
        var content = new StackPanel { Spacing = 14, Padding = new Thickness(0, 0, 12, 2) };
        content.Children.Add(heading);
        content.Children.Add(text);
        var scroll = new ScrollViewer
        {
            Content = content, IsTabStop = true, HorizontalScrollMode = ScrollMode.Disabled,
            HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled, VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
        };
        AutomationProperties.SetAutomationId(scroll, "CinemaSynopsisScroll");
        AutomationProperties.SetName(scroll, english ? "Synopsis text" : "简介正文");

        void Size()
        {
            scroll.Width = Math.Clamp(Root.ActualWidth - 96, 180, 460);
            scroll.MaxHeight = DialogOrdering.ContentMaxHeight(Root, 400, reserved: 220, minimum: 110);
        }
        void Resize(object sender, SizeChangedEventArgs args) => Size();
        Size();
        var dialog = new ContentDialog
        {
            XamlRoot = Root.XamlRoot, Title = english ? "Synopsis" : "剧情简介", RequestedTheme = ElementTheme.Dark,
            Content = scroll, CloseButtonText = english ? "Close" : "关闭",
        };
        DialogOrdering.FocusCloseButton(dialog);
        Root.SizeChanged += Resize;
        try { await dialog.ShowAsync().AsTask(token); }
        finally { Root.SizeChanged -= Resize; }
    }

    private async Task BuildSeasonSectionAsync(CinemaDetail detail, CinemaCard selection, Panel playback, CancellationToken token)
    {
        const int previewCount = 12;
        var card = detail.Card;
        var current = detail.Seasons.FirstOrDefault(s => s.Id == _page.Season) ??
            detail.Seasons.FirstOrDefault(s => s.Number == (card.SeasonNumber ?? selection.SeasonNumber)) ?? detail.Seasons[0];
        var panel = new StackPanel { Spacing = 11, Margin = new Thickness(0, 6, 0, 8) };
        AutomationProperties.SetAutomationId(panel, "CinemaSeasonSection");
        var divider = new Border { Height = 1, Background = _access.HighContrast ? new SolidColorBrush(_ui.UIElementColor(Windows.UI.ViewManagement.UIElementType.WindowText)) : FilmStrokeBrush };
        panel.Children.Add(divider);
        var toolbar = new Grid { ColumnSpacing = 12, RowSpacing = 8 };
        toolbar.ColumnDefinitions.Add(new ColumnDefinition());
        toolbar.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        toolbar.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        toolbar.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        panel.Children.Add(toolbar);

        var left = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 10 };
        toolbar.Children.Add(left);
        var heading = Label("剧集", 23, true);
        AutomationProperties.SetHeadingLevel(heading, AutomationHeadingLevel.Level2);
        left.Children.Add(heading);
        var seasons = new ComboBox { MinWidth = 112, MaxWidth = 176, VerticalAlignment = VerticalAlignment.Center };
        AutomationProperties.SetAutomationId(seasons, "CinemaSeasonSelector");
        Hint(seasons, "选择季");
        foreach (var season in detail.Seasons) seasons.Items.Add(season.Label);
        seasons.SelectedIndex = detail.Seasons.ToList().IndexOf(current);
        left.Children.Add(seasons);
        var count = Label("", 13, muted: true);
        left.Children.Add(count);

        var commands = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right, Spacing = 6 };
        toolbar.Children.Add(commands);
        bool english = Localization.IsEnglish;
        var (graphic, graphicMark) = Mode("CinemaGraphicEpisodeMode", english ? "Artwork episode view" : "图文选集", english ? "Artwork" : "图文");
        var (numeric, numericMark) = Mode("CinemaNumericEpisodeMode", english ? "Numbered episode view" : "编号选集", english ? "Numbers" : "编号");
        var layout = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 4, VerticalAlignment = VerticalAlignment.Center };
        layout.Children.Add(graphic);
        layout.Children.Add(numeric);
        var downloads = new ContentControl();
        commands.Children.Add(downloads);
        commands.Children.Add(layout);
        var content = new StackPanel { Spacing = 10 };
        panel.Children.Add(content);
        Sections.Children.Add(panel);
        List<CinemaCard>? episodes = null;
        CancellationTokenSource? load = null;
        CinemaEpisodeSequence? queue = null;
        CinemaCard? lastWatchedEpisode = null;
        CancellationToken episodeToken = token;
        int shown = previewCount;
        var grid = new Grid { ColumnSpacing = 12, RowSpacing = 16 };
        AutomationProperties.SetAutomationId(grid, "CinemaEpisodeGrid");
        double width = ContentWidth;
        bool syncingMode = false;
        bool noEpisodeArtwork = false;
        bool? compactCards = null;
        var episodePresentations = new List<Action<bool>>();

        (ToggleButton Button, FrameworkElement Mark) Mode(string id, string hint, string caption)
        {
            var item = (ToggleButton)((DataTemplate)Root.Resources["CinemaEpisodeModeButton"]).LoadContent();
            var selected = new FontIcon { Glyph = "\uE73E", FontSize = 10, MinWidth = 10, Opacity = 0 };
            var content = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 4 };
            content.Children.Add(selected);
            content.Children.Add(Label(caption));
            item.Content = content;
            item.IsEnabled = false;
            AutomationProperties.SetAccessibilityView(selected, AccessibilityView.Raw);
            AutomationProperties.SetAutomationId(item, id);
            Hint(item, hint);
            return (item, selected);
        }

        void Layout(double actualWidth)
        {
            width = actualWidth;
            bool tight = actualWidth < 545 || _ui.TextScaleFactor > 1.35;
            Grid.SetRow(commands, tight ? 1 : 0);
            Grid.SetColumn(commands, tight ? 0 : 1);
            commands.HorizontalAlignment = tight ? HorizontalAlignment.Left : HorizontalAlignment.Right;
            var numberMode = _preferences.Numbers;
            var textFirst = !numberMode && noEpisodeArtwork && actualWidth < 660;
            if (compactCards != textFirst)
            {
                compactCards = textFirst;
                foreach (var present in episodePresentations) present(textFirst);
            }
            grid.RowSpacing = textFirst ? 8 : 16;
            var rowWidth = numberMode ? 74d : 238d;
            int columns = Math.Max(1, (int)Math.Floor((actualWidth + grid.ColumnSpacing) / (rowWidth + grid.ColumnSpacing)));
            if (!numberMode && actualWidth >= 460) columns = Math.Max(2, columns);
            grid.ColumnDefinitions.Clear();
            grid.RowDefinitions.Clear();
            for (var index = 0; index < columns; index++)
                grid.ColumnDefinitions.Add(new ColumnDefinition());
            for (var index = 0; index < grid.Children.Count; index++)
            {
                if (index % columns == 0) grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
                Grid.SetColumn((FrameworkElement)grid.Children[index], index % columns);
                Grid.SetRow((FrameworkElement)grid.Children[index], index / columns);
            }
        }

        void ShowEpisodes()
        {
            SyncMode();
            if (episodes is null || queue is null || episodeToken.IsCancellationRequested) return;
            var activeQueue = queue;
            var activeToken = episodeToken;
            grid.Children.Clear();
            episodePresentations.Clear();
            compactCards = null;
            var existingMore = content.Children.OfType<Button>().FirstOrDefault();
            if (existingMore is not null) content.Children.Remove(existingMore);
            foreach (var episode in episodes.Take(shown))
            {
                bool resume = ReferenceEquals(episode, lastWatchedEpisode);
                if (!_preferences.Numbers)
                {
                    var tile = Tile(episode, true, activeToken, activeQueue, resume);
                    AutomationProperties.SetItemStatus(tile, EpisodeStatus(episode, resume));
                    if (tile is Button button) button.Style = (Style)Root.Resources["CinemaEpisodeArtworkButtonStyle"];
                    if (noEpisodeArtwork && tile is Button compactButton)
                    {
                        var standard = compactButton.Content;
                        var text = BuildTextEpisode(episode, resume);
                        var normalAlignment = compactButton.VerticalAlignment;
                        var normalContentAlignment = compactButton.VerticalContentAlignment;
                        episodePresentations.Add(useText =>
                        {
                            compactButton.Content = useText ? text : standard;
                            compactButton.VerticalAlignment = useText ? VerticalAlignment.Stretch : normalAlignment;
                            compactButton.VerticalContentAlignment = useText ? VerticalAlignment.Stretch : normalContentAlignment;
                        });
                    }
                    grid.Children.Add(tile);
                    continue;
                }

                var label = episode.EpisodeNumber?.ToString(CultureInfo.CurrentCulture) ?? episode.Title;
                var number = Command(label, () => _ = PlayCardAsync(episode, activeToken, queue: activeQueue));
                number.Style = (Style)Root.Resources["CinemaNavigationButtonStyle"];
                number.IsEnabled = episode.CanPlay;
                number.Padding = new Thickness(8, 0, 8, 0);
                number.MinHeight = 38;
                number.Height = double.NaN;
                var name = episode.EpisodeNumber is { } episodeNumber
                    ? english ? $"Episode {episodeNumber} · {episode.Title}" : $"第 {episodeNumber} 集 · {episode.Title}"
                    : episode.Title;
                Hint(number, name);
                var status = EpisodeStatus(episode, resume);
                AutomationProperties.SetItemStatus(number, status);
                if (resume) ToolTipService.SetToolTip(number, name + " · " + status);
                var numberLabel = Label(label, 14, resume);
                numberLabel.TextAlignment = TextAlignment.Center;
                var numberBody = new Grid { ColumnSpacing = resume ? 4 : 0, HorizontalAlignment = HorizontalAlignment.Center };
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
                grid.Children.Add(number);
            }
            if (episodes.Count > shown)
            {
                var more = Command("显示更多剧集", () =>
                {
                    int firstNew = shown;
                    shown += previewCount;
                    ShowEpisodes();
                    if (firstNew < grid.Children.Count && grid.Children[firstNew] is Control next) next.Focus(FocusState.Keyboard);
                });
                content.Children.Add(more);
            }
            Layout(width);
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
            if (playback is DetailActionFlow retiring) retiring.ClearPrimary();
            downloads.Content = null;
            content.Children.Clear();
            grid.Children.Clear();
            episodes = null;
            queue = null;
            lastWatchedEpisode = null;
            episodePresentations.Clear();
            compactCards = null;
            noEpisodeArtwork = false;
            count.Text = "";
            graphic.IsEnabled = numeric.IsEnabled = false;
            content.Children.Add(Label("正在读取本季剧集…", 14, muted: true));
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
                var resume = pageItems.FirstOrDefault(x => x.ContinueVersion != null && x.CanPlay)?.ContinueVersion ?? card.ContinueVersion;
                var match = pageItems.FirstOrDefault(x => x.Ref == resume?.Item && x.CanPlay);
                var activeQueue = new CinemaEpisodeSequence(_service, pageItems, card.Title);
                bool unresolved = match == null && resume != null && (card.SeasonNumber == null || card.SeasonNumber == season.Number);
                var target = unresolved ? null : match ?? pageItems.FirstOrDefault(x => x.CanPlay);
                episodes = pageItems;
                noEpisodeArtwork = pageItems.All(episode => episode.Backdrop is null && episode.Poster is null);
                queue = activeQueue;
                // Preserve the same scoped version through episode actions until the season retires.
                episodeToken = selectedToken;
                // The first playable fallback is only the primary action's target, not history.
                lastWatchedEpisode = match;
                count.Text = pageItems.Count == 0 ? "" : $"共 {pageItems.Count} 集";
                graphic.IsEnabled = numeric.IsEnabled = pageItems.Count != 0;
                content.Children.Clear();
                if (CanDownload && pageItems.Count > 0)
                    downloads.Content = Command("按季下载", () => _ = ChooseDownloadAsync(card, season, selectedToken), "download-simple");
                if (target != null)
                {
                    var caption = target.EpisodeNumber is { } number ? $"第 {number} 集" : target.Title;
                    var primary = Command((match != null ? "继续观看 " : "播放 ") + caption,
                        () => _ = match != null && resume != null ? StartAsync(resume, false, selectedToken, activeQueue) : PlayCardAsync(target, selectedToken, queue: activeQueue), "play", true);
                    AutomationProperties.SetAutomationId(primary, "CinemaDetailPrimary");
                    playback.Children.Add(primary);
                    if (target.EpisodeNumber is null && playback is DetailActionFlow detailPlayback)
                        detailPlayback.FitPrimary(primary, match != null ? "继续观看" : "播放本集");
                    playback.Children.Add(Command("选择片源", () => _ = PlayCardAsync(target, selectedToken, choose: true, queue: activeQueue)));
                    if (CanDownload) playback.Children.Add(Command("下载本集", () => _ = ChooseDownloadAsync(target, null, selectedToken), "download-simple"));
                }
                else playback.Children.Add(Label(unresolved ? "上次的片源不可用，请重新选集。" : "本季暂无可播放的剧集", muted: true, lines: 2));
                if (pageItems.Count > 0)
                {
                    shown = previewCount;
                    content.Children.Add(grid);
                    ShowEpisodes();
                }
                else content.Children.Add(Label("本季还没有剧集。", 14, muted: true));
            }
            catch (OperationCanceledException) when (selectedToken.IsCancellationRequested) { }
            catch (Exception error)
            {
                if (!CanPublish()) return;
                content.Children.Clear();
                content.Children.Add(Label(Explain(error), 14, muted: true, lines: 3));
                content.Children.Add(Command("重试读取本季", () => _ = ReadSeasonAsync(season)));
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

    private Grid BuildTextEpisode(CinemaCard episode, bool resume)
    {
        var row = new Grid { Padding = new Thickness(11, 9, 12, 9), ColumnSpacing = 10, MinHeight = 64,
            CornerRadius = new CornerRadius(9), UseLayoutRounding = true };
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
        var heading = Label(episode.Title, 15, true, lines: 2);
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
        var heading = Label("演职人员", 21, true);
        AutomationProperties.SetHeadingLevel(heading, AutomationHeadingLevel.Level2);
        Sections.Children.Add(heading);
        var people = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 14 };
        foreach (var credit in credits.Take(32))
        {
            var person = new StackPanel { Spacing = 5, Width = 108 };
            var portrait = new Grid { Height = 92, CornerRadius = new CornerRadius(9) };
            if (!_access.HighContrast) portrait.Background = FilmPlaceholderBrush;
            portrait.Children.Add(new FontIcon { Glyph = "", FontSize = 22, Opacity = _access.HighContrast ? 1 : .58,
                HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center });
            if (credit.Portrait is { } source)
            {
                var image = new Image { Stretch = Stretch.UniformToFill };
                portrait.Children.Add(image);
                LoadVisibleArtwork(image, source, token);
            }
            person.Children.Add(portrait);
            person.Children.Add(Label(credit.Name, strong: true));
            if (!string.IsNullOrWhiteSpace(credit.Role)) person.Children.Add(Label(credit.Role, 12, muted: true));
            if (_service is ICinemaDiscoveryService discovery && discovery.GetPerson(credit) is { } reference)
            {
                var profile = new Button { Content = person, Padding = new Thickness(0), BorderThickness = new Thickness(0),
                    Background = new SolidColorBrush(Microsoft.UI.Colors.Transparent), VerticalAlignment = VerticalAlignment.Top };
                Hint(profile, "查看人物作品 · " + reference.Name);
                profile.Click += (_, _) => Go(new(Person: reference));
                people.Children.Add(profile);
            }
            else people.Children.Add(person);
        }
        Sections.Children.Add(new ScrollViewer { Content = people, HorizontalScrollMode = ScrollMode.Enabled,
            HorizontalScrollBarVisibility = ScrollBarVisibility.Auto, VerticalScrollBarVisibility = ScrollBarVisibility.Disabled });
    }

    private async Task PlayCardAsync(CinemaCard card, CancellationToken token, bool choose = false, CinemaEpisodeSequence? queue = null)
    {
        if (_starting || token.IsCancellationRequested) return;
        if (card.ContinueVersion != null && !choose) { await StartAsync(card.ContinueVersion, false, token, queue); return; }
        if (card.Ref.Kind == "series") { Go(new(Card: card)); return; }
        _starting = true;
        CinemaVersion? version = null;
        bool fromStart = false;
        try
        {
            var options = new List<CinemaVersion>();
            var cursors = new HashSet<string>(StringComparer.Ordinal);
            string? cursor = null;
            do
            {
                var data = await _service.GetVersionsAsync(card.Ref, cursor, token);
                token.ThrowIfCancellationRequested();
                options.AddRange(data.Items);
                cursor = data.NextCursor;
            } while (cursor != null && cursors.Add(cursor));
            if (!options.Any(v => v.Availability == "available")) { Warn("当前作品暂无可用片源。"); return; }
            if (options.Count == 1 && !choose) version = options[0];
            else
            {
                var list = new ListView { MaxHeight = 380, MinWidth = 320, SelectionMode = ListViewSelectionMode.Single };
                foreach (var option in options)
                {
                    var row = new StackPanel { Spacing = 4, Padding = new Thickness(6) };
                    row.Children.Add(Label(option.DisplayName, 14, true, lines: 2));
                    row.Children.Add(Label(string.Join(" · ", new[] { option.EditionName, option.SourceLabel, option.Resolution,
                        option.Size is long bytes ? DownloadPresentationPolicy.FormatBytes(bytes) : null }.Where(t => !string.IsNullOrWhiteSpace(t))), 12, muted: true));
                    if (option.Availability != "available") row.Children.Add(Label("当前不可用", 12, muted: true));
                    else if (option.Id == card.ContinueVersion?.Id && card.ContinueVersion.Position is { } at)
                        row.Children.Add(Label($"上次观看 · {(int)at.TotalMinutes}:{at.Seconds:00}", 13, true));
                    list.Items.Add(new ListViewItem { Content = row, IsEnabled = option.Availability == "available" });
                }
                var selected = options.FindIndex(v => v.Availability == "available" && v.Id == card.ContinueVersion?.Id);
                if (selected < 0) selected = options.FindIndex(v => v.Availability == "available" && v.IsDefault);
                list.SelectedIndex = selected < 0 ? options.FindIndex(v => v.Availability == "available") : selected;
                var dialog = new ContentDialog { XamlRoot = Root.XamlRoot, RequestedTheme = ElementTheme.Dark,
                    Title = "选择片源", PrimaryButtonText = "播放", CloseButtonText = "取消", Content = list };
                void UpdateChoice()
                {
                    bool resumable = list.SelectedIndex >= 0 && options[list.SelectedIndex].Id == card.ContinueVersion?.Id &&
                        card.ContinueVersion.Position > TimeSpan.Zero;
                    dialog.IsPrimaryButtonEnabled = list.SelectedIndex >= 0;
                    dialog.PrimaryButtonText = resumable ? "继续播放" : "播放";
                    dialog.SecondaryButtonText = resumable ? "从头播放" : "";
                }
                list.SelectionChanged += (_, _) => UpdateChoice();
                UpdateChoice();
                var result = await dialog.ShowAsync().AsTask(token);
                if (result != ContentDialogResult.None && list.SelectedIndex >= 0)
                {
                    version = options[list.SelectedIndex];
                    fromStart = result == ContentDialogResult.Secondary;
                    if (version.Id == card.ContinueVersion?.Id) version = card.ContinueVersion;
                }
            }
        }
        catch (Exception e) { if (!token.IsCancellationRequested) Warn(Explain(e)); }
        finally { _starting = false; }
        if (version != null) await StartAsync(version, fromStart, token, queue);
    }

    private async Task StartAsync(CinemaVersion version, bool fromStart, CancellationToken token, CinemaEpisodeSequence? queue = null)
    {
        if (_starting || token.IsCancellationRequested || version.Item.Scope != _scope) return;
        _starting = true;
        try
        {
            var lease = await _service.OpenPlaybackAsync(version, fromStart, token);
            if (token.IsCancellationRequested) { await lease.DisposeAsync(); return; }
            // OpenAsync takes ownership even on failure. Page changes must not cancel accepted playback.
            var session = await _player.OpenAsync(new PlaybackOpenRequest(new CinemaPlaybackInput(lease, queue), lease.ResumePosition), CancellationToken.None);
            if (!_closed) _ = RefreshAfterPlaybackAsync(session, version.Item.Scope, _lifetime.Token);
        }
        catch (Exception error) { if (!token.IsCancellationRequested) Warn(Explain(error)); }
        finally { _starting = false; }
    }

    private async Task RefreshAfterPlaybackAsync(IPlaybackSession session, CinemaScope scope, CancellationToken token)
    {
        try
        {
            // The last progress acknowledgement precedes completion of the session stream.
            await foreach (var _ in session.WatchAsync(token)) { }
            if (_closed || scope != _scope || token.IsCancellationRequested) return;
            if (_page.Card is { } card)
            {
                _page = _page with { Card = card with { ContinueVersion = null }, Offset = Scroll.VerticalOffset };
                try { await _service.GetHomeAsync(scope, token); }
                catch (FilewayException) { /* Detail stays available if one row is offline. */ }
            }
            if (!_closed && _scope == scope && _page.Query == null && _page.Library == null)
            {
                _page = _page with { Offset = Scroll.VerticalOffset };
                await RenderAsync();
            }
        }
        catch (OperationCanceledException) { }
        catch (Exception) { if (!_closed && scope == _scope) Warn("请刷新当前页面以查看最新进度。"); }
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
