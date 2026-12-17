using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;
using Windows.Storage.Pickers;

namespace Fileway.App.Views;

public sealed partial class CinemaWindow
{
    private readonly List<OfflineCopy> _copies = [];
    private bool _indexUnreadable;
    private CancellationTokenSource? _download;
    private bool _choosingDownload;
    private string _transferStatus = "";
    private string _transferDetail = "";
    private double _transferProgress;
    private TextBlock? _downloadTitle;
    private TextBlock? _downloadDetail;
    private ProgressBar? _downloadBar;

    private bool CanDownload => _scope.Source == CinemaSource.Fileway && _session.Permissions.Download &&
        _service is ICinemaDownloadService;

    private async Task ChooseDownloadAsync(CinemaCard card, CinemaSeason? season, CancellationToken token)
    {
        if (_choosingDownload || _download != null || token.IsCancellationRequested || !CanDownload)
        {
            if (_download != null) Go(new(Row: DownloadsRow));
            return;
        }
        _choosingDownload = true;
        try
        {
            var service = (ICinemaDownloadService)_service;
            var available = new List<CinemaVersion>();
            if (season != null)
                available.AddRange(await service.GetDownloadPlanAsync(card.Ref, season, token));
            else
            {
                string? cursor = null;
                var seen = new HashSet<string>(StringComparer.Ordinal);
                do
                {
                    var page = await _service.GetVersionsAsync(card.Ref, cursor, token);
                    token.ThrowIfCancellationRequested();
                    available.AddRange(page.Items.Where(v => v.Availability == "available"));
                    cursor = page.NextCursor;
                    if (cursor != null && (seen.Count >= 128 || !seen.Add(cursor)))
                        throw new FilewayException(new ErrorInfo(ErrorCode.ProtocolMismatch, "片源列表不完整，请刷新后重新选择。"));
                } while (cursor != null);
            }
            token.ThrowIfCancellationRequested();
            // Playback and original download have different prerequisites. Keep the server's
            // season plan intact, and never present definitively ineligible entries as selectable.
            int unverified = 0;
            available.RemoveAll(version =>
            {
                if (service.OriginalChoice(version) == CinemaOriginalChoice.CanSelect) return false;
                unverified++;
                return true;
            });
            if (available.Count == 0)
            {
                Warn(unverified > 0 ? "这些片源的文件信息未通过原画下载核对。请刷新后重试。"
                    : "没有获得原画下载授权的片源。");
                return;
            }
            var list = new ListView
            {
                SelectionMode = season == null ? ListViewSelectionMode.Single : ListViewSelectionMode.Multiple,
                MaxHeight = 324, MinWidth = 340, MaxWidth = 510,
            };
            foreach (var option in available)
            {
                var fields = new StackPanel { Spacing = 4, Padding = new Thickness(4, 6, 4, 6) };
                fields.Children.Add(Label(option.DisplayName, strong: true, lines: 2));
                fields.Children.Add(Label(string.Join("  ·  ", new[] { option.EditionName, option.Resolution,
                    option.Size is long bytes ? DownloadPresentationPolicy.FormatBytes(bytes) : null }.Where(x => !string.IsNullOrEmpty(x))), 12, muted: true));
                list.Items.Add(new ListViewItem { Content = fields, Tag = option });
            }
            var note = Label("", 13, muted: true, lines: 3);
            var panel = new StackPanel { Spacing = 10 };
            panel.Children.Add(Label(season == null ? "选择要下载的原画版本。开始前还会复核授权。"
                : $"{season.Label} · 每集列出服务端推荐的原画版本，开始前还会复核授权。", muted: true, lines: 3));
            if (unverified > 0)
                panel.Children.Add(Label($"另有 {unverified} 个片源未通过原画下载核对，未列为可选。", muted: true, lines: 2));
            panel.Children.Add(list);
            panel.Children.Add(note);
            var dialog = new ContentDialog
            {
                XamlRoot = Root.XamlRoot, RequestedTheme = ElementTheme.Dark, Title = card.Title,
                Content = panel, PrimaryButtonText = "选择保存位置", CloseButtonText = "取消",
            };
            CinemaVersion[] Selected() => list.SelectedItems.Cast<ListViewItem>().Select(x => (CinemaVersion)x.Tag).ToArray();
            void Update()
            {
                var chosen = Selected();
                dialog.IsPrimaryButtonEnabled = chosen.Length != 0;
                var bytes = chosen.Sum(x => (decimal)(x.Size ?? 0));
                note.Text = $"已选 {chosen.Length} 项 · {DownloadPresentationPolicy.FormatBytes((long)Math.Min(bytes, long.MaxValue))}。同名文件不会覆盖。";
            }
            list.SelectionChanged += (_, _) => Update();
            if (season != null) list.SelectAll();
            else list.SelectedIndex = Math.Max(0, available.FindIndex(v => v.IsDefault));
            Update();
            if (await dialog.ShowAsync().AsTask(token) != ContentDialogResult.Primary || token.IsCancellationRequested) return;
            var selection = Selected();
            if (selection.Length == 0) return;
            if (!CanDownload || selection.Any(version => service.OriginalChoice(version) != CinemaOriginalChoice.CanSelect))
            {
                Warn("原画下载条件已变化，请重新核对后选择。");
                return;
            }
            var names = selection.Select(service.GetDownloadName).ToArray();
            if (names.Distinct(StringComparer.OrdinalIgnoreCase).Count() < names.Length)
            {
                Warn("所选片源的目标文件名相同，请分别选择保存目录。");
                return;
            }
            var picker = new FolderPicker { SuggestedStartLocation = PickerLocationId.Downloads };
            picker.FileTypeFilter.Add("*");
            WinRT.Interop.InitializeWithWindow.Initialize(picker, WinRT.Interop.WindowNative.GetWindowHandle(this));
            var folder = await picker.PickSingleFolderAsync().AsTask(token);
            if (folder == null || token.IsCancellationRequested) return;
            if (!Path.IsPathFullyQualified(folder.Path) || folder.Path.StartsWith(@"\\", StringComparison.Ordinal))
            { Warn("请选择本机可写文件夹。"); return; }
            var paths = names.Select(name => Path.Combine(folder.Path, name)).ToArray();
            if (paths.Any(path => File.Exists(path) || Directory.Exists(path)))
            { Warn("保存位置已有同名项目，本批没有开始。请选择其他位置。"); return; }
            var confirm = new ContentDialog
            {
                XamlRoot = Root.XamlRoot, RequestedTheme = ElementTheme.Dark,
                Title = $"下载 {paths.Length} 个原画文件？",
                Content = Label($"{note.Text}\n\n{folder.Path}\n\n下载期间请保留影视窗口。取消只停止尚未完成的文件。", lines: 10),
                PrimaryButtonText = "开始下载", CloseButtonText = "取消",
            };
            if (await confirm.ShowAsync().AsTask(token) != ContentDialogResult.Primary || token.IsCancellationRequested) return;
            var key = $"{card.Ref.LibraryId}/{card.Ref.ItemId}";
            _ = DownloadBatchAsync(service, selection, paths, key, card.Title, season?.Label);
        }
        catch (Exception error) { if (!token.IsCancellationRequested) Warn(Explain(error)); }
        finally { _choosingDownload = false; }
    }

