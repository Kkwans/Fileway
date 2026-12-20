using Fileway.App.Controls.Browser;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media.Imaging;
using Windows.System;

namespace Fileway.App;

public sealed partial class MainPage
{
    // Reserve a stable column before the first selection so opening an item
    // never shifts its hit target. Explicit show/hide wins across view changes.
    private bool? _workspacePreviewOverride;
    private bool _workspacePreviewRequested
    {
        get => _workspacePreviewOverride ?? _browserPreferences.ViewMode == BrowserViewMode.Details;
        set => _workspacePreviewOverride = value;
    }

    internal void ApplyFileStyle()
    {
        UpdateFileCommandLabels();
        UpdateWorkspacePreviewFromLayout();
    }

    private void QuickFileAction_IsEnabledChanged(object sender, DependencyPropertyChangedEventArgs args)
    {
        if (!_disposed && IsLoaded && BrowserCommands is not null) UpdateFileCommandLabels();
    }

    private void FileMore_Opening(object sender, object args)
    {
        if (_disposed || sender is not MenuFlyout menu) return;
        UpdateApplicationMenus();
        var hasActions = false;
        MenuFlyoutSeparator? pending = null;
        foreach (var item in menu.Items)
        {
            if (item is MenuFlyoutSeparator separator)
            {
                separator.Visibility = Visibility.Collapsed;
                if (hasActions) pending = separator;
                continue;
            }
            item.Visibility = item.IsEnabled ? Visibility.Visible : Visibility.Collapsed;
            if (!item.IsEnabled) continue;
            if (pending != null) pending.Visibility = Visibility.Visible;
            pending = null;
            hasActions = true;
        }
    }

    private void BrowserSort_Opening(object sender, object args) => RefreshBrowserSortChoices();

    private void RefreshBrowserSortChoices()
    {
        foreach (var choice in SortFields.Children.OfType<ToggleButton>())
            choice.IsChecked = choice.Tag as string == _browserPreferences.SortBy.ToString();
        foreach (var choice in SortDirections.Children.OfType<ToggleButton>())
            choice.IsChecked = (choice.Tag as string == "Descending") == _browserPreferences.Descending;
    }

    private void BrowserSortOption_Click(object sender, RoutedEventArgs args)
    {
        if (_applyingPreferences || !BrowserReady || sender is not ToggleButton { Tag: string key }) return;
        var next = _browserPreferences;
        if (key is "Descending" or "Ascending")
            next = next with { Descending = key == "Descending" };
        else if (Enum.TryParse<FileSortField>(key, out var field))
            next = next with { SortBy = field };
        if (next != _browserPreferences) ChangeBrowserPreferences(next);
        RefreshBrowserSortChoices();
        SortBox.Flyout?.Hide();
    }

    private PreviewSelection? _workspacePreviewSelection;
    private CancellationTokenSource? _workspacePreviewRequest;
    private bool _workspacePreviewFailed;
    private bool? _workspacePreviewStacked;
    private (bool Folder, bool Inline, bool Compact, bool Stacked)? _workspacePreviewLayout;
    private bool _workspacePreviewLayoutQueued;
    // An old service may ignore cancellation. Cap outstanding payloads even then.
    private readonly SemaphoreSlim _workspacePreviewSlot = new(1, 1);

    private sealed record PreviewSelection(FileRow Row, Guid SessionId, long Navigation, long Generation,
        IThumbnailContentService? Service, bool CanDownload, OpenWithCategory? Category);

    private const double WorkspacePreviewMinWidth = 860;
    private const double WorkspacePreviewMinHeight = 360;

    private static bool CanFitWorkspacePreview(double width, double height) =>
        width >= WorkspacePreviewMinWidth && height >= WorkspacePreviewMinHeight;

    private bool WorkspacePreviewFits => CanFitWorkspacePreview(BrowserBody.ActualWidth, BrowserBody.ActualHeight);

