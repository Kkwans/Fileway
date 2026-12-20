using System.Globalization;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;

namespace Fileway.App;

public sealed partial class MainPage
{
    private readonly BrowserDetailsReader _detailsReader = new();
    private CancellationTokenSource? _refreshMetadataRequest;
    private bool _calculationFromPreview;

    private BrowserDetailsTarget? CurrentDetailsTarget()
    {
        if (!BrowserReady || _currentPane != MainPane.Browser || LoadingRing.IsActive ||
            _files is not { } files || _session is not { } session || _directory is not { } directory ||
            directory.Account != session.Account) return null;
        var preview = WorkspacePreviewPanel.Visibility == Visibility.Visible;
        var count = ActiveFiles.SelectedItems.Count;
        RemoteFile? entry = null;
        if (count == 1 && (preview || _detailsVisible) && ActiveFiles.SelectedItem is FileRow row &&
            row.File.Resource.Account == session.Account)
            entry = row.File;
        else if (count != 0 || !preview || (_loadStateTitle is not null && _items.Count == 0)) return null;
        return new(files, session.Id, session.Permissions, _navigationRevision, _generation, entry?.Resource ?? directory, entry);
    }

    private async void UpdateFileDetailsContext()
    {
        if (_disposed || DetailsFolderStats is null || WorkspacePreviewPanel is null) return;
        var target = CurrentDetailsTarget();
        if (!_detailsVisible || target != _detailsReader.Target)
        {
            var obsolete = _refreshMetadataRequest;
            _refreshMetadataRequest = null;
            obsolete?.Cancel();
        }
        if (_detailsReader.Calculating && (_calculationFromPreview
            ? WorkspacePreviewPanel.Visibility != Visibility.Visible : !_detailsVisible))
            _detailsReader.CancelCalculation();
        var read = _detailsReader.BindAsync(target, _lifetime.Token);
        RenderFileDetails();
        if (read.IsCompletedSuccessfully) return;
        await read;
        if (!_disposed && target == _detailsReader.Target && target == CurrentDetailsTarget()) RenderFileDetails();
    }

    private async void DetailsFolderStats_Click(object sender, RoutedEventArgs e)
    {
        var preview = ReferenceEquals(sender, WorkspacePreviewCalculate);
        if (_disposed || (preview ? WorkspacePreviewPanel.Visibility != Visibility.Visible : !_detailsVisible) ||
            !_detailsReader.CanCalculate || _detailsReader.Target is not { } target || target != CurrentDetailsTarget() ||
            (!preview && target.Entry is null)) return;
        if (_detailsReader.Calculating)
        {
            _detailsReader.CancelCalculation();
            RenderFileDetails();
            return;
        }
        _calculationFromPreview = preview;
        var request = _detailsReader.CalculateAsync(_lifetime.Token);
        RenderFileDetails();
        await request;
        if (!_disposed && target == _detailsReader.Target && target == CurrentDetailsTarget()) RenderFileDetails();
    }

