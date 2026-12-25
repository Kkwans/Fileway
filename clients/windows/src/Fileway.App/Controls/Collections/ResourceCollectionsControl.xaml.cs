using System.Collections.ObjectModel;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Windows.System;

namespace Fileway.App.Controls.Collections;

public sealed partial class ResourceCollectionsControl : UserControl, IDisposable
{
    internal FwPageHeader CaptionHeader => CollectionsHeader;
    private static readonly System.Text.UTF8Encoding StrictWireUtf8 = new(false, true);
    private static readonly (string Name, string Value)[] Colors =
    [
        ("红", "#E5484D"), ("玫瑰", "#D95876"), ("珊瑚", "#F06A5B"), ("橙", "#F28C28"),
        ("金", "#DDAA1D"), ("黄", "#D6BE21"), ("草绿", "#86B83E"), ("绿", "#35A867"),
        ("青绿", "#2AA889"), ("青", "#28AFC0"), ("天蓝", "#3A9BD9"), ("蓝", "#3F72D8"),
        ("靛蓝", "#5B62D9"), ("紫", "#7656C9"), ("兰紫", "#9B4DB5"), ("洋红", "#C34F90"), ("灰", "#758195"),
    ];
    private readonly ObservableCollection<CollectionRow> _records = [];
    private readonly ObservableCollection<CollectionRow> _resources = [];
    private CancellationTokenSource? _contextCancellation;
    private IResourceCollectionsService? _service;
    private IFileRepository? _files;
    private ConnectionSession? _session;
    private ResourceCollectionsSnapshot? _snapshot;
    private RemoteResourceRef? _currentResource;
    private ContentDialog? _dialog;
    private long _generation;
    private long _openGeneration;
    private long _resourceGeneration;
    private bool _busy;
    private bool _rendering;
    private bool _requiresRefresh;
    private bool _initialReadFailed;
    private bool _unknownWrite;
    private readonly Dictionary<AccountKey, CollectionAccountState> _accountWriteState = [];
    private readonly InfoBar _receiptWarningBar = new() { Title = "本机操作记录提示", Severity = InfoBarSeverity.Warning, IsClosable = true };
    private readonly Button _reconcileButton = new() { Content = "核实上次结果", Visibility = Visibility.Collapsed };
    private bool _disposed;
    private string? _browseTagId;
    public event EventHandler? CloseRequested;
    public event EventHandler<ResourceCollectionsSnapshot>? SnapshotChanged;
    public event EventHandler<CollectionStatus>? StatusChanged;
    public event EventHandler? CommandsChanged;
    public event EventHandler<CollectionReceiptWarning>? ReceiptWarningChanged;
    public bool HasOpenDialog => _dialog is not null;
    public bool CanManageCurrentResource => CanWrite && _currentResource is not null;
    public bool CanNavigate => !_busy && Capture() is not null;
    public bool IsCurrentResourceFavorite => _currentResource is { } resource && _snapshot?.Favorites.Any(item => SameResource(item.Reference.Resource, resource)) == true;
    public Func<RemoteFile, Task>? OpenResourceAsync { get; set; }

    public ResourceCollectionsControl()
    {
        InitializeComponent();
        CollectionsHeader.BodyHost = CaptionHost;
        CollectionsHeader.KeyDown += Collections_KeyDown;
        Fileway.App.Controls.SurfaceStyles.Attach(CollectionsMoreButton.Flyout);
        CollectionsMoreButton.Flyout.Closed += (_, _) => ArrangeCaptionActions();
        Fileway.App.Controls.SurfaceStyles.Attach(GroupMoreButton.Flyout);
        if (Records.ContextFlyout is not null) Fileway.App.Controls.SurfaceStyles.Attach(Records.ContextFlyout);
        CollectionStatusHost.Children.Add(_receiptWarningBar);
        Fileway.App.Controls.FloatingNotice.Attach(Status);
        Fileway.App.Controls.FloatingNotice.Attach(_receiptWarningBar);
        _reconcileButton.Style = SurfaceGeometry.Style("FwSecondaryButtonStyle");
        _reconcileButton.HorizontalAlignment = HorizontalAlignment.Left;
        ToolTipService.SetToolTip(_reconcileButton, "只核实上次写入结果，不会重新提交");
        CollectionStatusHost.Children.Add(_reconcileButton);
        ToolTipService.SetToolTip(OpenButton, "核对并打开选中的收藏 (Enter)");
        ToolTipService.SetToolTip(EditButton, "编辑选中的收藏或标签");
        ToolTipService.SetToolTip(RemoveButton, "移除选中的收藏或标签");
        _reconcileButton.Click += async (_, _) => await ReconcileUnknownAsync();
        Records.ItemsSource = _records; TagResources.ItemsSource = _resources;
        UpdateCommands();
    }

    public void SetContext(IResourceCollectionsService? service, IFileRepository? files, ConnectionSession? session, RemoteResourceRef? currentResource)
    {
        if (_disposed) return;
        var changed = !ReferenceEquals(_service, service) || _session?.Id != session?.Id || _session?.Account != session?.Account;
        _service = service; _files = files;
        if (changed)
        {
            var wasRendering = _rendering;
            _rendering = true;
            try
            {
                ++_generation; ++_openGeneration; _contextCancellation?.Cancel(); _contextCancellation?.Dispose();
                _contextCancellation = session is null ? null : new CancellationTokenSource();
                _dialog?.Hide(); _session = session; _snapshot = null; _busy = false;
                _initialReadFailed = false;
                _records.Clear(); _resources.Clear();
                _browseTagId = null; TagMode = false;
                FavoritesTab.IsChecked = true; TagsTab.IsChecked = false;
                ManageButton.Visibility = TagResourcesArea.Visibility = Visibility.Collapsed;
                ManagementSelection.Visibility = Records.Visibility = Visibility.Visible;
                GroupBox.ItemsSource = null; Status.IsOpen = false;
            }
            finally { _rendering = wasRendering; }
        }
        else _session = session;
        RestoreAccountWriteState();
        var nextResource = currentResource?.Account == session?.Account ? currentResource : null;
        if (_currentResource != nextResource) { ++_resourceGeneration; ++_openGeneration; }
        _currentResource = nextResource;
        if (_browseTagId is null) UpdateManagementHeader();
        if (changed)
        {
            EmptyHost.Visibility = Visibility.Visible;
            LayoutCollections();
        }
        UpdateCommands();
    }

    private Scope? Capture() => !_disposed && _service is not null && _session is { } session && _contextCancellation is { } cancellation
        ? new Scope(session.Id, session.Account, _generation, cancellation.Token) : null;
    private bool Current(Scope scope) => !_disposed && !scope.Token.IsCancellationRequested && scope.Generation == _generation && _session?.Id == scope.SessionId && _session.Account == scope.Account;
    private bool CanWrite => !_busy && !_requiresRefresh && !_unknownWrite && _snapshot is not null && Capture() is not null;
    private bool TagMode { get; set; }
    private FavoriteGroup? SelectedGroup => (GroupBox.SelectedItem as GroupChoice)?.Group;
    private CollectionRow? Selected => Records.SelectedItem as CollectionRow;