    private void StopWorkspacePreview()
    {
        var obsolete = _workspacePreviewRequest;
        _workspacePreviewRequest = null;
        obsolete?.Cancel();
        _workspacePreviewSelection = null;
        _workspacePreviewFailed = false;
        if (WorkspacePreviewImage is null) return;
        WorkspacePreviewImage.Source = null;
        WorkspacePreviewGlyph.Source = null;
        WorkspacePreviewImage.Visibility = Visibility.Collapsed;
    }

    private PreviewSelection? CurrentWorkspacePreviewSelection()
    {
        if (!BrowserReady || _currentPane != MainPane.Browser || LoadingRing.IsActive ||
            _session is not { } session || ActiveFiles.SelectedItems.Count != 1 ||
            ActiveFiles.SelectedItem is not FileRow row || row.File.Resource.Account != session.Account)
            return null;
        return new PreviewSelection(row, session.Id, _navigationRevision, _generation, _thumbnails, session.Permissions.Download, CategoryOf(row));
    }

    private void WorkspaceThumbnailReady(FileRow row)
    {
        if (!ReferenceEquals(row, _workspacePreviewSelection?.Row) || _workspacePreviewRequest is not null ||
            WorkspacePreviewImage.Source is not null || WorkspacePreviewPanel.Visibility != Visibility.Visible) return;
        UpdateWorkspacePreview();
    }

    private void UpdateWorkspacePreviewFromLayout()
    {
        if (_disposed) return;
        // When the sidebar switches from docked to overlay, the body can first
        // be measured with the former sidebar width. Let that single layout
        // pass finish without clearing this selection's preview. Settled narrow
        // widths and changes to selection, permissions or session stay immediate.
        if (_sidebarOverlay && SidebarColumn.Width.Value == 0 &&
            SidebarColumn.ActualWidth > 0 && BrowserBody.ActualWidth < WorkspacePreviewMinWidth &&
            CanFitWorkspacePreview(BrowserBody.ActualWidth + SidebarColumn.ActualWidth, BrowserBody.ActualHeight) &&
            WorkspacePreviewPanel.Visibility == Visibility.Visible &&
            _workspacePreviewSelection is { } selection && selection == CurrentWorkspacePreviewSelection())
        {
            if (_workspacePreviewLayoutQueued) return;
            _workspacePreviewLayoutQueued = DispatcherQueue.TryEnqueue(() =>
            {
                _workspacePreviewLayoutQueued = false;
                UpdateWorkspacePreview();
            });
            if (_workspacePreviewLayoutQueued) return;
        }

        UpdateWorkspacePreview();
    }

