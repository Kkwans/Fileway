using Fileway.App.Controls.Browser;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Input;
using Windows.System;

namespace Fileway.App;

public sealed partial class MainPage
{
    private bool _workspacePreviewRequested;
    private PreviewSelection? _workspacePreviewSelection;
    private CancellationTokenSource? _workspacePreviewRequest;
    private bool _workspacePreviewFailed;
    private bool? _workspacePreviewStacked;
    private bool? _workspacePreviewCompact;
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
        var title = BrowserText("文件预览");
        AutomationProperties.SetName(WorkspacePreviewToggle, title);
        var tip = BrowserText(fits ? "文件预览" : "请扩大窗口以使用预览");
        ToolTipService.SetToolTip(WorkspacePreviewToggle, tip);
        var width = visible ? Math.Clamp(Math.Floor(BrowserBody.ActualWidth * .31), 264, 328) : 0;
        if (WorkspacePreviewColumn.Width.Value != width) WorkspacePreviewColumn.Width = new GridLength(width);
        if (!visible)
        {
            WorkspacePreviewPanel.Visibility = Visibility.Collapsed;
            StopWorkspacePreview();
            // Once preview really closes, let a pending dock use the released
            // space. An open modal keeps its focus until explicitly dismissed.
            if (wasVisible && _sidebarOverlay && !IsSidebarModal && Shell.ActualWidth >= SidebarDockMinWidth)
                UpdateSidebarLayout();
            return;
        }
        WorkspacePreviewPanel.Visibility = Visibility.Visible;
        var selection = CurrentWorkspacePreviewSelection();
        if (selection != _workspacePreviewSelection)
        {
            StopWorkspacePreview();
            _workspacePreviewSelection = selection;
            if (WorkspacePreviewScroll.VerticalOffset > 0)
                WorkspacePreviewScroll.ChangeView(null, 0, null, disableAnimation: true);
        }

        WorkspacePreviewHeading.Text = title;
        AutomationProperties.SetName(WorkspacePreviewPanel, title);
        var close = BrowserText("关闭预览");
        AutomationProperties.SetName(WorkspacePreviewClose, close);
        ToolTipService.SetToolTip(WorkspacePreviewClose, close);
        WorkspacePreviewEmptyCard.Visibility = selection is null ? Visibility.Visible : Visibility.Collapsed;
        var multiple = ActiveFiles.SelectedItems.Count > 1;
        WorkspacePreviewEmpty.Text = BrowserText(LoadingRing.IsActive ? "正在加载目录…" :
            multiple ? "预览仅支持单个项目" : "选择一个文件或文件夹");
        WorkspacePreviewEmptyHint.Text = BrowserText(LoadingRing.IsActive ? "目录加载完毕后可查看预览。"
            : multiple ? "只保留一个选中项目即可查看。" : "在左侧选择一项，查看位置、修改时间和可用预览。");
        var openState = GetWorkspacePreviewOpenState(selection);
        var canOpen = openState == WorkspacePreviewOpenState.Available;
        var canLoad = selection is { Category: OpenWithCategory.Image, CanDownload: true, Service: not null };
        if (focus is not null &&
            ((!canOpen && IsWithinPreviewControl(focus, WorkspacePreviewOpen)) ||
             (!canLoad && IsWithinPreviewControl(focus, WorkspacePreviewLoad))))
            WorkspacePreviewClose.Focus(FocusState.Keyboard);
        WorkspacePreviewItem.Visibility = selection is null ? Visibility.Collapsed : Visibility.Visible;
        if (selection is not { Row: var row }) return;

