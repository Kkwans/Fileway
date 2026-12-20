using Fileway.App.Controls;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Windows.ApplicationModel.DataTransfer;

namespace Fileway.App;

public sealed partial class MainPage
{
    private ContentDialog? _shareDialog;
    private Func<bool>? _shareCurrentSource;
    private enum ShareCreationState { Submitting, Uncertain }
    private readonly Dictionary<(AccountKey Account, string WirePath), ShareCreationState> _shareCreations = [];
    private enum ShareDeletionState { Submitting, Uncertain, Confirmed }
    // No DELETE operation receipt is exposed by the current protocol. Seeing
    // the row again does not determine the disposition of a prior request.
    private const int ShareDeletionRecordLimit = 256;
    private readonly Dictionary<(AccountKey Account, string Hash), ShareDeletionState> _shareDeletions = [];
    // A singleton notification lets rebuilt rows react to the bounded guard
    // independently of which instance of the dialog submitted the request.
    private event Action? ShareDeletionChanged;

    private bool CanShareSelection => BrowserReady && !LoadingRing.IsActive
        && _session?.Permissions.Share == true && _session?.Permissions.Download == true
        && _files is IShareService && SelectedRows() is { Length: 1 };

    private void UpdateShareContext()
    {
        if (_shareDialog is not null && (_disposed || _shareCurrentSource?.Invoke() != true)) RetireShareDialog();
    }

    private void RetireShareDialog()
    {
        _shareCurrentSource = null;
        _shareDialog?.Hide();
        _shareDialog = null;
    }

    private static void CopyShareText(string text, ShareDialogFeedback feedback, string confirmation)
    {
        try
        {
            var package = new DataPackage();
            package.SetText(text);
            if (!Clipboard.SetContentWithOptions(package,
                new ClipboardContentOptions { IsAllowedInHistory = false, IsRoamable = false }))
                throw new InvalidOperationException("clipboard_busy");
            feedback.Show(confirmation, InfoBarSeverity.Success);
        }
        catch (Exception)
        {
            feedback.Show("未能复制链接", InfoBarSeverity.Error, "请稍后重试。");
        }
    }

    private static string ShareExpiryText(ShareLink link, string status) => link.ExpiresAt is { } expiry
        ? status + " " + expiry.ToLocalTime().ToString("yyyy/M/d HH:mm", System.Globalization.CultureInfo.CurrentCulture)
        : "永久有效";

    private static string ShareSummary(ShareLink link, string status = "到期") =>
        ShareExpiryText(link, status) + (link.HasPassword ? " · 有密码" : "");

    private static readonly ShareExpiryUnit[] ShareUnits =
        [ShareExpiryUnit.Days, ShareExpiryUnit.Hours, ShareExpiryUnit.Minutes, ShareExpiryUnit.Seconds];

    private static Grid TwoColumns(double gap = 8)
    {
        var grid = new Grid { ColumnSpacing = gap };
        grid.ColumnDefinitions.Add(new ColumnDefinition());
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        return grid;
    }

