using System.Collections.ObjectModel;
using Fileway.App.Controls.Transfers;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Fileway.App;

public sealed partial class MainPage
{
    private readonly TransferCenterPageState<UploadItem> _transferUploads = new(item => item.Snapshot.Task, UploadPresentationPolicy.PreferUploadItem);
    private readonly TransferCenterPageState<DownloadItem> _transferDownloads = new(item => item.Snapshot.Task, DownloadPresentationPolicy.Prefer);
    private readonly ObservableCollection<TransferCenterRow> _transferUploadRows = [];
    private readonly ObservableCollection<TransferCenterRow> _transferDownloadRows = [];
    private readonly Dictionary<TransferTaskRef, TransferCenterRow> _transferUploadRowIndex = [];
    private readonly Dictionary<TransferTaskRef, TransferCenterRow> _transferDownloadRowIndex = [];
    private readonly Dictionary<Guid, UploadBatchRows> _transferUploadBatches = [];
    private UploadContext? _transferUploadContext;
    private DownloadContext? _transferDownloadContext;
    private DownloadPageMerge? _downloadPageMerge;
    private readonly HashSet<TransferTaskRef> _removedDownloadTasks = [];

    private sealed class UploadBatchRows(UploadBatchInfo batch)
    {
        internal TransferCenterRow Header { get; } = new(batch);
        internal List<TransferCenterRow> Children { get; } = [];
    }

    private void InitializeTransferCenter()
    {
        TransfersPanel.SelectDirection(TransferDirection.Download);
        TransfersPanel.PauseRequested += async (_, task) =>
        {
            if (TransfersPanel.Direction == TransferDirection.Download) await ToggleDownloadPausedAsync(task);
            else if (_uploadItems.TryGetValue(task, out var item) && IsCurrentUploadContext(item.Context) &&
                UploadPresentationPolicy.PrimaryUploadCommand(item) is UploadCommand.Pause or UploadCommand.Resume &&
                UploadPresentationPolicy.CanUsePrimary(item, _session?.Permissions.Create == true) &&
                item.Status is UploadStatus.Queued or UploadStatus.Preparing or UploadStatus.Uploading or UploadStatus.Paused)
                await RunUploadCommandAsync(task, item.Status == UploadStatus.Paused ? UploadCommand.Resume : UploadCommand.Pause);
        };
        TransfersPanel.PauseVisibleRequested += async (_, tasks) => await PauseVisibleTransfersAsync(tasks);
        TransfersPanel.FolderRequested += async (_, task) => await RevealDownloadAsync(task);
        TransfersPanel.RemoveRequested += async (_, task) => await RemoveDownloadAsync(task);
        TransfersPanel.CloseRequested += (_, _) =>
        {
            HideCollections();
            // A completion observed while this page hid the browser could not refresh its origin.
            // Reuse the original account/directory/generation checks once that browser is visible.
            foreach (var item in _uploadItems.Values.ToArray()) TryRefreshCompletedUpload(item);
            ActiveFiles.Focus(FocusState.Keyboard);
        };
        TransfersPanel.DirectionChanged += async (_, _) => { RenderTransferCenter(); await LoadInitialTransferPageAsync(); };
        TransfersPanel.MoreRequested += async (_, _) => await LoadTransferPageAsync();
        TransfersPanel.RefreshRequested += async (_, _) => await RefreshTransferCenterAsync();
        TransfersPanel.DetailsRequested += async (_, task) =>
        {
            if (TransfersPanel.Direction == TransferDirection.Upload) await ShowUploadDetailsAsync(task);
            else await ShowDownloadDetailsAsync(task);
        };
        RenderTransferCenter();
    }

    private async void TransferCenter_Click(object sender, RoutedEventArgs e) => await ShowTransferCenterAsync(
        TransfersPanel.Direction == TransferDirection.Upload && ActiveUploadContext is null ? TransferDirection.Download
        : TransfersPanel.Direction == TransferDirection.Download && ActiveDownloadContext is null ? TransferDirection.Upload : TransfersPanel.Direction);