    private void UpdateWorkspacePreview()
    {
        if (_disposed || WorkspacePreviewPanel is null || WorkspacePreviewToggle is null) return;
        var ready = BrowserReady && _currentPane == MainPane.Browser;
        var fits = WorkspacePreviewFits;
        var visible = ready && fits && _workspacePreviewRequested;
        var wasVisible = WorkspacePreviewPanel.Visibility == Visibility.Visible;
        if (wasVisible != visible) UpdateFileCommandLabels();
        // Read focus before collapsing the toolbar button; WinUI may move it
        // immediately when visibility changes.
        var focus = XamlRoot is { } root ? FocusManager.GetFocusedElement(root) as DependencyObject : null;
        if (!visible && ready && focus is not null &&
            (IsWithinPreviewControl(focus, WorkspacePreviewPanel) || !fits && IsWithinPreviewControl(focus, WorkspacePreviewToggle)))
            RestoreWorkspaceFileFocus();
        // Narrow windows keep the original toolbar and full file list.
        WorkspaceViewDivider.Visibility = WorkspacePreviewToggle.Visibility =
            BrowserBody.ActualWidth >= WorkspacePreviewMinWidth ? Visibility.Visible : Visibility.Collapsed;
        WorkspacePreviewToggle.IsChecked = visible;
        WorkspacePreviewToggle.IsEnabled = ready && fits;
        var title = BrowserText("详细信息");
        AutomationProperties.SetName(WorkspacePreviewToggle, title);
        var tip = !fits ? BrowserText("请扩大窗口以使用预览") : visible ? BrowserText("关闭预览") : title;
        ToolTipService.SetToolTip(WorkspacePreviewToggle, tip);
        var width = visible ? WorkspaceDetailsWidth(BrowserBody.ActualWidth) : 0;
        if (WorkspacePreviewColumn.Width.Value != width) WorkspacePreviewColumn.Width = new GridLength(width);
        if (!visible)
        {
            WorkspacePreviewPanel.Visibility = Visibility.Collapsed;
            StopWorkspacePreview();
            UpdateFileDetailsContext();
            // Once preview really closes, let a pending dock use the released
            // space. An open modal keeps its focus until explicitly dismissed.
            if (wasVisible && _sidebarOverlay && !IsSidebarModal && Shell.ActualWidth >= SidebarDockMinWidth)
                UpdateSidebarLayout();
            return;
        }
        WorkspacePreviewPanel.Visibility = Visibility.Visible;
        if (!wasVisible) Controls.PaneMotion.Reveal(WorkspacePreviewPanel, fromEdge: 1);
        var selection = CurrentWorkspacePreviewSelection();
        if (selection != _workspacePreviewSelection)
        {
            StopWorkspacePreview();
            _workspacePreviewSelection = selection;
            WorkspacePreviewGlyph.Source = selection?.Row.Artwork;
            if (WorkspacePreviewScroll.VerticalOffset > 0)
                WorkspacePreviewScroll.ChangeView(null, 0, null, disableAnimation: true);
        }

        WorkspacePreviewHeading.Text = title;
        AutomationProperties.SetName(WorkspacePreviewPanel, title);
        var close = BrowserText("关闭预览");
        AutomationProperties.SetName(WorkspacePreviewClose, close);
        ToolTipService.SetToolTip(WorkspacePreviewClose, close);
        UpdateFileDetailsContext();
        var target = _detailsReader.Target;
        var multiple = ActiveFiles.SelectedItems.Count > 1;
        WorkspacePreviewEmpty.Visibility = target is null ? Visibility.Visible : Visibility.Collapsed;
        if (target is null)
            WorkspacePreviewEmpty.Text = LoadingRing.IsActive ? BrowserText("正在加载目录…") :
                multiple ? string.Format(System.Globalization.CultureInfo.CurrentCulture, BrowserText("已选择 {0} 个"), ActiveFiles.SelectedItems.Count) :
                _browserEnglish ? "Details unavailable" : "详细信息不可用";
        var openState = GetWorkspacePreviewOpenState(selection);
        var canOpen = openState == WorkspacePreviewOpenState.Available;
        var canLoad = selection is { Category: OpenWithCategory.Image, CanDownload: true, Service: not null };
        // Share only a displayed, bounded thumbnail. No speculative download:
        // the dedicated image request remains an explicit action on a miss.
        if (canOpen && selection is { Category: OpenWithCategory.Image or OpenWithCategory.Video, Service: { } service } &&
            _workspacePreviewRequest is null && WorkspacePreviewImage.Source is null &&
            _thumbnailController.DisplayedPreview(selection.Row, selection.SessionId, service) is { } preview)
        {
            if (WorkspacePreviewLoad.FocusState != FocusState.Unfocused)
                WorkspacePreviewOpen.Focus(WorkspacePreviewLoad.FocusState);
            _workspacePreviewFailed = false;
            WorkspacePreviewImage.Source = preview;
            WorkspacePreviewImage.Visibility = Visibility.Visible;
        }
        if (focus is not null &&
            ((!canOpen && IsWithinPreviewControl(focus, WorkspacePreviewActions)) ||
             (!canLoad && IsWithinPreviewControl(focus, WorkspacePreviewLoad)) ||
             (IsWithinPreviewControl(focus, WorkspaceVideoPlay) &&
                 (!canOpen || selection?.Category != OpenWithCategory.Video || WorkspacePreviewImage.Source is null))))
            WorkspacePreviewClose.Focus(FocusState.Keyboard);
        WorkspacePreviewItem.Visibility = target is null ? Visibility.Collapsed : Visibility.Visible;
        if (target is null) return;
        var name = target.Entry is null && target.Resource.WirePath == "/" ? BrowserText("我的文件") : target.Resource.DisplayName;
        WorkspacePreviewName.Text = name;
        ToolTipService.SetToolTip(WorkspacePreviewName, name);
        var location = _directory!.DisplayPath;
        WorkspacePreviewPath.Text = location == "/" ? BrowserText("我的文件") : location;
        ToolTipService.SetToolTip(WorkspacePreviewPath, target.Resource.DisplayPath);
        WorkspacePreviewCreatedLabel.Text = _browserEnglish ? "Created" : "创建时间";
        WorkspacePreviewDateLabel.Text = BrowserText("修改时间");
        WorkspacePreviewPathLabel.Text = BrowserText("位置");
        WorkspacePreviewCommands.Visibility = selection is null ? Visibility.Collapsed : Visibility.Visible;
        LayoutWorkspacePreviewDetails(_browserTextSettings.TextScaleFactor, target.IsDirectory);
        if (selection is not { Row: var row })
        {
            WorkspacePreviewKind.Text = VisibleFolderSummary();
            WorkspacePreviewGlyph.Source ??= FileTypePresentation.Artwork("", true);
            WorkspacePreviewGlyph.Visibility = Visibility.Visible;
            WorkspaceVideoPlay.Visibility = WorkspacePreviewProgress.Visibility = Visibility.Collapsed;
            WorkspacePreviewProgress.IsActive = false;
            return;
        }
        WorkspacePreviewKind.Text = row.File.IsDirectory ? row.Kind : $"{row.TypeLabel} · {row.Size}";
        var video = selection.Category == OpenWithCategory.Video;
        var playback = video || selection.Category == OpenWithCategory.Audio;
        var openLabel = playback ? (_browserEnglish ? "Play" : "播放") : BrowserText("打开");
        var openTip = row.File.IsDirectory ? (_browserEnglish ? "Open folder" : "打开文件夹") :
            video ? (_browserEnglish ? "Play video" : "播放视频") :
            playback ? (_browserEnglish ? "Play audio" : "播放音频") :
            (_browserEnglish ? "Open file" : "打开文件");
        WorkspacePreviewOpenText.Text = openLabel;
        WorkspacePreviewFolderIcon.Visibility = row.File.IsDirectory ? Visibility.Visible : Visibility.Collapsed;
        WorkspacePreviewOpenIcon.Visibility = row.File.IsDirectory ? Visibility.Collapsed : Visibility.Visible;
        WorkspacePreviewOpenIcon.Glyph = playback ? "\uE768" : "\uE8A7";
        AutomationProperties.SetName(WorkspacePreviewOpen, openTip);
        ToolTipService.SetToolTip(WorkspacePreviewOpen, openTip);
        AutomationProperties.SetName(WorkspaceVideoPlay, openTip);
        ToolTipService.SetToolTip(WorkspaceVideoPlay, openTip);
        var detailsTip = _browserEnglish ? "View details in a separate window" : "在独立窗口查看详细信息";
        AutomationProperties.SetName(WorkspacePreviewDetails, detailsTip);
        ToolTipService.SetToolTip(WorkspacePreviewDetails, detailsTip);
        WorkspaceVideoPlay.Visibility = video && canOpen && WorkspacePreviewImage.Source is not null
            ? Visibility.Visible : Visibility.Collapsed;
        // Open and the requested thumbnail use the same canonical file category.
        WorkspacePreviewOpen.IsEnabled = canOpen;
        WorkspacePreviewActions.Visibility = canOpen ? Visibility.Visible : Visibility.Collapsed;
        var isImage = selection.Category == OpenWithCategory.Image;
        var pending = _workspacePreviewRequest is not null;
        WorkspacePreviewLoadText.Text = BrowserText(pending ? "正在加载…" : _workspacePreviewFailed ? "重试缩略图" : "加载缩略图");
        AutomationProperties.SetName(WorkspacePreviewLoad, WorkspacePreviewLoadText.Text);
        WorkspacePreviewGlyph.Visibility = !pending && WorkspacePreviewImage.Source is null ? Visibility.Visible : Visibility.Collapsed;
        WorkspacePreviewProgress.IsActive = pending;
        WorkspacePreviewProgress.Visibility = pending ? Visibility.Visible : Visibility.Collapsed;
        WorkspacePreviewLoad.Visibility = canLoad && WorkspacePreviewImage.Source is null ? Visibility.Visible : Visibility.Collapsed;
        // Repeated invocation is ignored while retaining focus and announcing progress.
        var message = openState switch
        {
            WorkspacePreviewOpenState.DownloadRestricted => BrowserText(isImage
                ? "没有下载权限，仅显示图片信息。" : "没有下载权限，仅显示文件信息。"),
            WorkspacePreviewOpenState.Unsupported => BrowserText("此文件类型暂不支持打开，仅显示文件信息。"),
            _ => pending ? string.Empty
                : _workspacePreviewFailed ? BrowserText("缩略图加载失败，可重试或直接打开图片。")
                : isImage && !canLoad ? BrowserText("当前连接不提供缩略图，可直接打开图片。")
                : string.Empty,
        };
        var changed = !string.Equals(WorkspacePreviewStatus.Text, message, StringComparison.Ordinal);
        if (changed) WorkspacePreviewStatus.Text = message;
        WorkspacePreviewStatus.Visibility = message.Length == 0 ? Visibility.Collapsed : Visibility.Visible;
        if (changed && !pending && message.Length > 0 &&
            Microsoft.UI.Xaml.Automation.Peers.FrameworkElementAutomationPeer.FromElement(WorkspacePreviewStatus) is { } peer)
            peer.RaiseAutomationEvent(Microsoft.UI.Xaml.Automation.Peers.AutomationEvents.LiveRegionChanged);
    }