    public async Task RefreshAsync(bool notify = false)
    {
        if (_busy || Capture() is not { } scope) return;
        bool silent = !notify && _snapshot is not null;
        var before = _snapshot;
        _busy = true;
        if (!silent) UpdateCommands();
        try
        {
            await ReadSnapshotAsync(scope, silent);
            if (!Current(scope)) return;
            AccountState(scope.Account).RequiresRefresh = false; RestoreAccountWriteState();
            if (_unknownWrite) ShowStatus("已刷新服务器记录，上次写入仍未确认。普通刷新不会解除写入保护，请核实上次结果，勿重复提交。", InfoBarSeverity.Warning);
            else if (notify) ShowStatus("已刷新收藏与标签。", InfoBarSeverity.Success);
        }
        catch (OperationCanceledException) { }
        catch (Exception exception)
        {
            if (!Current(scope)) return;
            _initialReadFailed = _snapshot is null;
            if (!silent || before is null)
                ShowStatus($"刷新失败：{MainPage.ErrorMessage(exception)}", InfoBarSeverity.Error);
        }
        finally { if (Current(scope)) { _busy = false; if (!silent) UpdateCommands(); } }
    }

    private async Task ReadSnapshotAsync(Scope scope, bool silent = false)
    {
        var snapshot = await _service!.GetCollectionsAsync(scope.Account, scope.Token);
        if (!Current(scope)) return;
        if (snapshot.Account != scope.Account || snapshot.Favorites.Any(item => item.Account != scope.Account || item.Reference.Resource is { } resource && resource.Account != scope.Account) ||
            snapshot.FavoriteGroups.Any(item => item.Account != scope.Account) || snapshot.Tags.Any(item => item.Account != scope.Account || item.Resources.Any(reference => reference.Resource is { } resource && resource.Account != scope.Account)))
            throw new FilewayException(new ErrorInfo(ErrorCode.ProtocolMismatch, "收藏或标签的账号身份不匹配。"));
        bool unchanged = silent && _snapshot is not null &&
            _snapshot.Favorites.Count == snapshot.Favorites.Count &&
            _snapshot.FavoriteGroups.Count == snapshot.FavoriteGroups.Count &&
            _snapshot.Tags.Count == snapshot.Tags.Count &&
            _snapshot.Favorites.SequenceEqual(snapshot.Favorites) &&
            _snapshot.FavoriteGroups.SequenceEqual(snapshot.FavoriteGroups) &&
            _snapshot.Tags.SequenceEqual(snapshot.Tags);
        _initialReadFailed = false;
        _snapshot = snapshot;
        if (unchanged) return;
        Render();
        SnapshotChanged?.Invoke(this, snapshot);
    }

    private void Render()
    {
        if (_rendering || _disposed) return;
        var selectedId = Selected?.Id;
        var groupId = (GroupBox.SelectedItem as GroupChoice)?.Id;
        _rendering = true;
        try
        {
            var groups = _snapshot?.FavoriteGroups ?? [];
            var hasMissingGroups = (_snapshot?.Favorites ?? []).Any(item =>
                !string.IsNullOrEmpty(item.GroupId) && groups.All(group => group.Id != item.GroupId));
            var choices = new List<GroupChoice> { new("*", "全部收藏"), new("", "未分组") };
            if (hasMissingGroups) choices.Add(new("?", "分组不可用"));
            choices.AddRange(groups.OrderBy(item => item.Order).Select(item => new GroupChoice(item.Id, item.Name, item)));
            GroupBox.ItemsSource = choices; GroupBox.SelectedItem = choices.FirstOrDefault(item => item.Id == groupId) ?? choices[0];
            var filter = (GroupBox.SelectedItem as GroupChoice)?.Id ?? "*";
            _records.Clear();
            if (_snapshot is { } snapshot)
            {
                if (TagMode)
                    foreach (var tag in snapshot.Tags) _records.Add(new CollectionRow(tag.Id, tag.Name, $"{tag.Resources.Count} 个关联", "", Tag: tag));
                else
                {
                    foreach (var favorite in snapshot.Favorites.OrderBy(item => item.Order))
                    {
                        var group = snapshot.FavoriteGroups.FirstOrDefault(item => item.Id == favorite.GroupId);
                        var missing = !string.IsNullOrEmpty(favorite.GroupId) && group is null;
                        if (filter != "*" && !(filter == "?" ? missing : filter == "" ? string.IsNullOrEmpty(favorite.GroupId) : favorite.GroupId == filter)) continue;
                        var groupName = missing ? "分组不可用" : group?.Name ?? "未分组";
                        var identity = IdentityState(favorite.Reference);
                        _records.Add(new CollectionRow(favorite.Id, favorite.Name, favorite.Reference.DisplayPath,
                            identity.Length == 0 ? groupName : $"{groupName} · {identity}", favorite.Reference, favorite));
                    }
                }
            }
            Records.SelectedItem = _records.FirstOrDefault(item => item.Id == (_browseTagId ?? selectedId));
            GroupBox.Visibility = TagMode ? Visibility.Collapsed : Visibility.Visible;
            FavoritesTab.IsChecked = !TagMode;
            TagsTab.IsChecked = TagMode;
            FavoritesTab.Content = _snapshot is null ? "收藏" : $"收藏\u2002{_snapshot.Favorites.Count}";
            TagsTab.Content = _snapshot is null ? "标签" : $"标签\u2002{_snapshot.Tags.Count}";
            EmptyHost.IconName = TagMode ? "tag" : "heart";
            // With no tags there is nothing to select below the list; showing the second
            // "选择标签" empty state at the same time contradicts the "暂无标签" state above.
            var showTagArea = TagMode && _records.Count > 0;
            TagResourcesArea.Visibility = showTagArea ? Visibility.Visible : Visibility.Collapsed;
            TagResourcesRow.Height = new GridLength(showTagArea ? 1 : 0, showTagArea ? GridUnitType.Star : GridUnitType.Pixel);
            EmptyHost.Visibility = _records.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
            EmptyHost.Title = TagMode ? "暂无标签" : filter switch
            {
                "*" => "暂无收藏",
                "" => "暂无未分组收藏",
                _ => "此分组暂无收藏",
            };
            EmptyHost.Description = "";
            RenderTagResources();
            ApplyPurpose();
            LayoutCollections();
        }
        finally { _rendering = false; UpdateCommands(); }
    }
    public void EnterManagementView()
    {
        _browseTagId = null;
        UpdateManagementHeader();
        Render();
    }
    private void UpdateManagementHeader()
    {
        CollectionsHeader.Title = "收藏与标签";
        var path = _currentResource?.DisplayPath;
        AutomationProperties.SetHelpText(CollectionsHeader, path ?? "");
        ToolTipService.SetToolTip(AddFavoriteButton, path is null ? "收藏选中资源" : $"收藏 {path}");
        ToolTipService.SetToolTip(ResourceTagsButton, path is null ? "设置资源标签" : $"设置标签 · {path}");
        foreach (var action in new FrameworkElement[] { AddFavoriteButton, AddFavoriteMenu, ResourceTagsButton, ResourceTagsMenu })
            AutomationProperties.SetHelpText(action, path ?? "");
    }
    public async Task ShowTagResourcesAsync(string tagId)
    {
        if (Capture() is not { } scope) return;
        _browseTagId = tagId; TagMode = true; Render();
        await RefreshAsync();
        if (Current(scope)) ApplyPurpose();
    }
    private void ApplyPurpose()
    {
        var browse = _browseTagId is not null;
        ManageButton.Visibility = browse ? Visibility.Visible : Visibility.Collapsed;
        TagResourceHeading.Visibility = browse ? Visibility.Collapsed : Visibility.Visible;
        ManagementSelection.Visibility = Records.Visibility = browse ? Visibility.Collapsed : Visibility.Visible;
        RecordsRow.Height = new GridLength(browse ? 0 : 1, browse ? GridUnitType.Pixel : GridUnitType.Star);
        CollectionsMoreButton.Visibility = browse ? Visibility.Collapsed : Visibility.Visible;
        if (!browse) return;
        EmptyHost.Visibility = Visibility.Collapsed; TagResourcesArea.Visibility = Visibility.Visible; TagResourcesRow.Height = new GridLength(1, GridUnitType.Star);
        if (_snapshot is null)
        {
            CollectionsHeader.Title = "标签资源";
            AutomationProperties.SetHelpText(CollectionsHeader, "");
            return;
        }
        var tag = Selected?.Tag;
        CollectionsHeader.Title = tag?.Name ?? "标签资源";
        AutomationProperties.SetHelpText(CollectionsHeader, tag is null ? "标签不可用" : $"{tag.Resources.Count} 个项目");
        if (tag is null)
        {
            TagEmptyHost.Title = "标签不可用";
            TagEmptyHost.Description = "标签已删除或当前账号无权访问，请刷新或返回文件。";
        }
    }

