using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;

namespace Fileway.App.Views;

public sealed partial class CinemaWindow
{
    private async Task DetailAsync(CinemaCard selection, CancellationToken token)
    {
        var detail = await _service.GetDetailAsync(selection.Ref, token);
        token.ThrowIfCancellationRequested();
        var card = detail.Card;
        var panel = Feature(card, token, true);
        Scene.Height = Math.Clamp(Root.ActualHeight * .6, 400, 610);
        panel.Margin = new Thickness(0, 52, 0, 6);
        var actions = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 12 };
        var resume = card.ContinueVersion;
        if (resume is not null && detail.Seasons.Count == 0)
            actions.Children.Add(Command("继续观看", () => _ = StartAsync(resume, false, token), "play", true));
        else if (detail.Seasons.Count == 0 && card.CanPlay)
            actions.Children.Add(Command("播放", () => _ = PlayCardAsync(card, token), "play", true));
        if (detail.Seasons.Count == 0 && card.CanPlay)
            actions.Children.Add(Command("选择片源", () => _ = PlayCardAsync(card, token, choose: true)));
        if (CanDownload && detail.CanDownload && detail.Seasons.Count == 0)
            actions.Children.Add(Command("下载原画", () => _ = ChooseDownloadAsync(card, null, token), "download-simple"));
        panel.Children.Add(actions);
        Sections.Children.Add(panel);