    private async Task ShowTransferCenterAsync(TransferDirection direction)
    {
        if (_disposed || _connecting || _session is null || _browserDialog is not null) return;
        UpdateTransferCenterContext();
        if (direction == TransferDirection.Upload ? ActiveUploadContext is null : ActiveDownloadContext is null) return;
        CloseSidebarOverlay();
        ShowPane(MainPane.Transfers);
        TransfersPanel.SelectDirection(direction);
        // Seed real current-session observations; opening this view never admits execution.
        foreach (var item in _uploadItems.Values) if (IsCurrentUploadContext(item.Context)) _transferUploads.Upsert(item);
        foreach (var item in _downloadItems.Values) if (IsCurrentDownloadContext(item.Context)) _transferDownloads.Upsert(item);
        RenderTransferCenter();
        UpdateSelection();
        await LoadInitialTransferPageAsync();
    }

    private async Task RefreshTransferCenterAsync()
    {
        if (_disposed || _connecting || TransfersPanel.Visibility != Visibility.Visible || _browserDialog is not null || _storageDialog is not null) return;
        if (TransfersPanel.Direction == TransferDirection.Upload)
        {
            if (_transferUploads.IsLoading) return;
            _transferUploads.BeginRefresh();
        }
        else
        {
            if (_transferDownloads.IsLoading) return;
            _transferDownloads.BeginRefresh();
        }
        await LoadTransferPageAsync();
    }

    private Task LoadInitialTransferPageAsync() => (TransfersPanel.Direction == TransferDirection.Upload ? _transferUploads.HasLoaded : _transferDownloads.HasLoaded)
        ? Task.CompletedTask : LoadTransferPageAsync();

    private void ClearTransferUploadPresentation()
    {
        _transferUploadContext = null; _transferUploads.Reset(); _transferUploadRows.Clear(); _transferUploadRowIndex.Clear(); _transferUploadBatches.Clear(); RenderTransferCenter();
    }
    private void ClearTransferDownloadPresentation()
    {
        _downloadPageMerge = null;
        _transferDownloadContext = null; _transferDownloads.Reset(); _transferDownloadRows.Clear(); _transferDownloadRowIndex.Clear(); RenderTransferCenter();
    }

    private void UpdateTransferCenterContext()
    {
        if (TransfersPanel is null) return;
        var upload = ActiveUploadContext;
        var download = ActiveDownloadContext;
        var changed = _transferUploadContext != upload || _transferDownloadContext != download;
        if (_transferUploadContext != upload)
        {
            _transferUploadContext = upload; _transferUploads.Reset(); _transferUploadRows.Clear(); _transferUploadRowIndex.Clear(); _transferUploadBatches.Clear();
        }
        if (_transferDownloadContext != download)
        {
            _downloadPageMerge = null;
            _transferDownloadContext = download; _transferDownloads.Reset(); _transferDownloadRows.Clear(); _transferDownloadRowIndex.Clear();
        }
        TransfersPanel.SetAvailability(upload is not null, download is not null);
        TransferCenterButton.IsEnabled = !_disposed && !_connecting && (upload is not null || download is not null);
        if (!TransferCenterButton.IsEnabled)
        {
            if (_currentPane == MainPane.Transfers) ReturnToBrowserOrConnection();
            else TransfersPanel.Visibility = Visibility.Collapsed;
        }
        if (changed) { TransfersPanel.ResetFilters(); RenderTransferCenter(synchronizeRows: false); }
    }

