using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using Fileway.App.Controls;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;

namespace Fileway.App.Views;

public sealed partial class CinemaWindow
{
    private CinemaHome? _managementHome;
    private bool _managingLibraries;
    private bool CanManageLibraries => !_closed && _scope.Source == CinemaSource.Fileway &&
        _managementHome is { CanManageLibraries: true } home && home.Scope == _scope && _service is ICinemaManagementService;

    internal static string ScanIssueText(string code, bool english) => (code, english) switch
    {
        ("owner_unavailable", false) => "资料库所有者不可用",
        ("permission_denied", false) => "无权访问扫描目录",
        ("root_unavailable", false) => "无法读取来源目录",
        ("unsupported_rules", false) => "服务器不支持当前扫描规则",
        ("scheduler_unavailable", false) => "扫描调度暂不可用",
        ("source_changed", false) => "来源已变化，请刷新后核对",
        ("scan_failed", false) => "扫描未能完成",
        ("owner_unavailable", true) => "Library owner unavailable",
        ("permission_denied", true) => "No access to the scan folder",
        ("root_unavailable", true) => "Source folder unavailable",
        ("unsupported_rules", true) => "Scan rules are not supported",
        ("scheduler_unavailable", true) => "Scan scheduling unavailable",
        ("source_changed", true) => "Source changed. Refresh to check.",
        ("scan_failed", true) => "Scan could not finish",
        _ => english ? "Scan issue could not be identified" : "未能识别扫描失败原因",
    };

    internal static Expander ScanIssueControl(string code)
    {
        var english = Localization.IsEnglish;
        var detail = Label($"{(english ? "Diagnostic code" : "诊断代码")}：{code}", muted: true, lines: 3);
        detail.IsTextSelectionEnabled = true;
        var issue = new Expander
        {
            Header = $"{(english ? "Error details" : "错误详情")} · {ScanIssueText(code, english)}",
            Content = detail,
        };
        AutomationProperties.SetAutomationId(issue, "CinemaScanIssueDetails");
        return issue;
    }

    private async Task<ContentDialogResult> ManagementDialogAsync(string title, FrameworkElement panel, string primary,
        string close, CancellationToken token, string secondary = "", bool enabled = true)
    {
        token.ThrowIfCancellationRequested();
        if (!CanManageLibraries) return ContentDialogResult.None;
        var dialog = new ContentDialog
        {
            XamlRoot = Root.XamlRoot, RequestedTheme = ElementTheme.Dark, Title = title, PrimaryButtonText = primary,
            IsPrimaryButtonEnabled = enabled, SecondaryButtonText = secondary, CloseButtonText = close,
            DefaultButton = ContentDialogButton.Close,
            Content = new ScrollViewer { Content = panel, MaxHeight = DialogOrdering.ContentMaxHeight(Root, 540) },
        };
        DialogOrdering.FocusCloseButton(dialog);
        return await dialog.ShowAsync().AsTask(token);
    }

    private static StackPanel ManagementPanel() => new() { MinWidth = 344, MaxWidth = 460, Spacing = 12 };
    private static string LibraryKind(string kind) => kind switch { "movie" => "电影", "series" => "剧集", _ => "混合" };