    private void RenderFileDetails()
    {
        var target = _detailsReader.Target;
        var selected = target?.Entry is not null;
        DetailsRefreshButton.IsEnabled = selected && !_detailsReader.Loading && _refreshMetadataRequest is null;
        var unavailable = _browserEnglish ? "Unavailable" : "不可用";
        string DateText(DateTimeOffset? value) =>
            value?.LocalDateTime.ToString("yyyy/M/d HH:mm:ss", CultureInfo.CurrentCulture)
                ?? (_detailsReader.Loading ? "…" : unavailable);
        var created = DateText(_detailsReader.Created);
        var modified = DateText(_detailsReader.Modified);
        var canCalculate = _detailsReader.CanCalculate;
        DetailsAttributes.Visibility = selected ? Visibility.Visible : Visibility.Collapsed;
        DetailsCreatedText.Text = selected ? created : "—";
        DetailsModifiedText.Text = selected ? modified : "—";
        DetailsFolderStatsLabel.Visibility = DetailsFolderStats.Visibility =
            selected && canCalculate ? Visibility.Visible : Visibility.Collapsed;
        if (target is null) return;

        WorkspacePreviewCreated.Text = created;
        WorkspacePreviewDate.Text = modified;
        CreatedField.Text = WorkspacePreviewCreatedLabel.Text = _browserEnglish ? "Created" : "创建时间";
        DetailsModified.Text = WorkspacePreviewDateLabel.Text = BrowserText("修改时间");
        DetailsPathLabel.Text = WorkspacePreviewPathLabel.Text = BrowserText("位置");
        DetailsFolderStatsLabel.Text = WorkspacePreviewSizeLabel.Text = target.IsDirectory
            ? (_browserEnglish ? "Total size" : "总大小") : BrowserText("大小");
        var stats = _detailsReader.Statistics;
        var error = _detailsReader.StatisticsError;
        var calculating = _detailsReader.Calculating;
        var size = _detailsReader.FileSize is { } bytes
            ? (_browserEnglish ? $"{bytes:N0} bytes" : $"{bytes:N0} 字节")
            : !canCalculate ? unavailable
            : calculating ? (_browserEnglish ? "Calculating…" : "计算中…")
            : stats is not null ? DownloadPresentationPolicy.FormatBytes(stats.Bytes)
            : error switch
            {
                null => "",
                ErrorCode.Canceled => _browserEnglish ? "Canceled" : "已取消",
                ErrorCode.ResponseTooLarge => _browserEnglish ? "Too many items. Use Storage tools." : "项目过多，请使用存储工具",
                ErrorCode.PermissionDenied => _browserEnglish ? "Access denied" : "无权访问",
                _ => _browserEnglish ? "Calculation failed" : "计算失败",
            };
        var counts = stats is null ? "" : _browserEnglish
            ? $"{stats.Directories:N0} {(stats.Directories == 1 ? "folder" : "folders")} · {stats.Files:N0} {(stats.Files == 1 ? "file" : "files")}"
            : $"{stats.Directories:N0} 个子文件夹 · {stats.Files:N0} 个文件";
        WorkspacePreviewSize.Text = size;
        WorkspacePreviewSize.Visibility = size.Length == 0 ? Visibility.Collapsed : Visibility.Visible;
        DetailsFolderStatsLabel.VerticalAlignment = WorkspacePreviewSizeLabel.VerticalAlignment =
            size.Length == 0 ? VerticalAlignment.Center : VerticalAlignment.Top;
        WorkspacePreviewCounts.Text = counts;
        WorkspacePreviewCounts.Visibility = stats is null ? Visibility.Collapsed : Visibility.Visible;
        var exact = stats is null ? null : _browserEnglish ? $"{stats.Bytes:N0} bytes" : $"{stats.Bytes:N0} 字节";
        ToolTipService.SetToolTip(WorkspacePreviewSize, exact);
        WorkspacePreviewCalculate.Visibility = canCalculate ? Visibility.Visible : Visibility.Collapsed;
        if (!canCalculate) return;

        var action = calculating ? BrowserText("取消")
            : error is not null and not ErrorCode.Canceled ? (_browserEnglish ? "Retry" : "重试")
            : stats is not null ? (_browserEnglish ? "Recalculate" : "重新计算")
            : _browserEnglish ? "Calculate size" : "计算大小";
        var tip = calculating ? (_browserEnglish ? "Cancel calculation" : "取消计算") :
            _browserEnglish ? "Sum visible files, including subfolders" : "统计当前账号可见的文件，包含子文件夹";
        WorkspacePreviewCalculate.Content = action;
        AutomationProperties.SetName(WorkspacePreviewCalculate, action);
        ToolTipService.SetToolTip(WorkspacePreviewCalculate, tip);
        if (selected)
        {
            DetailsFolderStatsButton.Content = action;
            AutomationProperties.SetName(DetailsFolderStatsButton, action);
            ToolTipService.SetToolTip(DetailsFolderStatsButton, tip);
            DetailsFolderStatsStatus.Text = stats is null ? size : stats.Bytes < 1024
                ? $"{exact}\n{counts}" : $"{size} ({exact})\n{counts}";
            DetailsFolderStatsStatus.Visibility = size.Length == 0 ? Visibility.Collapsed : Visibility.Visible;
        }
    }

    private async void DetailsLocation_Click(object sender, RoutedEventArgs e)
    {
        if (_disposed || _connecting || _session is not { } session || ActiveFiles.SelectedItem is not FileRow row) return;
        var wire = row.File.Resource.WirePath;
        var display = row.File.Resource.DisplayPath;
        var cut = wire.LastIndexOf('/');
        var parentWire = cut <= 0 ? "/" : wire[..cut];
        var displayCut = display.LastIndexOf('/');
        var parentDisplay = displayCut <= 0 ? "/" : display[..displayCut];
        var parentName = parentDisplay == "/" ? "我的文件" : parentDisplay[(parentDisplay.LastIndexOf('/') + 1)..];
        SetDetailsVisible(false);
        await NavigateToResourceAsync(new RemoteResourceRef(session.Account, parentWire, parentName, parentDisplay));
    }

    private void DetailsChecksum_Click(object sender, RoutedEventArgs e) => FileChecksum_Click(sender, e);

    private async void DetailsRefreshMetadata_Click(object sender, RoutedEventArgs e)
    {
        if (_disposed || !_detailsVisible || _refreshMetadataRequest is not null || _detailsReader.Loading ||
            _detailsReader.Target is not { Entry: { } entry } target || target != CurrentDetailsTarget()) return;
        using var request = CancellationTokenSource.CreateLinkedTokenSource(_lifetime.Token);
        _refreshMetadataRequest = request;
        DetailsRefreshButton.IsEnabled = false;
        bool Current() => !_disposed && _detailsVisible && !request.IsCancellationRequested &&
            _refreshMetadataRequest == request && ReferenceEquals(target, _detailsReader.Target) && target == CurrentDetailsTarget();
        try
        {
            var metadata = await target.Files.GetAsync(target.Resource, request.Token);
            if (!Current()) return;
            var index = _items.IndexOf(entry);
            if (metadata.MediaType is null) metadata = metadata with { MediaType = entry.MediaType };
            if (index < 0 || !_detailsReader.ApplyRefresh(target, metadata)) return;
            _items[index] = metadata;
            _sortedItems = null;
            ApplyFilter();
            SetNotice("元数据已刷新", metadata.Resource.DisplayName, Microsoft.UI.Xaml.Controls.InfoBarSeverity.Success);
        }
        catch (OperationCanceledException) { }
        catch (Exception error)
        {
            if (Current()) SetNotice("元数据刷新失败", ErrorMessage(error), Microsoft.UI.Xaml.Controls.InfoBarSeverity.Warning);
        }
        finally
        {
            if (_refreshMetadataRequest == request)
            {
                _refreshMetadataRequest = null;
                if (!_disposed) RenderFileDetails();
            }
        }
    }
}