    private void RenderTagResources()
    {
        _resources.Clear();
        TagResourceHeading.Text = "关联资源";
        TagEmptyHost.Visibility = Visibility.Visible;
        TagEmptyHost.Title = "选择标签";
        TagEmptyHost.Description = "";
        if (Selected?.Tag is not { } tag) return;
        TagResourceHeading.Text = $"{tag.Name} · {tag.Resources.Count} 个关联资源";
        ToolTipService.SetToolTip(TagResourceHeading, tag.Name);
        var index = 0;
        foreach (var reference in tag.Resources)
            _resources.Add(new CollectionRow($"{tag.Id}:{index++}", reference.DisplayPath.TrimEnd('/').Split('/').LastOrDefault() is { Length: > 0 } name ? name : "/", reference.DisplayPath, IdentityState(reference), reference, Tag: tag));
        TagEmptyHost.Title = "此标签暂无关联资源";
        TagEmptyHost.Visibility = _resources.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
    }
    private static string IdentityState(CollectionResource reference) => reference.Resource is null ? "历史记录，资源身份暂不可用" : "";

    private void UpdateCommands()
    {
        if (Records is null) return;
        var connected = Capture() is not null;
        RefreshButton.IsEnabled = connected && !_busy;
        CreateGroupButton.IsEnabled = CreateTagButton.IsEnabled = CanWrite;
        AddFavoriteButton.IsEnabled = ResourceTagsButton.IsEnabled = AddFavoriteMenu.IsEnabled =
            ResourceTagsMenu.IsEnabled = CanWrite && _currentResource is not null;
        EditButton.IsEnabled = RemoveButton.IsEnabled = CanWrite && Selected is not null;
        ContextEdit.IsEnabled = ContextRemove.IsEnabled = EditButton.IsEnabled;
        EditGroupButton.IsEnabled = RemoveGroupButton.IsEnabled = CanWrite && !TagMode && SelectedGroup is not null;
        GroupMoreButton.IsEnabled = EditGroupButton.IsEnabled;
        GroupMoreButton.Visibility = !TagMode && SelectedGroup is not null ? Visibility.Visible : Visibility.Collapsed;
        OpenButton.IsEnabled = !_busy && Selected?.Reference?.Resource is not null && connected;
        OpenButton.Visibility = TagMode ? Visibility.Collapsed : Visibility.Visible;
        ContextOpen.IsEnabled = OpenButton.IsEnabled;
        OpenTagResourceButton.IsEnabled = !_busy && (TagResources.SelectedItem as CollectionRow)?.Reference?.Resource is not null && connected;
        UnlinkButton.IsEnabled = CanWrite && (TagResources.SelectedItem as CollectionRow)?.Reference?.Resource is not null;
        SelectionCommands.Visibility = Selected is null ? Visibility.Collapsed : Visibility.Visible;
        OpenTagResourceButton.Visibility = UnlinkButton.Visibility =
            TagMode && TagResourcesArea.Visibility == Visibility.Visible && TagResources.SelectedItem is CollectionRow
                ? Visibility.Visible : Visibility.Collapsed;
        FavoritesTab.IsEnabled = TagsTab.IsEnabled = GroupBox.IsEnabled = ManageButton.IsEnabled = !_busy;
        NewTag.Visibility = TagMode && _records.Count > 0 && _browseTagId is null ? Visibility.Visible : Visibility.Collapsed;
        NewTag.IsEnabled = CanWrite;
        ArrangeCaptionActions();
        ArrangeCollectionTabs();
        Activity.Visibility = _busy ? Visibility.Visible : Visibility.Collapsed;
        Activity.IsActive = _busy;
        RefreshGlyph.Visibility = _busy ? Visibility.Collapsed : Visibility.Visible;
        UpdateEmptyAction(connected);
        _reconcileButton.Visibility = _unknownWrite ? Visibility.Visible : Visibility.Collapsed;
        _reconcileButton.IsEnabled = !_busy && _session is { } owner && AccountState(owner.Account).UnknownOperations.Count > 0 && (_files is IOperationHistoryService || _service is IOperationHistoryService);
        CommandsChanged?.Invoke(this, EventArgs.Empty);
    }

    private void UpdateEmptyAction(bool connected)
    {
        if (_snapshot is null)
        {
            var empty = _browseTagId is null ? EmptyHost : TagEmptyHost;
            empty.Title = !connected ? "尚未连接" : _busy ? "正在读取收藏与标签…"
                : _initialReadFailed ? "无法读取收藏与标签" : "尚未读取收藏与标签";
            empty.Description = !connected ? "连接服务器后可在这里管理收藏与标签。"
                : _busy ? "" : "请刷新后查看当前账号的记录。";
            EmptyAction.Visibility = Visibility.Collapsed;
            return;
        }
        EmptyAction.Content = TagMode ? "新建标签" : _currentResource is null ? "返回文件选择资源" : "收藏选中资源";
        EmptyAction.Visibility = connected && _records.Count == 0 && _browseTagId is null ? Visibility.Visible : Visibility.Collapsed;
        EmptyAction.IsEnabled = TagMode || _currentResource is not null ? CanWrite : !_busy;
    }

