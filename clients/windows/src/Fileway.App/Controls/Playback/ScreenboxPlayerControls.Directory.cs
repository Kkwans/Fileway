using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;

namespace Fileway.App.Controls.Playback;

public sealed partial class ScreenboxPlayerControls
{
    private Flyout? _cinemaPicker;

    internal void ShowCinemaEpisodes(CinemaEpisodeSequence queue, CinemaVersion current, Action<CinemaItemRef> select)
    {
        if (_disposed || _audioOnly || queue.Find(current.Item) is null) return;
        var panel = new StackPanel { Width = 344, Margin = new Thickness(16), Spacing = 10 };
        panel.Children.Add(new TextBlock { Text = "选集", FontSize = 16, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold });
        var list = new ListView { Height = 300, SelectionMode = ListViewSelectionMode.Single, IsItemClickEnabled = true };
        AutomationProperties.SetName(list, "剧集列表");
        panel.Children.Add(list);
        var rows = new string[queue.Episodes.Count];
        var labels = new HashSet<string>(StringComparer.Ordinal);
        int playing = -1;
        for (int i = 0; i < rows.Length; i++)
        {
            var card = queue.Episodes[i];
            if (card.Ref == current.Item) playing = i;
            string season = card.SeasonNumber is int n ? $"第 {n} 季  " : "";
            string episode = card.EpisodeNumber is int e ? $"第 {e} 集" : $"第 {i + 1} 项";
            string state = playing == i ? "  ·  正在播放" : !card.CanPlay || card.Availability != "available" ? "  ·  暂不可用" : "";
            rows[i] = $"{season}{episode}{state}\n{card.Title}";
            // ItemClick returns the displayed string. Disambiguate duplicate episode labels.
            while (!labels.Add(rows[i])) rows[i] += $"  ·  第 {i + 1} 项";
        }
        var flyout = new Flyout { Content = panel };
        list.ContainerContentChanging += (_, args) =>
        {
            if (args.InRecycleQueue || args.ItemIndex < 0 || args.ItemIndex >= rows.Length) return;
            var card = queue.Episodes[args.ItemIndex];
            args.ItemContainer.IsEnabled = card.CanPlay && card.Availability == "available";
            ToolTipService.SetToolTip(args.ItemContainer, rows[args.ItemIndex]);
        };
        list.ItemsSource = rows;
        list.SelectedIndex = playing;
        list.ItemClick += (_, args) =>
        {
            if (_cinemaPicker != flyout || !ReferenceEquals(current, _cinemaVersion)) return;
            int index = list.Items.IndexOf(args.ClickedItem);
            if (index < 0 || index == playing || index >= queue.Episodes.Count) return;
            var card = queue.Episodes[index];
            if (!card.CanPlay || card.Availability != "available") return;
            CloseSettingsFlyout(flyout);
            select(card.Ref);
        };
        _cinemaPicker = flyout;
        ShowFlyout(flyout, MoreButton, () => { if (_cinemaPicker == flyout) _cinemaPicker = null; });
        if (playing >= 0) list.ScrollIntoView(rows[Math.Max(0, playing - 2)], ScrollIntoViewAlignment.Leading);
    }

    internal async Task<RemoteResourceRef?> PickDirectoryItemAsync(bool subtitles,
        Func<bool, Task<IReadOnlyList<RemoteMediaOption>>> load, CancellationToken token)
    {
        var panel = new StackPanel { Width = 350, Margin = new Thickness(16), Spacing = 10 };
        var header = new Grid();
        var title = subtitles ? "同目录字幕" : "同目录视频";
        header.Children.Add(new TextBlock { Text = title, VerticalAlignment = VerticalAlignment.Center,
            FontSize = 16, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold });
        var refresh = new Button { Content = "刷新", HorizontalAlignment = HorizontalAlignment.Right };
        AutomationProperties.SetName(refresh, "刷新" + title);
        header.Children.Add(refresh);
        panel.Children.Add(header);
        var status = new TextBlock { FontSize = 12, Opacity = 0.85, Height = 36, TextWrapping = TextWrapping.Wrap };
        AutomationProperties.SetLiveSetting(status, Microsoft.UI.Xaml.Automation.Peers.AutomationLiveSetting.Polite);
        panel.Children.Add(status);
        var list = new ListView { Height = 302, SelectionMode = ListViewSelectionMode.Single, IsItemClickEnabled = true };
        AutomationProperties.SetName(list, title);
        panel.Children.Add(list);

        var flyout = new Flyout { Content = panel };
        var done = new TaskCompletionSource<RemoteResourceRef?>(TaskCreationOptions.RunContinuationsAsynchronously);
        IReadOnlyList<RemoteMediaOption> items = [];
        async Task RefreshAsync(bool force)
        {
            status.Text = "正在读取目录…";
            refresh.IsEnabled = false;
            try
            {
                var result = await load(force);
                if (done.Task.IsCompleted || token.IsCancellationRequested) return;
                items = result;
                int current = -1;
                // Keep the ListView virtualized. A large folder must not create one XAML tree per file.
                var rows = new string[items.Count];
                for (int i = 0; i < items.Count; i++)
                {
                    var item = items[i];
                    if (item.IsCurrent) current = i;
                    rows[i] = $"{i + 1}.  {item.Resource.DisplayName}\n{(item.IsCurrent ? "正在播放  ·  " : "")}{DownloadPresentationPolicy.FormatBytes(item.Size)}";
                }
                list.ItemsSource = rows;
                list.SelectedIndex = current;
                if (current >= 0) list.ScrollIntoView(rows[Math.Max(0, current - 2)], ScrollIntoViewAlignment.Leading);
                status.Text = items.Count == 0 ? "未找到" + title + "。"
                    : current >= 0 ? $"正在播放第 {current + 1} 项，共 {items.Count} 项。选择其他视频即可切换。"
                    : subtitles ? $"共 {items.Count} 项，优先显示同名字幕。选择即可加载。"
                    : $"共 {items.Count} 项，当前文件未在目录中找到。";
            }
            catch (OperationCanceledException) when (token.IsCancellationRequested || done.Task.IsCompleted) { }
            catch (Exception)
            {
                if (!done.Task.IsCompleted)
                    status.Text = items.Count > 0 ? "刷新失败，仍可使用上次读取的列表。" : "读取失败，请检查连接后刷新。";
            }
            finally { if (!done.Task.IsCompleted) refresh.IsEnabled = true; }
        }
        list.ItemClick += (_, args) =>
        {
            int index = list.Items.IndexOf(args.ClickedItem);
            if (index >= 0 && index < items.Count && !items[index].IsCurrent)
            {
                done.TrySetResult(items[index].Resource);
                CloseSettingsFlyout(flyout);
            }
        };
        list.ContainerContentChanging += (_, args) =>
        {
            if (!args.InRecycleQueue && args.Item is string row) ToolTipService.SetToolTip(args.ItemContainer, row);
        };
        refresh.Click += async (_, _) => await RefreshAsync(true);
        ShowFlyout(flyout, MoreButton, () => done.TrySetResult(null));
        using var registration = token.Register(() => DispatcherQueue.TryEnqueue(() =>
        {
            done.TrySetResult(null);
            CloseSettingsFlyout(flyout);
        }));
        if (!done.Task.IsCompleted) _ = RefreshAsync(false);
        return await done.Task;
    }
}