        WorkspacePreviewName.Text = row.Name;
        ToolTipService.SetToolTip(WorkspacePreviewName, row.Name);
        var kind = selection.Category switch
        {
            OpenWithCategory.Markdown => "Markdown",
            OpenWithCategory.Pdf => "PDF",
            OpenWithCategory.Archive => "ZIP",
            _ => row.Kind,
        };
        WorkspacePreviewKind.Text = row.File.IsDirectory ? kind : $"{kind} · {row.Size}";
        WorkspacePreviewDateLabel.Text = BrowserText("修改时间");
        WorkspacePreviewDate.Text = row.Modified;
        WorkspacePreviewPathLabel.Text = BrowserText("位置");
        WorkspacePreviewPath.Text = row.File.Resource.DisplayPath;
        ToolTipService.SetToolTip(WorkspacePreviewPath, row.File.Resource.DisplayPath);
        LayoutWorkspacePreviewDetails(_browserTextSettings.TextScaleFactor);
        WorkspacePreviewOpen.Content = BrowserText("打开");
        // Open and the requested thumbnail use the same canonical file category.
        WorkspacePreviewOpen.IsEnabled = canOpen;
        WorkspacePreviewActions.Visibility = canOpen ? Visibility.Visible : Visibility.Collapsed;
        var isImage = selection.Category == OpenWithCategory.Image;
        var pending = _workspacePreviewRequest is not null;
        WorkspacePreviewLoadText.Text = BrowserText(pending ? "正在加载…" : _workspacePreviewFailed ? "重试缩略图" : "加载缩略图");
        AutomationProperties.SetName(WorkspacePreviewLoad, WorkspacePreviewLoadText.Text);
        var showArtwork = canLoad && (!_workspacePreviewFailed || WorkspacePreviewImage.Source is not null);
        WorkspacePreviewArtwork.Visibility = showArtwork ? Visibility.Visible : Visibility.Collapsed;
        WorkspacePreviewGlyph.IconName = row.IconName;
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
                : !isImage ? BrowserText("仅显示文件信息。") : string.Empty,
        };
        var changed = !string.Equals(WorkspacePreviewStatus.Text, message, StringComparison.Ordinal);
        if (changed) WorkspacePreviewStatus.Text = message;
        WorkspacePreviewStatus.Visibility = message.Length == 0 ? Visibility.Collapsed : Visibility.Visible;
        if (changed && !pending && message.Length > 0 &&
            Microsoft.UI.Xaml.Automation.Peers.FrameworkElementAutomationPeer.FromElement(WorkspacePreviewStatus) is { } peer)
            peer.RaiseAutomationEvent(Microsoft.UI.Xaml.Automation.Peers.AutomationEvents.LiveRegionChanged);
    }

    private void LayoutWorkspacePreviewDetails(double textScale)
    {
        var stacked = textScale > 1.3;
        // Reserve short viewports for identity and actions; only artwork with
        // real pixels needs the full preview height there. Keep the same buttons
        // and logical read order rather than recreating focusable elements.
        var compact = stacked || BrowserBody.ActualHeight < 440;
        if (_workspacePreviewCompact != compact)
        {
            _workspacePreviewCompact = compact;
            Grid.SetRow(WorkspacePreviewIdentity, compact ? 0 : 1);
            Grid.SetRow(WorkspacePreviewCommands, compact ? 1 : 2);
            Grid.SetRow(WorkspacePreviewArtwork, compact ? 2 : 0);
        }

        // Preserve the actual artwork frame and the complete, uncropped image.
        var hasImage = WorkspacePreviewImage.Source is not null;
        WorkspacePreviewArtwork.Height = compact && !hasImage ? 56 : (WorkspacePreviewColumn.Width.Value - 17) * 10 / 16;
        if (_workspacePreviewStacked == stacked) return;
        _workspacePreviewStacked = stacked;
        WorkspacePreviewActions.Orientation = stacked ? Orientation.Vertical : Orientation.Horizontal;
        var fields = WorkspacePreviewFields;
        fields.RowDefinitions.Clear();
        for (var i = 0; i < (stacked ? 4 : 2); i++)
            fields.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        fields.ColumnDefinitions[0].Width = stacked ? new GridLength(0) : GridLength.Auto;
        fields.ColumnSpacing = stacked ? 0 : 10;
        fields.RowSpacing = stacked ? 4 : 8;
        foreach (var (element, row, column) in new[]
        {
            (WorkspacePreviewDateLabel, 0, 0), (WorkspacePreviewDate, stacked ? 1 : 0, 1),
            (WorkspacePreviewPathLabel, stacked ? 2 : 1, 0), (WorkspacePreviewPath, stacked ? 3 : 1, 1),
        })
        {
            Grid.SetRow(element, row);
            Grid.SetColumn(element, stacked ? 1 : column);
            element.HorizontalAlignment = HorizontalAlignment.Stretch;
        }
        WorkspacePreviewPath.MaxLines = stacked ? 4 : 3;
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
