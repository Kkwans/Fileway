using Fileway.Core.Contracts;
using Microsoft.Windows.Storage.Pickers;
using static Fileway.App.UploadPresentationPolicy;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Markup;

namespace Fileway.App;

public sealed partial class MainPage
{
    private IUploadService? _uploads;
    private Microsoft.UI.WindowId _uploadOwner;
    private UploadContext? _uploadContext;
    private readonly Dictionary<TransferTaskRef, UploadItem> _uploadItems = [];
    private readonly Dictionary<TransferTaskRef, UploadOrigin> _uploadOrigins = [];
    private readonly HashSet<TransferTaskRef> _uploadRefreshes = [];
    private readonly HashSet<Guid> _uploadBatchRefreshes = [];
    private readonly HashSet<(TransferTaskRef Task, long Generation, UploadStatus Status)> _uploadNoticeResults = [];
    private readonly HashSet<(Guid BatchId, bool Complete)> _uploadBatchNoticeResults = [];
    private Guid? _submittingFolderBatch;
    private TransferTaskRef? _uploadNoticeTask;
    private bool _uploadNoticeOpensHistory;
    private UploadItem? _latestUpload;
    private ContentDialog? _uploadDialog;
    private UploadDetailsView? _uploadDetails;
    private TransferTaskRef? _uploadDetailTask;
    private bool _uploadPickerOpen;
    private bool _uploadCommandBusy;
    private long _uploadViewGeneration;
    private string? _uploadErrorTitle;
    private string? _uploadErrorMessage;
    private ErrorInfo? _uploadErrorCode;
    private TransferTaskRef? _uploadErrorTask;

    public void SetUploadService(IUploadService uploads, Microsoft.UI.WindowId owner)
    {
        if (_disposed) return;
        if (_uploads is not null) _uploads.TaskChanged -= Upload_TaskChanged;
        ClearUploadPresentation();
        _uploads = uploads; _uploadOwner = owner;
        _uploads.TaskChanged += Upload_TaskChanged;
        UpdateUploadContext();
    }

    private UploadContext? ActiveUploadContext => !_disposed && !_connecting && _session is { } session
        && _uploads?.CurrentContext is { } context && context.Account == session.Account && context.SessionId == session.Id
        ? context : null;
    private bool IsCurrentUploadContext(UploadContext context) => ActiveUploadContext == context;
    private bool CanSubmitUpload => _uploads is not null && _uploadOwner.Value != 0 && ActiveUploadContext is not null
        && CanWrite(p => p.Create) && !_uploadPickerOpen && !_uploadCommandBusy;

    private void UpdateUploadContext()
    {
        if (UploadFileButton is null) return;
        var current = ActiveUploadContext;
        if (_uploadContext != current)
        {
            ClearUploadPresentation();
            _uploadContext = current;
        }
        UploadFileButton.IsEnabled = CanSubmitUpload;
        UploadFileButton.Visibility = _session?.Permissions.Create == false ? Visibility.Collapsed : Visibility.Visible;
        UploadHistoryButton.IsEnabled = current is not null && !_uploadCommandBusy;
        RenderUploadNotice();
        RenderUploadDetails();
        UpdateTransferCenterContext();
    }

    private void ClearUploadPresentation()
    {
        ++_uploadViewGeneration;
        _uploadDialog?.Hide();
        _uploadDialog = null; _uploadDetails = null; _uploadDetailTask = null;
        _uploadContext = null; _latestUpload = null;
        _uploadNoticeTask = null; _uploadNoticeOpensHistory = false;
        _uploadNoticeResults.Clear(); _uploadBatchNoticeResults.Clear();
        ClearUploadError();
        _uploadItems.Clear(); _uploadOrigins.Clear(); _uploadRefreshes.Clear(); _uploadBatchRefreshes.Clear();
        if (UploadNotice is not null) UploadNotice.IsOpen = false;
        ClearTransferUploadPresentation();
    }

    private void DisposeUploadPresentation()
    {
        if (_uploads is not null) _uploads.TaskChanged -= Upload_TaskChanged;
        ClearUploadPresentation();
    }

