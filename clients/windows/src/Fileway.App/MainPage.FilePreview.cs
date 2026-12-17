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
    // An old service may ignore cancellation. Cap outstanding payloads even then.
    private readonly SemaphoreSlim _workspacePreviewSlot = new(1, 1);

    private sealed record PreviewSelection(FileRow Row, Guid SessionId, long Navigation, long Generation,
        IThumbnailContentService? Service, bool CanDownload);

    private bool WorkspacePreviewFits =>
        BrowserBody.ActualWidth >= 860 && BrowserBody.ActualHeight >= 360;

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
        return new PreviewSelection(row, session.Id, _navigationRevision, _generation, _thumbnails, session.Permissions.Download);
    }

    private void UpdateWorkspacePreview()
    {
        if (_disposed || WorkspacePreviewPanel is null || WorkspacePreviewToggle is null) return;
        var ready = BrowserReady && _currentPane == MainPane.Browser;
        var fits = WorkspacePreviewFits;
        var visible = ready && fits && _workspacePreviewRequested;
        // Read focus before collapsing the toolbar button; WinUI may move it
        // immediately when visibility changes.
        var focus = XamlRoot is { } root ? FocusManager.GetFocusedElement(root) as DependencyObject : null;
        if (!visible && ready && focus is not null &&
            (IsWithinPreviewControl(focus, WorkspacePreviewPanel) || !fits && IsWithinPreviewControl(focus, WorkspacePreviewToggle)))
            RestoreWorkspaceFileFocus();
        // Narrow windows keep the original toolbar and full file list.
        WorkspaceViewDivider.Visibility = WorkspacePreviewToggle.Visibility =
            BrowserBody.ActualWidth >= 860 ? Visibility.Visible : Visibility.Collapsed;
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
        WorkspacePreviewEmpty.Visibility = selection is null ? Visibility.Visible : Visibility.Collapsed;
        WorkspacePreviewEmpty.Text = BrowserText(LoadingRing.IsActive ? "正在加载目录…" :
            ActiveFiles.SelectedItems.Count > 1 ? "预览仅支持单个项目" : "选择一个文件或文件夹");
        WorkspacePreviewItem.Visibility = selection is null ? Visibility.Collapsed : Visibility.Visible;
        if (selection is not { Row: var row }) return;

        WorkspacePreviewName.Text = row.Name;
        ToolTipService.SetToolTip(WorkspacePreviewName, row.Name);
        WorkspacePreviewKind.Text = row.File.IsDirectory ? row.Kind : $"{row.Kind} · {row.Size}";
        WorkspacePreviewDateLabel.Text = BrowserText("修改时间");
        WorkspacePreviewDate.Text = row.Modified;
        WorkspacePreviewPathLabel.Text = BrowserText("位置");
        WorkspacePreviewPath.Text = row.File.Resource.DisplayPath;
        ToolTipService.SetToolTip(WorkspacePreviewPath, row.File.Resource.DisplayPath);
        LayoutWorkspacePreviewDetails(_browserTextSettings.TextScaleFactor);
        // Use the actual content lane after the left divider/margin and keep all
        // corners of the source photo even when its own aspect ratio differs.
        WorkspacePreviewArtwork.Height = (width - 17) * 10 / 16;
        WorkspacePreviewOpen.Content = BrowserText("打开");
        WorkspacePreviewLoadText.Text = BrowserText("加载缩略图");
        AutomationProperties.SetName(WorkspacePreviewLoad, WorkspacePreviewLoadText.Text);
        var canLoad = row.IsImage && selection.CanDownload && selection.Service is not null;
        WorkspacePreviewArtwork.Visibility = row.IsImage ? Visibility.Visible : Visibility.Collapsed;
        WorkspacePreviewGlyph.IconName = row.IconName;
        WorkspacePreviewGlyph.Visibility = WorkspacePreviewImage.Source is null ? Visibility.Visible : Visibility.Collapsed;
        WorkspacePreviewLoad.Visibility = canLoad && WorkspacePreviewImage.Source is null ? Visibility.Visible : Visibility.Collapsed;
        // The handler no-ops while busy so leaving focus on the button is safe.
        var message = _workspacePreviewRequest is not null ? BrowserText("正在加载缩略图…")
            : _workspacePreviewFailed ? BrowserText("缩略图暂不可用，可重试。")
            : row.IsImage && !canLoad ? BrowserText("当前连接无法读取缩略图。")
            : !row.IsImage ? BrowserText("仅显示文件信息。") : string.Empty;
        WorkspacePreviewStatus.Text = message;
        WorkspacePreviewStatus.Visibility = message.Length == 0 ? Visibility.Collapsed : Visibility.Visible;
    }

    private void LayoutWorkspacePreviewDetails(double textScale)
    {
        var stacked = textScale > 1.3;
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
        _workspacePreviewRequested = false;
        UpdateWorkspacePreview();
        if (WorkspacePreviewToggle is { Visibility: Visibility.Visible, IsEnabled: true })
            WorkspacePreviewToggle.Focus(FocusState.Keyboard);
    }

    private async void WorkspacePreviewOpen_Click(object sender, RoutedEventArgs e)
    {
        if (WorkspacePreviewPanel.Visibility == Visibility.Visible && CurrentWorkspacePreviewSelection() is not null)
            await OpenSelectedAsync();
    }

    private async void WorkspacePreviewLoad_Click(object sender, RoutedEventArgs e) => await LoadWorkspacePreviewAsync();

    private async Task LoadWorkspacePreviewAsync()
    {
        if (WorkspacePreviewPanel.Visibility != Visibility.Visible || _workspacePreviewRequest is not null ||
            WorkspacePreviewImage.Source is not null ||
            CurrentWorkspacePreviewSelection() is not { Row.IsImage: true, CanDownload: true, Service: { } service } selection)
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