    private async Task WriteAsync(Scope scope, Func<CancellationToken, Task<CollectionWriteResult>> write, string confirmed)
    {
        if (!Current(scope) || !CanWrite) return;
        _busy = true; UpdateCommands();
        try
        {
            var result = await write(scope.Token);
            var state = AccountState(scope.Account);
            ConsumeReceipt(scope.Account, result.Receipt);
            if (result.Outcome == OperationOutcome.OutcomeUnknown) TrackUnknown(scope.Account, result.Receipt);
            if (result.Outcome != OperationOutcome.Confirmed) state.RequiresRefresh = true;
            RestoreAccountWriteState();
            if (!Current(scope)) return;
            if (result.Outcome != OperationOutcome.Confirmed)
            {
                ShowStatus((result.Outcome == OperationOutcome.Partial ? "部分操作已保存，请刷新查看逐项状态。" : "操作结果未知。请使用‘核实上次结果’，普通刷新不会解除写入保护。") + "勿直接重复提交。" + (result.Error is { } error ? $" {error.Message}" : ""), InfoBarSeverity.Warning);
                return;
            }
            ShowStatus(confirmed, InfoBarSeverity.Success);
            try
            {
                await ReadSnapshotAsync(scope);
                if (Current(scope)) { state.RequiresRefresh = false; RestoreAccountWriteState(); }
            }
            catch (OperationCanceledException) { }
            catch (Exception exception)
            {
                state.RequiresRefresh = true;
                if (Current(scope)) { RestoreAccountWriteState(); ShowStatus($"{confirmed} 列表刷新失败，请刷新查看；不要重复提交。{MainPage.ErrorMessage(exception)}", InfoBarSeverity.Warning); }
            }
        }
        catch (OperationCanceledException) { }
        catch (Exception exception)
        {
            if (exception is FilewayException { Error.Code: ErrorCode.OutcomeUnknown }) TrackUnknown(scope.Account, null);
            if (Current(scope))
            {
                RestoreAccountWriteState();
                ShowStatus(_unknownWrite ? "操作结果未知，写入已暂停。请核实服务器记录，勿重复提交；本机记录不可用时需要人工核对。" : MainPage.ErrorMessage(exception), InfoBarSeverity.Error);
            }
        }
        finally { if (Current(scope)) { _busy = false; UpdateCommands(); } }
    }

    private CollectionAccountState AccountState(AccountKey account)
    {
        if (!_accountWriteState.TryGetValue(account, out var state)) _accountWriteState[account] = state = new CollectionAccountState();
        return state;
    }
    private void RestoreAccountWriteState()
    {
        var state = _session is { } session ? AccountState(session.Account) : null;
        _requiresRefresh = state?.RequiresRefresh == true;
        _unknownWrite = state is not null && (state.UntrackedUnknown || state.UnknownOperations.Count > 0);
        _receiptWarningBar.Message = state is null ? "" : "此提示不改变服务器已返回的操作结果，请勿因此重复提交。\n" + string.Join("\n", state.Warnings);
        _receiptWarningBar.IsOpen = state?.Warnings.Count > 0;
    }
    private void TrackUnknown(AccountKey account, OperationReceipt? receipt)
    {
        var state = AccountState(account);
        if (receipt is null) state.UntrackedUnknown = true;
        else state.UnknownOperations.Add(new OperationRef(account, receipt.OperationId));
        RestoreAccountWriteState(); UpdateCommands();
    }
    private void ConsumeReceipt(AccountKey account, OperationReceipt? receipt)
    {
        var message = receipt?.PersistenceWarning?.Message ?? (receipt is { AckPersisted: false } ? "本机操作记录未能完整保存。" : null);
        if (message is null) return;
        AccountState(account).Warnings.Add(message);
        ReceiptWarningChanged?.Invoke(this, new CollectionReceiptWarning(account, message));
        RestoreAccountWriteState();
    }
    private async Task ReconcileUnknownAsync()
    {
        if (_busy || Capture() is not { } scope || (_files as IOperationHistoryService ?? _service as IOperationHistoryService) is not { } operations) return;
        var state = AccountState(scope.Account);
        if (state.UnknownOperations.Count == 0) return;
        _busy = true; UpdateCommands();
        try
        {
            foreach (var reference in state.UnknownOperations.ToArray())
            {
                var result = await operations.ReconcileAsync(reference, scope.Token);
                if (result.Error is null && result.Resolution is (OperationResolution.Confirmed or OperationResolution.NotSent or OperationResolution.ObservedDesiredState or OperationResolution.ObservedTaskState)) state.UnknownOperations.Remove(reference);
                if (!Current(scope)) return;
            }
            await ReadSnapshotAsync(scope);
            if (!Current(scope)) return;
            state.RequiresRefresh = false; RestoreAccountWriteState();
            ShowStatus(_unknownWrite ? "仍无法确认上次操作，写入保护保留。请人工核对服务器，不要重复提交。" : "上次操作结果已核实，可以继续管理收藏与标签。", _unknownWrite ? InfoBarSeverity.Warning : InfoBarSeverity.Informational);
        }
        catch (OperationCanceledException) { }
        catch (Exception error) { if (Current(scope)) ShowStatus("核实未完成，写入保护保留。" + MainPage.ErrorMessage(error), InfoBarSeverity.Warning); }
        finally { if (Current(scope)) { RestoreAccountWriteState(); _busy = false; UpdateCommands(); } }
    }

    private async Task<ContentDialogResult> ShowDialogAsync(Scope scope, ContentDialog dialog)
    {
        if (!Current(scope) || _dialog is not null || XamlRoot is not { Content: FrameworkElement owner } root)
            return ContentDialogResult.None;
        // Browser and detail commands also use this control while its management pane is collapsed.
        dialog.XamlRoot = root;
        dialog.RequestedTheme = owner.RequestedTheme == ElementTheme.Default ? owner.ActualTheme : owner.RequestedTheme;
        _dialog = dialog;
        try { return await dialog.ShowAsync(); }
        catch (OperationCanceledException) { return ContentDialogResult.None; }
        catch (Exception) { if (Current(scope)) ShowStatus("请关闭其他对话框后重试。", InfoBarSeverity.Warning); return ContentDialogResult.None; }
        finally { if (ReferenceEquals(_dialog, dialog)) _dialog = null; }
    }