    private async void UploadFile_Click(object sender, RoutedEventArgs args)
    {
        if (!CanSubmitUpload || _uploads is not { } service || _session is not { } session
            || _directory is not { } parent || ActiveUploadContext is not { } context) return;
        var generation = _generation;
        var viewGeneration = _uploadViewGeneration;
        bool CurrentDestination() => viewGeneration == _uploadViewGeneration && IsCurrentUploadContext(context)
            && SameBrowser(session, parent, generation) && _session?.Permissions.Create == true && !HasUnresolvedWrite;
        _uploadPickerOpen = true; UpdateUploadContext();
        try
        {
            string filePath;
            try
            {
                var picker = new Windows.Storage.Pickers.FileOpenPicker
                {
                    CommitButtonText = "选择文件",
                    SuggestedStartLocation = Windows.Storage.Pickers.PickerLocationId.DocumentsLibrary,
                    ViewMode = Windows.Storage.Pickers.PickerViewMode.List,
                };
                WinRT.Interop.InitializeWithWindow.Initialize(picker, Microsoft.UI.Win32Interop.GetWindowFromWindowId(_uploadOwner));
                picker.FileTypeFilter.Add("*");
                var file = await picker.PickSingleFileAsync().AsTask(_lifetime.Token);
                if (file is null || !CurrentDestination()) return;
                filePath = file.Path;
            }
            catch (OperationCanceledException) { return; }
            catch (Exception)
            {
                if (CurrentDestination()) ShowUploadMessage("无法打开文件选择器", "文件选择器未能打开。请重试，或把文件拖入窗口上传。");
                return;
            }
            var name = Path.GetFileName(filePath);
            var content = new StackPanel { Spacing = 12, MinWidth = 320, MaxWidth = 440 };
            var reviewName = new TextBlock { Text = name, FontSize = 18, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold, TextWrapping = TextWrapping.Wrap };
            AutomationProperties.SetAutomationId(reviewName, "UploadReviewName");
            content.Children.Add(reviewName);
            var destinationLabel = new TextBlock { Text = "上传到" };
            destinationLabel.Style = (Style)Application.Current.Resources["FwCaptionTextStyle"];
            var destinationPath = new TextBlock { Text = parent.DisplayPath, FontSize = 13, TextWrapping = TextWrapping.Wrap };
            AutomationProperties.SetAutomationId(destinationPath, "UploadReviewFolder");
            content.Children.Add(new StackPanel { Spacing = 4, Children = { destinationLabel, destinationPath } });
            var note = new TextBlock { Text = "仅上传这个文件。遇到同名项目会停止并报告冲突，不覆盖现有文件。" };
            note.Style = (Style)Application.Current.Resources["FwCaptionTextStyle"];
            content.Children.Add(note);
            var confirm = new ContentDialog { Title = "确认上传目标", Content = content, PrimaryButtonText = "开始上传", CloseButtonText = "取消", DefaultButton = ContentDialogButton.None };
            _uploadDialog = confirm;
            ContentDialogResult confirmed;
            try { confirmed = await ShowBrowserDialogAsync(confirm); }
            finally { if (ReferenceEquals(_uploadDialog, confirm)) _uploadDialog = null; }
            if (confirmed != ContentDialogResult.Primary || !CurrentDestination()) return;
            ClearUploadError();
            _uploadCommandBusy = true; UpdateUploadContext();
            var item = await service.SubmitAsync(new UploadSubmission(Guid.NewGuid(), context, parent, filePath), _lifetime.Token);
            if (!IsCurrentUploadContext(context)) return;
            _uploadOrigins[item.Snapshot.Task] = new UploadOrigin(session, parent, generation);
            AcceptUploadItem(item);
            _uploadCommandBusy = false; UpdateUploadContext();
            await ShowUploadDetailsAsync(item.Snapshot.Task);
        }
        catch (OperationCanceledException) { }
        catch (Exception error)
        {
            if (CurrentDestination()) ShowUploadError("上传未能提交", error);
        }
        finally
        {
            _uploadPickerOpen = false; _uploadCommandBusy = false;
            if (!_disposed) UpdateUploadContext();
        }
    }

    private const int MaximumUploadTreeFiles = BatchTransferPolicy.MaximumUploads;

    private async void UploadFolder_Click(object sender, RoutedEventArgs args)
    {
        if (!CanSubmitUpload || _uploads is not { } service || _session is not { } session
            || _directory is not { } parent || ActiveUploadContext is not { } context) return;
        var generation = _generation;
        var viewGeneration = _uploadViewGeneration;
        bool CurrentDestination() => viewGeneration == _uploadViewGeneration && IsCurrentUploadContext(context)
            && SameBrowser(session, parent, generation) && _session?.Permissions.Create == true && !HasUnresolvedWrite;
        _uploadPickerOpen = true; UpdateUploadContext();
        try
        {
            string folderPath;
            try
            {
                var picker = new Windows.Storage.Pickers.FolderPicker
                {
                    CommitButtonText = "选择文件夹",
                    SuggestedStartLocation = Windows.Storage.Pickers.PickerLocationId.DocumentsLibrary,
                };
                WinRT.Interop.InitializeWithWindow.Initialize(picker, Microsoft.UI.Win32Interop.GetWindowFromWindowId(_uploadOwner));
                picker.FileTypeFilter.Add("*");
                var folder = await picker.PickSingleFolderAsync().AsTask(_lifetime.Token);
                if (folder is null || !CurrentDestination()) return;
                folderPath = folder.Path;
            }
            catch (OperationCanceledException) { return; }
            catch (Exception)
            {
                if (CurrentDestination()) ShowUploadMessage("无法打开文件夹选择器", "文件夹选择器未能打开。请重试，或把文件夹拖入窗口上传。");
                return;
            }
            _deferBatchRefresh = true;
            await SubmitUploadTreeAsync(service, context, session, parent, generation, viewGeneration, folderPath);
        }
        catch (OperationCanceledException) { }
        catch (Exception error)
        {
            if (CurrentDestination()) ShowUploadError("文件夹上传未完成", error);
        }
        finally
        {
            await FinishBatchUploadAsync(session, parent, generation, context);
        }
    }

    private async Task SubmitUploadTreeAsync(IUploadService service, UploadContext context, ConnectionSession session,
        RemoteResourceRef parent, long generation, long viewGeneration, string folderPath)
    {
        var directory = Path.TrimEndingDirectorySeparator(folderPath);
        var folderLabel = Path.GetFileName(directory);
        if (!Path.IsPathFullyQualified(folderPath) || Path.GetPathRoot(folderPath) is not { } volume ||
            string.Equals(directory, Path.TrimEndingDirectorySeparator(volume), StringComparison.OrdinalIgnoreCase) ||
            !BatchTransferPolicy.CanPreserveName(folderLabel))
        {
            ShowUploadMessage("无法保留此文件夹", "请选择一个名称可原样保存的具体文件夹。");
            return;
        }
        var plan = await ScanUploadAsync((progress, token) => BatchTransferPolicy.InspectTree(directory, progress, token));
        if (plan is null) return;
        await ConfirmAndSubmitUploadsAsync(service, context, session, parent, generation, viewGeneration, plan, folderLabel);
    }