    private void ObserveTransferUpload(UploadItem item)
    {
        if (!IsCurrentUploadContext(item.Context)) return;
        UpdateTransferCenterContext(); _transferUploads.Upsert(item);
        if (TransfersPanel.Visibility == Visibility.Visible && TransfersPanel.Direction == TransferDirection.Upload)
        { ApplyTransferUploadRow(item); RenderTransferCenter(synchronizeRows: false); }
    }
    private void ObserveTransferDownload(DownloadItem item)
    {
        if (!IsCurrentDownloadContext(item.Context)) return;
        UpdateTransferCenterContext(); _transferDownloads.Upsert(item);
        var task = item.Snapshot.Task;
        var winner = _transferDownloads.GetItem(task);
        if (!ReferenceEquals(winner, item)) _downloadItems[task] = winner;
        if (_transferDownloads.IsLoading && _downloadPageMerge is { } merge && merge.LoadToken == _transferDownloads.Generation &&
            ReferenceEquals(winner, item))
            merge.Observe(item);
        if (TransfersPanel.Visibility == Visibility.Visible && TransfersPanel.Direction == TransferDirection.Download)
        { ApplyTransferDownloadRow(winner); RenderTransferCenter(synchronizeRows: false); }
    }

    private async Task LoadTransferPageAsync()
    {
        UpdateTransferCenterContext();
        if (TransfersPanel.Visibility != Visibility.Visible || _disposed) return;
        if (TransfersPanel.Direction == TransferDirection.Upload)
        {
            if (_uploads is not { } service || ActiveUploadContext is not { } context
                || !_transferUploads.TryBeginLoad(out var token, out var cursor)) return;
            RenderTransferCenter(synchronizeRows: false);
            try
            {
                var page = await service.ListAsync(context, cursor, 30, _lifetime.Token);
                if (!IsCurrentUploadContext(context) || !ReferenceEquals(service, _uploads)) return;
                var items = page.Items.Where(item => item.Context == context && item.Snapshot.Task.Account == context.Account).ToArray();
                if (!_transferUploads.CompleteLoad(token, items, page.NextCursor)) return;
                foreach (var item in items)
                    _uploadItems[item.Snapshot.Task] = _uploadItems.TryGetValue(item.Snapshot.Task, out var current)
                        ? UploadPresentationPolicy.PreferUploadItem(current, item) : item;
            }
            catch (OperationCanceledException) { _transferUploads.FailLoad(token, "记录读取已停止，可以重试。"); }
            catch (Exception error) { if (IsCurrentUploadContext(context)) _transferUploads.FailLoad(token, TransferErrorPresentation.Describe(DescribeError(error), TransferErrorSurface.History)); }
        }
        else
        {
            if (_downloads is not { } service || ActiveDownloadContext is not { } context
                || !_transferDownloads.TryBeginLoad(out var token, out var cursor)) return;
            var merge = new DownloadPageMerge(context, token);
            _downloadPageMerge = merge;
            RenderTransferCenter(synchronizeRows: false);
            try
            {
                var page = await service.ListAsync(context, cursor, 30, _lifetime.Token);
                if (!IsCurrentDownloadContext(context) || !ReferenceEquals(service, _downloads) ||
                    !ReferenceEquals(_downloadPageMerge, merge)) return;
                var staged = merge.Stage(page.Items, _downloadItems, _removedDownloadTasks);
                if (!_transferDownloads.CompleteLoad(token, staged.Values, page.NextCursor)) return;
                foreach (var task in staged.Keys)
                    _downloadItems[task] = _transferDownloads.GetItem(task);
            }
            catch (OperationCanceledException) { _transferDownloads.FailLoad(token, "记录读取已停止，可以重试。"); }
            catch (Exception error) { if (IsCurrentDownloadContext(context)) _transferDownloads.FailLoad(token, TransferErrorPresentation.Describe(DescribeError(error), TransferErrorSurface.History)); }
            finally { if (ReferenceEquals(_downloadPageMerge, merge)) _downloadPageMerge = null; }
        }
        if (!_disposed) { RenderTransferCenter(); UpdateDownloadContext(); }
    }