    private async Task<(string Name, string? GroupId, string? Color)?> EditDialogAsync(Scope scope, string title, string initialName, bool chooseGroup = false, string? groupId = null, bool chooseColor = false, string? color = null)
    {
        const double labelWidth = 80;
        var name = new TextBox { Text = initialName, Style = SurfaceGeometry.Style("FwTextBoxStyle") };
        AutomationProperties.SetAutomationId(name, "CollectionNameInput");
        ToolTipService.SetToolTip(name, initialName);
        var panel = new StackPanel { Spacing = 10, MinWidth = 320, MaxWidth = 496 };
        panel.Children.Add(DialogOrdering.FieldRow("名称", name, labelWidth));
        ChoiceBox? groups = null;
        ChoiceBox? colors = null;
        if (chooseGroup)
        {
            var choices = new List<GroupChoice> { new("", "未分组") };
            choices.AddRange((_snapshot?.FavoriteGroups ?? []).Select(item => new GroupChoice(item.Id, item.Name, item)));
            groups = new ChoiceBox
            {
                ItemsSource = choices,
                ItemTemplate = (DataTemplate)Resources["GroupChoiceTemplate"],
                SelectedItem = choices.FirstOrDefault(item => item.Id == groupId) ?? choices[0],
            };
            AutomationProperties.SetAutomationId(groups, "CollectionGroupSelector");
            panel.Children.Add(DialogOrdering.FieldRow("收藏分组", groups, labelWidth));
            if (!string.IsNullOrEmpty(groupId) && choices.All(item => item.Id != groupId))
            {
                panel.Children.Add(new TextBlock
                {
                    Text = "原分组已不可用，保存时请选择现有分组或未分组。",
                    Style = SurfaceGeometry.Style("FwCaptionTextStyle"),
                    Margin = new Thickness(labelWidth + 8, 0, 0, 0),
                });
            }
        }
        if (chooseColor)
        {
            var choices = Colors.Select(item => new ColorChoice(item.Name, item.Value)).ToList();
            if (!string.IsNullOrEmpty(color) && choices.All(item => !StringComparer.OrdinalIgnoreCase.Equals(item.Value, color))) choices.Insert(0, new("保留原颜色", color));
            colors = new ChoiceBox
            {
                ItemsSource = choices,
                ItemTemplate = (DataTemplate)Resources["TagColorTemplate"],
                SelectedItem = choices.FirstOrDefault(item => StringComparer.OrdinalIgnoreCase.Equals(item.Value, color)) ?? choices[0],
            };
            AutomationProperties.SetAutomationId(colors, "CollectionColorSelector");
            panel.Children.Add(DialogOrdering.FieldRow("标签颜色", colors, labelWidth));
        }
        var dialog = new ContentDialog { Title = title, Content = panel, PrimaryButtonText = "保存", CloseButtonText = "取消", DefaultButton = ContentDialogButton.Primary, IsPrimaryButtonEnabled = !string.IsNullOrWhiteSpace(initialName) };
        name.TextChanged += (_, _) =>
        {
            dialog.IsPrimaryButtonEnabled = !string.IsNullOrWhiteSpace(name.Text);
            ToolTipService.SetToolTip(name, name.Text);
        };
        if (await ShowDialogAsync(scope, dialog) != ContentDialogResult.Primary || !Current(scope)) return null;
        return (name.Text.Trim(), groups is null ? groupId : (groups.SelectedItem as GroupChoice)?.Id, colors is null ? color : (colors.SelectedItem as ColorChoice)?.Value);
    }
    private async Task<bool> ConfirmAsync(Scope scope, string title, string message) => await ShowDialogAsync(scope, new ContentDialog { Title = title, Content = message, PrimaryButtonText = "确认", CloseButtonText = "取消", DefaultButton = ContentDialogButton.None }) == ContentDialogResult.Primary && Current(scope);