    private async Task<LocalUploadPlan?> ScanUploadAsync(Func<IProgress<int>, CancellationToken, LocalUploadPlan> scan)
    {
        using var cancel = CancellationTokenSource.CreateLinkedTokenSource(_lifetime.Token);
        var token = cancel.Token;
        var status = new TextBlock { Text = "正在检查本地文件和目录…", TextWrapping = TextWrapping.Wrap };
        var panel = new StackPanel { Spacing = 10, MinWidth = 300 };
        panel.Children.Add(new ProgressBar { IsIndeterminate = true });
        panel.Children.Add(status);
        var progress = new Progress<int>(count => { if (!token.IsCancellationRequested) status.Text = $"已检查 {count} 项…"; });
        var work = Task.Run(() => scan(progress, token), token);
        var dialog = new ContentDialog { Title = "准备上传", Content = panel, CloseButtonText = "取消" };
        _uploadDialog = dialog;
        bool finished = false;
        dialog.Opened += async (_, _) =>
        {
            try { await work; }
            catch (Exception) { /* The owning flow observes scan failures below. */ }
            if (token.IsCancellationRequested || !ReferenceEquals(_uploadDialog, dialog)) return;
            finished = true;
            dialog.Hide();
        };
        try
        {
            if (!work.IsCompleted) await ShowBrowserDialogAsync(dialog);
            else finished = true;
            if (!finished) return null;
            return await work;
        }
        finally
        {
            cancel.Cancel();
            if (ReferenceEquals(_uploadDialog, dialog)) _uploadDialog = null;
        }
    }

    private async Task ConfirmAndSubmitUploadsAsync(IUploadService service, UploadContext context, ConnectionSession session,
        RemoteResourceRef parent, long generation, long viewGeneration, LocalUploadPlan plan, string? folder,
        int received = 0, int folders = 0)
    {
        bool Current() => viewGeneration == _uploadViewGeneration && IsCurrentUploadContext(context)
            && SameBrowser(session, parent, generation) && _session?.Permissions.Create == true && !HasUnresolvedWrite;
        if (!Current())
        {
            if (!_disposed) SetNotice("上传目标已变化", "本批未提交，请重新选择目标。", InfoBarSeverity.Warning);
            return;
        }
        var files = plan.Files;
        bool blocked = BatchTransferPolicy.BlocksBatch(files.Count, MaximumUploadTreeFiles, plan.IncompleteAt is not null);
        bool canSubmit = !blocked && (files.Count > 0 || folder is not null && (plan.Directories.Count > 0 || plan.Excluded.Count == 0));
        var content = new StackPanel { Spacing = 10, MinWidth = 320, MaxWidth = 460 };
        void Line(string message) => content.Children.Add(new TextBlock { Text = message, TextWrapping = TextWrapping.Wrap });
        Line("上传到 " + (folder is null ? parent.DisplayPath : parent.DisplayPath.TrimEnd('/') + "/" + folder));
        if (folder is null)
            Line($"收到 {received} 项 · {folders} 个文件夹另行确认");
        else
            Line($"已列出 {plan.Directories.Count} 个子目录，其中 {plan.EmptyDirectories} 个为空。另有 {plan.UnreadableDirectories} 个目录无法完整读取。");
        Line($"发现 {files.Count} 个可读文件 · {DownloadPresentationPolicy.FormatBytes(plan.TotalBytes)}");
        if (blocked)
        {
            Line($"本次可提交 0 个文件。每批最多 {MaximumUploadTreeFiles} 个文件，目录检查最多 {BatchTransferPolicy.MaximumTreeEntries:N0} 项。请减少选择或拆分目录后再试。");
            if (plan.IncompleteAt is { } stopped) Line($"检查在 {stopped} 处停止，剩余数量未知。整批均未包含。");
        }
        else Line($"可提交 {files.Count} 个文件 · 未包含 {plan.Excluded.Count} 项（含同名 {plan.Conflicts} 项）");
        Line("已存在的目录会合并。同名文件会报告冲突，保留原文件。");
        AddBatchDetails(content, blocked ? "未包含的已知文件" : "文件清单",
            files.Select(file => (folder is null ? file.Path : file.Relative) + " · " + DownloadPresentationPolicy.FormatBytes(file.Bytes)));
        AddBatchDetails(content, blocked ? "未包含的已知目录" : "目录清单", plan.Directories);
        AddBatchDetails(content, "未包含及原因", plan.Excluded);
        var dialog = new ContentDialog
        {
            Title = blocked ? "请分批上传" : folder is null ? "确认拖入上传" : "确认上传文件夹",
            Content = BatchPreview(content), PrimaryButtonText = canSubmit ? "开始上传" : "",
            CloseButtonText = canSubmit ? "取消" : "关闭", DefaultButton = ContentDialogButton.None,
        };
        _uploadDialog = dialog;
        ContentDialogResult choice;
        try { choice = await ShowBrowserDialogAsync(dialog); }
        finally { if (ReferenceEquals(_uploadDialog, dialog)) _uploadDialog = null; }
        if (choice != ContentDialogResult.Primary || !canSubmit) return;

        ClearUploadError();
        _uploadCommandBusy = true;
        UpdateUploadContext();
        var id = Guid.NewGuid();
        _submittingFolderBatch = id;
        var batch = folder is null ? null : new UploadBatchInfo(id, folder, files.Count, plan.TotalBytes, IsFolder: true);
        var directories = folder is null ? Array.Empty<string>() : plan.Directories.Prepend("").ToArray();
        var report = new BatchAdmission(directories.Select(path => "目录 " + (path.Length == 0 ? folder : path))
            .Concat(files.Select(file => folder is null ? file.Path : file.Relative)), directories.Length);
        var parents = new Dictionary<string, RemoteResourceRef>(StringComparer.OrdinalIgnoreCase) { [""] = parent };
        try
        {
            // BFS order ensures each level is created/verified once. Never replay an
            // uncertain ancestor as part of a new child path.
            foreach (var relative in directories)
            {
                if (!Current()) break;
                try
                {
                    var ancestor = parents[Path.GetDirectoryName(relative) ?? ""];
                    parents[relative] = await service.EnsureRemoteTreeAsync(context, ancestor,
                        relative.Length == 0 ? folder! : Path.GetFileName(relative), _lifetime.Token);
                    _batchRefreshNeeded = true;
                    report.Accept();
                }
                catch (Exception error) { report.Fail(error, TransferErrorPresentation.Describe(DescribeError(error), TransferErrorSurface.Upload)); break; }
            }
            for (int index = 0; report.Accepted >= directories.Length && index < files.Count && Current(); index++)
            {
                var (path, relative, _) = files[index];
                var requestId = Guid.NewGuid();
                var submission = new UploadSubmission(requestId, context, parents[Path.GetDirectoryName(relative) ?? ""], path, id, index, batch);
                UploadItem? item;
                try { item = await service.SubmitAsync(submission, _lifetime.Token); }
                catch (Exception error)
                {
                    item = await FindSubmittedUploadAsync(service, context, requestId);
                    if (item is null) { report.Fail(error, TransferErrorPresentation.Describe(DescribeError(error), TransferErrorSurface.Upload)); break; }
                }
                report.Accept();
                if (IsCurrentUploadContext(context))
                {
                    _uploadOrigins[item.Snapshot.Task] = new UploadOrigin(session, parent, generation);
                    AcceptUploadItem(item);
                }
            }
            if (!IsCurrentUploadContext(context))
            {
                if (!_disposed) SetNotice("上传会话已变化", report.SummaryWithExclusions(plan.Excluded.Count), InfoBarSeverity.Warning);
                return;
            }
            if (!report.Complete)
                await ShowBatchReportAsync("已停止提交上传", report, plan.Excluded, upload: true);
            else
            {
                var title = files.Count > 0 ? $"已提交 {files.Count} 个文件" : $"已确认 {directories.Length} 个目录";
                if (files.Count > 0 && directories.Length != 0) title += $" · 已确认 {directories.Length} 个目录";
                SetNotice(title, plan.Excluded.Count == 0 ? "" : $"预检未包含 {plan.Excluded.Count} 项。",
                    plan.Excluded.Count == 0 ? InfoBarSeverity.Success : InfoBarSeverity.Warning);
            }
        }
        finally
        {
            if (_submittingFolderBatch == id) _submittingFolderBatch = null;
            _uploadCommandBusy = false;
            if (!_disposed) UpdateUploadContext();
        }
    }