    private async Task ShowLibraryManagementAsync()
    {
        if (!CanManageLibraries || _managingLibraries || _service is not ICinemaManagementService service) return;
        _managingLibraries = true;
        var scope = _scope;
        var token = _current?.Token ?? _lifetime.Token;
        bool changed = false;
        bool mappingConfirmed = false;
        string? selected = _page.Card?.Ref.LibraryId ?? _page.Library?.Id;
        string message = "";
        try
        {
            while (!token.IsCancellationRequested && CanManageLibraries && scope == _scope)
            {
                var libraries = await service.ListManagedLibrariesAsync(scope, token);
                token.ThrowIfCancellationRequested();
                var panel = ManagementPanel();
                if (message.Length > 0) panel.Children.Add(Label(message, lines: 5));
                var choices = new ListView { SelectionMode = ListViewSelectionMode.Single, MaxHeight = 300 };
                AutomationProperties.SetName(choices, "我管理的媒体库");
                foreach (var library in libraries)
                {
                    choices.Items.Add(Label($"{library.Name}   ·   {LibraryKind(library.Kind)}", lines: 2));
                    if (selected == library.Id) choices.SelectedIndex = choices.Items.Count - 1;
                }
                if (libraries.Count > 0)
                {
                    if (choices.SelectedIndex < 0) choices.SelectedIndex = 0;
                    panel.Children.Add(Label("我管理的媒体库", 16, true));
                    panel.Children.Add(choices);
                }
                else panel.Children.Add(Label("暂无可管理的媒体库。建库后可选择服务器目录并发起扫描。", lines: 3));
                var action = await ManagementDialogAsync("媒体库管理", panel, libraries.Count > 0 ? "管理所选库" : "",
                    "完成", token, "新建媒体库");
                if (action == ContentDialogResult.None) break;
                if (action == ContentDialogResult.Secondary)
                {
                    var created = await CreateManagedLibraryAsync(service, scope, token);
                    if (created is null) continue;
                    selected = created.Id;
                    changed = true;
                    message = $"已创建“{created.Name}”。请关联目录，再单独确认扫描。";
                    continue;
                }
                if (choices.SelectedIndex < 0) continue;
                var active = libraries[choices.SelectedIndex];
                selected = active.Id;
                message = "";
                while (!token.IsCancellationRequested && CanManageLibraries && scope == _scope)
                {
                    var status = await service.GetLibraryStatusAsync(active, token);
                    token.ThrowIfCancellationRequested();
                    var body = ManagementPanel();
                    if (message.Length > 0) body.Children.Add(Label(message, lines: 5));
                    body.Children.Add(Label($"{LibraryKind(status.Library.Kind)}  ·  所有者  ·  版本 {status.Library.Revision}", muted: true));
                    var bindings = status.Bindings.Where(source => source.Access == "available").ToArray();
                    var sourceList = new ChoiceBox { HorizontalAlignment = HorizontalAlignment.Stretch };
                    AutomationProperties.SetName(sourceList, "选择要增量扫描的关联目录");
                    foreach (var source in bindings) sourceList.Items.Add(source.DisplayRoot);
                    if (bindings.Length > 0)
                    {
                        sourceList.SelectedIndex = 0;
                        body.Children.Add(DialogOrdering.FieldRow("扫描目录", sourceList, 88));
                    }
                    else body.Children.Add(Label("尚无可扫描的目录。", muted: true));
                    foreach (var source in status.Bindings.Where(source => source.Access != "available"))
                    {
                        var reason = source.Access switch { "offline" => "来源离线", "unverified" => "等待验证",
                            "rebind_required" => "需重新关联", _ => "来源不可用" };
                        body.Children.Add(Label($"{source.DisplayRoot ?? "已关联目录"} · {reason}", muted: true, lines: 2));
                    }
                    if (status.ScanRulesRevision is null) body.Children.Add(Label("服务器扫描服务暂不可用。", muted: true));
                    body.Children.Add(Label(status.HasOlderScans ? "最近 20 条扫描记录" : "扫描记录", 16, true));
                    if (status.Scans.Count == 0) body.Children.Add(Label("此库暂无扫描记录。", muted: true));
                    foreach (var scan in status.Scans)
                    {
                        string state = scan.Status switch
                        {
                            "running" => "扫描中", "queued" => "排队中", "completed" => "已完成",
                            "canceled" => "已取消", "failed" => "失败", "interrupted" => "已中断", _ => "待核实",
                        };
                        string phase = scan.Phase switch { "enumerate" => "枚举目录", "reconcile" => "核对变动", "ready" => "就绪", _ => "" };
                        var text = $"{scan.SourceLabel ?? "来源目录"}  ·  {state}  ·  已处理 {scan.Processed} 项\n" +
                            $"{scan.Updated.ToLocalTime():yyyy/M/d HH:mm}  {phase}";
                        body.Children.Add(Label(text, 13, lines: 4));
                        if (scan.ErrorCode is { Length: > 0 } code)
                            body.Children.Add(ScanIssueControl(code));
                    }
                    bool refresh = false, correct = false;
                    ContentDialog? owner = null;
                    body.Children.Insert(0, Command("刷新目录与扫描记录", () => { refresh = true; owner?.Hide(); }, "arrows-clockwise"));
                    var video = !mappingConfirmed && _page.Card is { Ref.Kind: "video" } card && card.Ref.LibraryId == selected && card.Ref.Scope == scope
                        ? card : null;
                    if (video is not null && (await _service.GetDetailAsync(video.Ref, token)).CanManage)
                        body.Children.Insert(1, Command("将当前视频归入新剧集…", () => { correct = true; owner?.Hide(); }));
                    owner = new ContentDialog
                    {
                        Title = status.Library.Name, XamlRoot = Root.XamlRoot, RequestedTheme = ElementTheme.Dark,
                        Content = new ScrollViewer { Content = body, MaxHeight = DialogOrdering.ContentMaxHeight(Root, 520) },
                        CloseButtonText = "返回", SecondaryButtonText = "关联目录",
                        PrimaryButtonText = bindings.Length > 0 && status.ScanRulesRevision is not null ? "增量扫描" : "",
                        DefaultButton = ContentDialogButton.Close,
                    };
                    var result = await owner.ShowAsync().AsTask(token);
                    token.ThrowIfCancellationRequested();
                    message = "";
                    if (refresh) continue;
                    if (correct && video is not null)
                    {
                        message = await AssignSeriesAsync(service, video, token);
                        mappingConfirmed = message.Length > 0;
                    }
                    else if (result == ContentDialogResult.Secondary)
                    {
                        var folder = await ChooseCinemaDirectoryAsync(service, scope, token);
                        if (folder is null) continue;
                        if (await ManagementDialogAsync("确认关联目录", Label($"将服务器目录“{folder.DisplayPath}”关联到“{status.Library.Name}”。本次不会发起扫描。", lines: 8),
                            "关联目录", "取消", token) != ContentDialogResult.Primary) continue;
                        await GuardManagementWriteAsync(scope, ["bind", selected, folder.WirePath],
                            () => service.BindDirectoryAsync(status.Library, folder, token), token);
                        message = "目录已关联。确认扫描范围后可发起增量扫描。";
                    }
                    else if (result == ContentDialogResult.Primary && sourceList.SelectedIndex >= 0)
                    {
                        var source = bindings[sourceList.SelectedIndex];
                        if (await ManagementDialogAsync("确认增量扫描", Label($"仅扫描“{status.Library.Name}”中关联的“{source.DisplayRoot}”目录及其子目录。服务器将更新媒体索引。", lines: 8),
                            "开始扫描", "取消", token) != ContentDialogResult.Primary) continue;
                        await GuardManagementWriteAsync(scope, ["scan", selected, source.Id],
                            () => service.StartIncrementalScanAsync(status, source, token), token);
                        message = "服务器已接受扫描请求。可刷新查看进度，也可关闭窗口。";
                    }
                    else break;
                    if (message.Length > 0) changed = true;
                }
            }
        }
        catch (OperationCanceledException) when (token.IsCancellationRequested) { }
        catch (Exception error)
        {
            if (!_closed && _scope == scope)
                Warn((message.Length > 0 ? message + "  " : "") + Explain(error));
            return;
        }
        finally { _managingLibraries = false; }
        if (changed && !_closed && !token.IsCancellationRequested && _scope == scope)
        {
            if (mappingConfirmed && _page.Card is { } original)
                _page = _page with { Card = original with { Ref = original.Ref with { Kind = "episode" }, ContinueVersion = null } };
            await RenderAsync();
        }
    }