        if (detail.Seasons.Count > 0)
        {
            var controls = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 12 };
            var seasons = new ComboBox { MinWidth = 126 };
            Hint(seasons, "选择季");
            foreach (var season in detail.Seasons) seasons.Items.Add(season.Label);
            var current = detail.Seasons.FirstOrDefault(s => s.Id == _page.Season) ??
                detail.Seasons.FirstOrDefault(s => s.Number == (card.SeasonNumber ?? selection.SeasonNumber)) ?? detail.Seasons[0];
            seasons.SelectedIndex = detail.Seasons.ToList().IndexOf(current);
            _page = _page with { Season = current.Id };
            seasons.SelectionChanged += (_, _) =>
            {
                if (seasons.SelectedIndex < 0 || token.IsCancellationRequested) return;
                _page = _page with { Season = detail.Seasons[seasons.SelectedIndex].Id, Offset = 0 };
                _ = RenderAsync();
            };
            controls.Children.Add(seasons);
            controls.Children.Add(Command(_preferences.Numbers ? "详细选集" : "编号选集", () =>
            {
                // A previous read may have been unavailable. A successful no-op has no
                // change notification, but this view must still adopt the confirmed value.
                var requested = !_preferences.Numbers;
                if (UiPreferences.SetCinemaNumbers(_preferencesKey, requested))
                    OnCinemaNumbersChanged(_preferencesKey, requested);
                else Warn("选集样式未保存，请检查本机设置后重试。");
            }));
            Sections.Children.Add(controls);
            // Season navigation must never reuse a play command for the preceding season.
            actions.Children.Clear();
            if (!panel.Children.Contains(actions)) panel.Children.Add(actions);
            var episodes = new List<CinemaCard>();
            string? cursor = null;
            var seen = new HashSet<string>(StringComparer.Ordinal);
            do
            {
                var data = await _service.GetEpisodesAsync(current, cursor, token);
                token.ThrowIfCancellationRequested();
                episodes.AddRange(data.Items);
                cursor = data.NextCursor;
            } while (cursor != null && seen.Add(cursor));
            resume = episodes.FirstOrDefault(x => x.ContinueVersion != null && x.CanPlay)?.ContinueVersion ?? resume;
            var match = episodes.FirstOrDefault(x => x.Ref == resume?.Item && x.CanPlay);
            var queue = new CinemaEpisodeSequence(_service, episodes, card.Title);
            if (CanDownload && episodes.Count > 0)
                controls.Children.Add(Command("按季下载", () => _ = ChooseDownloadAsync(card, current, token), "download-simple"));
            bool unresolved = match == null && resume != null && (card.SeasonNumber == null || card.SeasonNumber == current.Number);
            var target = unresolved ? null : match ?? episodes.FirstOrDefault(x => x.CanPlay);
            if (target != null)
            {
                var caption = target.EpisodeNumber is { } number ? $"第 {number} 集" : target.Title;
                actions.Children.Add(Command((match != null ? "继续观看 " : "播放 ") + caption,
                    () => _ = match != null && resume != null ? StartAsync(resume, false, token, queue) : PlayCardAsync(target, token, queue: queue), "play", true));
                actions.Children.Add(Command("选择片源", () => _ = PlayCardAsync(target, token, choose: true, queue: queue)));
                if (CanDownload) actions.Children.Add(Command("下载本集", () => _ = ChooseDownloadAsync(target, null, token), "download-simple"));
            }
            else actions.Children.Add(Label(unresolved ? "上次的片源不可用，请重新选集。" : "本季暂无可播放的剧集", muted: true));
            var strip = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 12 };
            foreach (var episode in episodes)
            {
                var item = _preferences.Numbers
                    ? Command(episode.EpisodeNumber?.ToString(System.Globalization.CultureInfo.CurrentCulture) ?? episode.Title, () => _ = PlayCardAsync(episode, token, queue: queue))
                    : Tile(episode, true, token, queue);
                item.Width = _preferences.Numbers ? 56 : 230;
                if (item is Control control)
                {
                    if (episode == target) control.Background = new SolidColorBrush(Windows.UI.Color.FromArgb(100, 23, 103, 232));
                    control.IsEnabled = episode.CanPlay;
                }
                Hint(item, episode.Title + (episode.CanPlay ? " · 播放" : " · 暂不可用"));
                strip.Children.Add(item);
            }
            var episodeScroll = new ScrollViewer { Content = strip, HorizontalScrollMode = ScrollMode.Enabled,
                HorizontalScrollBarVisibility = ScrollBarVisibility.Auto, VerticalScrollBarVisibility = ScrollBarVisibility.Disabled };
            var selected = target == null ? -1 : episodes.IndexOf(target);
            if (selected > 0) episodeScroll.Loaded += (_, _) => episodeScroll.ChangeView(selected * (_preferences.Numbers ? 68 : 242), null, null, true);
            Sections.Children.Add(episodeScroll);
        }
        AddRelationships(card, actions, token);
        if (detail.Credits.Count > 0)
        {
            Sections.Children.Add(Label("演职人员", 19, true));
            var people = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 16 };
            foreach (var credit in detail.Credits.Take(32))
            {
                var person = new StackPanel { Spacing = 5, Width = 108 };
                if (credit.Portrait != null)
                {
                    var image = new Image { Stretch = Stretch.UniformToFill };
                    person.Children.Add(new Border { Height = 108, CornerRadius = new CornerRadius(10), Child = image });
                    LoadVisibleArtwork(image, credit.Portrait, token);
                }
                person.Children.Add(Label(credit.Name, strong: true));
                if (!string.IsNullOrEmpty(credit.Role)) person.Children.Add(Label(credit.Role, 12, muted: true));
                if (_service is ICinemaDiscoveryService discovery && discovery.GetPerson(credit) is { } reference)
                {
                    var profile = new Button { Content = person, Padding = new Thickness(0), BorderThickness = new Thickness(0),
                        Background = new SolidColorBrush(Microsoft.UI.Colors.Transparent) };
                    Hint(profile, "查看人物作品 · " + reference.Name);
                    profile.Click += (_, _) => Go(new(Person: reference));
                    people.Children.Add(profile);
                }
                else people.Children.Add(person);
            }
            Sections.Children.Add(new ScrollViewer { Content = people, HorizontalScrollMode = ScrollMode.Enabled,
                HorizontalScrollBarVisibility = ScrollBarVisibility.Auto, VerticalScrollBarVisibility = ScrollBarVisibility.Disabled });
        }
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
