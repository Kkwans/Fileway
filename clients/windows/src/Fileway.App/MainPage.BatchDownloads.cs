using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Fileway.App;

public sealed partial class MainPage
{
    private const int MaximumBatchItems = BatchTransferPolicy.MaximumDownloads;

    private async Task DownloadBatchSelectionAsync()
    {
        if (!CanDownloadSelection || _downloads is not { } service || _session is not { } session ||
            _directory is not { } directory || ActiveDownloadContext is not { } context) return;
        var selection = SelectedRows().Select(row => (row.File.Resource, row.File.IsDirectory)).ToArray();
        var files = selection.Where(row => !row.IsDirectory).Select(row => row.Resource).ToArray();
        var directories = selection.Where(row => row.IsDirectory).Select(row => row.Resource).ToArray();
        if (files.Length == 0 && directories.Length == 0) return;
        var generation = _generation; var view = _downloadViewGeneration;
        bool Current() => view == _downloadViewGeneration && IsCurrentDownloadContext(context) &&
            SameBrowser(session, directory, generation) && _session?.Permissions.Download == true &&
            SelectedRows().Select(row => (row.File.Resource, row.File.IsDirectory)).SequenceEqual(selection);
        var previews = new List<DownloadPreview>(); var failures = new List<string>();
        var treeDrafts = new List<DownloadPreview>();
        var treeEntries = new List<(RemoteResourceRef Root, DownloadTreeEntry Entry)>();
        bool confirmedBatch = false;
        var incomplete = new List<string>();
        var targets = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        // A slow metadata preflight must not disable pause/cancel for existing tasks.
        _downloadPreparing = true; UpdateDownloadContext();
        try
        {
            long total = 0;
            if (BatchTransferPolicy.BlocksBatch(selection.Length, MaximumBatchItems))
            {
                await ShowDownloadLimitAsync(selection.Length, files.Length,
                    selection.Select(row => row.Resource.DisplayName), directories.Select(root => root.DisplayName + "：未展开"));
                return;
            }
            // Preflight the combined selection before creating any drafts. A truncated
            // tree has no safe continuation cursor; the whole selection stays untouched.
            for (int index = 0; index < directories.Length; index++)
            {
                if (!Current()) return;
                var root = directories[index];
                try
                {
                    var enumeration = await service.EnumerateTreeAsync(context, root, _lifetime.Token);
                    if (!Current()) return;
                    foreach (var entry in enumeration.Files) treeEntries.Add((root, entry));
                    foreach (var failed in enumeration.FailedDirectories)
                        failures.Add(root.DisplayName + (failed == "/" ? "" : "\\" + failed.Replace('/', '\\')) + "：无法完整列出");
                    if (enumeration.Truncated) incomplete.Add(root.DisplayName + "：未完整展开，剩余数量未知");
                    else if (enumeration.Files.Count == 0 && enumeration.FailedDirectories.Count == 0)
                        failures.Add(root.DisplayName + "：没有可下载文件，空目录不会创建");
                }
                catch (Exception error)
                {
                    if (BatchPreflightFatal(error)) throw;
                    failures.Add(root.DisplayName + "：" + ErrorMessage(error));
                }
                if (BatchTransferPolicy.BlocksBatch(files.Length + treeEntries.Count, MaximumBatchItems, incomplete.Count != 0))
                {
                    incomplete.AddRange(directories.Skip(index + 1).Select(d => d.DisplayName + "：未展开"));
                    await ShowDownloadLimitAsync(selection.Length, files.Length + treeEntries.Count,
                        files.Select(file => file.DisplayName).Concat(treeEntries.Select(pair => pair.Root.DisplayName + "\\" +
                            pair.Entry.RelativePath.Replace('/', '\\'))), failures.Concat(incomplete));
                    return;
                }
            }
            foreach (var source in files)
            {
                if (!Current()) return;
                try
                {
                    var preview = await service.PrepareAsync(context, source, _lifetime.Token);
                    if (!Current()) return;
                    if (!targets.Add(preview.DestinationDisplayPath))
                    { failures.Add(source.DisplayName + "：本地目标同名，请单独另存为。"); continue; }
                    total = checked(total + preview.TotalBytes); previews.Add(preview);
                }
                catch (Exception error)
                {
                    if (BatchPreflightFatal(error)) throw;
                    failures.Add(source.DisplayName + "：" + ErrorMessage(error));
                }
            }
            if (!Current()) return;
            if (treeEntries.Count != 0)
            {
                var batchId = Guid.NewGuid();
                for (int index = 0; index < treeEntries.Count; index++)
                {
                    if (!Current()) return;
                    var (root, entry) = treeEntries[index];
                    try
                    {
                        var preview = await service.PrepareTreeAsync(context, root, entry, batchId, index, _lifetime.Token);
                        if (!Current()) return;
                        if (!targets.Add(preview.DestinationDisplayPath))
                        { failures.Add(root.DisplayName + "\\" + entry.RelativePath.Replace('/', '\\') + "：映射后本地目标同名。"); continue; }
                        total = checked(total + preview.TotalBytes);
                        treeDrafts.Add(preview);
                    }
                    catch (Exception error)
                    {
                        if (BatchPreflightFatal(error)) throw;
                        failures.Add(root.DisplayName + "\\" + entry.RelativePath.Replace('/', '\\') + "：" + ErrorMessage(error));
                    }
                }
            }
            if (!Current()) return;
            int addable = previews.Count + treeDrafts.Count;
            var destinations = previews.Select(item => item.DestinationDisplayPath)
                .Concat(treeDrafts.Select(item => item.DestinationDisplayPath)).ToArray();
            var commonDirectory = FindBatchDownloadDirectory(destinations);
            var caption = (Style)Application.Current.Resources["FwCaptionTextStyle"];
            var panel = new StackPanel { Spacing = 12, MinWidth = 320, MaxWidth = 480 };
            var heading = new StackPanel { Spacing = 4 };
            heading.Children.Add(new TextBlock { Text = $"已选 {selection.Length} 项 · 可添加 {addable} 个文件 · {DownloadPresentationPolicy.FormatBytes(total)}",
                TextWrapping = TextWrapping.Wrap, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold });
            heading.Children.Add(new TextBlock { Text = "按顺序下载，同名文件会保留并报告冲突。" +
                (treeDrafts.Count > 0 ? " 保留目录层级，已映射 Windows 不支持的名称。" : ""),
                TextWrapping = TextWrapping.Wrap, FontSize = 12, Style = caption });
            panel.Children.Add(heading);
            AddBatchDetails(panel, "未包含及原因", failures);
            if (commonDirectory is not null)
            {
                var destinationField = new StackPanel { Spacing = 2 };
                destinationField.Children.Add(new TextBlock { Text = "保存到", Style = caption });
                destinationField.Children.Add(new TextBlock { Text = commonDirectory, FontSize = 13, TextWrapping = TextWrapping.Wrap, IsTextSelectionEnabled = true });
                panel.Children.Add(destinationField);
            }
            if (addable > 0)
            {
                var entries = new StackPanel { Spacing = 10 };
                foreach (var preview in previews.Concat(treeDrafts))
                {
                    var entry = new StackPanel { Spacing = 2 };
                    var relativeName = commonDirectory is null ? preview.Name :
                        Path.GetRelativePath(commonDirectory, preview.DestinationDisplayPath);
                    entry.Children.Add(new TextBlock { Text = relativeName + " · " + DownloadPresentationPolicy.FormatBytes(preview.TotalBytes), FontSize = 13, TextWrapping = TextWrapping.Wrap });
                    if (commonDirectory is null) entry.Children.Add(new TextBlock { Text = preview.DestinationDisplayPath, FontSize = 12, TextWrapping = TextWrapping.Wrap, Style = caption, IsTextSelectionEnabled = true });
                    entries.Children.Add(entry);
                }
                panel.Children.Add(entries);
            }
            var confirm = new ContentDialog { Title = "确认批量下载", PrimaryButtonText = "添加到下载队列", CloseButtonText = "取消", DefaultButton = ContentDialogButton.None,
                IsPrimaryButtonEnabled = addable > 0, Content = new ScrollViewer { Content = panel, MaxHeight = Fileway.App.Controls.DialogOrdering.ContentMaxHeight(this, 400), VerticalScrollBarVisibility = ScrollBarVisibility.Auto, HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled } };
            _downloadDialog = confirm;
            DownloadNotice.IsOpen = false;
            ContentDialogResult choice;
            try { choice = await ShowBrowserDialogAsync(confirm); }
            finally { if (ReferenceEquals(_downloadDialog, confirm)) _downloadDialog = null; }
            if (choice != ContentDialogResult.Primary) return;
            if (!Current())
            {
                if (!_disposed) SetNotice("下载目标或选择已变化", $"{addable} 个文件均未提交。", InfoBarSeverity.Warning);
                return;
            }
            confirmedBatch = true;
            var feedback = new BatchDownloadFeedback();
            var drafts = previews.Concat(treeDrafts).ToArray();
            var report = new BatchAdmission(drafts.Select(draft => draft.Source.DisplayPath));
            foreach (var preview in drafts)
            {
                // Confirmation freezes the original target. Browsing elsewhere does not
                // authorize a different destination, account or activation.
                if (!IsCurrentDownloadContext(context) || _session?.Permissions.Download != true) break;
                var task = new TransferTaskRef(context.Account, preview.Draft.Id);
                _batchDownloadToastTasks[task] = feedback;
                DownloadItem? item;
                try { item = await service.SubmitAsync(preview, _lifetime.Token); }
                catch (Exception error)
                {
                    item = await FindSubmittedDownloadAsync(service, context, task);
                    if (item is null)
                    {
                        _batchDownloadToastTasks.Remove(task);
                        report.Fail(error, ErrorMessage(error));
                        break;
                    }
                }
                report.Accept();
                if (IsCurrentDownloadContext(context)) AcceptDownloadItem(item);
            }
            feedback.AdmissionFinished = true;
            if (!IsCurrentDownloadContext(context))
            {
                if (!_disposed) SetNotice("下载会话已变化", report.Summary, InfoBarSeverity.Warning);
            }
            else if (!report.Complete)
                await ShowBatchReportAsync("已停止提交下载", report, upload: false);
            else
            {
                var title = feedback.HasAttention ? "批量下载有待处理项" : failures.Count == 0
                    ? $"已添加 {report.Accepted} 项下载" : $"已添加 {report.Accepted} 项下载，未包含 {failures.Count} 项";
                _pendingBatchDownloadNotices.Enqueue((context, title, !feedback.HasAttention && failures.Count == 0
                    ? InfoBarSeverity.Success : InfoBarSeverity.Warning));
            }
        }
        catch (OperationCanceledException) { }
        catch (FilewayException error) when (error.Error.Code == ErrorCode.Canceled) { }
        catch (Exception error)
        {
            if (confirmedBatch ? IsCurrentDownloadContext(context) : Current())
                ShowDownloadError("批量下载未完成", error);
        }
        finally { if (view == _downloadViewGeneration) _downloadPreparing = false; if (!_disposed) UpdateDownloadContext(); }
    }