    private string VisibleFolderSummary()
    {
        var folders = Math.Min(_visibleFolderCount, _rows.Count);
        var files = _rows.Count - folders;
        var filtered = !string.IsNullOrWhiteSpace(SearchBox.Text) || _typeFilters.Count > 0;
        var incomplete = _loadStateTitle is not null;
        if (_browserEnglish)
        {
            var prefix = incomplete ? "Loaded: " : filtered ? "Matching: " : "";
            return $"{prefix}{folders} {(folders == 1 ? "folder" : "folders")} · {files} {(files == 1 ? "file" : "files")}";
        }
        var scope = incomplete ? "已加载 " : filtered ? "筛选结果 " : "";
        return $"{scope}{folders} 个文件夹 · {files} 个文件";
    }

    private void LayoutWorkspacePreviewDetails(double textScale, bool folder)
    {
        var stacked = textScale > 1.25 || (textScale > 1.1 && WorkspacePreviewColumn.Width.Value < 300);
        // A folder is a centered identity. A document or missing thumbnail has
        // a small leading icon, while a real photograph gets the full width.
        var inline = !folder && WorkspacePreviewImage.Source is null;
        var compact = !folder && !inline && (stacked || BrowserBody.ActualHeight < 440);
        if (_workspacePreviewLayout != (folder, inline, compact, stacked))
        {
            _workspacePreviewLayout = (folder, inline, compact, stacked);
            WorkspaceFolderOverview.Visibility = folder ? Visibility.Visible : Visibility.Collapsed;
            // The folder SVG has 4 units of padding above the ink and 2 below.
            WorkspacePreviewGlyph.Margin = new Thickness(0, 0, 0, folder ? 6 : 0);
            WorkspacePreviewName.TextAlignment = WorkspacePreviewKind.TextAlignment =
                folder ? TextAlignment.Center : TextAlignment.Left;
            WorkspacePreviewActions.HorizontalAlignment = folder ? HorizontalAlignment.Center : HorizontalAlignment.Left;
            // Balance the trailing icon's hit padding against the filled button.
            WorkspacePreviewActions.Margin = new Thickness(folder && !stacked ? 10 : 0, 0, 0, 0);
            Grid.SetColumn(WorkspacePreviewIdentity, inline ? 1 : 0);
            Grid.SetColumnSpan(WorkspacePreviewIdentity, inline ? 1 : 2);
            Grid.SetColumnSpan(WorkspacePreviewArtwork, inline ? 1 : 2);
            WorkspacePreviewArtwork.Margin = new Thickness(0, 0, inline ? 12 : 0, folder ? 12 : 16);
            Grid.SetRow(WorkspacePreviewIdentity, compact || inline ? 0 : 1);
            Grid.SetRow(WorkspacePreviewCommands, compact ? 1 : 2);
            Grid.SetRow(WorkspacePreviewArtwork, compact ? 2 : 0);
        }

        // The browser already decoded these pixels. Fit both axes to the
        // resulting aspect ratio, including panoramas and vertical photos.
        var available = Math.Max(1, WorkspacePreviewColumn.Width.Value - 17);
        if (WorkspacePreviewImage.Source is BitmapSource { PixelWidth: > 0, PixelHeight: > 0 } bitmap)
        {
            var fit = Math.Min(available / bitmap.PixelWidth, available * .86 / bitmap.PixelHeight);
            WorkspacePreviewArtwork.Width = Math.Max(1, bitmap.PixelWidth * fit);
            WorkspacePreviewArtwork.Height = Math.Max(1, bitmap.PixelHeight * fit);
        }
        else
        {
            WorkspacePreviewGlyph.Width = WorkspacePreviewGlyph.Height = folder ? 88 : 44;
            WorkspacePreviewArtwork.Width = folder ? double.NaN : 44;
            WorkspacePreviewArtwork.Height = folder ? 144 : 48;
        }
        if (_workspacePreviewStacked == stacked) return;
        _workspacePreviewStacked = stacked;
        WorkspacePreviewActions.Orientation = stacked ? Orientation.Vertical : Orientation.Horizontal;
        var fields = WorkspacePreviewFields;
        fields.RowDefinitions.Clear();
        fields.ColumnDefinitions[0].Width = new GridLength(stacked ? 0 : 80);
        fields.ColumnSpacing = stacked ? 0 : 10;
        fields.RowSpacing = stacked ? 4 : 15;
        foreach (var (label, value) in new (TextBlock, FrameworkElement)[]
        {
            (WorkspacePreviewCreatedLabel, WorkspacePreviewCreated),
            (WorkspacePreviewDateLabel, WorkspacePreviewDate),
            (WorkspacePreviewPathLabel, WorkspacePreviewPath),
            (WorkspacePreviewSizeLabel, WorkspacePreviewSizeField),
        })
        {
            var row = fields.RowDefinitions.Count;
            fields.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            if (stacked) fields.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            Grid.SetRow(label, row);
            Grid.SetColumn(label, stacked ? 1 : 0);
            label.Margin = new Thickness(0, stacked && row > 0 ? 10 : 0, 0, 0);
            Grid.SetRow(value, stacked ? row + 1 : row);
            Grid.SetColumn(value, 1);
        }
    }

