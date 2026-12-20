using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using Fileway.App.Controls;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Automation.Peers;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Media;

namespace Fileway.App.Views;

public sealed partial class CinemaWindow
{
    private CinemaHome? _managementHome;
    private const string LibraryManagementRow = "library-management";
    private bool _managingLibraries;
    private bool _managementOperationActive;
    // Retain only an acknowledged ID within this window (not navigation history).
    // Shell refresh and Back/Forward must not allow a duplicate after a failed read.
    private (CinemaScope Scope, string Id)? _unlistedManagedLibrary;
    private string? UnlistedManagedLibrary => _unlistedManagedLibrary is { } receipt && receipt.Scope == _scope ? receipt.Id : null;
    private enum ManagementReadbackKind { Binding, Scan }
    private readonly Dictionary<(CinemaScope Scope, string Library, ManagementReadbackKind Kind), string> _unlistedManagementReceipts = [];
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
        var dialog = (ContentDialog)((DataTemplate)Root.Resources["CinemaDetailSourceDialog"]).LoadContent();
        dialog.XamlRoot = Root.XamlRoot;
        dialog.Title = title;
        dialog.PrimaryButtonText = primary;
        dialog.IsPrimaryButtonEnabled = enabled;
        dialog.SecondaryButtonText = secondary;
        dialog.CloseButtonText = close;
        dialog.DefaultButton = ContentDialogButton.None;
        dialog.Content = new ScrollViewer { Content = panel, MaxHeight = DialogOrdering.ContentMaxHeight(Root, 540) };
        DialogOrdering.FocusCloseButton(dialog);
        return await ShowManagementDialogAsync(dialog, token);
    }

    private static async Task<ContentDialogResult> ShowManagementDialogAsync(ContentDialog dialog, CancellationToken token)
    {
        var closed = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        dialog.Closed += (_, _) => closed.TrySetResult();
        var result = await dialog.ShowAsync().AsTask(token);
        await closed.Task.WaitAsync(token);
        return result;
    }

    private static StackPanel ManagementPanel() => new() { MinWidth = 344, MaxWidth = 460, Spacing = 12 };
    private static string LibraryKind(string kind) => kind switch { "movie" => "电影", "series" => "剧集", _ => "混合" };

    private async Task ShowLibraryManagementAsync(CancellationToken token)
    {
        var scope = _scope;
        if (!CanManageLibraries || _service is not ICinemaManagementService service)
        {
            ShowMessage("暂无媒体库管理权限", "可返回影视首页浏览当前来源。");
            return;
        }

        var heading = new Grid { ColumnSpacing = 12, Margin = new Thickness(0, 3, 0, 0) };
        heading.ColumnDefinitions.Add(new ColumnDefinition());
        heading.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var title = Label("媒体库管理", 28, true, lines: 2);
        AutomationProperties.SetHeadingLevel(title, AutomationHeadingLevel.Level1);
        heading.Children.Add(title);
        Sections.Children.Add(heading);
        var context = Label("管理已获授权的媒体库、关联目录和扫描记录。", 13, muted: true, lines: 2);
        context.Margin = new Thickness(0, -7, 0, 0);
        Sections.Children.Add(context);
        var receipt = new InfoBar { IsOpen = false, IsClosable = false, Severity = InfoBarSeverity.Informational };
        Sections.Children.Add(receipt);

        var layout = new Grid { ColumnSpacing = 24, RowSpacing = 19 };
        layout.ColumnDefinitions.Add(new ColumnDefinition());
        layout.ColumnDefinitions.Add(new ColumnDefinition());
        layout.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        layout.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        var picker = (ComboBox)((DataTemplate)Root.Resources["CinemaDetailSeasonChooser"]).LoadContent();
        picker.ClearValue(FrameworkElement.MinWidthProperty);
        picker.ClearValue(FrameworkElement.MaxWidthProperty);
        picker.HorizontalAlignment = HorizontalAlignment.Stretch;
        AutomationProperties.SetName(picker, "切换管理的媒体库");
        var libraryList = (ListView)((DataTemplate)Root.Resources["CinemaDetailSourceList"]).LoadContent();
        libraryList.ClearValue(FrameworkElement.MinWidthProperty);
        libraryList.MaxHeight = 530;
        AutomationProperties.SetName(libraryList, "我管理的媒体库");
        var sidebar = new StackPanel { Spacing = 8 };
        var listTitle = ManagementHeading("我管理的媒体库", 16);
        sidebar.Children.Add(listTitle);
        sidebar.Children.Add(libraryList);
        sidebar.Children.Add(picker);
        var detail = new StackPanel { Spacing = 14 };
        layout.Children.Add(sidebar);
        layout.Children.Add(detail);
        Sections.Children.Add(layout);
        var selectedMark = new List<FontIcon>();
        Border? identitySurface = null;
        TextBlock? identityHeading = null;
        bool wideLayout = false;
        ManagedCinemaLibrary[] libraries = [];
        // Status ownership denial excludes that library for the current view. A folder
        // action denial, by contrast, is not evidence that the library is no longer owned.
        var deniedLibraries = new HashSet<string>(StringComparer.Ordinal);
        int selection = -1;
        int selectionRevision = 0;
        bool syncing = false;
        bool working = false;
        bool refreshingAccess = false;
        bool canCreate = false;
        bool currentPage() => !token.IsCancellationRequested && !_closed && _scope == scope &&
            _page.Row == LibraryManagementRow && CanManageLibraries;

        void Reflow(double width)
        {
            bool wide = width >= 816;
            wideLayout = wide;
            if (identitySurface != null) UpdateIdentity(wide);
            layout.ColumnDefinitions[0].Width = wide ? new GridLength(Math.Clamp(width * .278, 214, 280)) : new GridLength(1, GridUnitType.Star);
            layout.ColumnDefinitions[1].Width = wide ? new GridLength(1, GridUnitType.Star) : new GridLength(0);
            Grid.SetColumn(detail, wide ? 1 : 0);
            Grid.SetRow(detail, wide ? 0 : 1);
            picker.Visibility = wide ? Visibility.Collapsed : Visibility.Visible;
            libraryList.Visibility = wide ? Visibility.Visible : Visibility.Collapsed;
        }
        void UpdateIdentity(bool wide)
        {
            if (identitySurface == null || identityHeading == null) return;
            identitySurface.Padding = wide ? new Thickness(16) : new Thickness(2, 0, 2, 3);
            identitySurface.BorderThickness = wide && !_access.HighContrast ? new Thickness(1) : new Thickness(0);
            identitySurface.Background = wide && !_access.HighContrast ? ManagementSurfaceBrush : null;
            identityHeading.FontSize = wide ? 24 : 18;
        }
        Reflow(ContentWidth);
        _measure.Add(Reflow);

        var create = new Button
        {
            Content = "新建媒体库", IsEnabled = false, MinHeight = 36, Padding = new Thickness(12, 0, 14, 0),
            Style = (Style)Root.Resources["CinemaDetailPrimaryButtonStyle"],
        };
        Hint(create, "新建媒体库");
        create.Click += (_, _) => _ = CreateAsync();
        Grid.SetColumn(create, 1);
        heading.Children.Add(create);

        void DropManagementContext()
        {
            ShowNavigation(_managementHome! with { CanManageLibraries = false });
            Sections.Children.Clear();
            ShowMessage("暂无媒体库管理权限", "可返回影视首页浏览当前来源。");
        }

        void SetNotice(string message)
        {
            detail.Children.Clear();
            identitySurface = null;
            identityHeading = null;
            detail.Children.Add(Label(message, 14, muted: true, lines: 4));
        }

        void ShowReceipt(string message)
        {
            receipt.Title = message;
            receipt.IsOpen = true;
        }

        async Task ReadLibrariesAsync(string? preferred)
        {
            if (!currentPage()) return;
            SetNotice("正在读取媒体库…");
            var data = await service.ListManagedLibrariesAsync(scope, token);
            token.ThrowIfCancellationRequested();
            if (!currentPage()) return;
            libraries = data.Where(lib => lib.Scope == scope && !deniedLibraries.Contains(lib.Id)).ToArray();
            syncing = true;
            try
            {
                libraryList.Items.Clear();
                picker.Items.Clear();
                selectedMark.Clear();
                foreach (var lib in libraries)
                {
                    var row = new Grid { ColumnSpacing = 10, Margin = new Thickness(5, 2, 3, 2) };
                    row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(22) });
                    row.ColumnDefinitions.Add(new ColumnDefinition());
                    row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(16) });
                    row.Children.Add(new LucideIcon
                    {
                        IconName = lib.Kind == "series" ? "list-video" : "film-strip", Width = 18, Height = 18,
                        VerticalAlignment = VerticalAlignment.Center,
                    });
                    var labels = new StackPanel { Spacing = 3 };
                    labels.Children.Add(Label(lib.Name, 14, true, lines: 2));
                    labels.Children.Add(Label(LibraryKind(lib.Kind), 12, muted: true));
                    Grid.SetColumn(labels, 1);
                    row.Children.Add(labels);
                    var mark = new FontIcon { Glyph = "\uE73E", FontSize = 12, Opacity = 0, VerticalAlignment = VerticalAlignment.Center };
                    AutomationProperties.SetAccessibilityView(mark, AccessibilityView.Raw);
                    Grid.SetColumn(mark, 2);
                    row.Children.Add(mark);
                    selectedMark.Add(mark);
                    var wideItem = new ListViewItem { Style = (Style)Root.Resources["CinemaDetailSourceItemStyle"], Content = row };
                    Hint(wideItem, $"{lib.Name} · {LibraryKind(lib.Kind)}");
                    libraryList.Items.Add(wideItem);
                    var narrowItem = new ComboBoxItem { Content = lib.Name };
                    Hint(narrowItem, $"{lib.Name} · {LibraryKind(lib.Kind)}");
                    picker.Items.Add(narrowItem);
                }
                selection = Array.FindIndex(libraries, item => item.Id == preferred);
                if (selection < 0 && libraries.Length > 0) selection = 0;
                libraryList.SelectedIndex = picker.SelectedIndex = selection;
                SetSelectionMark(selection);
            }
            finally { syncing = false; }
            sidebar.Visibility = libraries.Length > 0 ? Visibility.Visible : Visibility.Collapsed;
            canCreate = UnlistedManagedLibrary is null;
            create.IsEnabled = canCreate && !working && !refreshingAccess;
            if (selection >= 0) await ReadStatusAsync(selection);
            else
            {
                detail.Children.Clear();
                detail.Children.Add(ManagementHeading("还没有可管理的媒体库", 19));
                detail.Children.Add(Label("先创建空库，再分别确认关联目录和扫描。", muted: true, lines: 3));
            }
        }

        void SetSelectionMark(int index)
        {
            for (int row = 0; row < selectedMark.Count; row++) selectedMark[row].Opacity = index == row ? 1 : 0;
        }

        void Select(int index)
        {
            if (syncing || working || refreshingAccess || !currentPage() || index < 0 || index >= libraries.Length || index == selection) return;
            selection = index;
            receipt.IsOpen = false;
            syncing = true;
            try { libraryList.SelectedIndex = picker.SelectedIndex = index; SetSelectionMark(index); }
            finally { syncing = false; }
            _ = ReadStatusAsync(index);
        }
        libraryList.SelectionChanged += (_, _) => Select(libraryList.SelectedIndex);
        picker.SelectionChanged += (_, _) => Select(picker.SelectedIndex);

        async Task ReadStatusAsync(int index)
        {
            if (!currentPage() || index < 0 || index >= libraries.Length) return;
            var lib = libraries[index];
            var bindingKey = (scope, lib.Id, ManagementReadbackKind.Binding);
            var scanKey = (scope, lib.Id, ManagementReadbackKind.Scan);
            _unlistedManagementReceipts.TryGetValue(bindingKey, out var bindingReceipt);
            _unlistedManagementReceipts.TryGetValue(scanKey, out var scanReceipt);
            bool hasReceipt = bindingReceipt != null || scanReceipt != null;
            string ReceiptText(bool pending) => (bindingReceipt != null, scanReceipt != null, pending) switch
            {
                (true, false, true) => "目录已关联，状态暂未刷新。",
                (true, false, false) => "目录已关联。",
                (false, true, true) => "服务器已接受扫描请求，记录暂未刷新。",
                (false, true, false) => "服务器已接受扫描请求。可刷新查看进度。",
                (_, _, true) => "目录关联和扫描请求均已确认，记录暂未刷新。",
                _ => "目录已关联，服务器也已接受扫描请求。",
            };
            void RetryReadback() => _ = RunActionAsync(() => ReadStatusAsync(index));
            int revision = ++selectionRevision;
            SetNotice("正在读取所选媒体库…");
            if (hasReceipt) ShowReceipt(ReceiptText(true));
            try
            {
                var status = await service.GetLibraryStatusAsync(lib, token);
                if (!currentPage() || revision != selectionRevision) return;
                if (status.Library.Id != lib.Id || status.Library.Scope != scope ||
                    status.Bindings.Any(binding => binding.LibraryId != lib.Id))
                    throw new FilewayException(new(ErrorCode.SourceChanged, "媒体库已变化，请重新读取。"));
                if (bindingReceipt != null && status.Bindings.Any(binding => binding.Id == bindingReceipt))
                    _unlistedManagementReceipts.Remove(bindingKey);
                if (scanReceipt != null && status.Scans.Any(scan => scan.Id == scanReceipt))
                    _unlistedManagementReceipts.Remove(scanKey);
                if (hasReceipt)
                {
                    bool pending = _unlistedManagementReceipts.ContainsKey(bindingKey) || _unlistedManagementReceipts.ContainsKey(scanKey);
                    ShowReceipt(ReceiptText(pending));
                    if (pending)
                    {
                        SetNotice("最新记录中暂未看到这次操作。请先核对，勿重复提交。");
                        detail.Children.Add(ManagementAction("重试读取", RetryReadback));
                        return;
                    }
                }
                detail.Children.Clear();
                var identity = new StackPanel { Spacing = 4 };
                identityHeading = ManagementHeading(status.Library.Name, 24);
                identity.Children.Add(identityHeading);
                identity.Children.Add(Label($"{LibraryKind(status.Library.Kind)}  ·  所有者  ·  版本 {status.Library.Revision}", 13, muted: true, lines: 2));
                identitySurface = ManagementSurface(identity);
                UpdateIdentity(wideLayout);
                detail.Children.Add(identitySurface);

                var sources = new StackPanel { Spacing = 12 };
                sources.Children.Add(ManagementHeading("关联目录", 17));
                if (status.Bindings.Count == 0) sources.Children.Add(Label("尚未关联目录。", muted: true));
                var bindings = status.Bindings.Where(source => source.Access == "available").ToArray();
                bool singleScannable = bindings.Length == 1 && status.ScanRulesRevision != null;
                foreach (var source in status.Bindings)
                {
                    if (singleScannable && source == bindings[0]) continue; // The fixed scan target below also shows its access.
                    var row = new Grid { ColumnSpacing = 12 };
                    row.ColumnDefinitions.Add(new ColumnDefinition());
                    row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                    var path = Label(source.DisplayRoot ?? "已关联目录", lines: 3);
                    ToolTipService.SetToolTip(path, path.Text);
                    row.Children.Add(path);
                    var state = Label(SourceState(source.Access), 12, muted: true);
                    Grid.SetColumn(state, 1);
                    row.Children.Add(state);
                    sources.Children.Add(row);
                }
                if (bindings.Length == 0 && status.Bindings.Count > 0)
                    sources.Children.Add(Label("没有可扫描的已关联目录。", 13, muted: true, lines: 2));
                if (status.ScanRulesRevision is null)
                    sources.Children.Add(Label("服务器扫描服务暂不可用。", 13, muted: true, lines: 2));
                var chooser = (ComboBox)((DataTemplate)Root.Resources["CinemaDetailSeasonChooser"]).LoadContent();
                chooser.ClearValue(FrameworkElement.MinWidthProperty);
                chooser.ClearValue(FrameworkElement.MaxWidthProperty);
                chooser.HorizontalAlignment = HorizontalAlignment.Stretch;
                AutomationProperties.SetName(chooser, "选择要增量扫描的关联目录");
                foreach (var source in bindings)
                {
                    var item = new ComboBoxItem { Content = source.DisplayRoot ?? "已关联目录" };
                    ToolTipService.SetToolTip(item, item.Content);
                    chooser.Items.Add(item);
                }
                var actions = new DetailActionFlow();
                actions.Children.Add(ManagementAction("关联目录", () => _ = RunActionAsync(async () =>
                {
                    if (_unlistedManagementReceipts.ContainsKey(bindingKey)) return;
                    var folder = await ChooseCinemaDirectoryAsync(service, scope, token);
                    if (folder is null || !currentPage() || revision != selectionRevision) return;
                    if (await ManagementDialogAsync("确认关联目录", Label($"将服务器目录“{folder.DisplayPath}”关联到“{status.Library.Name}”。本次不会发起扫描。", lines: 8),
                        "关联目录", "取消", token) != ContentDialogResult.Primary || !currentPage() || revision != selectionRevision) return;
                    var acknowledged = await GuardManagementWriteAsync(scope, ["bind", lib.Id, folder.WirePath],
                        () => service.BindDirectoryAsync(status.Library, folder, token), token);
                    if (!_closed) _unlistedManagementReceipts[bindingKey] = acknowledged.Id;
                    if (currentPage()) await ReadStatusAsync(index);
                }, lib.Id)));
                if (bindings.Length > 0 && status.ScanRulesRevision != null)
                {
                    chooser.SelectedIndex = 0;
                    if (singleScannable)
                    {
                        var path = Label((bindings[0].DisplayRoot ?? "已关联目录") + " · 已连接", lines: 3);
                        path.SetValue(Grid.ColumnProperty, 1);
                        ToolTipService.SetToolTip(path, path.Text);
                        var target = new Grid { ColumnSpacing = 10 };
                        target.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(66) });
                        target.ColumnDefinitions.Add(new ColumnDefinition());
                        target.Children.Add(Label("扫描目录", 13, muted: true));
                        target.Children.Add(path);
                        sources.Children.Add(target);
                    }
                    else sources.Children.Add(DialogOrdering.FieldRow("扫描目录", chooser, 76));
                    actions.Children.Add(ManagementAction("增量扫描", () => _ = RunActionAsync(async () =>
                    {
                        if (_unlistedManagementReceipts.ContainsKey(scanKey) ||
                            chooser.SelectedIndex < 0 || chooser.SelectedIndex >= bindings.Length) return;
                        var source = bindings[chooser.SelectedIndex];
                        if (await ManagementDialogAsync("确认增量扫描", Label($"仅扫描“{status.Library.Name}”中关联的“{source.DisplayRoot}”目录及其子目录。服务器将更新媒体索引。", lines: 8),
                            "开始扫描", "取消", token) != ContentDialogResult.Primary || !currentPage() || revision != selectionRevision) return;
                        var acknowledged = await GuardManagementWriteAsync(scope, ["scan", lib.Id, source.Id],
                            () => service.StartIncrementalScanAsync(status, source, token), token);
                        if (!_closed) _unlistedManagementReceipts[scanKey] = acknowledged.Id;
                        if (currentPage()) await ReadStatusAsync(index);
                    }, lib.Id), primary: true));
                }
                sources.Children.Add(actions);
                detail.Children.Add(ManagementSurface(sources));

                var scans = new StackPanel { Spacing = 11 };
                var scanBar = new Grid { ColumnSpacing = 8 };
                scanBar.ColumnDefinitions.Add(new ColumnDefinition());
                scanBar.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                scanBar.Children.Add(ManagementHeading(status.HasOlderScans ? "最近扫描记录" : "扫描记录", 17));
                var refresh = ManagementAction("刷新记录", () =>
                {
                    if (!working && revision == selectionRevision) _ = ReadStatusAsync(index);
                });
                Hint(refresh, "刷新目录与扫描记录");
                Grid.SetColumn(refresh, 1);
                scanBar.Children.Add(refresh);
                scans.Children.Add(scanBar);
                if (status.HasOlderScans) scans.Children.Add(Label("最多显示最近 20 条。", 12, muted: true));
                if (status.Scans.Count == 0) scans.Children.Add(Label("此库暂无扫描记录。", muted: true));
                foreach (var scan in status.Scans)
                {
                    var record = new StackPanel { Spacing = 4 };
                    record.Children.Add(Label($"{scan.SourceLabel ?? "来源目录"}  ·  {ScanState(scan.Status)}", 14, true, lines: 2));
                    record.Children.Add(Label($"{scan.Updated.ToLocalTime():yyyy/M/d HH:mm}  ·  已处理 {scan.Processed} 项  {ScanPhase(scan.Phase)}",
                        12, muted: true, lines: 2));
                    if (scan.ErrorCode is { Length: > 0 } code) record.Children.Add(ScanIssueControl(code));
                    scans.Children.Add(record);
                }
                detail.Children.Add(ManagementSurface(scans));
            }
            catch (OperationCanceledException) when (token.IsCancellationRequested) { }
            catch (Exception error)
            {
                if (!currentPage() || revision != selectionRevision) return;
                if (error is FilewayException { Error.Code: ErrorCode.PermissionDenied })
                {
                    if (hasReceipt) receipt.IsOpen = false;
                    deniedLibraries.Add(lib.Id);
                    if (refreshingAccess)
                        ShowAccessRetry("另一个媒体库也暂不可用，请重新核对列表。", null);
                    else
                        await RecheckManagementAccessAsync(null);
                    return;
                }
                SetNotice(Explain(error));
                detail.Children.Add(ManagementAction("重试读取", RetryReadback));
            }
        }

        void ShowAccessRetry(string message, string? preferred)
        {
            selectionRevision++;
            selection = -1;
            canCreate = false;
            create.IsEnabled = false;
            sidebar.Visibility = Visibility.Collapsed;
            SetNotice(message);
            detail.Children.Add(ManagementAction("重新核对", () => _ = RecheckManagementAccessAsync(preferred)));
        }

        async Task RecheckManagementAccessAsync(string? preferred)
        {
            if (!currentPage() || refreshingAccess) return;
            refreshingAccess = true;
            selectionRevision++;
            selection = -1;
            canCreate = false;
            sidebar.Visibility = Visibility.Collapsed;
            create.IsEnabled = false;
            SetNotice("正在核对媒体库管理权限…");
            try
            {
                var fresh = await _service.GetHomeAsync(scope, token);
                token.ThrowIfCancellationRequested();
                if (!currentPage()) return;
                if (fresh.Scope != scope)
                    throw new FilewayException(new(ErrorCode.SourceChanged, "媒体来源已变化。"));
                _managementHome = fresh;
                if (!fresh.CanManageLibraries) { DropManagementContext(); return; }
                await ReadLibrariesAsync(preferred);
            }
            catch (OperationCanceledException) when (token.IsCancellationRequested) { }
            catch (Exception error)
            {
                if (!currentPage()) return;
                ShowAccessRetry("暂未核实媒体库管理权限。", preferred);
                detail.Children.Insert(1, Label(Explain(error), muted: true, lines: 3));
            }
            finally
            {
                refreshingAccess = false;
                if (currentPage()) create.IsEnabled = canCreate && !working;
            }
        }

        async Task RunActionAsync(Func<Task> action, string? affectedLibrary = null)
        {
            if (!currentPage() || _managementOperationActive || refreshingAccess) return;
            _managementOperationActive = working = true;
            _playbackNotice = null;
            Notice.IsOpen = false;
            libraryList.IsEnabled = picker.IsEnabled = create.IsEnabled = false;
            try { await action(); }
            catch (OperationCanceledException) when (token.IsCancellationRequested) { }
            catch (Exception error)
            {
                if (currentPage())
                {
                    if (error is FilewayException { Error.Code: ErrorCode.PermissionDenied })
                    {
                        await RecheckManagementAccessAsync(affectedLibrary);
                        if (currentPage()) Warn("没有权限完成该操作。请核对当前可管理的媒体库。");
                    }
                    else Warn(Explain(error));
                }
            }
            finally
            {
                _managementOperationActive = working = false;
                if (currentPage())
                {
                    libraryList.IsEnabled = picker.IsEnabled = true;
                    create.IsEnabled = canCreate;
                }
            }
        }

        async Task ReadCreatedLibraryAsync(string id)
        {
            const string acknowledged = "媒体库已创建。";
            const string notRefreshed = "媒体库已创建，列表暂未刷新。请先核对，勿重复创建。";
            if (!currentPage()) return;
            canCreate = false;
            create.IsEnabled = false;
            ShowReceipt(acknowledged);
            try
            {
                await ReadLibrariesAsync(id);
                if (!currentPage()) return;
                if (libraries.Any(lib => lib.Id == id))
                {
                    _unlistedManagedLibrary = null;
                    canCreate = true;
                    create.IsEnabled = !working && !refreshingAccess;
                    return;
                }
            }
            catch (OperationCanceledException) when (token.IsCancellationRequested) { return; }
            catch (FilewayException error) when (error.Error.Code == ErrorCode.PermissionDenied)
            {
                await RecheckManagementAccessAsync(id);
                if (!currentPage()) return;
                if (selection >= 0 && libraries[selection].Id == id)
                {
                    _unlistedManagedLibrary = null;
                    canCreate = true;
                    create.IsEnabled = !working && !refreshingAccess;
                    return;
                }
            }
            catch (Exception)
            {
                if (!currentPage()) return;
            }
            create.IsEnabled = canCreate = false;
            sidebar.Visibility = Visibility.Collapsed;
            ShowReceipt(notRefreshed);
            SetNotice("可重新读取列表，不会再提交创建。");
            detail.Children.Add(ManagementAction("刷新列表", () => _ = RunActionAsync(() => ReadCreatedLibraryAsync(id))));
        }

        async Task CreateAsync() => await RunActionAsync(async () =>
        {
            if (UnlistedManagedLibrary != null) return;
            var created = await CreateManagedLibraryAsync(service, scope, token);
            if (created is null || _closed) return;
            _unlistedManagedLibrary = (scope, created.Id);
            if (currentPage()) await ReadCreatedLibraryAsync(created.Id);
        });

        try
        {
            var fresh = await _service.GetHomeAsync(scope, token);
            token.ThrowIfCancellationRequested();
            if (_scope != scope || fresh.Scope != scope) return;
            if (!fresh.CanManageLibraries)
            {
                _managementHome = fresh;
                DropManagementContext();
                return;
            }
            if (UnlistedManagedLibrary is { } acknowledgedId)
                await ReadCreatedLibraryAsync(acknowledgedId);
            else
                await ReadLibrariesAsync(null);
        }
        catch (OperationCanceledException) when (token.IsCancellationRequested) { }
        catch (Exception error)
        {
            if (!currentPage()) return;
            if (error is FilewayException { Error.Code: ErrorCode.PermissionDenied })
            {
                await RecheckManagementAccessAsync(null);
                return;
            }
            sidebar.Visibility = Visibility.Collapsed;
            SetNotice("暂时无法读取媒体库。");
            detail.Children.Add(Label(Explain(error), muted: true, lines: 3));
            detail.Children.Add(ManagementAction("重试读取", () => _ = RenderAsync()));
        }
    }

    private void ManagementFeedback(string message)
    {
        _playbackNotice = null;
        Notice.Severity = InfoBarSeverity.Informational;
        Notice.Title = message;
        FloatingNotice.Show(Notice);
    }

    private async Task ManageCurrentVideoAsync(ICinemaManagementService service, CinemaCard video, CancellationToken token)
    {
        if (_managingLibraries || !CanManageLibraries || token.IsCancellationRequested || video.Ref.Scope != _scope) return;
        _managingLibraries = true;
        try
        {
            var detail = await _service.GetDetailAsync(video.Ref, token);
            if (!detail.CanManage || !CanManageLibraries || token.IsCancellationRequested || video.Ref.Scope != _scope) return;
            var message = await AssignSeriesAsync(service, video, token);
            if (message.Length == 0 || token.IsCancellationRequested || video.Ref.Scope != _scope) return;
            _page = _page with { Card = video with { Ref = video.Ref with { Kind = "episode" }, ContinueVersion = null } };
            await RenderAsync();
            if (!_closed && video.Ref.Scope == _scope) ManagementFeedback(message);
        }
        catch (OperationCanceledException) when (token.IsCancellationRequested) { }
        catch (Exception error) { if (!token.IsCancellationRequested) Warn(Explain(error)); }
        finally { _managingLibraries = false; }
    }

    private Button ManagementAction(string name, Action action, bool primary = false)
    {
        var button = Command(name, action);
        button.Style = (Style)Root.Resources[primary ? "CinemaDetailPrimaryButtonStyle" : "CinemaDetailActionButtonStyle"];
        button.MinHeight = 36;
        button.HorizontalAlignment = HorizontalAlignment.Left;
        return button;
    }

    private static TextBlock ManagementHeading(string name, double size)
    {
        var label = Label(name, size, true, lines: 2);
        AutomationProperties.SetHeadingLevel(label, size >= 24 ? AutomationHeadingLevel.Level2 : AutomationHeadingLevel.Level3);
        return label;
    }

    private static readonly SolidColorBrush ManagementSurfaceBrush = new(Windows.UI.Color.FromArgb(255, 16, 24, 34));

    private Border ManagementSurface(FrameworkElement content)
    {
        var surface = new Border { Child = content, Padding = new Thickness(16), CornerRadius = new CornerRadius(9) };
        if (!_access.HighContrast)
        {
            surface.Background = ManagementSurfaceBrush;
            surface.BorderBrush = FilmStrokeBrush;
            surface.BorderThickness = new Thickness(1);
        }
        return surface;
    }

    private static string SourceState(string state) => state switch
    {
        "available" => "已连接", "offline" => "来源离线", "unverified" => "等待验证",
        "rebind_required" => "需重新关联", _ => "来源不可用",
    };
    private static string ScanState(string state) => state switch
    {
        "running" => "扫描中", "queued" => "排队中", "completed" => "已完成", "canceled" => "已取消",
        "failed" => "失败", "interrupted" => "已中断", _ => "待核实",
    };
    private static string ScanPhase(string phase) => phase switch
    {
        "enumerate" => "· 枚举目录", "reconcile" => "· 核对变动", "ready" => "· 就绪", _ => "",
    };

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
            var list = (ListView)((DataTemplate)Root.Resources["CinemaManagementDirectoryList"]).LoadContent();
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
            var choice = await ShowManagementDialogAsync(dialog, token);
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