    private void ApplyTransferUploadRow(UploadItem item)
    {
        if (!_transferUploadRowIndex.TryGetValue(item.Snapshot.Task, out var row))
        {
            var batch = item.Batch;
            row = new(item.Snapshot.Task, TransferDirection.Upload, batch?.Id);
            _transferUploadRowIndex.Add(row.Task, row);
            if (batch is null) _transferUploadRows.Add(row);
            else
            {
                if (!_transferUploadBatches.TryGetValue(batch.Id, out var group))
                {
                    group = new UploadBatchRows(batch);
                    _transferUploadBatches.Add(batch.Id, group);
                    _transferUploadRows.Add(group.Header);
                }
                var insertionIndex = _transferUploadRows.IndexOf(group.Header) + 1 + group.Children.Count;
                group.Children.Add(row);
                _transferUploadRows.Insert(insertionIndex, row);
            }
        }
        row.Update(item, _session?.Permissions.Create == true);
        if (row.BatchId is { } batchId && _transferUploadBatches.TryGetValue(batchId, out var batchRows))
            batchRows.Header.UpdateBatch(batchRows.Children);
    }
    private void ApplyTransferDownloadRow(DownloadItem item)
    {
        if (!_transferDownloadRowIndex.TryGetValue(item.Snapshot.Task, out var row))
        { row = new(item.Snapshot.Task, TransferDirection.Download); _transferDownloadRowIndex.Add(row.Task, row); _transferDownloadRows.Add(row); }
        row.Update(item);
    }

    private void RenderTransferCenter(bool synchronizeRows = true)
    {
        if (TransfersPanel is null || TransfersPanel.Visibility != Visibility.Visible) return;
        TransfersPanel.SetCounts(_transferDownloads.HasLoaded || _transferDownloads.Items.Count > 0 ? _transferDownloads.Items.Count : null,
            _transferUploads.HasLoaded || _transferUploads.Items.Count > 0 ? _transferUploads.Items.Count : null);
        // Hidden/opposite-tab events only update the safe cache. Progress changes update one visible
        // row; whole-tab mapping is reserved for entering a tab and completing an explicit page read.
        if (TransfersPanel.Direction == TransferDirection.Upload)
        {
            if (synchronizeRows) foreach (var item in _transferUploads.Items) ApplyTransferUploadRow(item);
            TransfersPanel.Present(_transferUploadRows, _transferUploads.IsLoading, _transferUploads.HasLoaded, _transferUploads.CanLoadMore, _transferUploads.Error);
        }
        else
        {
            if (synchronizeRows) foreach (var item in _transferDownloads.Items) ApplyTransferDownloadRow(item);
            TransfersPanel.Present(_transferDownloadRows, _transferDownloads.IsLoading, _transferDownloads.HasLoaded, _transferDownloads.CanLoadMore, _transferDownloads.Error);
        }
    }

    private async Task RevealDownloadAsync(TransferTaskRef task)
    {
        if (_downloadOperationBusy || _downloads is not IDownloadControlService service ||
            !_downloadItems.TryGetValue(task, out var item) || DownloadPresentationPolicy.EffectiveStatus(item) != DownloadStatus.Completed) return;
        bool Current() => IsCurrentDownloadContext(item.Context) && _session?.Permissions.Download == true &&
            _downloadItems.TryGetValue(task, out var current) && current.Snapshot.Generation == item.Snapshot.Generation &&
            current.DestinationDisplayPath == item.DestinationDisplayPath && DownloadPresentationPolicy.EffectiveStatus(current) == DownloadStatus.Completed;
        if (!Current()) return;
        _downloadOperationBusy = true;
        try
        {
            bool verified = await service.VerifyLocalOpenAsync(item.Context, task, _lifetime.Token);
            if (!Current()) return;
            if (!verified) { SetNotice("本机副本未通过校验", "请在任务详情中核对保存位置。", InfoBarSeverity.Warning); return; }
            var file = await Windows.Storage.StorageFile.GetFileFromPathAsync(item.DestinationDisplayPath);
            if (!Current()) return;
            var folder = await file.GetParentAsync();
            if (!Current()) return;
            var options = new Windows.System.FolderLauncherOptions();
            options.ItemsToSelect.Add(file);
            if ((folder is null || !await Windows.System.Launcher.LaunchFolderAsync(folder, options)) && Current())
                SetNotice("无法打开下载文件夹", "请检查本地文件是否仍在原位置。", InfoBarSeverity.Warning);
        }
        catch (Exception) { if (Current()) SetNotice("无法定位本机副本", "请在任务详情中核对保存位置。", InfoBarSeverity.Warning); }
        finally { _downloadOperationBusy = false; if (!_disposed) UpdateDownloadContext(); }
    }