    private static bool IsWithinPreviewControl(DependencyObject focus, DependencyObject control)
    {
        for (var element = focus; element is not null; element = Microsoft.UI.Xaml.Media.VisualTreeHelper.GetParent(element))
            if (element == control) return true;
        return false;
    }

    private void RestoreWorkspaceFileFocus()
    {
        var files = ActiveFiles;
        if (files.SelectedItem is { } item && files.ContainerFromItem(item) is SelectorItem row &&
            row.Focus(FocusState.Keyboard)) return;
        files.Focus(FocusState.Keyboard);
    }

    private void WorkspacePreviewToggle_Click(object sender, RoutedEventArgs e)
    {
        _workspacePreviewRequested = WorkspacePreviewToggle.IsChecked == true;
        UpdateWorkspacePreview();
    }

    private void WorkspacePreviewClose_Click(object sender, RoutedEventArgs e) => CloseWorkspacePreview();
    private void WorkspacePreview_KeyDown(object sender, KeyRoutedEventArgs e)
    {
        if (e.Key != VirtualKey.Escape) return;
        e.Handled = true;
        CloseWorkspacePreview();
    }

    private void CloseWorkspacePreview()
    {
        var wasOverlay = _sidebarOverlay;
        _workspacePreviewRequested = false;
        UpdateWorkspacePreview();
        // Keep any file-list focus restoration performed by the preview update.
        // A newly docked sidebar can make the still-measured toggle disappear on the next layout.
        var toggleWillCollapse = wasOverlay && !_sidebarOverlay &&
            ProjectedDockedContentWidth(Shell.ActualWidth) < WorkspacePreviewMinWidth;
        if (!toggleWillCollapse && WorkspacePreviewToggle is { Visibility: Visibility.Visible, IsEnabled: true })
            WorkspacePreviewToggle.Focus(FocusState.Keyboard);
    }