    private Task<UploadItem?> FindSubmittedUploadAsync(IUploadService service, UploadContext context, Guid id) =>
        BatchTransferPolicy.FindSubmittedAsync<UploadItem>(async (cursor, token) =>
        {
            var page = await service.ListAsync(context, cursor, BatchTransferPolicy.ReceiptPageSize, token);
            return (page.Items, page.NextCursor);
        }, () => IsCurrentUploadContext(context),
            item => item.Context == context && item.Snapshot.Task == new TransferTaskRef(context.Account, id), _lifetime.Token);

    private void FilesArea_DragOver(object sender, DragEventArgs args)
    {
        if (IsFileMove(args))
        {
            DropOverlay.Visibility = Visibility.Collapsed;
            MoveFilesDragOver(args);
            return;
        }
        ClearMoveDropTarget();
        if (!CanSubmitUpload || args.DataView is null ||
            !args.DataView.Contains(Windows.ApplicationModel.DataTransfer.StandardDataFormats.StorageItems))
        {
            args.AcceptedOperation = Windows.ApplicationModel.DataTransfer.DataPackageOperation.None;
            DropOverlay.Visibility = Visibility.Collapsed;
            return;
        }
        args.AcceptedOperation = Windows.ApplicationModel.DataTransfer.DataPackageOperation.Copy;
        string target = _directory?.DisplayName is { Length: > 0 } name ? name : "当前目录";
        if (args.DragUIOverride is { } appearance)
        {
            appearance.Caption = "上传到 " + target;
            appearance.IsCaptionVisible = true;
            appearance.IsContentVisible = false;
        }
        DropOverlayText.Text = "松开以上传到 " + target;
        DropOverlay.Visibility = Visibility.Visible;
    }

    private void FilesArea_DragLeave(object sender, DragEventArgs args)
    {
        DropOverlay.Visibility = Visibility.Collapsed;
        ClearMoveDropTarget();
    }