    private async Task ShowDownloadLimitAsync(int selected, int files, IEnumerable<string> names, IEnumerable<string> issues)
    {
        var panel = new StackPanel { Spacing = 10, MaxWidth = 460 };
        panel.Children.Add(new TextBlock { Text = $"收到 {selected} 项，已知 {files} 个文件。本次可提交 0 个，整批未包含。",
            TextWrapping = TextWrapping.Wrap });
        panel.Children.Add(new TextBlock { Text = $"每批最多选择 {MaximumBatchItems} 项，展开目录后最多 {MaximumBatchItems} 个文件。请减少选择或进入子目录分批下载。",
            TextWrapping = TextWrapping.Wrap });
        AddBatchDetails(panel, "未完整展开的目录及原因", issues);
        AddBatchDetails(panel, "未包含的已知项目", names);
        var dialog = new ContentDialog { Title = "请分批下载", Content = BatchPreview(panel), CloseButtonText = "关闭" };
        _downloadDialog = dialog;
        try { await ShowBrowserDialogAsync(dialog); }
        finally { if (ReferenceEquals(_downloadDialog, dialog)) _downloadDialog = null; }
    }

    private async Task<DownloadItem?> FindSubmittedDownloadAsync(IDownloadService service, DownloadContext context, TransferTaskRef task)
    {
        try
        {
            string? cursor = null;
            while (IsCurrentDownloadContext(context))
            {
                var page = await service.ListAsync(context, cursor, 30, _lifetime.Token);
                if (!IsCurrentDownloadContext(context)) break;
                if (page.Items.FirstOrDefault(item => item.Snapshot.Task == task) is { } hit) return hit;
                if (page.NextCursor is null || page.NextCursor == cursor) break;
                cursor = page.NextCursor;
            }
        }
        catch (Exception) { /* A failed read is not permission to replay the draft. */ }
        return null;
    }

    private static string? FindBatchDownloadDirectory(string[] destinations)
    {
        if (destinations.Length == 0) return null;
        for (var directory = Path.GetDirectoryName(destinations[0]); directory is not null; directory = Path.GetDirectoryName(directory))
        {
            var prefix = Path.EndsInDirectorySeparator(directory) ? directory : directory + Path.DirectorySeparatorChar;
            if (destinations.All(path => path.StartsWith(prefix, StringComparison.Ordinal))) return directory;
        }
        return null;
    }

    private static bool BatchPreflightFatal(Exception error) => error is OperationCanceledException ||
        error is FilewayException { Error.Code: ErrorCode.NetworkUnavailable or ErrorCode.Timeout or ErrorCode.HostExited or
            ErrorCode.AuthenticationExpired or ErrorCode.CredentialsUnavailable or ErrorCode.Canceled };
}