    private const string DownloadsRow = "fileway-local-downloads";

    private async Task DownloadBatchAsync(ICinemaDownloadService service, CinemaVersion[] versions,
        string[] paths, string work, string title, string? season)
    {
        using var download = CancellationTokenSource.CreateLinkedTokenSource(_lifetime.Token);
        _download = download;
        _transferStatus = "正在准备下载";
        _transferDetail = title;
        _transferProgress = 0;
        Go(new(Row: DownloadsRow));
        int completed = 0;
        try
        {
            for (int i = 0; i < versions.Length; i++)
            {
                download.Token.ThrowIfCancellationRequested();
                int index = i;
                var version = versions[i];
                _transferStatus = $"正在下载 {i + 1} / {versions.Length}";
                _transferDetail = version.DisplayName;
                _transferProgress = 0;
                RefreshTransfer();
                var progress = new Progress<CinemaDownloadProgress>(state =>
                {
                    if (_closed || download != _download || completed != index) return;
                    _transferProgress = state.TotalBytes > 0 ? (double)state.ReceivedBytes / state.TotalBytes : 0;
                    _transferDetail = state.Verifying ? "正在校验文件…" : $"{version.DisplayName}    {DownloadPresentationPolicy.FormatBytes(state.ReceivedBytes)} / {DownloadPresentationPolicy.FormatBytes(state.TotalBytes)}";
                    RefreshTransfer();
                });
                await service.DownloadOriginalAsync(version, paths[i], progress, download.Token);
                completed++;
                if (_closed) return;
                var file = new FileInfo(paths[i]);
                var copy = new OfflineCopy(work, title, season, paths[i], file.Length, file.LastWriteTimeUtc.Ticks);
                if (!UiPreferences.TryRecordOfflineCopy(_preferencesKey, copy, out var recorded))
                {
                    // The file was published. Never describe it as missing, silently claim an
                    // indexed copy, or use a later download to replay this failed update.
                    _transferStatus = $"已保存 {completed} / {versions.Length} 项 · 下载记录未保存";
                    _transferDetail = "请从所选目录打开已保存的原画。为避免记录遗漏，未继续下载后续文件。";
                    return;
                }
                _copies.Clear();
                _copies.AddRange(recorded);
                _indexUnreadable = false;
            }
            _transferStatus = $"已完成 {completed} 项";
            _transferDetail = "原画已保存到本机。";
        }
        catch (Exception error)
        {
            if (_closed) return;
            _transferStatus = $"{(download.IsCancellationRequested ? "已取消" : "未能完成")} · 已保存 {completed} / {versions.Length}";
            _transferDetail = download.IsCancellationRequested ? "已保存文件不受影响。" : Explain(error);
        }
        finally
        {
            _download = null;
            if (!_closed && _page.Row == DownloadsRow) await RenderAsync();
        }
    }