    private async void FilesArea_Drop(object sender, DragEventArgs args)
    {
        DropOverlay.Visibility = Visibility.Collapsed;
        if (IsFileMove(args))
        {
            await MoveFilesDropAsync(args);
            return;
        }
        if (!CanSubmitUpload || _uploads is not { } service || _session is not { } session ||
            _directory is not { } parent || ActiveUploadContext is not { } context || args.DataView is null ||
            !args.DataView.Contains(Windows.ApplicationModel.DataTransfer.StandardDataFormats.StorageItems)) return;
        var generation = _generation;
        var viewGeneration = _uploadViewGeneration;
        var deferral = args.GetDeferral();
        _uploadPickerOpen = true;
        _deferBatchRefresh = true;
        UpdateUploadContext();
        try
        {
            var items = await args.DataView.GetStorageItemsAsync();
            var files = new List<string>();
            var folders = new List<string>();
            var skipped = new List<string>();
            foreach (var item in items)
            {
                string label = $"第 {files.Count + folders.Count + skipped.Count + 1} 项";
                try
                {
                    if (!string.IsNullOrWhiteSpace(item.Name)) label = item.Name;
                    var path = item.Path;
                    if (string.IsNullOrWhiteSpace(path) || !Path.IsPathFullyQualified(path))
                        skipped.Add(label + "：没有可读取的本地路径");
                    else if (item is Windows.Storage.StorageFolder) folders.Add(path);
                    else if (item is Windows.Storage.StorageFile) files.Add(path);
                    else skipped.Add(label + "：不支持的项目类型");
                }
                catch (Exception) { skipped.Add(label + "：未能读取拖入的项目"); }
            }
            if (items.Count == 0)
            {
                if (IsCurrentUploadContext(context)) ShowUploadMessage("未收到文件", "拖放来源没有提供可读取的项目。");
                return;
            }
            if (!SameBrowser(session, parent, generation) || !IsCurrentUploadContext(context))
            {
                if (!_disposed) SetNotice("上传目标已变化", $"{items.Count} 项均未提交。", InfoBarSeverity.Warning);
                return;
            }
            if (files.Count != 0 || skipped.Count != 0)
            {
                var plan = await ScanUploadAsync((progress, token) => BatchTransferPolicy.InspectFiles(files, token, progress));
                if (plan is null) return;
                plan.Excluded.AddRange(skipped);
                await ConfirmAndSubmitUploadsAsync(service, context, session, parent, generation, viewGeneration,
                    plan, null, items.Count, folders.Count);
            }
            for (int i = 0; i < folders.Count; i++)
            {
                if (viewGeneration != _uploadViewGeneration || !IsCurrentUploadContext(context) ||
                    !SameBrowser(session, parent, generation) || _session?.Permissions.Create != true || HasUnresolvedWrite)
                {
                    if (!_disposed) SetNotice("拖入上传已停止", $"另有 {folders.Count - i} 个文件夹尚未提交。", InfoBarSeverity.Warning);
                    break;
                }
                await SubmitUploadTreeAsync(service, context, session, parent, generation, viewGeneration, folders[i]);
            }
        }
        catch (Exception error)
        {
            if (IsCurrentUploadContext(context)) ShowUploadError("拖入上传未完成，请先核对传输中心", error);
        }
        finally
        {
            deferral.Complete();
            await FinishBatchUploadAsync(session, parent, generation, context);
        }
    }

    private bool _deferBatchRefresh;
    private bool _batchRefreshNeeded;

    private async Task FinishBatchUploadAsync(ConnectionSession session, RemoteResourceRef parent, long generation, UploadContext context)
    {
        var refresh = _batchRefreshNeeded;
        _deferBatchRefresh = _batchRefreshNeeded = false;
        _uploadPickerOpen = _uploadCommandBusy = false;
        if (!_disposed) UpdateUploadContext();
        if (!refresh || !SameBrowser(session, parent, generation)) return;
        try
        {
            if (await RefreshOriginAsync(session, parent, generation, "上传目录已有变更",
                stillCurrent: () => IsCurrentUploadContext(context)) == OriginRefresh.Superseded) return;
            foreach (var (task, origin) in _uploadOrigins.ToArray())
                if (origin.Generation == generation && origin.Parent == parent && origin.Session.Id == session.Id)
                    _uploadOrigins[task] = origin with { Generation = _generation };
        }
        catch (Exception error)
        {
            if (IsCurrentUploadContext(context) && SameBrowser(session, parent, generation) && _session?.Permissions == session.Permissions)
                ShowUploadError("上传目录已有变更，目录刷新未完成", error);
        }
    }

    private void Upload_TaskChanged(object? sender, UploadItem item) => DispatcherQueue.TryEnqueue(() =>
    {
        if (!ReferenceEquals(sender, _uploads) || !IsCurrentUploadContext(item.Context)) return;
        UpdateUploadContext();
        AcceptUploadItem(item);
    });

    private void AcceptUploadItem(UploadItem item)
    {
        if (!IsCurrentUploadContext(item.Context) || item.Snapshot.Task.Account != item.Context.Account) return;
        if (_uploadItems.TryGetValue(item.Snapshot.Task, out var previous)
            && ReferenceEquals(PreferUploadItem(previous, item), previous))
        {
            // Submission may register its origin after a newer completion event was already displayed.
            TryRefreshCompletedUpload(previous);
            return;
        }
        ClearUploadError();
        _uploadItems[item.Snapshot.Task] = item; _latestUpload = item;
        RenderUploadNotice(); RenderUploadDetails();
        ObserveTransferUpload(item);
        TryRefreshCompletedUpload(item);
    }

    private void TryRefreshCompletedUpload(UploadItem item)
    {
        if (item.Status != UploadStatus.Completed || !item.Snapshot.RemotePublished) return;
        if (!_uploadOrigins.TryGetValue(item.Snapshot.Task, out var origin)
            || !SameBrowser(origin.Session, origin.Parent, origin.Generation) || _session?.Permissions != origin.Session.Permissions) return;
        // A reload changes the origin generation used while admitting a folder tree.
        if (_deferBatchRefresh) { _batchRefreshNeeded = true; return; }
        // A folder batch only needs one refresh: wait until no member is still uploading,
        // so a large tree does not reload the directory once per file.
        if (item.Batch is { } batch)
        {
            if (!BatchSettled(batch.Id) || !_uploadBatchRefreshes.Add(batch.Id)) return;
        }
        if (!_uploadRefreshes.Add(item.Snapshot.Task)) return;
        _ = RefreshCompletedUploadAsync(item, origin);
    }