    private enum WorkspacePreviewOpenState { None, Available, Unsupported, DownloadRestricted }

    // Folder navigation reads metadata only. Every supported file opener uses a download-capable lease.
    private static WorkspacePreviewOpenState GetWorkspacePreviewOpenState(PreviewSelection? selection)
    {
        if (selection is null) return WorkspacePreviewOpenState.None;
        if (selection.Row.File.IsDirectory) return WorkspacePreviewOpenState.Available;
        if (selection.Category is null) return WorkspacePreviewOpenState.Unsupported;
        return selection.CanDownload ? WorkspacePreviewOpenState.Available : WorkspacePreviewOpenState.DownloadRestricted;
    }

    private async void WorkspacePreviewOpen_Click(object sender, RoutedEventArgs e)
    {
        if (WorkspacePreviewPanel.Visibility == Visibility.Visible &&
            GetWorkspacePreviewOpenState(CurrentWorkspacePreviewSelection()) == WorkspacePreviewOpenState.Available)
            await OpenSelectedAsync();
    }

    private async void WorkspacePreviewLoad_Click(object sender, RoutedEventArgs e) => await LoadWorkspacePreviewAsync();

    private async Task LoadWorkspacePreviewAsync()
    {
        if (WorkspacePreviewPanel.Visibility != Visibility.Visible || _workspacePreviewRequest is not null ||
            WorkspacePreviewImage.Source is not null ||
            CurrentWorkspacePreviewSelection() is not { Category: OpenWithCategory.Image, CanDownload: true, Service: { } service } selection)
            return;
        using var request = CancellationTokenSource.CreateLinkedTokenSource(_lifetime.Token);
        _workspacePreviewRequest = request;
        _workspacePreviewFailed = false;
        UpdateWorkspacePreview();
        var token = request.Token;
        bool Current() => !_disposed && !token.IsCancellationRequested && _workspacePreviewRequest == request &&
            WorkspacePreviewPanel.Visibility == Visibility.Visible && CurrentWorkspacePreviewSelection() == selection;
        var entered = false;
        try
        {
            await _workspacePreviewSlot.WaitAsync(token);
            entered = true;
            if (!Current()) return;
            using var bitmap = await Task.Run(() => BrowserThumbnailController.DecodeAsync(service, selection.Row.File.Resource, token), token);
            if (!Current()) return;
            if (WorkspacePreviewLoad.FocusState != FocusState.Unfocused)
                WorkspacePreviewOpen.Focus(WorkspacePreviewLoad.FocusState);
            WorkspacePreviewImage.Source = BrowserThumbnailController.CopyPreview(bitmap);
            WorkspacePreviewImage.Visibility = Visibility.Visible;
        }
        catch (OperationCanceledException) when (token.IsCancellationRequested) { }
        catch (Exception)
        {
            if (Current()) _workspacePreviewFailed = true;
        }
        finally
        {
            if (entered) _workspacePreviewSlot.Release();
            if (_workspacePreviewRequest == request)
            {
                _workspacePreviewRequest = null;
                if (!_disposed) UpdateWorkspacePreview();
            }
        }
    }
}
