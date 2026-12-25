using Fileway.App.Controls;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Automation.Peers;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Windows.Storage;
using Windows.Storage.Pickers;
using Windows.System;

namespace Fileway.App.Views;

public sealed partial class CinemaWindow
{
    private readonly List<OfflineCopy> _copies = [];
    private bool _indexUnreadable;
    private CancellationTokenSource? _download;
    private bool _choosingDownload;
    private bool _revealingOfflineCopy;
    private Func<string, Task<(StorageFile File, StorageFolder? Parent)>> _resolveOfflineSelection = ResolveOfflineSelectionAsync;
    private Func<StorageFolder, FolderLauncherOptions, Task<bool>> _launchOfflineSelection =
        (folder, options) => Launcher.LaunchFolderAsync(folder, options).AsTask();
    private string _transferStatus = "";
    private string _transferDetail = "";
    private string _transferWork = "";
    private CinemaDownloadProgress? _transferBytes;
    private TextBlock? _downloadTitle;
    private TextBlock? _downloadDetail;
    private TextBlock? _downloadBytes;
    private ProgressBar? _downloadBar;
    private StackPanel? _downloadLibrary;
    private TextBlock? _downloadCounter;
    private TextBlock? _downloadEmpty;
    private readonly Dictionary<(string Work, string Title, string? Season), StackPanel> _downloadGroups = [];
    private readonly Dictionary<string, SavedDownloadRow> _shownOfflinePaths = new(StringComparer.OrdinalIgnoreCase);

    private sealed class SavedDownloadRow(OfflineCopy entry, StackPanel group, Border body, TextBlock size, Button play, Button reveal)
    {
        internal OfflineCopy Entry { get; set; } = entry;
        internal StackPanel Group { get; set; } = group;
        internal Border Body { get; } = body;
        internal TextBlock Size { get; } = size;
        internal Button Play { get; } = play;
        internal Button Reveal { get; } = reveal;
    }

    private bool CanDownload => _scope.Source == CinemaSource.Fileway && _session.Permissions.Download &&
        _service is ICinemaDownloadService;