    private bool BatchSettled(Guid batchId) => !_uploadItems.Values.Any(item => item.Batch?.Id == batchId
        && item.Status is UploadStatus.Queued or UploadStatus.Preparing or UploadStatus.Uploading or UploadStatus.Pausing
            or UploadStatus.Canceling or UploadStatus.Verifying or UploadStatus.Publishing or UploadStatus.Reconciling
            or UploadStatus.WaitingNetwork or UploadStatus.WaitingAuthentication);

    private async Task RefreshCompletedUploadAsync(UploadItem item, UploadOrigin origin)
    {
        try
        {
            await RefreshOriginAsync(origin.Session, origin.Parent, origin.Generation, "上传已完成",
                stillCurrent: () => IsCurrentUploadContext(item.Context));
        }
        catch (OperationCanceledException) { }
        catch (Exception error)
        {
            if (IsCurrentUploadContext(item.Context) && SameBrowser(origin.Session, origin.Parent, origin.Generation) &&
                _session?.Permissions == origin.Session.Permissions)
                ShowUploadError("上传已完成，目录刷新失败", error, item.Snapshot.Task);
        }
    }

    private void RenderUploadNotice()
    {
        if (UploadNotice is null) return;
        if (_uploadDialog is not null) { UploadNotice.IsOpen = false; return; }

        UploadDetailsButton.IsEnabled = _uploadNoticeTask is not null && !_uploadCommandBusy;
        if (_uploadErrorMessage is { } message && ActiveUploadContext is not null)
        {
            _uploadNoticeTask = _uploadErrorTask;
            _uploadNoticeOpensHistory = false;
            SetUploadNoticeActionLabel(_uploadNoticeTask is null ? "错误详情" : "上传详情");
            var canOpen = _uploadNoticeTask is not null || _uploadErrorCode is not null;
            UploadDetailsButton.Visibility = canOpen ? Visibility.Visible : Visibility.Collapsed;
            UploadDetailsButton.IsEnabled = canOpen && !_uploadCommandBusy;
            UploadNotice.Title = _uploadErrorTitle;
            UploadNotice.Message = message;
            UploadNotice.Severity = InfoBarSeverity.Warning;
            ShowToast(UploadNotice, _uploadErrorTitle + message);
            return;
        }

        if (_latestUpload is not { } item || !IsCurrentUploadContext(item.Context)) { UploadNotice.IsOpen = false; return; }
        if (item.Batch is { IsFolder: true } batch)
        {
            RenderFolderBatchNotice(item, batch);
            return;
        }

        var complete = item.Status == UploadStatus.Completed && item.Snapshot.RemotePublished;
        var needsAttention = item.Status is UploadStatus.Conflict or UploadStatus.SourceChanged
            or UploadStatus.Failed or UploadStatus.OutcomeUnknown;
        if ((!complete && !needsAttention) || !_uploadNoticeResults.Add((item.Snapshot.Task, item.Snapshot.Generation, item.Status))) return;

        _uploadNoticeTask = item.Snapshot.Task;
        _uploadNoticeOpensHistory = false;
        SetUploadNoticeActionLabel("上传详情");
        UploadDetailsButton.Visibility = Visibility.Visible;
        UploadDetailsButton.IsEnabled = !_uploadCommandBusy;
        UploadNotice.Title = UploadItemStatusLabel(item);
        UploadNotice.Message = complete ? string.Empty : item.Name;
        UploadNotice.Severity = complete ? InfoBarSeverity.Success : InfoBarSeverity.Warning;
        ShowToast(UploadNotice, item.Snapshot.Task.Id.ToString() + UploadNotice.Title, repeat: true);
    }

    private void RenderFolderBatchNotice(UploadItem item, UploadBatchInfo batch)
    {
        if (_submittingFolderBatch == batch.Id || !BatchSettled(batch.Id)) return;
        var items = _uploadItems.Values.Where(candidate => candidate.Batch?.Id == batch.Id).ToArray();
        if (items.LongLength != batch.ItemCount) return;

        var completed = items.Count(candidate => candidate.Status == UploadStatus.Completed && candidate.Snapshot.RemotePublished);
        var complete = completed == batch.ItemCount;
        if (!_uploadBatchNoticeResults.Add((batch.Id, complete))) return;

        _uploadNoticeTask = item.Snapshot.Task;
        _uploadNoticeOpensHistory = true;
        SetUploadNoticeActionLabel("上传记录");
        UploadDetailsButton.Visibility = Visibility.Visible;
        UploadDetailsButton.IsEnabled = !_uploadCommandBusy;
        UploadNotice.Title = complete ? $"文件夹中已提交的 {completed} 个文件上传完成" : "文件夹上传有待处理项";
        UploadNotice.Message = string.Empty;
        UploadNotice.Severity = complete ? InfoBarSeverity.Success : InfoBarSeverity.Warning;
        ShowToast(UploadNotice, batch.Id.ToString() + UploadNotice.Title);
    }

    private void SetUploadNoticeActionLabel(string label)
    {
        UploadNoticeActionText.Text = label;
        AutomationProperties.SetName(UploadDetailsButton, label);
    }

    private async void UploadDetails_Click(object sender, RoutedEventArgs args)
    {
        if (_uploadNoticeTask is not { } task)
        {
            if (_uploadErrorCode is not { } error || ActiveUploadContext is null) return;
            UploadNotice.IsOpen = false;
            await ShowTransferDiagnosticAsync(error, TransferErrorSurface.Upload);
            return;
        }
        UploadNotice.IsOpen = false;
        if (_uploadNoticeOpensHistory) await ShowTransferCenterAsync(TransferDirection.Upload);
        else await ShowUploadDetailsAsync(task);
    }