    private async Task PauseVisibleTransfersAsync(TransferTaskRef[] tasks)
    {
        var upload = TransfersPanel.Direction == TransferDirection.Upload;
        if (tasks.Length == 0 || _disposed || _uploadCommandBusy || _downloadOperationBusy || _browserDialog is not null) return;
        var uploadContext = ActiveUploadContext;
        var downloadContext = ActiveDownloadContext;
        bool Current() => !_disposed && (upload ? uploadContext is not null && ActiveUploadContext == uploadContext
            : downloadContext is not null && ActiveDownloadContext == downloadContext);
        if (!Current()) return;
        var confirm = new ContentDialog
        {
            Title = $"暂停 {tasks.Length} 个{(upload ? "上传" : "下载")}任务？",
            Content = "仅暂停当前列表中可暂停的任务。其他状态、尚未加载和稍后添加的任务不受影响。",
            PrimaryButtonText = "暂停", CloseButtonText = "取消", DefaultButton = ContentDialogButton.Close,
        };
        if (await ShowBrowserDialogAsync(confirm) != ContentDialogResult.Primary || !Current() || _uploadCommandBusy || _downloadOperationBusy) return;
        if (upload) _uploadCommandBusy = true;
        else _downloadOperationBusy = true;
        int paused = 0, skipped = 0;
        try
        {
            foreach (var task in tasks)
            {
                if (!Current()) break;
                if (upload && _uploads is { } sender && _uploadItems.TryGetValue(task, out var source) &&
                    source.Context == uploadContext && UploadPresentationPolicy.PrimaryUploadCommand(source) == UploadCommand.Pause)
                {
                    var result = await sender.PauseAsync(source.Context, task, _lifetime.Token);
                    if (!Current()) break;
                    AcceptUploadItem(result);
                    if (result.Status is UploadStatus.Paused or UploadStatus.Pausing) paused++;
                    else skipped++;
                }
                else if (!upload && _downloads is IDownloadControlService receiver &&
                    _downloadItems.TryGetValue(task, out var download) && download.Context == downloadContext && download.CanPause)
                {
                    var result = await receiver.SetPausedAsync(download.Context, task, true, _lifetime.Token);
                    if (!Current()) break;
                    AcceptDownloadItem(result);
                    if (result.Status == DownloadStatus.Paused) paused++;
                    else skipped++;
                }
                else skipped++;
            }
            if (Current()) SetNotice($"已接受 {paused} 个暂停请求", skipped == 0 ? "" : $"另有 {skipped} 项状态已变化，请检查任务详情。", InfoBarSeverity.Informational);
        }
        catch (Exception)
        {
            if (Current()) SetNotice("批量暂停已停止", $"已接受 {paused} 项，跳过 {skipped} 项。请刷新并核对其他任务。", InfoBarSeverity.Warning);
        }
        finally
        {
            if (upload) _uploadCommandBusy = false;
            else _downloadOperationBusy = false;
            if (!_disposed) { UpdateUploadContext(); UpdateDownloadContext(); }
        }
    }
}