    private void RefreshTransfer()
    {
        if (_page.Row != DownloadsRow || _downloadTitle == null || _downloadDetail == null || _downloadBar == null) return;
        _downloadTitle.Text = _transferStatus;
        _downloadDetail.Text = _transferDetail;
        _downloadBar.Value = Math.Clamp(_transferProgress, 0, 1);
    }

    private void ShowDownloads()
    {
        Sections.Children.Add(Label("下载管理", 24, true));
        if (_transferStatus.Length > 0)
        {
            var header = new StackPanel { Spacing = 8 };
            header.Children.Add(_downloadTitle = Label(_transferStatus, 17, true));
            header.Children.Add(_downloadDetail = Label(_transferDetail, muted: true, lines: 3));
            if (_download != null)
            {
                header.Children.Add(_downloadBar = new ProgressBar { Maximum = 1, Value = _transferProgress, Height = 5 });
                header.Children.Add(Command("取消本批下载", () => _download?.Cancel()));
            }
            Sections.Children.Add(header);
        }
        if (_indexUnreadable)
        {
            ShowMessage("暂时无法读取下载记录", "本机文件不受影响。请检查本机设置后重试。", () =>
            {
                if (_closed || !CanDownload || _page.Row != DownloadsRow) return;
                _indexUnreadable = !UiPreferences.TryGetOfflineCopies(_preferencesKey, out var copies);
                if (!_indexUnreadable) { _copies.Clear(); _copies.AddRange(copies); }
                _ = RenderAsync();
            });
        }
        else if (_copies.Count == 0 && _download == null && _transferStatus.Length == 0)
            ShowMessage("暂无下载", "打开作品详情，选择版本或剧集后保存原画。");
        foreach (var group in _copies.GroupBy(x => (x.Work, x.Title, x.Season)))
        {
            var section = new StackPanel { Spacing = 8 };
            section.Children.Add(Label(group.Key.Title + (group.Key.Season == null ? "" : " · " + group.Key.Season), 18, true));
            foreach (var entry in group)
            {
                var row = new Grid { ColumnSpacing = 16, MinHeight = 52 };
                row.ColumnDefinitions.Add(new ColumnDefinition());
                row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                var text = new StackPanel { Spacing = 3 };
                text.Children.Add(Label(Path.GetFileName(entry.Path), 14, true));
                text.Children.Add(Label(DownloadPresentationPolicy.FormatBytes(entry.Bytes), 12, muted: true));
                row.Children.Add(text);
                var play = Command("本机播放", () => _ = PlayLocalAsync(entry), "play");
                Grid.SetColumn(play, 1);
                row.Children.Add(play);
                section.Children.Add(row);
            }
            Sections.Children.Add(section);
        }
    }

    private async Task PlayLocalAsync(OfflineCopy entry)
    {
        try
        {
            if (!Path.IsPathFullyQualified(entry.Path) || entry.Path.StartsWith(@"\\", StringComparison.Ordinal) ||
                !FileTypePresentation.VideoExtensions.Contains(Path.GetExtension(entry.Path)))
            { Warn("这个位置无法直接播放，请从本机打开文件。"); return; }
            var file = new FileInfo(entry.Path);
            if (!file.Exists || file.Length != entry.Bytes || file.LastWriteTimeUtc.Ticks != entry.Modified)
            { Warn("本机文件已移动或被替换，请检查保存位置。"); return; }
            await _player.OpenAsync(new PlaybackOpenRequest(new LocalPlaybackInput(entry.Path, file.Name)), CancellationToken.None);
        }
        catch (Exception error) { if (!_closed) Warn(Explain(error)); }
    }
}