    private async Task ShowUploadDetailsAsync(TransferTaskRef task)
    {
        if (_browserDialog is not null || _uploadDialog is not null || !_uploadItems.TryGetValue(task, out var item)
            || !IsCurrentUploadContext(item.Context)) return;
        UploadDetailsView view;
        try { view = new UploadDetailsView(); }
        catch (Exception error) { ShowUploadError("上传详情未能打开", error); return; }
        var dialog = new ContentDialog { Title = "文件上传", Content = view.Content, CloseButtonText = "关闭", DefaultButton = ContentDialogButton.None };
        _uploadDialog = dialog; _uploadDetails = view; _uploadDetailTask = task;
        view.CopyDiagnostic.Click += CopyTransferDiagnostic_Click;
        view.Cancel.Click += (_, _) => { view.CancelConfirmation.Visibility = Visibility.Visible; view.Cancel.IsEnabled = false; RenderUploadDetails(); };
        view.Keep.Click += (_, _) => { view.CancelConfirmation.Visibility = Visibility.Collapsed; RenderUploadDetails(); };
        view.ConfirmCancel.Click += async (_, _) => await RunUploadCommandAsync(task, UploadCommand.Cancel);
        dialog.PrimaryButtonClick += async (_, click) =>
        {
            click.Cancel = true;
            var deferral = click.GetDeferral();
            try
            {
                if (_uploadItems.TryGetValue(task, out var current) && PrimaryUploadCommand(current) is { } command)
                    await RunUploadCommandAsync(task, command);
            }
            finally { deferral.Complete(); }
        };
        RenderUploadNotice(); RenderUploadDetails();
        try { await ShowBrowserDialogAsync(dialog); }
        finally
        {
            if (ReferenceEquals(_uploadDialog, dialog))
            {
                _uploadDialog = null; _uploadDetails = null; _uploadDetailTask = null;
                ResetToast(UploadNotice); RenderUploadNotice();
            }
        }
    }

    private void RenderUploadDetails()
    {
        if (_uploadDialog is not { } dialog || _uploadDetails is not { } view || _uploadDetailTask is not { } task
            || !_uploadItems.TryGetValue(task, out var item) || !IsCurrentUploadContext(item.Context)) return;
        view.Name.Text = item.Name;
        view.Destination.Text = $"目标：{item.DestinationDisplayPath}";
        view.Stage.Text = UploadItemStatusLabel(item);
        var progress = Progress(item);
        view.Confirmed.Text = progress.ConfirmedText;
        view.Progress.IsIndeterminate = progress.IsIndeterminate;
        view.Progress.Value = progress.Value;
        view.ProgressTrack.Visibility = item.Status == UploadStatus.Completed ? Visibility.Collapsed : Visibility.Visible;
        var actionFailedForTask = _uploadErrorTask == task;
        view.Detail.Text = (actionFailedForTask ? _uploadErrorMessage : null) ?? UploadDetailLabel(item);
        SetTransferDiagnostic(view.CopyDiagnostic, (actionFailedForTask ? _uploadErrorCode : null) ?? item.Snapshot.Error);
        var cancel = CanCancelUpload(item);
        if (!cancel) view.CancelConfirmation.Visibility = Visibility.Collapsed;
        var confirmingCancel = view.CancelConfirmation.Visibility == Visibility.Visible;
        view.Cancel.Visibility = cancel && !confirmingCancel ? Visibility.Visible : Visibility.Collapsed;
        view.Cancel.IsEnabled = cancel && !_uploadCommandBusy;
        view.Keep.IsEnabled = !_uploadCommandBusy;
        view.ConfirmCancel.IsEnabled = cancel && !_uploadCommandBusy;
        dialog.PrimaryButtonText = confirmingCancel ? string.Empty : PrimaryButtonLabel(item);
        dialog.IsPrimaryButtonEnabled = !confirmingCancel && !_uploadCommandBusy && CanUsePrimary(item, _session?.Permissions.Create == true);
    }

    private async Task RunUploadCommandAsync(TransferTaskRef task, UploadCommand command)
    {
        if (_uploadCommandBusy || _uploads is not { } service || !_uploadItems.TryGetValue(task, out var item)
            || !IsCurrentUploadContext(item.Context)) return;
        if (command == UploadCommand.Cancel ? !CanCancelUpload(item) : PrimaryUploadCommand(item) != command) return;
        var context = item.Context;
        ClearUploadError();
        _uploadCommandBusy = true; UpdateUploadContext();
        try
        {
            if ((command is UploadCommand.Resume or UploadCommand.Reconcile) && _session is { } session && _directory is { } directory
                && directory.Account == item.Parent.Account && string.Equals(directory.WirePath, item.Parent.WirePath, StringComparison.Ordinal))
                _uploadOrigins[task] = new UploadOrigin(session, directory, _generation);
            var changed = command switch
            {
                UploadCommand.Pause => await service.PauseAsync(context, task, _lifetime.Token),
                UploadCommand.Cancel => await service.CancelAsync(context, task, _lifetime.Token),
                _ => await service.ResumeAsync(context, task, _lifetime.Token),
            };
            AcceptUploadItem(changed);
            if (_uploadDetails is { } view) view.CancelConfirmation.Visibility = Visibility.Collapsed;
        }
        catch (OperationCanceledException) { }
        catch (Exception error) { if (IsCurrentUploadContext(context)) ShowUploadError("上传操作未能完成", error, task); }
        finally { _uploadCommandBusy = false; if (!_disposed) UpdateUploadContext(); }
    }