    private static Button ShareAction(string text, string name, string? icon = null)
    {
        var button = new Button
        {
            Style = SurfaceGeometry.Style("FwSecondaryButtonStyle"),
            Height = 32, MinHeight = 32, Padding = new Thickness(10, 0, 10, 0),
            VerticalAlignment = VerticalAlignment.Center,
        };
        if (icon is null) button.Content = text;
        else
        {
            var content = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 6 };
            content.Children.Add(new LucideIcon { IconName = icon, Width = 16, Height = 16 });
            content.Children.Add(new TextBlock { Text = text });
            button.Content = content;
        }
        AutomationProperties.SetName(button, name);
        return button;
    }

    private static Button ShareIconAction(string icon, string name)
    {
        var button = new Button
        {
            Style = SurfaceGeometry.Style("FwIconButtonStyle"),
            Content = new LucideIcon { IconName = icon, Width = 16, Height = 16 },
            Width = 32, Height = 32, MinHeight = 32, Padding = new Thickness(0),
        };
        AutomationProperties.SetName(button, name);
        ToolTipService.SetToolTip(button, name);
        return button;
    }

    private void PruneConfirmedShareDeletions(AccountKey account, IReadOnlyList<ShareLink> links)
    {
        var listed = links.Where(link => link.Account == account).Select(link => link.Hash).ToHashSet(StringComparer.Ordinal);
        var cleared = false;
        foreach (var (identity, state) in _shareDeletions.ToArray())
            if (identity.Account == account && state == ShareDeletionState.Confirmed && !listed.Contains(identity.Hash))
                cleared |= _shareDeletions.Remove(identity);
        if (cleared) ShareDeletionChanged?.Invoke();
    }

    private void RenderShareLinks(StackPanel host, TextBlock empty, IReadOnlyList<ShareLink> links,
        IShareService service, Func<Task> refresh, Func<bool> current,
        ShareDialogFeedback feedback, Action<ShareLink>? retireResult = null)
    {
        host.Children.Clear();
        empty.Visibility = links.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
        foreach (var link in links)
            host.Children.Add(BuildShareRow(link, service, refresh, current, feedback, retireResult));
    }

    private Grid BuildShareRow(ShareLink link, IShareService service,
        Func<Task> refresh, Func<bool> current, ShareDialogFeedback feedback, Action<ShareLink>? retireResult,
        TextBlock? managerMeta = null)
    {
        var row = TwoColumns();
        row.Padding = new Thickness(0, 6, 0, 6);
        var info = new StackPanel { Spacing = 2, VerticalAlignment = VerticalAlignment.Center };
        if (managerMeta is not null)
        {
            var display = link.DisplayPath.TrimEnd('/');
            var name = new TextBlock
            {
                Text = display.Length == 0 ? "/" : display[(display.LastIndexOf('/') + 1)..],
                FontWeight = Microsoft.UI.Text.FontWeights.SemiBold, TextTrimming = TextTrimming.CharacterEllipsis,
            };
            ToolTipService.SetToolTip(name, link.DisplayPath);
            info.Children.Add(name);
        }
        var path = new TextBlock
        {
            Text = link.DisplayPath, FontSize = 13, TextWrapping = TextWrapping.NoWrap,
            TextTrimming = TextTrimming.CharacterEllipsis, IsTextSelectionEnabled = true,
        };
        ToolTipService.SetToolTip(path, link.DisplayPath);
        if (managerMeta is not null)
        {
            path.Style = SurfaceGeometry.Style("FwCaptionTextStyle");
            path.FontSize = 12;
        }
        info.Children.Add(path);
        info.Children.Add(managerMeta ?? new TextBlock { Text = ShareSummary(link), Style = SurfaceGeometry.Style("FwCaptionTextStyle") });
        row.Children.Add(info);

        var actions = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 4, VerticalAlignment = VerticalAlignment.Center };
        Grid.SetColumn(actions, 1);
        var copy = managerMeta is null ? ShareAction("复制链接", "复制分享链接", "copy")
            : ShareIconAction("copy", "复制分享链接");
        copy.Click += (_, _) => { if (current()) CopyShareText(link.ShareUrl, feedback, "已复制分享链接"); };
        actions.Children.Add(copy);
        if (link.DirectDownloadUrl is { } downloadUrl)
        {
            var download = ShareIconAction("download-simple", "复制下载链接");
            download.Click += (_, _) => { if (current()) CopyShareText(downloadUrl, feedback, "已复制下载链接"); };
            actions.Children.Add(download);
        }

        var identity = (link.Account, link.Hash);
        var delete = ShareIconAction("trash", "删除分享");
        var status = new TextBlock
        {
            Style = SurfaceGeometry.Style("FwCaptionTextStyle"), TextWrapping = TextWrapping.Wrap,
            Visibility = Visibility.Collapsed,
        };
        info.Children.Add(status);
        void ShowDeleteState()
        {
            var tracked = _shareDeletions.TryGetValue(identity, out var submission);
            var blocked = tracked || _shareDeletions.Count >= ShareDeletionRecordLimit;
            var label = !tracked
                ? blocked ? "待核实记录过多，暂不接受新的删除。" : ""
                : submission switch
                {
                    ShareDeletionState.Uncertain => "删除结果待核实，不能重复提交。",
                    ShareDeletionState.Confirmed => "已确认删除，列表尚待刷新。",
                    _ => "正在删除…",
                };
            if (status.Text != label) status.Text = label;
            status.Visibility = blocked ? Visibility.Visible : Visibility.Collapsed;
            if (blocked && delete.IsEnabled && row.XamlRoot is { } root &&
                ReferenceEquals(Microsoft.UI.Xaml.Input.FocusManager.GetFocusedElement(root), delete))
                copy.Focus(FocusState.Keyboard);
            delete.IsEnabled = !blocked;
            AutomationProperties.SetHelpText(delete, status.Text);
            ToolTipService.SetToolTip(delete, blocked ? status.Text : "删除分享后链接立即失效");
        }

        ShowDeleteState();
        void UpdateDeletion()
        {
            if (current()) ShowDeleteState();
        }
        row.Loaded += (_, _) =>
        {
            ShareDeletionChanged -= UpdateDeletion;
            ShareDeletionChanged += UpdateDeletion;
            ShowDeleteState();
        };
        row.Unloaded += (_, _) => ShareDeletionChanged -= UpdateDeletion;
        delete.Click += async (_, _) =>
        {
            if (!current() || !delete.IsEnabled || _session?.Account != link.Account ||
                _shareDeletions.Count >= ShareDeletionRecordLimit ||
                !_shareDeletions.TryAdd(identity, ShareDeletionState.Submitting)) return;
            ShareDeletionChanged?.Invoke();
            try
            {
                ShareWriteResult result;
                try { result = await service.DeleteAsync(link.Account, link.Hash, _lifetime.Token); }
                catch (FilewayException error)
                {
                    if (!ShareDeletionDefinitelyRejected(error.Error.Code))
                        _shareDeletions[identity] = ShareDeletionState.Uncertain;
                    if (current())
                    {
                        if (_shareDeletions[identity] == ShareDeletionState.Uncertain) ShowUnknown();
                        else feedback.Show("分享删除失败", InfoBarSeverity.Error,
                            ShareReadbackMessage(error.Error.Code, "请刷新列表并核对这条分享。"));
                    }
                    return;
                }
                catch (Exception)
                {
                    _shareDeletions[identity] = ShareDeletionState.Uncertain;
                    if (current()) ShowUnknown();
                    return;
                }

                var confirmed = result.Outcome == OperationOutcome.Confirmed;
                _shareDeletions[identity] = confirmed ? ShareDeletionState.Confirmed : ShareDeletionState.Uncertain;
                if (!current()) return;
                if (!confirmed)
                {
                    ShowUnknown();
                    return;
                }

                ShareDeletionChanged?.Invoke();
                retireResult?.Invoke(link);
                feedback.ClearDetail();
                feedback.Show("分享已删除", InfoBarSeverity.Success);
                await refresh();
            }
            finally
            {
                if (_shareDeletions.TryGetValue(identity, out var state) && state == ShareDeletionState.Submitting)
                    _shareDeletions.Remove(identity);
                ShareDeletionChanged?.Invoke();
            }
        };
        void ShowUnknown()
        {
            retireResult?.Invoke(link);
            feedback.Show("删除结果尚未确认", InfoBarSeverity.Warning,
                "请刷新列表核对这条分享。即使它仍显示，本次删除也可能尚未完成。");
        }
        actions.Children.Add(delete);
        row.Children.Add(actions);
        return row;
    }

    // The current share API defines local validation and explicit 401/403
    // as rejection. Transport/protocol failures (including a session change
    // during the call) do not prove whether the remote deletion ran.
    private static bool ShareDeletionDefinitelyRejected(ErrorCode code) =>
        code is ErrorCode.InvalidRequest or ErrorCode.PermissionDenied or ErrorCode.AuthenticationExpired;

    private static string ShareListError(Exception error) => error is FilewayException known
        ? ShareReadbackMessage(known.Error.Code, "请稍后刷新列表。")
        : "服务器返回的分享记录格式不受支持，请刷新列表。";

    private static bool IsShareListError(Exception error)
        => error is FilewayException or System.Text.Json.JsonException or FormatException
            or ArgumentOutOfRangeException or OverflowException;

    private static string ShareReadbackMessage(ErrorCode code, string fallback) => code switch
    {
        ErrorCode.AuthenticationExpired => "登录已失效，请重新连接。",
        ErrorCode.PermissionDenied => "当前账户没有所需权限。",
        ErrorCode.SourceChanged => "连接已更换，请回到当前账户核实。",
        ErrorCode.Timeout => "服务器响应超时，请刷新列表后核对。",
        ErrorCode.Canceled => "操作已取消。",
        ErrorCode.InvalidRequest => "请求无效，请刷新列表后核对。",
        _ => fallback,
    };

    private static Grid ShareDialogLayout(UIElement pinned, UIElement scrollContent, ShareDialogFeedback feedback,
        double minWidth, double maxWidth, double maxHeight)
    {
        var layout = new Grid { MinWidth = minWidth, MaxWidth = maxWidth, MaxHeight = maxHeight, RowSpacing = 8 };
        layout.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        layout.RowDefinitions.Add(new RowDefinition());
        var heading = new StackPanel { Spacing = 8 };
        heading.Children.Add(pinned);
        heading.Children.Add(feedback.Detail);
        layout.Children.Add(heading);
        var scroll = new ScrollViewer
        {
            Content = scrollContent, VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
            HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled,
        };
        Grid.SetRow(scroll, 1);
        layout.Children.Add(scroll);
        Grid.SetRow(feedback.Toast, 1);
        Canvas.SetZIndex(feedback.Toast, 5);
        layout.Children.Add(feedback.Toast);
        return layout;
    }

    private async void ShareResource_Click(object sender, RoutedEventArgs args)
    {
        if (!CanShareSelection || _browserDialog is not null || _shareDialog is not null
            || _files is not IShareService service || _session is not { } session || _directory is not { } directory) return;
        var source = SelectedRows()[0].File.Resource;
        var sourceIdentity = (source.Account, source.WirePath);
        var generation = _generation;
        bool Current() => !_disposed && SameBrowser(session, directory, generation)
            && _session?.Permissions.Share == true && _session?.Permissions.Download == true;
        var closed = false;
        bool DialogCurrent() => !closed && Current();
        using var feedback = new ShareDialogFeedback();

        var sourceTitle = new TextBlock
        {
            Text = source.DisplayName, FontSize = 18, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold,
            TextWrapping = TextWrapping.Wrap, TextTrimming = TextTrimming.CharacterEllipsis, MaxLines = 2,
        };
        ToolTipService.SetToolTip(sourceTitle, source.DisplayPath);
        AutomationProperties.SetHelpText(sourceTitle, source.DisplayPath);
        var pinned = new StackPanel { Spacing = 8 };
        pinned.Children.Add(sourceTitle);
        var createdTitle = new TextBlock
        {
            Text = "分享已创建", FontSize = 14, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold,
        };
        AutomationProperties.SetAutomationId(createdTitle, "ShareCreatedTitle");
        var createdMeta = new TextBlock { Style = SurfaceGeometry.Style("FwCaptionTextStyle") };
        var createdText = new StackPanel { Spacing = 3, VerticalAlignment = VerticalAlignment.Center };
        createdText.Children.Add(createdTitle);
        createdText.Children.Add(createdMeta);
        var copyCreated = ShareAction("复制链接", "复制分享链接", "copy");
        AutomationProperties.SetAutomationId(copyCreated, "ShareCopyCreatedLink");
        var resultRow = TwoColumns(12);
        resultRow.Children.Add(createdText);
        Grid.SetColumn(copyCreated, 1);
        resultRow.Children.Add(copyCreated);
        var resultPanel = new Border
        {
            Style = SurfaceGeometry.Style("FwFormCardStyle"), Child = resultRow,
            Padding = new Thickness(12, 8, 12, 8), Visibility = Visibility.Collapsed,
        };
        pinned.Children.Add(resultPanel);
        ShareLink? created = null;
        copyCreated.Click += (_, _) =>
        {
            if (DialogCurrent() && created is { } link) CopyShareText(link.ShareUrl, feedback, "已复制分享链接");
        };
        void RetireResult(ShareLink link)
        {
            if (created?.Hash != link.Hash) return;
            created = null;
            resultPanel.Visibility = Visibility.Collapsed;
        }

        var permanent = new ToggleSwitch { IsOn = false, OnContent = "永久", OffContent = "限期" };
        AutomationProperties.SetName(permanent, "永久有效");
        AutomationProperties.SetAutomationId(permanent, "SharePermanentSwitch");
        var expiry = new TextBox { Text = "7", Width = 96, MaxLength = 6, Style = SurfaceGeometry.Style("FwTextBoxStyle") };
        AutomationProperties.SetName(expiry, "期限");
        AutomationProperties.SetAutomationId(expiry, "ShareExpiryAmount");
        var unit = new ChoiceBox { Width = 96 };
        AutomationProperties.SetName(unit, "单位");
        AutomationProperties.SetAutomationId(unit, "ShareExpiryUnit");
        foreach (var label in new[] { "天", "小时", "分钟", "秒" }) unit.Items.Add(label);
        unit.SelectedIndex = 0;
        var duration = TwoColumns();
        duration.HorizontalAlignment = HorizontalAlignment.Left;
        duration.Children.Add(expiry);
        Grid.SetColumn(unit, 1);
        duration.Children.Add(unit);
        var password = new PasswordBox { PlaceholderText = "选填", MaxLength = 256 };
        AutomationProperties.SetName(password, "访问密码（可选）");
        AutomationProperties.SetAutomationId(password, "SharePasswordInput");

        var content = new StackPanel { Spacing = 8 };
        content.Children.Add(DialogOrdering.FieldRow("有效期", permanent, 88));
        content.Children.Add(DialogOrdering.FieldRow("期限", new ContentControl
        {
            Content = duration, HorizontalContentAlignment = HorizontalAlignment.Stretch, IsTabStop = false,
        }, 88));
        content.Children.Add(DialogOrdering.FieldRow("访问密码", password, 88));
        content.Children.Add(new TextBlock
        {
            Text = "持有链接者可访问。设置密码后，访问者需输入密码。",
            TextWrapping = TextWrapping.Wrap, Style = SurfaceGeometry.Style("FwCaptionTextStyle"),
        });
        var historyHeading = TwoColumns();
        historyHeading.Children.Add(new TextBlock
        {
            Text = "此项目的分享", FontSize = 14, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold,
            VerticalAlignment = VerticalAlignment.Center,
        });
        var refresh = ShareAction("刷新记录", "刷新分享记录");
        AutomationProperties.SetAutomationId(refresh, "ShareHistoryRefresh");
        var verifyButton = ShareAction("刷新记录", "刷新并核对分享记录");
        feedback.Detail.ActionButton = verifyButton;
        Grid.SetColumn(refresh, 1);
        historyHeading.Children.Add(refresh);
        content.Children.Add(historyHeading);
        var linksHost = new StackPanel { Spacing = 2 };
        var empty = new TextBlock { Text = "尚无分享。", Style = SurfaceGeometry.Style("FwCaptionTextStyle"), Visibility = Visibility.Collapsed };
        content.Children.Add(linksHost);
        content.Children.Add(empty);

        var dialog = new ContentDialog
        {
            Title = "分享链接", Content = ShareDialogLayout(pinned, content, feedback, 360, 480, DialogOrdering.ContentMaxHeight(this, 460)),
            PrimaryButtonText = "创建分享", CloseButtonText = "关闭", DefaultButton = ContentDialogButton.None,
        };
        bool creating = false;
        long revision = 0;
        void SyncForm()
        {
            expiry.IsEnabled = unit.IsEnabled = !permanent.IsOn && !creating;
            permanent.IsEnabled = password.IsEnabled = !creating;
            var valid = permanent.IsOn || int.TryParse(expiry.Text, out var count) && count > 0;
            var pending = _shareCreations.ContainsKey(sourceIdentity);
            dialog.IsPrimaryButtonEnabled = valid && !creating && !pending && DialogCurrent();
            verifyButton.Visibility = pending && !creating ? Visibility.Visible : Visibility.Collapsed;
        }

        async Task RefreshLinks(bool verify = false)
        {
            if (!DialogCurrent()) return;
            var requestRevision = ++revision;
            refresh.IsEnabled = verifyButton.IsEnabled = false;
            try
            {
                IReadOnlyList<ShareLink> links;
                try { links = await service.GetForResourceAsync(source, _lifetime.Token); }
                catch (Exception error) when (IsShareListError(error))
                {
                    if (DialogCurrent() && requestRevision == revision)
                        feedback.Show("分享记录未能加载", InfoBarSeverity.Warning, ShareListError(error));
                    return;
                }
                if (!DialogCurrent() || requestRevision != revision) return;
                RenderShareLinks(linksHost, empty, links, service, () => RefreshLinks(), DialogCurrent, feedback, RetireResult);
                if (verify)
                {
                    feedback.ClearDetail();
                    if (_shareCreations.TryGetValue(sourceIdentity, out var state))
                    {
                        if (state == ShareCreationState.Uncertain)
                        {
                            _shareCreations.Remove(sourceIdentity);
                            feedback.Show("记录已刷新，请核对现有链接", InfoBarSeverity.Success);
                        }
                        else feedback.Show("上一轮仍在提交", InfoBarSeverity.Informational, "请稍后刷新记录。");
                    }
                    SyncForm();
                }
            }
            finally
            {
                if (DialogCurrent() && requestRevision == revision) refresh.IsEnabled = verifyButton.IsEnabled = true;
            }
        }

        refresh.Click += async (_, _) => await RefreshLinks(verify: true);
        verifyButton.Click += async (_, _) => await RefreshLinks(verify: true);
        permanent.Toggled += (_, _) => SyncForm();
        expiry.TextChanged += (_, _) => SyncForm();
        dialog.Opened += (_, _) =>
        {
            SyncForm();
            if (_shareCreations.TryGetValue(sourceIdentity, out var state))
                feedback.Show(state == ShareCreationState.Uncertain ? "创建结果尚未确认" : "上一轮仍在提交",
                    InfoBarSeverity.Warning, "请刷新记录并核对现有链接。");
            _ = RefreshLinks();
        };
        dialog.Closed += (_, _) => closed = true;
        dialog.PrimaryButtonClick += async (_, click) =>
        {
            click.Cancel = true;
            if (!DialogCurrent() || creating || _shareCreations.ContainsKey(sourceIdentity)) return;
            int? count = null;
            if (!permanent.IsOn)
            {
                if (!int.TryParse(expiry.Text, out var parsed) || parsed <= 0) return;
                count = parsed;
            }
            creating = true;
            _shareCreations.Add(sourceIdentity, ShareCreationState.Submitting);
            created = null;
            resultPanel.Visibility = Visibility.Collapsed;
            feedback.ClearDetail();
            SyncForm();
            var request = new ShareCreationRequest(count, ShareUnits[Math.Max(0, unit.SelectedIndex)], password.Password.Length == 0 ? null : password.Password);
            try
            {
                var result = await service.CreateAsync(source, request, _lifetime.Token);
                var uncertain = result.Outcome == OperationOutcome.OutcomeUnknown;
                if (uncertain) _shareCreations[sourceIdentity] = ShareCreationState.Uncertain;
                if (!DialogCurrent()) return;
                if (result.Outcome == OperationOutcome.Confirmed)
                {
                    password.Password = "";
                    if (result.Link is { } link)
                    {
                        created = link;
                        createdMeta.Text = ShareSummary(link);
                        resultPanel.Visibility = Visibility.Visible;
                    }
                    else feedback.Show("分享已创建", InfoBarSeverity.Informational, "请在分享记录中查看链接。");
                    await RefreshLinks();
                }
                else
                {
                    feedback.Show(uncertain ? "创建结果尚未确认" : "分享未能创建", InfoBarSeverity.Warning,
                        result.Error?.Message ?? "请刷新记录并核对现有链接。");
                }
            }
            catch (FilewayException ex)
            {
                var uncertain = ex.Error.Code == ErrorCode.OutcomeUnknown;
                if (uncertain) _shareCreations[sourceIdentity] = ShareCreationState.Uncertain;
                if (!DialogCurrent()) return;
                feedback.Show(uncertain ? "创建结果尚未确认" : "分享未能创建", InfoBarSeverity.Error, ex.Error.Message);
            }
            finally
            {
                creating = false;
                if (_shareCreations.TryGetValue(sourceIdentity, out var state) && state == ShareCreationState.Submitting)
                    _shareCreations.Remove(sourceIdentity);
                if (DialogCurrent()) SyncForm();
            }
        };
        _shareDialog = dialog;
        _shareCurrentSource = Current;
        try { await ShowBrowserDialogAsync(dialog); }
        finally
        {
            closed = true;
            if (ReferenceEquals(_shareDialog, dialog)) { _shareDialog = null; _shareCurrentSource = null; }
        }
    }

    private async void ShareManager_Click(object sender, RoutedEventArgs args)
    {
        if (_browserDialog is not null || _shareDialog is not null || _files is not IShareService service || _session is not { } session) return;
        if (!session.Permissions.Share || !session.Permissions.Download)
        {
            SetNotice("没有分享权限", "当前账户需要分享与下载权限。", InfoBarSeverity.Warning);
            return;
        }
        var closed = false;
        bool Current() => !_disposed && _session is { } current && current.Id == session.Id &&
            current.Account == session.Account && current.Permissions.Share && current.Permissions.Download &&
            current.Permissions.Admin == session.Permissions.Admin;
        bool DialogCurrent() => !closed && Current();
        using var feedback = new ShareDialogFeedback();
        var scope = session.Permissions.Admin ? "服务器全部分享" : "当前账户创建的分享";
        const string deleteHint = "删除会使链接立即失效。";
        var summary = new TextBlock
        {
            Text = $"{scope} · {deleteHint}",
            TextWrapping = TextWrapping.Wrap, Style = SurfaceGeometry.Style("FwCaptionTextStyle"),
        };
        var search = new TextBox { PlaceholderText = "搜索名称或路径", Style = SurfaceGeometry.Style("FwTextBoxStyle") };
        AutomationProperties.SetAutomationId(search, "ShareManagerSearch");
        AutomationProperties.SetName(search, "按名称或路径搜索分享");
        var clear = ShareAction("清除筛选", "清除搜索和全部筛选");
        AutomationProperties.SetAutomationId(clear, "ShareManagerClear");
        ToolTipService.SetToolTip(clear, "清除搜索和全部筛选");
        var searchLine = TwoColumns();
        searchLine.Children.Add(search);
        Grid.SetColumn(clear, 1);
        searchLine.Children.Add(clear);
        var validity = new ChoiceBox { HorizontalAlignment = HorizontalAlignment.Stretch };
        var protection = new ChoiceBox { HorizontalAlignment = HorizontalAlignment.Stretch };
        foreach (var label in new[] { "全部有效期", "有效", "7 天内到期", "已过期", "永久有效" }) validity.Items.Add(label);
        foreach (var label in new[] { "全部访问方式", "需要密码", "无密码" }) protection.Items.Add(label);
        validity.SelectedIndex = protection.SelectedIndex = 0;
        AutomationProperties.SetName(validity, "按有效期筛选分享");
        AutomationProperties.SetName(protection, "按访问密码筛选分享");
        AutomationProperties.SetAutomationId(validity, "ShareManagerExpiry");
        AutomationProperties.SetAutomationId(protection, "ShareManagerProtection");
        var filterLine = TwoColumns();
        filterLine.ColumnDefinitions[1].Width = new GridLength(1, GridUnitType.Star);
        filterLine.Children.Add(validity);
        Grid.SetColumn(protection, 1);
        filterLine.Children.Add(protection);
        var content = new StackPanel { Spacing = 2 };
        var progressLabel = new TextBlock
        {
            Style = SurfaceGeometry.Style("FwCaptionTextStyle"), TextWrapping = TextWrapping.Wrap,
            Margin = new Thickness(0, 4, 0, 6), Visibility = Visibility.Collapsed,
        };
        AutomationProperties.SetLiveSetting(progressLabel, Microsoft.UI.Xaml.Automation.Peers.AutomationLiveSetting.Polite);
        AutomationProperties.SetAutomationId(progressLabel, "ShareManagerReadStatus");
        var header = new StackPanel { Spacing = 6 };
        header.Children.Add(searchLine);
        header.Children.Add(filterLine);
        header.Children.Add(summary);
        header.Children.Add(progressLabel);
        var empty = new TextBlock
        {
            Style = SurfaceGeometry.Style("FwCaptionTextStyle"), Visibility = Visibility.Collapsed,
            TextAlignment = TextAlignment.Center, Margin = new Thickness(8, 16, 8, 16),
        };
        var linksHost = new StackPanel { Spacing = 2 };
        content.Children.Add(linksHost);
        content.Children.Add(empty);
        var dialog = new ContentDialog
        {
            Title = "分享管理", Content = ShareDialogLayout(header, content, feedback, 320, 560, DialogOrdering.ContentMaxHeight(this, 560)),
            PrimaryButtonText = "刷新", CloseButtonText = "关闭", DefaultButton = ContentDialogButton.None,
        };
        bool hasSnapshot = false;
        bool fresh = false;
        var rows = new List<(ShareLink Link, Grid Row, TextBlock Meta)>();
        var expiryTimer = new DispatcherTimer();
        void ApplyFilters()
        {
            expiryTimer.Stop();
            if (!DialogCurrent()) return;
            var term = search.Text.Trim();
            clear.IsEnabled = search.Text.Length > 0 || validity.SelectedIndex > 0 || protection.SelectedIndex > 0;
            if (!hasSnapshot) return;
            var now = DateTimeOffset.UtcNow;
            var soon = now.AddDays(7);
            DateTimeOffset? nextChange = null;
            var count = 0;
            foreach (var (link, row, meta) in rows)
            {
                var expired = link.ExpiresAt <= now;
                var expiring = !expired && link.ExpiresAt <= soon;
                if (!expired && link.ExpiresAt is { } expiry)
                {
                    var change = expiring ? expiry : expiry.AddDays(-7);
                    if (nextChange is null || change < nextChange) nextChange = change;
                }
                var matches = link.DisplayPath.Contains(term, StringComparison.OrdinalIgnoreCase)
                    && (protection.SelectedIndex switch { 1 => link.HasPassword, 2 => !link.HasPassword, _ => true })
                    && (validity.SelectedIndex switch
                    {
                        1 => !expired, 2 => expiring, 3 => expired, 4 => link.IsPermanent, _ => true,
                    });
                row.Visibility = matches ? Visibility.Visible : Visibility.Collapsed;
                if (!matches) continue;
                count++;
                var label = ShareSummary(link, expired ? "已过期" : expiring ? "即将到期" : "到期");
                if (meta.Text != label) meta.Text = label;
            }
            summary.Text = $"{scope} · {count} / {rows.Count} 条" + (fresh ? "" : "（上次读取）") + " · " + deleteHint;
            empty.Text = rows.Count == 0 ? "尚无分享链接。" : "没有匹配的分享，请修改搜索条件或清除筛选。";
            empty.Visibility = fresh && count == 0 ? Visibility.Visible : Visibility.Collapsed;
            if (nextChange is { } boundary)
            {
                expiryTimer.Interval = TimeSpan.FromSeconds(Math.Clamp((boundary - now).TotalSeconds, 1, 3600));
                expiryTimer.Start();
            }
        }
        expiryTimer.Tick += (_, _) => ApplyFilters();
        clear.IsEnabled = false;
        search.TextChanged += (_, _) => ApplyFilters();
        validity.SelectionChanged += (_, _) => ApplyFilters();
        protection.SelectionChanged += (_, _) => ApplyFilters();
        clear.Click += (_, _) =>
        {
            search.Focus(FocusState.Programmatic);
            search.Text = "";
            validity.SelectedIndex = protection.SelectedIndex = 0;
        };
        long revision = 0;
        void SetListProgress(bool active)
        {
            var label = !active ? "" : hasSnapshot ? "正在刷新分享…" : "正在读取分享…";
            progressLabel.Visibility = active ? Visibility.Visible : Visibility.Collapsed;
            if (progressLabel.Text == label) return;
            progressLabel.Text = label;
            if (active)
                Microsoft.UI.Xaml.Automation.Peers.FrameworkElementAutomationPeer.CreatePeerForElement(progressLabel)?
                    .RaiseAutomationEvent(Microsoft.UI.Xaml.Automation.Peers.AutomationEvents.LiveRegionChanged);
        }
        async Task RefreshLinks()
        {
            if (!DialogCurrent()) return;
            var requestRevision = ++revision;
            dialog.IsPrimaryButtonEnabled = false;
            // Keep usable previous rows. An old zero-result message is not a
            // current result when the read is in progress or has failed.
            fresh = false;
            ApplyFilters();
            feedback.ClearDetail();
            SetListProgress(true);
            try
            {
                IReadOnlyList<ShareLink> links;
                try { links = await service.ListAsync(session.Account, _lifetime.Token); }
                catch (Exception error) when (IsShareListError(error))
                {
                    if (DialogCurrent() && requestRevision == revision)
                        feedback.Show("分享列表未能加载", InfoBarSeverity.Warning, ShareListError(error));
                    return;
                }
                if (!DialogCurrent() || requestRevision != revision) return;
                // The account-wide list may retire records with an explicit
                // successful write receipt. It never resolves unknown writes.
                PruneConfirmedShareDeletions(session.Account, links);
                feedback.ClearDetail();
                rows.Clear();
                linksHost.Children.Clear();
                foreach (var link in links)
                {
                    var meta = new TextBlock { Style = SurfaceGeometry.Style("FwCaptionTextStyle") };
                    var row = BuildShareRow(link, service, RefreshLinks, DialogCurrent, feedback, null, meta);
                    rows.Add((link, row, meta));
                    linksHost.Children.Add(row);
                }
                hasSnapshot = true;
                fresh = true;
                ApplyFilters();
            }
            finally
            {
                if (DialogCurrent() && requestRevision == revision)
                {
                    SetListProgress(false);
                    dialog.IsPrimaryButtonEnabled = true;
                }
            }
        }
        dialog.Opened += (_, _) => _ = RefreshLinks();
        dialog.Closed += (_, _) =>
        {
            closed = true;
            expiryTimer.Stop();
            SetListProgress(false);
        };
        dialog.PrimaryButtonClick += async (_, click) => { click.Cancel = true; await RefreshLinks(); };
        _shareDialog = dialog;
        _shareCurrentSource = Current;
        try { await ShowBrowserDialogAsync(dialog); }
        finally
        {
            closed = true;
            expiryTimer.Stop();
            if (ReferenceEquals(_shareDialog, dialog)) { _shareDialog = null; _shareCurrentSource = null; }
        }
    }

    private sealed class ShareDialogFeedback : IDisposable
    {
        internal InfoBar Detail { get; } = new() { IsOpen = false, IsClosable = false, Visibility = Visibility.Collapsed };
        internal InfoBar Toast { get; } = new()
        {
            IsOpen = false, IsClosable = true, MaxWidth = 360,
            HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Top,
            Margin = new Thickness(8, 8, 8, 0),
        };

        internal ShareDialogFeedback()
        {
            AutomationProperties.SetAutomationId(Detail, "ShareDialogStatus");
            FloatingNotice.Attach(Detail, automatic: false);
            FloatingNotice.Attach(Toast, automatic: false);
        }

        internal void Show(string title, InfoBarSeverity severity, string? message = null)
        {
            if (severity == InfoBarSeverity.Success && message is null)
            {
                Toast.Severity = severity;
                Toast.Title = title;
                FloatingNotice.Show(Toast, title, repeat: true, compact: true);
                return;
            }
            Toast.IsOpen = false;
            Detail.Severity = severity;
            Detail.Title = title;
            Detail.Message = message ?? "";
            Detail.Visibility = Visibility.Visible;
            Detail.IsOpen = true;
        }

        internal void ClearDetail()
        {
            Detail.IsOpen = false;
            Detail.Visibility = Visibility.Collapsed;
        }

        public void Dispose()
        {
            FloatingNotice.Detach(Detail);
            FloatingNotice.Detach(Toast);
        }
    }
}
