using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;

namespace Fileway.App.Controls.Playback;

public sealed partial class ScreenboxPlayerControls
{
    private Flyout? _cinemaPicker;

    private CinemaEpisodePanel? _episodePanel;

    internal void ShowCinemaEpisodes(CinemaEpisodeSequence queue, CinemaVersion current, Action<CinemaItemRef> select)
    {
        if (_disposed || _audioOnly || queue.Find(current.Item) is null) return;
        var flyout = new Flyout();
        var panel = new CinemaEpisodePanel(queue, current, _snapshot, target =>
        {
            if (_cinemaPicker != flyout || !ReferenceEquals(current, _cinemaVersion)) return;
            CloseSettingsFlyout(flyout);
            select(target);
        }, () => CloseSettingsFlyout(flyout));
        _cinemaPicker = flyout;
        _episodePanel = panel;
        flyout.Content = panel;
        ShowFlyout(flyout, MoreButton, () =>
        {
            panel.Dispose();
            if (_cinemaPicker != flyout) return;
            _cinemaPicker = null;
            _episodePanel = null;
        });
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
        long latestRefresh = 0;
        async Task RefreshAsync(bool force)
        {
            if (done.Task.IsCompleted || token.IsCancellationRequested) return;
            long request = ++latestRefresh;
            bool CanPublish() => DirectoryPickerRefreshPolicy.CanPublish(
                request, latestRefresh, done.Task.IsCompleted, token.IsCancellationRequested);
            status.Text = "正在读取目录…";
            refresh.IsEnabled = false;
            try
            {
                var result = await load(force);
                if (!CanPublish()) return;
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
            catch (Exception error)
            {
                if (!CanPublish()) return;
                var feedback = DirectoryPickerRefreshPolicy.AfterFailure(error, subtitles, items.Count > 0);
                if (feedback.ClearRows)
                {
                    items = [];
                    list.ItemsSource = null;
                    list.SelectedIndex = -1;
                }
                status.Text = feedback.Message;
            }
            finally { if (CanPublish()) refresh.IsEnabled = true; }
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