    private async void UploadHistory_Click(object sender, RoutedEventArgs args) => await ShowTransferCenterAsync(TransferDirection.Upload);

    private void ShowUploadError(string title, Exception error, TransferTaskRef? task = null)
    {
        _uploadErrorTitle = title;
        var described = DescribeError(error);
        _uploadErrorCode = described;
        _uploadErrorTask = task;
        _uploadErrorMessage = TransferErrorPresentation.Describe(described, TransferErrorSurface.Upload);
        RenderUploadNotice(); RenderUploadDetails();
    }

    private void ShowUploadMessage(string title, string message)
    {
        _uploadErrorTitle = title; _uploadErrorMessage = message; _uploadErrorCode = null; _uploadErrorTask = null;
        RenderUploadNotice(); RenderUploadDetails();
    }

    private void ClearUploadError()
    {
        _uploadErrorTitle = _uploadErrorMessage = null;
        _uploadErrorCode = null;
        _uploadErrorTask = null;
    }

    private sealed record UploadOrigin(ConnectionSession Session, RemoteResourceRef Parent, long Generation);

    // Theme resources are resolved by WinUI; the view never controls execution on dismissal.
    private sealed class UploadDetailsView
    {
        public StackPanel Content { get; } = (StackPanel)XamlReader.Load("""
            <StackPanel xmlns="http://schemas.microsoft.com/winfx/2006/xaml/presentation" xmlns:x="http://schemas.microsoft.com/winfx/2006/xaml" Spacing="16" MinWidth="320" MaxWidth="440">
              <StackPanel Spacing="4"><TextBlock x:Name="Name" FontSize="18" FontWeight="SemiBold" TextWrapping="Wrap"/><TextBlock x:Name="Destination" FontSize="12" TextWrapping="Wrap" IsTextSelectionEnabled="True" Foreground="{ThemeResource TextFillColorSecondaryBrush}"/></StackPanel>
              <Border Padding="16" CornerRadius="10" Background="{ThemeResource FwSurfaceBrush}" BorderBrush="{ThemeResource FwStrokeBrush}" BorderThickness="1"><StackPanel Spacing="8"><TextBlock x:Name="Stage" FontWeight="SemiBold" TextWrapping="Wrap"/><Border x:Name="ProgressTrack" Height="6" CornerRadius="3" Background="{ThemeResource FwStrokeBrush}"><ProgressBar x:Name="Progress" Minimum="0" Maximum="100" Height="4" VerticalAlignment="Center" Background="Transparent" CornerRadius="2" AutomationProperties.Name="上传接收活动进度，完成还需服务器确认与保存"/></Border><TextBlock x:Name="Confirmed" FontSize="12" TextWrapping="Wrap" Foreground="{ThemeResource TextFillColorSecondaryBrush}"/></StackPanel></Border>
              <TextBlock x:Name="Detail" FontSize="12" TextWrapping="Wrap" Foreground="{ThemeResource TextFillColorSecondaryBrush}"/>
              <Button x:Name="CopyDiagnostic" Content="复制错误代码" HorizontalAlignment="Left" Style="{StaticResource FwTextIconButtonStyle}" Visibility="Collapsed" AutomationProperties.AutomationId="UploadCopyDiagnostic"/>
              <Button x:Name="Cancel" Content="取消上传…" HorizontalAlignment="Left" Style="{StaticResource FwSecondaryButtonStyle}"/>
              <Border x:Name="CancelConfirmation" Visibility="Collapsed" Padding="12" CornerRadius="10" Background="{ThemeResource FwSurfaceBrush}" BorderThickness="1" BorderBrush="{ThemeResource FwStrokeBrush}"><StackPanel Spacing="10"><TextBlock Text="确认取消这个上传？已传输的数据需要由服务器核实并清理；取消请求不代表远端已取消。" TextWrapping="Wrap"/><StackPanel Orientation="Horizontal" Spacing="8"><Button x:Name="Keep" Content="继续上传" Style="{StaticResource FwSecondaryButtonStyle}"/><Button x:Name="ConfirmCancel" Content="确认取消" Style="{StaticResource FwPrimaryButtonStyle}"/></StackPanel></StackPanel></Border>
            </StackPanel>
            """);
        public UploadDetailsView()
        {
            AutomationProperties.SetAutomationId(Name, "UploadResultName");
            AutomationProperties.SetAutomationId(Stage, "UploadResultStage");
            var resources = Application.Current.Resources;
            if (resources["FwSecondaryButtonStyle"] is Style secondary) { Cancel.Style = secondary; Keep.Style = secondary; }
            if (resources["FwPrimaryButtonStyle"] is Style primary) ConfirmCancel.Style = primary;
        }
        public TextBlock Name => (TextBlock)Content.FindName("Name");
        public TextBlock Destination => (TextBlock)Content.FindName("Destination");
        public TextBlock Stage => (TextBlock)Content.FindName("Stage");
        public ProgressBar Progress => (ProgressBar)Content.FindName("Progress");
        public Border ProgressTrack => (Border)Content.FindName("ProgressTrack");
        public TextBlock Confirmed => (TextBlock)Content.FindName("Confirmed");
        public TextBlock Detail => (TextBlock)Content.FindName("Detail");
        public Button CopyDiagnostic => (Button)Content.FindName("CopyDiagnostic");
        public Button Cancel => (Button)Content.FindName("Cancel");
        public Border CancelConfirmation => (Border)Content.FindName("CancelConfirmation");
        public Button Keep => (Button)Content.FindName("Keep");
        public Button ConfirmCancel => (Button)Content.FindName("ConfirmCancel");
    }
}