    private async Task<ManagedCinemaLibrary?> CreateManagedLibraryAsync(ICinemaManagementService service, CinemaScope scope, CancellationToken token)
    {
        var panel = ManagementPanel();
        var name = new TextBox { Header = "媒体库名称", MaxLength = 200, Style = SurfaceGeometry.Style("FwTextBoxStyle") };
        var kind = new ChoiceBox { Header = "内容类型", HorizontalAlignment = HorizontalAlignment.Stretch };
        foreach (var option in new[] { "混合", "电影", "剧集" }) kind.Items.Add(option);
        kind.SelectedIndex = 0;
        panel.Children.Add(name); panel.Children.Add(kind);
        panel.Children.Add(Label("先创建空库。目录关联与扫描会分别确认。", muted: true, lines: 2));
        if (await ManagementDialogAsync("新建媒体库", panel, "创建空库", "取消", token) != ContentDialogResult.Primary) return null;
        var title = name.Text.Trim();
        string type = kind.SelectedIndex switch { 1 => "movie", 2 => "series", _ => "mixed" };
        return await GuardManagementWriteAsync(scope, ["create", title], () => service.CreateLibraryAsync(scope, title, type, token), token);
    }

    private async Task<RemoteResourceRef?> ChooseCinemaDirectoryAsync(ICinemaManagementService service, CinemaScope scope, CancellationToken token)
    {
        var trail = new Stack<RemoteResourceRef>();
        while (!token.IsCancellationRequested)
        {
            var page = await service.ListSourceDirectoriesAsync(scope, trail.TryPeek(out var current) ? current : null, token);
            var content = ManagementPanel();
            content.Children.Add(Label(page.Directory.DisplayPath, 15, true, lines: 4));
            var list = new ListView { MaxHeight = 256, SelectionMode = ListViewSelectionMode.Single };
            AutomationProperties.SetName(list, "当前账号的子目录");
            foreach (var row in page.Items) list.Items.Add(row.Resource.DisplayName);
            content.Children.Add(list);
            if (page.Items.Count == 0) content.Children.Add(Label("没有可进入的子目录。", muted: true));
            content.Children.Add(Label("选择子目录后点“进入所选”。点“使用此目录”将关联上方显示的当前目录。", muted: true, lines: 3));
            bool up = false;
            ContentDialog? dialog = null;
            if (trail.Count > 0) content.Children.Add(Command("上一级", () => { up = true; dialog?.Hide(); }, "arrow-up"));
            dialog = new ContentDialog
            {
                Title = "选择服务器目录", XamlRoot = Root.XamlRoot, RequestedTheme = ElementTheme.Dark,
                Content = new ScrollViewer { Content = content, MaxHeight = DialogOrdering.ContentMaxHeight(Root, 450) },
                PrimaryButtonText = "使用此目录", SecondaryButtonText = "进入所选", IsSecondaryButtonEnabled = false,
                CloseButtonText = "取消", DefaultButton = ContentDialogButton.Close,
            };
            list.SelectionChanged += (_, _) =>
            {
                dialog.IsSecondaryButtonEnabled = list.SelectedIndex >= 0;
                dialog.IsPrimaryButtonEnabled = list.SelectedIndex < 0;
            };
            var choice = await dialog.ShowAsync().AsTask(token);
            if (up) { trail.Pop(); continue; }
            if (choice == ContentDialogResult.Primary) return page.Directory;
            if (choice != ContentDialogResult.Secondary || list.SelectedIndex < 0) return null;
            trail.Push(page.Items[list.SelectedIndex].Resource);
        }
        return null;
    }