    private async Task ChooseDownloadAsync(CinemaCard card, CinemaSeason? season, CancellationToken token,
        IReadOnlyList<CinemaCard>? seasonEpisodes = null, string? episodeHeading = null)
    {
        if (_choosingDownload || _download != null || token.IsCancellationRequested || !CanDownload)
        {
            if (_download != null) Go(new(Row: DownloadsRow));
            return;
        }
        _choosingDownload = true;
        try
        {
            bool english = Localization.IsEnglish;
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
            Dictionary<string, CinemaCard>? episodesById = null;
            if (season != null && seasonEpisodes is { Count: > 0 })
            {
                episodesById = new Dictionary<string, CinemaCard>(StringComparer.Ordinal);
                foreach (var episode in seasonEpisodes)
                    episodesById.TryAdd(episode.Ref.ItemId, episode);
            }
            // Single titles share playback's selected row; season downloads keep
            // the platform's multi-selection checkboxes and their native template.
            var list = season == null
                ? (ListView)((DataTemplate)Root.Resources["CinemaDetailSourceList"]).LoadContent()
                : new ListView { SelectionMode = ListViewSelectionMode.Multiple };
            list.MaxHeight = 324;
            list.MinWidth = 340;
            list.MaxWidth = 510;
            AutomationProperties.SetAutomationId(list, season == null ? "CinemaDownloadVersionList" : "CinemaDownloadEpisodeList");
            List<FontIcon>? marks = season == null ? [] : null;
            foreach (var option in available)
            {
                string rowTitle = option.DisplayName;
                if (season != null && episodesById is not null && episodesById.TryGetValue(option.Item.ItemId, out var episode))
                {
                    var label = episode.UsesEpisodeOrdinalTitle ? EpisodeDisplayOrdinal(episode, english) :
                        episode.EpisodeNumber is > 0
                            ? english ? $"Episode {episode.EpisodeNumber} · {episode.Title}" : $"第 {episode.EpisodeNumber} 集 · {episode.Title}"
                            : episode.Title;
                    if (!string.IsNullOrWhiteSpace(label)) rowTitle = label;
                }
                var fields = new StackPanel { Spacing = 4, Padding = new Thickness(4, 6, 4, 6) };
                fields.Children.Add(Label(rowTitle, strong: true, lines: 2));
                var secondary = season != null && !string.Equals(rowTitle, option.DisplayName, StringComparison.OrdinalIgnoreCase)
                    ? new[] { option.DisplayName, option.EditionName, option.Resolution,
                        option.Size is long b ? DownloadPresentationPolicy.FormatBytes(b) : null }
                    : new[] { option.EditionName, option.Resolution,
                        option.Size is long bytes ? DownloadPresentationPolicy.FormatBytes(bytes) : null };
                var facts = string.Join("  ·  ", secondary.Where(x => !string.IsNullOrEmpty(x)));
                fields.Children.Add(Label(facts, 12, muted: true));
                var item = new ListViewItem { Content = fields, Tag = option };
                if (marks != null)
                {
                    item.Style = (Style)Root.Resources["CinemaDetailSourceItemStyle"];
                    fields.Padding = new Thickness(6);
                    var face = new Grid { ColumnSpacing = 16 };
                    face.ColumnDefinitions.Add(new ColumnDefinition());
                    face.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(18) });
                    face.Children.Add(fields);
                    var mark = new FontIcon { Glyph = "\uE73E", FontSize = 12, Opacity = 0,
                        VerticalAlignment = VerticalAlignment.Center, HorizontalAlignment = HorizontalAlignment.Center };
                    Grid.SetColumn(mark, 1);
                    AutomationProperties.SetAccessibilityView(mark, AccessibilityView.Raw);
                    face.Children.Add(mark);
                    item.Content = face;
                    AutomationProperties.SetName(item, facts.Length == 0 ? rowTitle : rowTitle + " · " + facts);
                    marks.Add(mark);
                }
                else
                {
                    AutomationProperties.SetName(item, facts.Length == 0 ? rowTitle : rowTitle + " · " + facts);
                }
                list.Items.Add(item);
            }
            var note = Label("", 13, muted: true, lines: 3);
            var panel = new StackPanel { Spacing = 10 };
            panel.Children.Add(Label(season == null ? "选择要下载的原画版本。开始前还会复核授权。"
                : $"{season.Label} · 可任选单集、多集或全选本季；每集采用服务端推荐原画版本，开始前复核授权。", muted: true, lines: 3));
            if (unverified > 0)
                panel.Children.Add(Label($"另有 {unverified} 个片源未通过原画下载核对，未列为可选。", muted: true, lines: 2));
            Button? toggleAll = null;
            if (season != null)
            {
                var toolbar = new Grid { ColumnSpacing = 10 };
                toolbar.ColumnDefinitions.Add(new ColumnDefinition());
                toolbar.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                toggleAll = new Button
                {
                    Style = (Style)Root.Resources["CinemaDetailTextButtonStyle"],
                    MinHeight = 30,
                    Padding = new Thickness(8, 0, 8, 0),
                    Content = english ? "Select all in season" : "全选本季",
                };
                AutomationProperties.SetAutomationId(toggleAll, "CinemaDownloadSelectAll");
                Grid.SetColumn(toggleAll, 1);
                toolbar.Children.Add(note);
                toolbar.Children.Add(toggleAll);
                panel.Children.Add(toolbar);
            }
            panel.Children.Add(list);
            if (season == null) panel.Children.Add(note);
            var dialogTitle = season == null ? (string.IsNullOrWhiteSpace(episodeHeading) ? card.Title : episodeHeading)
                : $"{card.Title} · {season.Label}";
            var dialog = new ContentDialog
            {
                XamlRoot = Root.XamlRoot, RequestedTheme = ElementTheme.Dark, Title = dialogTitle,
                Content = panel, PrimaryButtonText = "选择保存位置", CloseButtonText = "取消",
            };
            CinemaVersion[] Selected() => list.SelectedItems.Cast<ListViewItem>().Select(x => (CinemaVersion)x.Tag).ToArray();
            void Update()
            {
                if (marks != null)
                    for (int i = 0; i < marks.Count; i++)
                        marks[i].Opacity = i == list.SelectedIndex ? 1 : 0;
                var chosen = Selected();
                dialog.IsPrimaryButtonEnabled = chosen.Length != 0;
                var bytes = chosen.Sum(x => (decimal)(x.Size ?? 0));
                if (season != null)
                {
                    bool allSelected = chosen.Length == available.Count && available.Count > 0;
                    if (toggleAll != null)
                    {
                        toggleAll.Content = allSelected
                            ? (english ? "Clear selection" : "取消全选")
                            : (english ? "Select all in season" : "全选本季");
                        AutomationProperties.SetName(toggleAll, allSelected
                            ? (english ? "Clear selected episodes in this season" : "取消全选本季剧集")
                            : (english ? "Select all available episodes in this season" : "全选本季可下载剧集"));
                    }
                    note.Text = chosen.Length == 0
                        ? $"未选择 · 共 {available.Count} 集可选"
                        : $"已选 {chosen.Length} / {available.Count} 集 · {DownloadPresentationPolicy.FormatBytes((long)Math.Min(bytes, long.MaxValue))}";
                }
                else
                {
                    note.Text = $"已选 {chosen.Length} 项 · {DownloadPresentationPolicy.FormatBytes((long)Math.Min(bytes, long.MaxValue))}。同名文件不会覆盖。";
                }
            }
            if (toggleAll != null)
            {
                toggleAll.Click += (_, _) =>
                {
                    if (list.SelectedItems.Count == available.Count && available.Count > 0)
                        list.SelectedItems.Clear();
                    else
                        list.SelectAll();
                };
            }
            list.SelectionChanged += (_, _) => Update();
            // Do not auto-select every episode in a season. Users explicitly pick
            // one, several, or use Select all in season.
            if (season == null) list.SelectedIndex = Math.Max(0, available.FindIndex(v => v.IsDefault));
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
        _transferWork = season == null ? title : $"{title} · {season}";
        _transferDetail = "";
        _transferBytes = null;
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
                _transferBytes = null;
                RefreshTransfer();
                var progress = new Progress<CinemaDownloadProgress>(state =>
                {
                    if (_closed || download != _download || completed != index) return;
                    _transferBytes = state;
                    RefreshTransfer();
                });
                await service.DownloadOriginalAsync(version, paths[i], progress, download.Token);
                completed++;
                if (_closed) return;
                if (!OfflineCopy.TryReadPublishedFile(work, title, season, paths[i], out var copy) ||
                    !UiPreferences.TryRecordOfflineCopy(_preferencesKey, copy, out var recorded))
                {
                    // The file was published. Never describe it as missing, silently claim an
                    // indexed copy, or use a later download to replay this failed update.
                    _transferStatus = $"已保存 {completed} / {versions.Length} 项 · 下载记录未保存";
                    _transferDetail = "原画已保存，但未能记录本机副本。请核对所选目录。为避免记录遗漏，未继续下载后续文件。";
                    return;
                }
                _copies.Clear();
                _copies.AddRange(recorded);
                _indexUnreadable = false;
                RefreshSavedCopies();
            }
            _transferStatus = $"已完成 {completed} 项";
            _transferDetail = "原画已保存到本机。";
        }
        catch (Exception error)
        {
            if (_closed) return;
            bool outcomeUnknown = error is FilewayException { Error.Code: ErrorCode.OutcomeUnknown };
            _transferStatus = $"{(outcomeUnknown ? "下载结果待核实" : download.IsCancellationRequested ? "已取消" : "未能完成")} · 已保存 {completed} / {versions.Length}";
            _transferDetail = outcomeUnknown ? "已保存的文件不受影响。请核对所选目录，确认是否留下临时文件。" :
                download.IsCancellationRequested ? "已保存文件不受影响。" : Explain(error);
        }
        finally
        {
            _download = null;
            if (!_closed && _page.Row == DownloadsRow) await RenderAsync();
        }
    }

    private void RefreshTransfer()
    {
        if (_page.Row != DownloadsRow || !CanDownload || _downloadTitle == null || _downloadDetail == null ||
            _downloadBytes == null || _downloadBar == null) return;
        _downloadTitle.Text = _transferBytes?.Verifying == true ? "正在校验文件 · 尚未保存" : _transferStatus;
        _downloadDetail.Text = _transferDetail;
        ToolTipService.SetToolTip(_downloadDetail, _transferDetail);
        _downloadDetail.Visibility = _transferDetail.Length > 0 ? Visibility.Visible : Visibility.Collapsed;
        var bytes = _transferBytes;
        _downloadBytes.Text = bytes == null ? "正在等待接收…" :
            bytes.TotalBytes > 0 ? $"{DownloadPresentationPolicy.FormatBytes(bytes.ReceivedBytes)} / {DownloadPresentationPolicy.FormatBytes(bytes.TotalBytes)}" :
            $"已接收 {DownloadPresentationPolicy.FormatBytes(bytes.ReceivedBytes)} · 总大小未知";
        _downloadBar.IsIndeterminate = bytes is not { TotalBytes: > 0 };
        _downloadBar.Value = bytes is { TotalBytes: > 0 } ? Math.Clamp((double)bytes.ReceivedBytes / bytes.TotalBytes, 0, 1) : 0;
    }

    private void ShowDownloads()
    {
        _downloadTitle = _downloadDetail = _downloadBytes = _downloadCounter = _downloadEmpty = null;
        _downloadBar = null;
        _downloadLibrary = null;
        _downloadGroups.Clear();
        _shownOfflinePaths.Clear();
        var title = Label("下载管理", 28, true);
        AutomationProperties.SetHeadingLevel(title, AutomationHeadingLevel.Level1);
        Sections.Children.Add(title);
        var intro = Label("查看当前原画下载，以及已保存到本机的文件。", 13, muted: true, lines: 2);
        intro.Margin = new Thickness(0, -7, 0, 0);
        Sections.Children.Add(intro);

        if (_transferStatus.Length > 0)
        {
            bool active = _download != null;
            var card = new StackPanel { Spacing = 8 };
            var heading = new Grid { ColumnSpacing = 14 };
            heading.ColumnDefinitions.Add(new ColumnDefinition());
            heading.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            var copy = new StackPanel { Spacing = 4 };
            var kicker = Label(active ? "当前批次" : "本批结果", 12, muted: true);
            AutomationProperties.SetHeadingLevel(kicker, AutomationHeadingLevel.Level2);
            copy.Children.Add(kicker);
            var work = Label(_transferWork, 20, true, lines: 2);
            ToolTipService.SetToolTip(work, _transferWork);
            copy.Children.Add(work);
            heading.Children.Add(copy);
            if (active)
            {
                var cancel = ManagementAction("取消本批下载", () => _download?.Cancel());
                Grid.SetColumn(cancel, 1);
                cancel.VerticalAlignment = VerticalAlignment.Center;
                heading.Children.Add(cancel);
            }
            card.Children.Add(heading);
            if (active)
            {
                var status = new DetailActionFlow { Margin = new Thickness(0, 2, 0, 0) };
                status.Children.Add(_downloadTitle = Label(_transferStatus, 14, true, lines: 2));
                status.Children.Add(_downloadBytes = Label("", 13, muted: true, lines: 2));
                card.Children.Add(status);
                card.Children.Add(_downloadBar = new ProgressBar { Maximum = 1, Height = 5 });
                AutomationProperties.SetName(_downloadBar, "当前文件接收进度");
                card.Children.Add(_downloadDetail = Label("", 12, muted: true, lines: 3));
                RefreshTransfer();
            }
            else
            {
                card.Children.Add(Label(_transferStatus, 14, true, lines: 2));
                card.Children.Add(Label(_transferDetail, 13, muted: true, lines: 4));
            }
            Sections.Children.Add(ManagementSurface(card));
        }

        if (_indexUnreadable)
        {
            var recovery = new StackPanel { Spacing = 9 };
            recovery.Children.Add(Label("暂时无法读取下载记录", 17, true));
            recovery.Children.Add(Label("本机文件不受影响。请检查本机设置后重试。", 13, muted: true, lines: 3));
            recovery.Children.Add(ManagementAction("重新加载", () =>
            {
                if (_closed || !CanDownload || _page.Row != DownloadsRow) return;
                _indexUnreadable = !UiPreferences.TryGetOfflineCopies(_preferencesKey, out var copies);
                if (!_indexUnreadable) { _copies.Clear(); _copies.AddRange(copies); }
                _ = RenderAsync();
            }));
            Sections.Children.Add(ManagementSurface(recovery));
            return;
        }

        _downloadLibrary = new StackPanel { Spacing = 14 };
        var savedHeading = new Grid { ColumnSpacing = 12 };
        savedHeading.ColumnDefinitions.Add(new ColumnDefinition());
        savedHeading.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var saved = Label("已保存到本机", 18, true, lines: 2);
        AutomationProperties.SetHeadingLevel(saved, AutomationHeadingLevel.Level2);
        savedHeading.Children.Add(saved);
        _downloadCounter = Label("", 12, muted: true);
        _downloadCounter.VerticalAlignment = VerticalAlignment.Center;
        Grid.SetColumn(_downloadCounter, 1);
        savedHeading.Children.Add(_downloadCounter);
        _downloadLibrary.Children.Add(savedHeading);
        _downloadEmpty = Label("", 14, muted: true, lines: 4);
        _downloadLibrary.Children.Add(_downloadEmpty);
        Sections.Children.Add(_downloadLibrary);
        RefreshSavedCopies();
    }

    private void RefreshSavedCopies()
    {
        if (_page.Row != DownloadsRow || !CanDownload || _indexUnreadable ||
            _downloadLibrary == null || _downloadCounter == null || _downloadEmpty == null) return;
        _downloadCounter.Text = $"{_copies.Count} 个文件";
        _downloadEmpty.Visibility = _copies.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
        _downloadEmpty.Text = _download == null && _transferStatus.Length == 0
            ? "暂无下载。打开作品详情，选择片源或剧集后保存原画。"
            : "还没有已保存的文件。";

        // Publish and index first; only then add a new file to the live list.
        // Existing rows keep their native button and focus while the batch proceeds.
        foreach (var entry in _copies.AsEnumerable().Reverse())
        {
            var key = (entry.Work, entry.Title, entry.Season);
            if (_shownOfflinePaths.TryGetValue(entry.Path, out var existing) && existing.Entry == entry) continue;
            if (!_downloadGroups.TryGetValue(key, out var group))
            {
                group = new StackPanel { Spacing = 6 };
                var label = Label(entry.Season == null ? entry.Title : $"{entry.Title} · {entry.Season}", 16, true, lines: 2);
                AutomationProperties.SetHeadingLevel(label, AutomationHeadingLevel.Level3);
                group.Children.Add(label);
                _downloadGroups.Add(key, group);
                _downloadLibrary.Children.Insert(2, ManagementSurface(group));
            }
            if (existing != null)
            {
                var previous = existing.Entry;
                existing.Entry = entry;
                existing.Size.Text = DownloadPresentationPolicy.FormatBytes(entry.Bytes);
                if (existing.Group != group)
                {
                    var previousGroup = existing.Group;
                    var focus = FocusManager.GetFocusedElement(Root.XamlRoot) as Button;
                    var modality = focus != null && (focus == existing.Play || focus == existing.Reveal) ? focus.FocusState : FocusState.Unfocused;
                    previousGroup.Children.Remove(existing.Body);
                    existing.Group = group;
                    group.Children.Insert(1, existing.Body);
                    if (previousGroup.Children.Count == 1)
                    {
                        _downloadGroups.Remove((previous.Work, previous.Title, previous.Season));
                        var surface = _downloadLibrary.Children.OfType<Border>().FirstOrDefault(item => item.Child == previousGroup);
                        if (surface != null) _downloadLibrary.Children.Remove(surface);
                    }
                    if (modality != FocusState.Unfocused) focus!.Focus(modality);
                }
                continue;
            }
            var row = new Grid { ColumnSpacing = 12, MinHeight = 51 };
            row.ColumnDefinitions.Add(new ColumnDefinition());
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            var text = new StackPanel { Spacing = 3, VerticalAlignment = VerticalAlignment.Center };
            var name = Path.GetFileName(entry.Path);
            var file = Label(name, 14, true, lines: 2);
            ToolTipService.SetToolTip(file, name);
            text.Children.Add(file);
            var size = Label(DownloadPresentationPolicy.FormatBytes(entry.Bytes), 12, muted: true, lines: 2);
            text.Children.Add(size);
            row.Children.Add(text);
            var play = ManagementAction("本机播放", () =>
            {
                if (CanDownload && _page.Row == DownloadsRow && _shownOfflinePaths.TryGetValue(entry.Path, out var current))
                    _ = PlayLocalAsync(current.Entry);
            });
            AutomationProperties.SetHelpText(play, name);
            var revealToken = _current!.Token;
            var reveal = ManagementAction("在文件夹中显示", () => _ = RevealOfflineCopyAsync(entry.Path, revealToken));
            AutomationProperties.SetHelpText(reveal, name);
            var actions = new DetailActionFlow { HorizontalAlignment = HorizontalAlignment.Right, VerticalAlignment = VerticalAlignment.Center };
            actions.Children.Add(play);
            actions.Children.Add(reveal);
            Grid.SetColumn(actions, 1);
            row.Children.Add(actions);
            var body = new Border
            {
                BorderThickness = new Thickness(0, 1, 0, 0),
                BorderBrush = _access.HighContrast ? new SolidColorBrush(_ui.UIElementColor(Windows.UI.ViewManagement.UIElementType.WindowText)) : FilmStrokeBrush,
                Child = row,
            };
            _shownOfflinePaths.Add(entry.Path, new(entry, group, body, size, play, reveal));
            group.Children.Insert(1, body);
            void Reflow(double w)
            {
                bool compact = w < 655;
                row.ColumnDefinitions[1].Width = compact ? new GridLength(0) : GridLength.Auto;
                if (compact && row.RowDefinitions.Count == 0)
                {
                    row.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
                    row.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
                }
                else if (!compact) row.RowDefinitions.Clear();
                Grid.SetColumn(actions, compact ? 0 : 1);
                Grid.SetRow(actions, compact ? 1 : 0);
                Grid.SetColumnSpan(actions, compact ? 2 : 1);
                row.RowSpacing = compact ? 4 : 0;
                row.Padding = compact ? new Thickness(0, 7, 0, 5) : new Thickness(0);
            }
            Reflow(ContentWidth);
            _measure.Add(Reflow);
        }
    }

    private static async Task<(StorageFile File, StorageFolder? Parent)> ResolveOfflineSelectionAsync(string path)
    {
        var file = await StorageFile.GetFileFromPathAsync(path);
        return (file, await file.GetParentAsync());
    }

    private static bool IsSupportedOfflineLocation(string path)
    {
        if (!Path.IsPathFullyQualified(path) || path.StartsWith(@"\\", StringComparison.Ordinal) ||
            path.AsSpan(2).Contains(':') || !FileTypePresentation.VideoExtensions.Contains(Path.GetExtension(path)))
            return false;
        var full = Path.GetFullPath(path);
        var root = Path.GetPathRoot(full);
        if (!string.Equals(path, full, StringComparison.OrdinalIgnoreCase) || root?.Length != 3 ||
            new DriveInfo(root).DriveType is not (DriveType.Fixed or DriveType.Removable))
            return false;
        // Inspect ancestors from the drive root before touching their children.
        // A local-looking mount or symlink must not lead the shell to a different destination.
        var parents = new Stack<string>();
        for (string? item = full; item != null && item.Length > root.Length; item = Path.GetDirectoryName(item))
            parents.Push(item);
        return parents.All(item => (File.GetAttributes(item) & System.IO.FileAttributes.ReparsePoint) == 0);
    }

    private async Task RevealOfflineCopyAsync(string path, CancellationToken token)
    {
        var scope = _scope;
        bool Current() => !_closed && !token.IsCancellationRequested && CanDownload &&
            _page.Row == DownloadsRow && _current?.Token == token && _scope == scope &&
            scope.SessionId == _session.Id && scope.Account == _session.Account &&
            _preferencesKey == UiPreferences.CinemaKey(scope.Account);
        if (!Current() || _revealingOfflineCopy || _indexUnreadable ||
            !_shownOfflinePaths.TryGetValue(path, out var row)) return;
        var entry = row.Entry;
        bool ActiveEntry() => Current() && !_indexUnreadable &&
            _shownOfflinePaths.TryGetValue(path, out var current) && ReferenceEquals(current, row) && current.Entry == entry;
        bool Indexed() => UiPreferences.TryGetOfflineCopies(_preferencesKey, out var copies) &&
            copies.Any(copy => string.Equals(copy.Path, path, StringComparison.OrdinalIgnoreCase) &&
                copy.Work == entry.Work && copy.Bytes == entry.Bytes && copy.Modified == entry.Modified);
        bool ExactFile()
        {
            var info = new FileInfo(path);
            return info.Exists && info.Length == entry.Bytes && info.LastWriteTimeUtc.Ticks == entry.Modified;
        }
        _revealingOfflineCopy = true;
        try
        {
            if (!Indexed())
            {
                Warn("本机下载记录已变化，请刷新后重试。");
                return;
            }
            if (!IsSupportedOfflineLocation(path) || !ExactFile())
            {
                Warn("本机文件已移动、被替换或不在可定位的位置。");
                return;
            }
            var (file, folder) = await _resolveOfflineSelection(path);
            if (!ActiveEntry()) return;
            if (folder == null || !string.Equals(file.Path, path, StringComparison.OrdinalIgnoreCase) ||
                !string.Equals(folder.Path, Path.GetDirectoryName(path), StringComparison.OrdinalIgnoreCase) ||
                !Indexed() || !IsSupportedOfflineLocation(path) || !ExactFile())
            {
                Warn("无法定位本机副本，请核对保存位置。");
                return;
            }
            var options = new FolderLauncherOptions();
            options.ItemsToSelect.Add(file);
            if (!await _launchOfflineSelection(folder, options) && ActiveEntry())
                Warn("无法打开下载文件夹，请核对保存位置。");
        }
        catch (Exception) { if (ActiveEntry()) Warn("无法定位本机副本，请核对保存位置。"); }
        finally { _revealingOfflineCopy = false; }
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