    private async void AddFavorite_Click(object sender, RoutedEventArgs args) => await AddCurrentFavoriteAsync();
    public async Task ToggleCurrentFavoriteAsync()
    {
        if (!CanWrite || Capture() is not { } scope || _currentResource is not { } resource) return;
        var favorite = _snapshot?.Favorites.FirstOrDefault(item => SameResource(item.Reference.Resource, resource));
        if (favorite is null) await AddCurrentFavoriteAsync();
        else await WriteAsync(scope, token => _service!.RemoveFavoriteAsync(scope.Account, favorite.Id, token), "收藏已移除。");
    }
    public async Task AddCurrentFavoriteAsync()
    {
        if (!CanWrite || Capture() is not { } scope || _currentResource is not { } resource) return;
        var resourceGeneration = _resourceGeneration;
        var input = await EditDialogAsync(scope, "收藏资源", resource.DisplayName, chooseGroup: true);
        if (input is { } value && resourceGeneration == _resourceGeneration) await WriteAsync(scope, token => _service!.AddFavoriteAsync(resource, value.Name, value.GroupId, token), "收藏已保存。");
    }
    private async void CreateGroup_Click(object sender, RoutedEventArgs args)
    {
        if (!CanWrite || Capture() is not { } scope) return;
        if (await EditDialogAsync(scope, "新建收藏分组", "") is { } value) await WriteAsync(scope, token => _service!.CreateFavoriteGroupAsync(scope.Account, value.Name, null, token), "分组已创建。");
    }
    private async void CreateTag_Click(object sender, RoutedEventArgs args) => await CreateTagAsync();
    private async Task CreateTagAsync()
    {
        if (!CanWrite || Capture() is not { } scope) return;
        if (await EditDialogAsync(scope, "新建标签", "", chooseColor: true) is { } value) await WriteAsync(scope, token => _service!.CreateTagAsync(scope.Account, value.Name, value.Color!, token), "标签已创建。");
    }
    private async void Edit_Click(object sender, RoutedEventArgs args)
    {
        if (!CanWrite || Capture() is not { } scope || Selected is not { } selected) return;
        if (selected.Favorite is { } favorite && await EditDialogAsync(scope, "编辑收藏", favorite.Name, true, favorite.GroupId) is { } f)
            await WriteAsync(scope, token => _service!.UpdateFavoriteAsync(scope.Account, favorite.Id, f.Name, f.GroupId, token), "收藏已保存。");
        else if (selected.Tag is { } tag && await EditDialogAsync(scope, "编辑标签", tag.Name, chooseColor: true, color: tag.Color) is { } t)
            await WriteAsync(scope, token => _service!.UpdateTagAsync(scope.Account, tag.Id, t.Name, t.Color!, token), "标签已保存。");
    }
    private async void Remove_Click(object sender, RoutedEventArgs args)
    {
        if (!CanWrite || Capture() is not { } scope || Selected is not { } selected) return;
        if (!await ConfirmAsync(scope, selected.Tag is null ? "移除收藏？" : "删除标签？", selected.Tag is null ? "只移除此收藏，服务器上的文件不变。" : "将删除此标签及其全部关联，服务器上的文件不变。")) return;
        await WriteAsync(scope, token => selected.Tag is null ? _service!.RemoveFavoriteAsync(scope.Account, selected.Id, token) : _service!.RemoveTagAsync(scope.Account, selected.Id, token), selected.Tag is null ? "收藏已移除。" : "标签已删除。");
    }
    private async void EditGroup_Click(object sender, RoutedEventArgs args)
    {
        if (!CanWrite || Capture() is not { } scope || SelectedGroup is not { } group) return;
        if (await EditDialogAsync(scope, "编辑分组", group.Name, color: group.Color) is { } value) await WriteAsync(scope, token => _service!.UpdateFavoriteGroupAsync(scope.Account, group.Id, value.Name, group.Color, token), "分组已保存。");
    }
    private async void RemoveGroup_Click(object sender, RoutedEventArgs args)
    {
        if (!CanWrite || Capture() is not { } scope || SelectedGroup is not { } group || !await ConfirmAsync(scope, "删除分组？", "分组内的收藏将移到未分组，收藏与文件都会保留。")) return;
        await WriteAsync(scope, token => _service!.RemoveFavoriteGroupAsync(scope.Account, group.Id, token), "分组已删除，收藏保留在未分组。");
    }
    private async void ResourceTags_Click(object sender, RoutedEventArgs args) => await ManageCurrentResourceTagsAsync();
    public async Task ManageCurrentResourceTagsAsync()
    {
        if (!CanWrite || Capture() is not { } scope || _currentResource is not { } resource || _snapshot is not { } snapshot) return;
        var resourceGeneration = _resourceGeneration;
        var rows = new StackPanel { Spacing = 6 };
        var localStatus = new InfoBar { IsOpen = false, IsClosable = true };
        Fileway.App.Controls.FloatingNotice.Attach(localStatus);
        var resourceName = new TextBlock
        {
            Text = resource.DisplayName, TextWrapping = TextWrapping.Wrap, MaxLines = 2,
            TextTrimming = TextTrimming.CharacterEllipsis, IsTextSelectionEnabled = true,
        };
        AutomationProperties.SetAutomationId(resourceName, "CollectionTagResourceName");
        ToolTipService.SetToolTip(resourceName, resource.DisplayPath);
        var panel = new StackPanel { Spacing = 10, MinWidth = 320, MaxWidth = 496 };
        panel.Children.Add(resourceName);
        panel.Children.Add(localStatus);
        panel.Children.Add(new ScrollViewer
        {
            Content = rows, MaxHeight = DialogOrdering.ContentMaxHeight(this, 360),
            VerticalScrollBarVisibility = ScrollBarVisibility.Auto, HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled,
        });
        var dialog = new ContentDialog { Title = "标记资源", Content = panel, SecondaryButtonText = "新建标签", CloseButtonText = "关闭" };
        void Populate(ResourceCollectionsSnapshot state)
        {
            rows.Children.Clear();
            dialog.IsSecondaryButtonEnabled = CanWrite;
            if (state.Tags.Count == 0) rows.Children.Add(new TextBlock { Text = "暂无标签。可以新建标签后标记此资源。", TextWrapping = TextWrapping.Wrap });
            foreach (var tag in state.Tags)
            {
                var linked = tag.Resources.Any(item => SameResource(item.Resource, resource));
                var content = new Grid { ColumnSpacing = 10 };
                content.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto }); content.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) }); content.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                var dot = new Microsoft.UI.Xaml.Shapes.Ellipse { Width = 12, Height = 12, Fill = new ColorChoice("", tag.Color).Brush, StrokeThickness = 1 };
                dot.SetBinding(Microsoft.UI.Xaml.Shapes.Shape.StrokeProperty, new Microsoft.UI.Xaml.Data.Binding { Source = this, Path = new PropertyPath(nameof(Foreground)) }); content.Children.Add(dot);
                var name = new TextBlock { Text = tag.Name, TextTrimming = TextTrimming.CharacterEllipsis };
                ToolTipService.SetToolTip(name, tag.Name);
                Grid.SetColumn(name, 1);
                content.Children.Add(name);
                var assignment = new TextBlock { Text = linked ? "已标记" : "未标记", Style = SurfaceGeometry.Style("FwCaptionTextStyle") };
                Grid.SetColumn(assignment, 2);
                content.Children.Add(assignment);
                var button = new Button
                {
                    Content = content, Style = SurfaceGeometry.Style("FwSecondaryButtonStyle"),
                    HorizontalAlignment = HorizontalAlignment.Stretch, HorizontalContentAlignment = HorizontalAlignment.Stretch, IsEnabled = CanWrite,
                };
                AutomationProperties.SetName(button, $"{tag.Name}，{(linked ? "已标记，单击取消关联" : "未标记，单击绑定")}");
                button.Click += async (_, _) =>
                {
                    if (!Current(scope) || resourceGeneration != _resourceGeneration || !CanWrite || !ReferenceEquals(_dialog, dialog)) return;
                    foreach (var child in rows.Children.OfType<Button>()) child.IsEnabled = false;
                    dialog.IsSecondaryButtonEnabled = false;
                    await WriteAsync(scope, token => linked ? _service!.RemoveTagResourceAsync(tag.Id, resource, token) : _service!.AddTagResourceAsync(tag.Id, resource, token), linked ? "标签关联已取消。" : "标签已绑定。");
                    if (!Current(scope) || !ReferenceEquals(_dialog, dialog)) return;
                    localStatus.Message = Status.Message; localStatus.Severity = Status.Severity; localStatus.IsOpen = true;
                    if (_snapshot is { } refreshed) Populate(refreshed);
                };
                rows.Children.Add(button);
            }
        }
        Populate(snapshot);
        if (await ShowDialogAsync(scope, dialog) != ContentDialogResult.Secondary ||
            !Current(scope) || resourceGeneration != _resourceGeneration || !CanWrite) return;
        await CreateTagAsync();
        if (Current(scope) && resourceGeneration == _resourceGeneration && CanWrite) await ManageCurrentResourceTagsAsync();
    }
    private static bool SameResource(RemoteResourceRef? left, RemoteResourceRef right) => left is not null && left.Account == right.Account &&
        TryWireBytes(left.WirePath, out var leftBytes) && TryWireBytes(right.WirePath, out var rightBytes) && leftBytes.AsSpan().SequenceEqual(rightBytes);

    // Compare the server's raw path bytes; percent spelling and hex case do not establish identity.
    // Decode each segment exactly once, keeping literal '+' and opaque non-UTF8 bytes intact.
    private static bool TryWireBytes(string wirePath, out byte[] bytes)
    {
        bytes = [];
        if (string.IsNullOrEmpty(wirePath) || wirePath[0] != '/' || wirePath.Any(character => character is '?' or '#' or '\\' || char.IsControl(character))) return false;
        if (wirePath == "/") { bytes = [(byte)'/']; return true; }
        var decoded = new List<byte>();
        foreach (var segment in wirePath[1..].Split('/'))
        {
            if (segment.Length == 0) return false;
            byte[] encoded;
            try { encoded = StrictWireUtf8.GetBytes(segment); }
            catch (System.Text.EncoderFallbackException) { return false; }
            decoded.Add((byte)'/');
            var start = decoded.Count;
            for (var index = 0; index < encoded.Length; index++)
            {
                var value = encoded[index];
                if (value == (byte)'%')
                {
                    if (index + 2 >= encoded.Length) return false;
                    var high = HexValue((char)encoded[index + 1]); var low = HexValue((char)encoded[index + 2]);
                    if (high < 0 || low < 0) return false;
                    value = (byte)((high << 4) | low); index += 2;
                }
                if (value is 0 or (byte)'/') return false;
                decoded.Add(value);
            }
            var length = decoded.Count - start;
            if (length == 1 && decoded[start] == (byte)'.' || length == 2 && decoded[start] == (byte)'.' && decoded[start + 1] == (byte)'.') return false;
        }
        bytes = decoded.ToArray(); return true;
    }
    private static int HexValue(char value) => value switch
    {
        >= '0' and <= '9' => value - '0',
        >= 'a' and <= 'f' => value - 'a' + 10,
        >= 'A' and <= 'F' => value - 'A' + 10,
        _ => -1,
    };
    private async void Unlink_Click(object sender, RoutedEventArgs args)
    {
        if (!CanWrite || Capture() is not { } scope || TagResources.SelectedItem is not CollectionRow { Reference.Resource: { } resource, Tag: { } tag }) return;
        await WriteAsync(scope, token => _service!.RemoveTagResourceAsync(tag.Id, resource, token), "标签关联已取消。");
    }

    public Task OpenReferenceAsync(CollectionResource reference) => OpenAsync(new CollectionRow("", reference.DisplayPath, "", IdentityState(reference), reference), allowHidden: true);
    private async Task OpenAsync(CollectionRow? row, bool allowHidden = false)
    {
        if (_busy || Capture() is not { } scope || row?.Reference?.Resource is not { } resource || _files is null) return;
        var openGeneration = ++_openGeneration;
        _busy = true; UpdateCommands();
        try
        {
            var file = await _files.GetAsync(resource, scope.Token);
            if (!Current(scope) || openGeneration != _openGeneration || !allowHidden && Visibility != Visibility.Visible) return;
            if (file.Resource.Account != scope.Account || !SameResource(file.Resource, resource)) throw new FilewayException(new ErrorInfo(ErrorCode.ProtocolMismatch, "服务器返回的资源身份不匹配。"));
            if (OpenResourceAsync is { } open) await open(file);
        }
        catch (OperationCanceledException) { }
        catch (Exception exception)
        {
            if (Current(scope) && openGeneration == _openGeneration && (allowHidden || Visibility == Visibility.Visible))
            {
                var message = exception is FilewayException { Error.HttpStatus: 404 } ? "文件已移走或删除。仍可移除收藏或取消可信标签关联。" : exception is FilewayException { Error.HttpStatus: 403 } or FilewayException { Error.Code: ErrorCode.PermissionDenied } ? "当前账号无权访问。仍可管理自己的收藏和标签关联。" : $"暂时无法读取资源。{MainPage.ErrorMessage(exception)}";
                var owner = row.Tag is null ? _records : _resources;
                var index = owner.IndexOf(row);
                if (index >= 0)
                {
                    var view = row.Tag is null ? Records : TagResources;
                    var selected = ReferenceEquals(view.SelectedItem, row);
                    var updated = row with { State = message }; owner[index] = updated;
                    if (selected) view.SelectedItem = updated;
                }
                ShowStatus(message, InfoBarSeverity.Warning);
            }
        }
        finally { if (Current(scope)) { _busy = false; UpdateCommands(); } }
    }
    private void ShowStatus(string message, InfoBarSeverity severity) { Status.Message = message; Status.Severity = severity; Fileway.App.Controls.FloatingNotice.Show(Status); StatusChanged?.Invoke(this, new CollectionStatus(message, severity)); }
    // Closing the view must not discard an acknowledged/unknown write on this session.
    // Only resource navigation is retired; account/session replacement cancels all work.
    public void SuspendView() { ++_openGeneration; _dialog?.Hide(); }
    private void Close_Click(object sender, RoutedEventArgs args) => CloseRequested?.Invoke(this, EventArgs.Empty);
    private async void Refresh_Click(object sender, RoutedEventArgs args) => await RefreshAsync(notify: true);
    private void Tab_Click(object sender, RoutedEventArgs args)
    {
        if (_busy || _rendering) return;
        bool tags = ReferenceEquals(sender, TagsTab);
        if (TagMode != tags) Records.SelectedItem = null;
        TagMode = tags;
        Render();
    }
    private void Manage_Click(object sender, RoutedEventArgs args) => EnterManagementView();
    private async void EmptyAction_Click(object sender, RoutedEventArgs args)
    {
        if (TagMode) await CreateTagAsync();
        else if (_currentResource is not null) await AddCurrentFavoriteAsync();
        else Close_Click(this, args);
    }
    private void Caption_SizeChanged(object sender, SizeChangedEventArgs args) => ArrangeCaptionActions();

    private void ArrangeCaptionActions()
    {
        if (_disposed || BackToFiles is null) return;
        bool hasResource = _browseTagId is null && _currentResource is not null;
        // The selected file and the selected tag resource are independent.
        // Keep the latter beside the list and fold only file commands.
        int icons = OpenTagResourceButton.Visibility == Visibility.Visible ? 6 : 4;
        double available = CollectionsHeader.ActualWidth - BackToFiles.ActualWidth - icons * (36 + 8);
        double titleRoom = Math.Max(124, 12 + (BackToFiles.ActualWidth - 20) * 1.75);
        bool overflow = hasResource && (CollectionsMoreButton.Flyout.IsOpen
            ? AddFavoriteMenu.Visibility == Visibility.Visible : available < titleRoom);
        if (overflow && (AddFavoriteButton.FocusState == FocusState.Keyboard ||
                         ResourceTagsButton.FocusState == FocusState.Keyboard))
            CollectionsMoreButton.Focus(FocusState.Keyboard);
        AddFavoriteButton.Visibility = ResourceTagsButton.Visibility =
            hasResource && !overflow ? Visibility.Visible : Visibility.Collapsed;
        AddFavoriteMenu.Visibility = ResourceTagsMenu.Visibility = ResourceMenuDivider.Visibility =
            overflow ? Visibility.Visible : Visibility.Collapsed;
    }

    private void Collections_SizeChanged(object sender, SizeChangedEventArgs args)
    {
        if (Records is null) return;
        ArrangeCollectionTabs();
        LayoutCollections();
    }

    private void CollectionTabs_SizeChanged(object sender, SizeChangedEventArgs args) => ArrangeCollectionTabs();

    private void ArrangeCollectionTabs()
    {
        if (ManagementSelection.ActualWidth <= 0) return;
        var required = CollectionTabs.ActualWidth + GroupActions.ActualWidth + SelectionCommands.ActualWidth + 40;
        bool narrow = ManagementSelection.ActualWidth < required;
        Grid.SetColumnSpan(GroupActions, narrow || SelectionCommands.Visibility != Visibility.Visible ? 2 : 1);
        Grid.SetRow(SelectionCommands, narrow ? 1 : 0);
        Grid.SetColumn(SelectionCommands, narrow ? 0 : 2);
        Grid.SetColumnSpan(SelectionCommands, narrow ? 3 : 1);
        SelectionCommands.HorizontalAlignment = narrow ? HorizontalAlignment.Left : HorizontalAlignment.Right;
        SelectionCommands.Margin = narrow ? new Thickness(0, 8, 0, 0) : new Thickness(0, 0, 0, 8);
    }
    private void LayoutCollections()
    {
        bool split = ActualWidth >= 720 && _browseTagId is null && TagMode && _records.Count > 0;
        RecordsColumn.Width = split ? new GridLength(Math.Clamp(ActualWidth * 0.32, 224, 336)) : new GridLength(1, GridUnitType.Star);
        TagResourcesColumn.Width = split ? new GridLength(1, GridUnitType.Star) : new GridLength(0);
        Grid.SetColumn(TagResourcesArea, split ? 1 : 0);
        Grid.SetRow(TagResourcesArea, split ? 0 : 1);
        TagResourcesArea.BorderThickness = split ? new Thickness(1, 0, 0, 0) : new Thickness(0);
        TagResourcesArea.BorderBrush = ThemePalette.Brush("FwStrokeBrush", ActualTheme);
        TagResourcesArea.Padding = new Thickness(split ? 12 : 0, 0, 0, 0);
        TagResourcesRow.Height = !split && TagResourcesArea.Visibility == Visibility.Visible
            ? new GridLength(1, GridUnitType.Star) : new GridLength(0);
        RecordsRow.Height = _browseTagId is not null ? new GridLength(0) : new GridLength(1, GridUnitType.Star);
    }
    private void Collections_KeyDown(object sender, KeyRoutedEventArgs args)
    {
        if (args.Handled || HasOpenDialog || GroupBox.IsDropDownOpen || args.Key != VirtualKey.Escape) return;
        args.Handled = true;
        Close_Click(this, new());
    }
    private void Group_Changed(object sender, SelectionChangedEventArgs args) { if (!_rendering) Render(); }
    private void Record_Changed(object sender, SelectionChangedEventArgs args) { if (!_rendering) { RenderTagResources(); UpdateCommands(); } }
    private void TagResource_Changed(object sender, SelectionChangedEventArgs args) => UpdateCommands();
    private async void Open_Click(object sender, RoutedEventArgs args) => await OpenAsync(Selected);
    private async void OpenTagResource_Click(object sender, RoutedEventArgs args) => await OpenAsync(TagResources.SelectedItem as CollectionRow);
    private async void Records_DoubleTapped(object sender, DoubleTappedRoutedEventArgs args) { if (SelectTapped(Records, args)) await OpenAsync(Selected); }
    private async void TagResources_DoubleTapped(object sender, DoubleTappedRoutedEventArgs args) { if (SelectTapped(TagResources, args)) await OpenAsync(TagResources.SelectedItem as CollectionRow); }
    private static bool SelectTapped(ListView view, DoubleTappedRoutedEventArgs args)
    {
        var source = args.OriginalSource as DependencyObject;
        while (source is not null && !ReferenceEquals(source, view) && source is not SelectorItem) source = VisualTreeHelper.GetParent(source);
        if (source is not SelectorItem item) return false;
        view.SelectedItem = item.Content; return true;
    }
    private async void Records_KeyDown(object sender, KeyRoutedEventArgs args)
    {
        if (args.Handled || args.Key != VirtualKey.Enter || args.KeyStatus.WasKeyDown) return;
        args.Handled = true;
        if (TagMode && _resources.Count > 0)
        {
            TagResources.SelectedIndex = 0;
            TagResources.Focus(FocusState.Keyboard);
        }
        else if (!TagMode) await OpenAsync(Selected);
    }
    private async void TagResources_KeyDown(object sender, KeyRoutedEventArgs args) { if (!args.Handled && args.Key == VirtualKey.Enter) { args.Handled = true; await OpenAsync(TagResources.SelectedItem as CollectionRow); } }

    public void Dispose()
    {
        if (_disposed) return;
        _disposed = true; ++_generation; _dialog?.Hide(); _contextCancellation?.Cancel(); _contextCancellation?.Dispose();
        FloatingNotice.Detach(Status); FloatingNotice.Detach(_receiptWarningBar);
        _session = null; _snapshot = null; _currentResource = null; OpenResourceAsync = null;
    }
    private sealed record Scope(Guid SessionId, AccountKey Account, long Generation, CancellationToken Token);
    private sealed class CollectionAccountState
    {
        public bool RequiresRefresh;
        public bool UntrackedUnknown;
        public HashSet<OperationRef> UnknownOperations { get; } = [];
        public HashSet<string> Warnings { get; } = [];
    }
}