    private async Task<string> AssignSeriesAsync(ICinemaManagementService service, CinemaCard card, CancellationToken token)
    {
        var content = ManagementPanel();
        content.Children.Add(Label("原视频  " + card.Title, lines: 3));
        var title = new TextBox { Header = "新剧集名称", Style = SurfaceGeometry.Style("FwTextBoxStyle") };
        var season = new NumberBox { Header = "季号", Minimum = 0, Maximum = 999, Value = 1 };
        var episode = new NumberBox { Header = "集号", Minimum = 0, Maximum = 9999, Value = 1 };
        content.Children.Add(title); content.Children.Add(season); content.Children.Add(episode);
        if (await ManagementDialogAsync("将单视频归入新剧集", content, "生成预览", "取消", token) != ContentDialogResult.Primary) return "";
        if (!double.IsInteger(season.Value) || !double.IsInteger(episode.Value))
            throw new FilewayException(new(ErrorCode.InvalidRequest, "请输入整数季号和集号。"));
        var preview = await service.PreviewSeriesAsync(card.Ref, title.Text, (int)season.Value, (int)episode.Value, token);
        var fields = preview.PreservedFields.Length > 0 ? preview.PreservedFields : "无";
        var summary = Label($"将“{preview.OriginalTitle}”归入新剧集“{preview.SeriesTitle}”第 {preview.Season} 季第 {preview.Episode} 集。\n\n" +
            $"仅更改该条目的关联。保留原条目用户状态，不复制到其他集。\n保留的手动字段  {fields}\n预览有效至 {preview.Expires.ToLocalTime():HH:mm:ss}", lines: 0);
        if (await ManagementDialogAsync("核对关联变更", summary, "确认关联", "取消", token) != ContentDialogResult.Primary) return "";
        bool verified = await GuardManagementWriteAsync(card.Ref.Scope, ["mapping", card.Ref.LibraryId, card.Ref.ItemId],
            () => service.ConfirmSeriesAsync(preview, token), token);
        return verified ? "关联已确认，回读的修订版本一致。" : "服务器已确认关联，暂未核实最新版本。请刷新后检查，勿重复提交。";
    }

    private static async Task<T> GuardManagementWriteAsync<T>(CinemaScope scope, string[] target, Func<Task<T>> submit, CancellationToken token)
    {
        // A lost ACK must stay fenced across process restarts. Store only a digest
        // of the account and exact operation target, never names or wire paths.
        string hash = Convert.ToHexString(SHA256.HashData(JsonSerializer.SerializeToUtf8Bytes(new { scope.Account, target })));
        string directory = Path.Combine(App.DataDirectory(), "cinema-pending");
        string path = Path.Combine(directory, hash + ".pending");
        token.ThrowIfCancellationRequested();
        Directory.CreateDirectory(directory);
        try
        {
            using var marker = new FileStream(path, FileMode.CreateNew, FileAccess.Write, FileShare.None);
            marker.Write(Guid.NewGuid().ToByteArray());
            marker.Flush(flushToDisk: true);
        }
        catch (IOException) when (File.Exists(path))
        {
            throw new FilewayException(new(ErrorCode.OutcomeUnknown, "此操作仍待核实，已阻止重复提交。请查看库、关联目录或扫描记录。"));
        }
        bool retain = false;
        try { return await submit(); }
        catch (FilewayException error) when (error.Error.Code == ErrorCode.OutcomeUnknown)
        {
            retain = true;
            throw new FilewayException(new(ErrorCode.OutcomeUnknown, "提交结果未知。请只读核对媒体库或扫描记录，勿重复提交。"));
        }
        finally
        {
            if (!retain)
                try { File.Delete(path); } catch (Exception error) when (error is IOException or UnauthorizedAccessException) { }
        }
    }
}