[Microsoft.UI.Xaml.Data.Bindable]
public sealed class GroupChoice(string id, string label, FavoriteGroup? group = null)
{
    public string Id { get; } = id;
    public string Label { get; } = label;
    public FavoriteGroup? Group { get; } = group;
    public override string ToString() => Label;
}

[Microsoft.UI.Xaml.Data.Bindable]
public sealed class ColorChoice(string name, string value)
{
    public string Name { get; } = name;
    public string Value { get; } = value;
    public string Label => Name;
    public override string ToString() => Label;
    public SolidColorBrush Brush
    {
        get
        {
            if (Value.Length == 7 && uint.TryParse(Value.AsSpan(1), System.Globalization.NumberStyles.HexNumber, null, out var rgb)) return new SolidColorBrush(Windows.UI.Color.FromArgb(255, (byte)(rgb >> 16), (byte)(rgb >> 8), (byte)rgb));
            return new SolidColorBrush(Microsoft.UI.Colors.Gray);
        }
    }
}

public sealed record CollectionRow(string Id, string Name, string Detail, string State, CollectionResource? Reference = null, ResourceFavorite? Favorite = null, ResourceTag? Tag = null)
{
    public override string ToString() => Name;
    public string AccessibleName => string.Join("，", new[] { Name, Detail, State }.Where(value => value.Length != 0));
    public string IconName => Favorite is not null ? "heart" : "file";
    public Visibility IconVisibility => Tag is not null && Reference is null ? Visibility.Collapsed : Visibility.Visible;
    public Visibility TagColorVisibility => Tag is not null && Reference is null ? Visibility.Visible : Visibility.Collapsed;
    public Visibility StateVisibility => State.Length == 0 ? Visibility.Collapsed : Visibility.Visible;
    public SolidColorBrush TagColorBrush => new ColorChoice("", Tag?.Color ?? "").Brush;
}

public sealed record CollectionStatus(string Message, InfoBarSeverity Severity);
public sealed record CollectionReceiptWarning(AccountKey Account, string Message);
