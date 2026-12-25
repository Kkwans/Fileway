using System.Collections.ObjectModel;
using System.Globalization;
using Fileway.Core.Contracts;
using Microsoft.UI.Dispatching;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Windows.ApplicationModel.DataTransfer;
using Windows.System;

namespace Fileway.App.Controls.Server;

public sealed record LocalServerConnectRequest(string Endpoint, string? Username, string? Password);

/// <summary>Deployment, lifecycle, boot settings and log inspection for the managed local server.</summary>
public sealed partial class LocalServerControl : UserControl, IDisposable
{
    internal FwPageHeader CaptionHeader => ServerHeader;
    private const double NarrowDetailsWidth = 900;
    private static readonly string MaskedSecret = new('•', 16);

    private readonly Debounce _queryDebounce = new(TimeSpan.FromMilliseconds(260));
    private readonly DispatcherTimer _followTimer = new() { Interval = TimeSpan.FromSeconds(2) };
    private readonly CancellationTokenSource _lifetime = new();
    private readonly ObservableCollection<LogRow> _logRows = [];

    private ILocalServerManagementService? _service;
    private nint _ownerHwnd;
    private LocalServerStatus? _status;
    private LocalServerCredential? _credential;
    private List<DetectedRow>? _detectionRows;
    private string? _revealedSecret;
    private bool _errorsOnly;
    private bool _loading;
    private bool _attached;
    private bool _newestArrived;
    private bool _hasLocalLogs;
    private bool _editDirty;
    private bool _renderingDeployment;
    private bool _disposed;
    private int _logRequest;
    private int _section = -1;
    private ContentDialog? _scopeConfirmation;
    private LocalServerDefaults? _deploymentDefaults;

    public event EventHandler? CloseRequested;
    public event EventHandler<LocalServerConnectRequest>? ConnectRequested;
    public event Action<string, InfoBarSeverity>? NoticeRequested;

    public LocalServerControl()
    {
        InitializeComponent();
        ServerHeader.BodyHost = CaptionHost;
        PortBox.TextChanged += (_, _) =>
        {
            if (_renderingDeployment) return;
            MarkDeploymentEdited();
            if (_status is { } current)
                RenderDeployment(current, current.Deployment is not null, IsBlockedByOtherServer(current, LocalServerPort()));
        };
        AccountBox.TextChanged += (_, _) => MarkDeploymentEdited();
        SecretBox.PasswordChanged += (_, _) => MarkDeploymentEdited();
        RootBox.TextChanged += (_, _) => MarkDeploymentEdited();
        LanCheck.Checked += (_, _) => MarkDeploymentEdited();
        LanCheck.Unchecked += (_, _) => MarkDeploymentEdited();
        _followTimer.Tick += async (_, _) =>
        {
            // Status ticks are de-duplicated in the service, so the uptime line is refreshed here instead.
            if (_status is not null) StatusDetail.Text = DetailFor(_status);
            if (_section == 2 && FollowCheck.IsChecked == true) await ReloadLogsAsync();
        };
        Unloaded += (_, _) => Dispose();
    }

    public void Dispose()
    {
        if (_disposed) return;
        _disposed = true;
        _followTimer.Stop();
        _queryDebounce.Cancel();
        SuspendView();
        _lifetime.Cancel();
        _lifetime.Dispose();
    }

    public void SetContext(ILocalServerManagementService service, nint ownerHwnd)
    {
        _service = service;
        _ownerHwnd = ownerHwnd;
        PrefillDeployment(service.GetDefaults());
    }

    /// <summary>Attaches to background status changes and repaints the page.</summary>
    public async Task ShowAsync()
    {
        if (_service is null) return;
        if (!_attached)
        {
            _service.StatusChanged += Status_Changed;
            _attached = true;
        }
        ArrangeDetails(ActualWidth);
        await RefreshAsync();
        if (_attached) _followTimer.Start();
    }

    public void SuspendView()
    {
        _scopeConfirmation?.Hide();
        _logRequest++;
        _revealedSecret = null;
        SecretValue.Text = MaskedSecret;
        SecretBox.PasswordRevealMode = PasswordRevealMode.Hidden;
        ToolTipService.SetToolTip(RevealStoredButton, "显示密码");
        ToolTipService.SetToolTip(RevealSecretButton, "显示密码");
        _followTimer.Stop();
        if (_attached && _service is not null)
        {
            _service.StatusChanged -= Status_Changed;
            _attached = false;
        }
    }

    /// <summary>Where “返回” leads differs before and after a session exists; the label must not lie.</summary>
    public void SetReturnContext(bool fileBrowserAvailable)
    {
        string label = fileBrowserAvailable ? "返回文件" : "返回连接";
        CloseButton.Content = label;
        ToolTipService.SetToolTip(CloseButton, "离开本地服务端，" + label);
        AutomationProperties.SetName(CloseButton, "离开本地服务端，" + label);
    }

    private void Panel_SizeChanged(object sender, SizeChangedEventArgs e) => ArrangeDetails(e.NewSize.Width);

    /// <summary>The account card drops below the build card instead of squeezing both columns.</summary>
    private void ArrangeDetails(double width)
    {
        if (width <= 0) return;
        bool narrow = width < NarrowDetailsWidth;
        bool compact = width < 660;
        Grid.SetRow(MountChoices, compact ? 1 : 0);
        Grid.SetColumn(MountChoices, compact ? 0 : 1);
        Grid.SetColumnSpan(AccessChoices, compact ? 2 : 1);
        Grid.SetColumnSpan(MountChoices, compact ? 2 : 1);
        Grid.SetRow(DeployActions, compact ? 1 : 0);
        Grid.SetColumn(DeployActions, compact ? 0 : 1);
        Grid.SetColumnSpan(ScopeSummary, compact ? 2 : 1);
        Grid.SetColumnSpan(DeployActions, compact ? 2 : 1);
        Grid.SetRow(StatusActions, compact ? 1 : 0);
        Grid.SetColumn(StatusActions, compact ? 0 : 2);
        Grid.SetColumnSpan(StatusActions, compact ? 3 : 1);
        Grid.SetColumnSpan(StatusCopy, compact ? 2 : 1);
        Grid.SetRow(LogFilters, narrow ? 1 : 0);
        Grid.SetColumn(LogFilters, narrow ? 0 : 3);
        Grid.SetColumnSpan(LogFilters, narrow ? 4 : 1);
        LogSummary.Visibility = compact ? Visibility.Collapsed : Visibility.Visible;
        Grid.SetColumn(StartupCard, narrow ? 0 : 1);
        Grid.SetRow(StartupCard, narrow ? 1 : 0);
        Grid.SetColumnSpan(StartupCard, narrow ? 2 : 1);
        Grid.SetColumnSpan(BuildCard, narrow ? 2 : 1);
        DetailSecondColumn.Width = narrow ? new GridLength(0) : new GridLength(1, GridUnitType.Star);
        ScopeChoices.RowSpacing = compact ? 14 : 0;
        DeployFooterGrid.RowSpacing = compact ? 10 : 0;
        StatusCardGrid.RowSpacing = compact ? 10 : 0;
        LogToolbar.RowSpacing = narrow ? 8 : 0;
        DetailGrid.RowSpacing = narrow ? 12 : 0;
    }

    private void Status_Changed(object? sender, LocalServerStatus status) =>
        DispatcherQueue.TryEnqueue(async () => { if (_attached && !_disposed) await RenderAsync(status); });

    private async void Section_Click(object sender, RoutedEventArgs e)
    {
        _section = ReferenceEquals(sender, OverviewTab) ? 0 : ReferenceEquals(sender, SharingTab) ? 1 : 2;
        RenderSections();
        if (_section == 2) await ReloadLogsAsync();
    }

    private void RenderSections()
    {
        bool deployed = _status?.Deployment is not null;
        if (_section < 0 || !deployed && _section == 0) _section = deployed ? 0 : 1;
        OverviewTab.IsEnabled = deployed;
        OverviewTab.IsChecked = _section == 0;
        SharingTab.IsChecked = _section == 1;
        LogsTab.IsChecked = _section == 2;
        DeployCard.Visibility = _section == 1 ? Visibility.Visible : Visibility.Collapsed;
        DetailGrid.Visibility = _section == 0 && deployed ? Visibility.Visible : Visibility.Collapsed;
        LogsCard.Visibility = _section == 2 ? Visibility.Visible : Visibility.Collapsed;
        DetectionCard.Visibility = (_section == 0 || !deployed) && _detectionRows?.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
        if (_section != 0) { _revealedSecret = null; SecretValue.Text = MaskedSecret; }
        if (_section != 1) SecretBox.PasswordRevealMode = PasswordRevealMode.Hidden;
    }

    private void PrefillDeployment(LocalServerDefaults defaults)
    {
        _deploymentDefaults = defaults;
        _renderingDeployment = true;
        try
        {
            PortBox.Text = defaults.Port.ToString(CultureInfo.InvariantCulture);
            LoopbackOption.IsChecked = true;
            AllDrivesOption.IsChecked = defaults.MountsWholeComputer;
            RestrictRootCheck.IsChecked = !defaults.MountsWholeComputer;
            RestrictRootRow.Visibility = defaults.MountsWholeComputer ? Visibility.Collapsed : Visibility.Visible;
            RootBox.Text = defaults.FilesRoot;
            AccountBox.Text = defaults.Username;
            SecretBox.Password = defaults.Password;
        }
        finally { _renderingDeployment = false; }
        _editDirty = false;
        UpdateScopeSummary();
    }

    private void MarkDeploymentEdited()
    {
        if (_renderingDeployment) return;
        UpdateScopeSummary();
        bool restricted = RestrictRootCheck.IsChecked == true;
        bool lan = LanCheck.IsChecked == true;
        if (_status?.Deployment is { } deployed)
        {
            _editDirty = LocalServerPort() != deployed.Port ||
                !string.Equals(AccountBox.Text.Trim(), deployed.AdminUsername, StringComparison.Ordinal) ||
                SecretBox.Password.Length != 0 || lan != (deployed.Address == "0.0.0.0") ||
                restricted == deployed.MountsWholeComputer ||
                (restricted && !string.Equals(RootBox.Text.Trim(), deployed.FilesRoot, StringComparison.OrdinalIgnoreCase));
            return;
        }
        if (_deploymentDefaults is { } defaults)
        {
            _editDirty = LocalServerPort() != defaults.Port ||
                !string.Equals(AccountBox.Text.Trim(), defaults.Username, StringComparison.Ordinal) ||
                !string.Equals(SecretBox.Password, defaults.Password, StringComparison.Ordinal) ||
                lan || restricted == defaults.MountsWholeComputer ||
                (restricted && !string.Equals(RootBox.Text.Trim(), defaults.FilesRoot, StringComparison.OrdinalIgnoreCase));
        }
    }

    /// <summary>The path row only asks for input once the default “whole computer” mount is turned off.</summary>
    private void RestrictRoot_Changed(object sender, RoutedEventArgs e)
    {
        MarkDeploymentEdited();
        bool restrict = RestrictRootCheck.IsChecked == true;
        RestrictRootRow.Visibility = restrict ? Visibility.Visible : Visibility.Collapsed;
        if (restrict && !_renderingDeployment) _ = RootBox.Focus(FocusState.Programmatic);
    }

    private async Task RefreshAsync()
    {
        if (_service is null) return;
        SetBusy(true);
        try
        {
            await RenderAsync(await _service.ReadStatusAsync(_lifetime.Token));
        }
        catch (Exception error) when (error is FilewayException or OperationCanceledException)
        {
            if (error is FilewayException failure) ShowNotice(failure.Error.Message, InfoBarSeverity.Warning);
        }
        finally { SetBusy(false); }
    }

    private async Task RenderAsync(LocalServerStatus status)
    {
        if (_disposed || !_attached) return;
        if (_status?.Deployment != status.Deployment) { _credential = null; _revealedSecret = null; }
        _status = status;
        bool deployed = status.State != LocalServerState.NotDeployed;
        bool busy = status.State is LocalServerState.Starting or LocalServerState.Stopping || _loading;
        bool running = status.State == LocalServerState.Running;
        bool blocked = status.State != LocalServerState.Running &&
            (status.State == LocalServerState.OccupiedByOther ||
             IsBlockedByOtherServer(status, status.Deployment?.Port ?? LocalServerPort()));

        RenderDetection(status);
        StatusCard.Visibility = deployed ? Visibility.Visible : Visibility.Collapsed;
        DetailGrid.Visibility = deployed ? Visibility.Visible : Visibility.Collapsed;
        if (deployed && !_editDirty && status.Deployment is { } edit)
        {
            _renderingDeployment = true;
            try
            {
                PortBox.Text = edit.Port.ToString(CultureInfo.InvariantCulture);
                AccountBox.Text = edit.AdminUsername;
                SecretBox.Password = string.Empty;
                LanCheck.IsChecked = edit.Address == "0.0.0.0";
                LoopbackOption.IsChecked = edit.Address != "0.0.0.0";
                AllDrivesOption.IsChecked = edit.MountsWholeComputer;
                RestrictRootCheck.IsChecked = !edit.MountsWholeComputer;
                RestrictRootRow.Visibility = edit.MountsWholeComputer ? Visibility.Collapsed : Visibility.Visible;
                RootBox.Text = edit.MountsWholeComputer ? _service?.GetDefaults().FilesRoot ?? string.Empty : edit.FilesRoot;
            }
            finally { _renderingDeployment = false; }
        }
        RenderDeployment(status, status.Deployment is not null, IsBlockedByOtherServer(status, LocalServerPort()));
        ArrangeDetails(ActualWidth);

        StatusIcon.IconName = status.State switch
        {
            LocalServerState.Running => "activity",
            LocalServerState.Starting or LocalServerState.Stopping => "clock",
            LocalServerState.Failed or LocalServerState.ComponentMissing or LocalServerState.OccupiedByOther => "alert-triangle",
            _ => "server",
        };
        StatusTitle.Text = TitleFor(status.State);
        StatusDetail.Text = DetailFor(status);

        PrimaryButton.IsEnabled = deployed && !busy && !blocked;
        PrimaryButton.Content = blocked ? "端口已被占用" : PrimaryLabelFor(status.State);
        AutomationProperties.SetName(PrimaryButton, blocked
            ? "本地服务端端口已被其他程序占用"
            : AutomationFor(status.State));
        StopButton.IsEnabled = !_loading && status.State is (LocalServerState.Running or LocalServerState.Starting);
        StopButton.Content = status.State == LocalServerState.Stopping ? "正在停止…" : "停止服务";
        OpenWebButton.IsEnabled = running && !busy;

        AutoStartCheck.IsChecked = status.AutoStartEnabled;
        AutoRestartCheck.IsChecked = status.AutoRestartEnabled;
        AutoStartCheck.IsEnabled = deployed && !busy;
        AutoRestartCheck.IsEnabled = deployed && !busy;
        AutoRestartNote.Visibility = status.AutoRestartEnabled || status.RestartAttempts > 0 ? Visibility.Visible : Visibility.Collapsed;
        AutoRestartNote.Text = status.RestartAttempts > 0
            ? $"本轮已自动重启 {status.RestartAttempts} 次。连续失败 5 次后暂停。"
            : "仅在栖卷运行时生效，连续失败 5 次后暂停。";

        ErrorCard.Visibility = status.LastError is null ? Visibility.Collapsed : Visibility.Visible;
        if (status.LastError is not null) ErrorText.Text = status.LastError.Message;
        RenderFacts(status);
        RenderSections();
        if (_section == 2) await ReloadLogsAsync();
        await LoadCredentialAsync(status);
    }

    private void RenderDeployment(LocalServerStatus status, bool deployed, bool blocked)
    {
        DeployTitle.Text = deployed ? "访问与共享" : "部署本地服务端";
        DeployButton.Content = deployed ? "保存并重启" : "部署并启动";
        AutomationProperties.SetName(DeployButton, deployed ? "保存部署设置并重启本地服务端" : "部署并启动本地服务端");
        ToolTipService.SetToolTip(DeployButton, deployed ? "保存设置并重启本地服务端" : "使用独立数据库和管理员账号部署");
        DeploymentBlockReason.Text = "所选端口已被其他服务端占用，请更换端口或停止占用它的服务。";
        DeploymentBlockReason.Visibility = blocked ? Visibility.Visible : Visibility.Collapsed;
        DeploymentForm.Visibility = Visibility.Visible;
        UpdateScopeSummary();
        DeployButton.IsEnabled = CanDeploy(status);
        DiscardButton.IsEnabled = !_loading;
    }

    private int LocalServerPort() =>
        int.TryParse(PortBox.Text.Trim(), NumberStyles.None, CultureInfo.InvariantCulture, out int port) ? port : 0;

    private static bool IsBlockedByOtherServer(LocalServerStatus status, int port) =>
        status.Detected.Any(instance => instance.Port == port && !instance.ManagedByThisClient &&
            instance.ProcessId != status.ProcessId);

    private bool CanDeploy(LocalServerStatus? status) =>
        status is not null && !_loading &&
        status.State is not (LocalServerState.Starting or LocalServerState.Stopping) &&
        !IsBlockedByOtherServer(status, LocalServerPort());

    private void RenderDetection(LocalServerStatus status)
    {
        var rows = new List<DetectedRow>();
        foreach (LocalServerInstance instance in status.Detected)
        {
            bool ours = instance.ManagedByThisClient;
            rows.Add(new DetectedRow(
                instance.Port,
                instance.Endpoint,
                instance.Endpoint +
                    "    PID " + instance.ProcessId.ToString(CultureInfo.InvariantCulture) +
                    "    " + instance.ProcessName,
                ours ? "由此客户端管理" : "不由此客户端管理",
                instance.ServingWebUi ? Visibility.Visible : Visibility.Collapsed,
                ours && status.State == LocalServerState.Running ? Visibility.Collapsed : Visibility.Visible));
        }
        // Reassigning the item source on every supervision tick is what made the card blink.
        if (_detectionRows is null || !_detectionRows.SequenceEqual(rows))
        {
            _detectionRows = rows;
            DetectionList.ItemsSource = rows;
            DetectionCard.Visibility = rows.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
        }
    }

    private sealed record DetectedRow(int Port, string Endpoint, string Summary, string Note, Visibility WebVisibility, Visibility ConnectVisibility);

    private async void OpenWeb_Click(object sender, RoutedEventArgs e)
    {
        if (_service is null) return;
        int port = sender is Button { DataContext: DetectedRow row } ? row.Port
            : sender is Button { CommandParameter: int commandPort } ? commandPort
            : _status?.Deployment?.Port ?? 0;
        if (port <= 0) return;
        if (!await _service.OpenWebUiAsync(port, _lifetime.Token))
            ShowNotice("浏览器没有打开该地址，请确认服务端已启用 Web 界面。", InfoBarSeverity.Warning);
    }

    /// <summary>A foreign instance carries no local credential, so only the address is handed to the form.</summary>
    private void ConnectDetected_Click(object sender, RoutedEventArgs e)
    {
        if (_status is null || sender is not Button { DataContext: DetectedRow row }) return;
        ConnectRequested?.Invoke(this, new LocalServerConnectRequest(row.Endpoint, null, null));
    }

    private void RenderFacts(LocalServerStatus status)
    {
        LocalServerDeployment? deployment = status.Deployment;
        AddressValue.Text = status.Endpoint ?? string.Empty;
        FilesValue.Text = deployment?.MountsWholeComputer == true ? "整台电脑的所有盘符" : deployment?.FilesRoot ?? "—";
        DataValue.Text = deployment?.DataDirectory ?? "—";
        LogsValue.Text = deployment?.LogDirectory ?? "—";
        VersionValue.Text = status.ServerVersion is null ? "回执缺失" : "Fileway-" + status.ServerVersion;
        AccountValue.Text = deployment?.AdminUsername ?? "—";
        SecretValue.Text = _revealedSecret ?? MaskedSecret;
        ToolTipService.SetToolTip(FilesValue, FilesValue.Text);
        ToolTipService.SetToolTip(DataValue, DataValue.Text);
        ToolTipService.SetToolTip(LogsValue, LogsValue.Text);
        ToolTipService.SetToolTip(AddressValue, AddressValue.Text);
    }

    private async Task LoadCredentialAsync(LocalServerStatus status)
    {
        if (_service is null || status.State == LocalServerState.NotDeployed)
        {
            _credential = null;
            SetDeployNotes(string.Empty, string.Empty);
            return;
        }
        string credentialText = string.Empty;
        try
        {
            var credential = await _service.ReadCredentialAsync(_lifetime.Token);
            if (!_attached || !ReferenceEquals(status, _status)) return;
            _credential = credential;
            RenderFacts(status);
            if (status.State == LocalServerState.Running)
            {
                var state = await _service.CheckCredentialAsync(_lifetime.Token);
                credentialText = state switch
                {
                    LocalServerCredentialState.Valid => "本机保存的管理员凭据仍可登录。",
                    LocalServerCredentialState.Stale => "服务端已拒绝本机保存的凭据：账号或密码曾在别处修改，请在此更新。",
                    _ => "暂时无法核对凭据（服务端未就绪或结果未知）。",
                };
                var lan = await _service.GetLanEndpointsAsync(_lifetime.Token);
                if (!_attached || !ReferenceEquals(status, _status)) return;
                string lanText = lan.Count > 0
                    ? "局域网地址：" + string.Join("  ", lan)
                    : status.Deployment?.Address == "0.0.0.0"
                        ? "局域网访问已开启，但未发现私有网段地址。"
                        : "仅本机访问；如需内网设备连接，请开启局域网访问。";
                SetDeployNotes(credentialText, lanText);
            }
            else
            {
                SetDeployNotes(string.Empty, string.Empty);
            }
        }
        catch (Exception error) when (error is FilewayException or OperationCanceledException)
        {
            _credential = null;
            SetDeployNotes(credentialText, string.Empty);
        }
    }

    private void SetDeployNotes(string credential, string lan)
    {
        CredentialStateText.Text = credential;
        LanEndpointsText.Text = lan;
        CredentialStateText.Visibility = credential.Length > 0 ? Visibility.Visible : Visibility.Collapsed;
        LanEndpointsText.Visibility = lan.Length > 0 ? Visibility.Visible : Visibility.Collapsed;
        DeployNotes.Visibility = credential.Length > 0 || lan.Length > 0 ? Visibility.Visible : Visibility.Collapsed;
    }

    private static string TitleFor(LocalServerState state) => state switch
    {
        LocalServerState.Running => "运行中",
        LocalServerState.Starting => "正在启动…",
        LocalServerState.Stopping => "正在停止…",
        LocalServerState.Stopped => "已停止",
        LocalServerState.Failed => "异常退出",
        LocalServerState.OccupiedByOther => "端口被其他进程占用",
        LocalServerState.ComponentMissing => "服务端组件缺失",
        _ => "尚未部署",
    };

    private static string PrimaryLabelFor(LocalServerState state) => state switch
    {
        LocalServerState.Running => "连接到本地服务端",
        LocalServerState.Failed => "重试启动",
        LocalServerState.Starting => "正在启动…",
        LocalServerState.Stopping => "正在停止…",
        LocalServerState.ComponentMissing => "组件缺失",
        LocalServerState.OccupiedByOther => "无法接管",
        _ => "启动服务",
    };

    private static string AutomationFor(LocalServerState state) => state switch
    {
        LocalServerState.Running => "用本地服务端地址打开连接页",
        LocalServerState.Failed => "重试启动本地服务端",
        _ => "启动本地服务端",
    };

    private static string DetailFor(LocalServerStatus status)
    {
        if (status.State == LocalServerState.ComponentMissing)
            return "安装包内的 fileway-server.exe 缺失或与回执不一致";
        LocalServerDeployment? deployment = status.Deployment;
        if (deployment is null) return status.Endpoint ?? string.Empty;
        var parts = new List<string> { status.Endpoint ?? string.Empty };
        if (status.ProcessId is int pid) parts.Add("PID " + pid.ToString(CultureInfo.InvariantCulture));
        if (status.State == LocalServerState.Running && status.StartedAt is DateTimeOffset started)
            parts.Add("已运行 " + FormatUptime(DateTimeOffset.Now - started));
        if (status.LastExitCode is int code and not 0) parts.Add("退出码 " + code.ToString(CultureInfo.InvariantCulture));
        parts.Add(deployment.MountsWholeComputer
            ? "共享整台电脑"
            : "共享 " + Path.GetFileName(deployment.FilesRoot.TrimEnd('\\', '/')));
        return string.Join("  ·  ", parts.Where(part => !string.IsNullOrWhiteSpace(part)));
    }

    private static string FormatUptime(TimeSpan value)
    {
        if (value.TotalMinutes < 1) return Math.Max(1, (int)value.TotalSeconds).ToString(CultureInfo.InvariantCulture) + " 秒";
        if (value.TotalHours < 1) return (int)value.TotalMinutes + " 分";
        return (int)value.TotalHours + " 小时 " + value.Minutes + " 分";
    }

    private async Task<bool> RunAsync(Func<CancellationToken, Task<LocalServerStatus>> action, string failureFallback,
        bool clearEditsOnSuccess = false)
    {
        if (_service is null || _loading) return false;
        _loading = true;
        SetBusy(true);
        LocalServerStatus? result = null;
        string? failure = null;
        try { result = await action(_lifetime.Token); }
        catch (Exception error) when (error is FilewayException or OperationCanceledException or IOException)
        {
            failure = error is FilewayException typed ? typed.Error.Message : failureFallback;
        }
        finally
        {
            // Interactivity is derived from _loading, so it must be cleared before the final render.
            _loading = false;
            SetBusy(false);
        }

        if (result is not null)
        {
            if (clearEditsOnSuccess) _editDirty = false;
            await RenderAsync(result);
            return true;
        }
        ShowNotice(failure ?? failureFallback, InfoBarSeverity.Warning);
        try { await RenderAsync(await _service.ReadStatusAsync(_lifetime.Token)); }
        catch (Exception inner) when (inner is FilewayException or OperationCanceledException) { _ = inner; }
        return false;
    }

    private async void Primary_Click(object sender, RoutedEventArgs e)
    {
        if (_service is null || _status is null) return;
        if (_status.State == LocalServerState.Running)
        {
            LocalServerSignIn? signIn = await _service.GetSignInAsync(_lifetime.Token);
            if (signIn is null)
            {
                ShowNotice("本地服务端当前不可连接，请刷新状态。", InfoBarSeverity.Warning);
                return;
            }
            ConnectRequested?.Invoke(this, new LocalServerConnectRequest(signIn.Endpoint, signIn.Username, signIn.Password));
            return;
        }
        ILocalServerManagementService service = _service;
        await RunAsync(_status.State == LocalServerState.Failed
            ? token => service.RetryStartAsync(token)
            : token => service.StartAsync(token), "启动本地服务端失败。");
    }

    private async void Stop_Click(object sender, RoutedEventArgs e)
    {
        if (_service is null) return;
        ILocalServerManagementService service = _service;
        await RunAsync(service.StopAsync, "停止本地服务端失败。");
    }

    private async void Refresh_Click(object sender, RoutedEventArgs e) => await RefreshAsync();

    private void Close_Click(object sender, RoutedEventArgs e) => CloseRequested?.Invoke(this, EventArgs.Empty);

    private static string ScopeText(bool lan, bool whole, string path, string account, int port) =>
        $"{(lan ? "允许局域网访问" : "仅本机访问")}  ·  端口 {(port == 0 ? "待填写" : port.ToString(CultureInfo.InvariantCulture))}  ·  管理员 {(account.Length == 0 ? "待填写" : account)}\n" +
        (whole ? "共享整台电脑的所有盘符" : path.Length == 0 ? "请选择共享文件夹" : "仅共享 " + path);

    private void UpdateScopeSummary() =>
        ScopeSummary.Text = ScopeText(LanCheck.IsChecked == true, RestrictRootCheck.IsChecked != true,
            RootBox.Text.Trim(), AccountBox.Text.Trim(), LocalServerPort());

    private async void Discard_Click(object sender, RoutedEventArgs e)
    {
        if (_loading || _status is null) return;
        _editDirty = false;
        if (_status.Deployment is null && _deploymentDefaults is { } defaults) PrefillDeployment(defaults);
        await RenderAsync(_status);
    }

    private async Task<bool> ConfirmSharingAsync(LocalServerDeployment? before, bool lan, bool whole, string path, string account, int port)
    {
        if (before is not null && before.Address == (lan ? "0.0.0.0" : "127.0.0.1") && before.Port == port &&
            before.MountsWholeComputer == whole && (whole || string.Equals(before.FilesRoot, path, StringComparison.OrdinalIgnoreCase)) &&
            before.AdminUsername == account) return true;
        string prior = before is null ? "尚未部署" : ScopeText(before.Address == "0.0.0.0", before.MountsWholeComputer,
            before.FilesRoot, before.AdminUsername, before.Port);
        string network = lan ? "服务将监听所有 IPv4 网络接口。实际能连接的设备取决于网络和防火墙。" : "服务仅接受本机连接。";
        var dialog = new ContentDialog
        {
            XamlRoot = XamlRoot, RequestedTheme = ActualTheme, Title = "确认共享范围",
            Content = new TextBlock { TextWrapping = TextWrapping.Wrap, Text = $"当前设置\n{prior}\n\n应用后\n{ScopeText(lan, whole, path, account, port)}\n\n{network}登录后可访问的内容取决于账号权限。" },
            PrimaryButtonText = before is null ? "确认部署并启动" : "确认保存并重启", CloseButtonText = "返回修改",
            DefaultButton = ContentDialogButton.Close,
        };
        _scopeConfirmation = dialog;
        try { return await dialog.ShowAsync() == ContentDialogResult.Primary; }
        catch (Exception) { ShowNotice("无法打开确认窗口，未应用更改。", InfoBarSeverity.Warning); return false; }
        finally { _scopeConfirmation = null; }
    }

    private async void Deploy_Click(object sender, RoutedEventArgs e)
    {
        if (_service is null || !CanDeploy(_status) || _scopeConfirmation is not null) return;
        if (!int.TryParse(PortBox.Text.Trim(), NumberStyles.None, CultureInfo.InvariantCulture, out int port) || port is < 1024 or > 65535)
        {
            ShowNotice("端口需要是 1024-65535 之间的数字。", InfoBarSeverity.Warning);
            _ = PortBox.Focus(FocusState.Programmatic);
            return;
        }
        bool restrict = RestrictRootCheck.IsChecked == true;
        string files = RootBox.Text.Trim();
        if (restrict && (files.Length == 0 || !Path.IsPathFullyQualified(files)))
        {
            ShowNotice("限定共享范围时需要一个完整的文件夹路径。", InfoBarSeverity.Warning);
            _ = RootBox.Focus(FocusState.Programmatic);
            return;
        }
        string address = LanCheck.IsChecked == true ? "0.0.0.0" : "127.0.0.1";
        ILocalServerManagementService service = _service;
        DeployButton.IsEnabled = false;
        DeploymentForm.IsHitTestVisible = false;
        try
        {
            var before = _status?.Deployment;
            string account = AccountBox.Text.Trim();
            if (!await ConfirmSharingAsync(before, address == "0.0.0.0", !restrict, files, account, port)) return;
            if (!_attached || _disposed || _status?.Deployment != before || !CanDeploy(_status) || port != LocalServerPort() ||
                files != RootBox.Text.Trim() || account != AccountBox.Text.Trim() || restrict != (RestrictRootCheck.IsChecked == true) ||
                (address == "0.0.0.0") != (LanCheck.IsChecked == true))
            {
                ShowNotice("部署状态已更新，请核对设置后重新确认。", InfoBarSeverity.Warning);
                return;
            }
            bool saved;
            if (_status is { Deployment: { } deployment })
            {
                var reconfigure = new LocalServerReconfigureRequest(port, address, !restrict, restrict ? files : string.Empty,
                    string.Equals(account, deployment.AdminUsername, StringComparison.Ordinal) ? null : account,
                    SecretBox.Password.Length > 0 ? SecretBox.Password : null);
                saved = await RunAsync(token => service.ReconfigureAsync(reconfigure, token), "保存部署设置失败。", clearEditsOnSuccess: true);
            }
            else
            {
                var request = new LocalServerDeploymentRequest(port, !restrict, restrict ? files : string.Empty, AccountBox.Text.Trim(), SecretBox.Password, address);
                saved = await RunAsync(token => service.DeployAndStartAsync(request, token), "部署本地服务端失败。", clearEditsOnSuccess: true);
            }
            if (saved && _status?.State == LocalServerState.Running)
            {
                _section = 0;
                RenderSections();
                ShowNotice("共享设置已生效。", InfoBarSeverity.Success);
            }
        }
        finally { DeploymentForm.IsHitTestVisible = true; DeployButton.IsEnabled = CanDeploy(_status); }
    }

    private async void BrowseRoot_Click(object sender, RoutedEventArgs e)
    {
        if (_ownerHwnd == 0) return;
        var picker = new Microsoft.Windows.Storage.Pickers.FolderPicker(Microsoft.UI.Win32Interop.GetWindowIdFromWindow(_ownerHwnd))
        {
            SuggestedStartLocation = Microsoft.Windows.Storage.Pickers.PickerLocationId.ComputerFolder,
            Title = "选择共享文件夹",
            CommitButtonText = "使用此文件夹",
        };
        try
        {
            var folder = await picker.PickSingleFolderAsync().AsTask(_lifetime.Token);
            if (folder is not null) RootBox.Text = folder.Path;
        }
        catch (Exception error) when (error is OperationCanceledException or TaskCanceledException)
        {
            // Closing the picker without a choice is a normal outcome.
        }
    }

    private void RevealSecret_Click(object sender, RoutedEventArgs e)
    {
        SecretBox.PasswordRevealMode = SecretBox.PasswordRevealMode == PasswordRevealMode.Hidden
            ? PasswordRevealMode.Visible : PasswordRevealMode.Hidden;
        ToolTipService.SetToolTip(RevealSecretButton, SecretBox.PasswordRevealMode == PasswordRevealMode.Hidden ? "显示密码" : "隐藏密码");
    }

    private void Regenerate_Click(object sender, RoutedEventArgs e)
    {
        if (_service is null) return;
        SecretBox.Password = _service.GeneratePassword();
    }

    private void RevealStored_Click(object sender, RoutedEventArgs e)
    {
        if (_status is null) return;
        _revealedSecret = _revealedSecret is null ? _credential?.Password : null;
        ToolTipService.SetToolTip(RevealStoredButton, _revealedSecret is null ? "显示密码" : "隐藏密码");
        RenderFacts(_status);
    }

    private void CopyAccount_Click(object sender, RoutedEventArgs e) => CopyToClipboard(_status?.Deployment?.AdminUsername);

    private void CopySecret_Click(object sender, RoutedEventArgs e) => CopyToClipboard(_revealedSecret ?? _credential?.Password);

    private void CopyToClipboard(string? text)
    {
        if (string.IsNullOrEmpty(text)) return;
        var package = new DataPackage();
        package.SetText(text);
        try
        {
            bool copied = Clipboard.SetContentWithOptions(package, new ClipboardContentOptions { IsAllowedInHistory = false, IsRoamable = false });
            ShowNotice(copied ? "已复制到剪贴板。" : "未能复制，请重试。", copied ? InfoBarSeverity.Success : InfoBarSeverity.Warning);
        }
        catch (Exception) { ShowNotice("剪贴板暂不可用，请稍后重试。", InfoBarSeverity.Warning); }
    }

    private async void OpenLogs_Click(object sender, RoutedEventArgs e)
    {
        string? directory = _status?.Deployment?.LogDirectory;
        if (string.IsNullOrEmpty(directory) || !Directory.Exists(directory)) return;
        try { await Launcher.LaunchFolderPathAsync(directory); }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException)
        {
            ShowNotice("无法打开日志文件夹。", InfoBarSeverity.Warning);
        }
    }

    private async void AutoStart_Changed(object sender, RoutedEventArgs e)
    {
        if (_service is null || AutoStartCheck.IsChecked == _status?.AutoStartEnabled) return;
        bool enabled = AutoStartCheck.IsChecked == true;
        ILocalServerManagementService service = _service;
        await RunAsync(token => service.SetAutoStartAsync(enabled, token), "无法更新开机自启设置。");
    }

    private async void AutoRestart_Changed(object sender, RoutedEventArgs e)
    {
        if (_service is null || AutoRestartCheck.IsChecked == _status?.AutoRestartEnabled) return;
        bool enabled = AutoRestartCheck.IsChecked == true;
        ILocalServerManagementService service = _service;
        await RunAsync(token => service.SetAutoRestartAsync(enabled, token), "无法更新自动重启设置。");
    }

    private async void AllLogs_Click(object sender, RoutedEventArgs e)
    {
        if (!_errorsOnly) { AllLogsTab.IsChecked = true; return; }
        _errorsOnly = false;
        ErrorLogsTab.IsChecked = false;
        AllLogsTab.IsChecked = true;
        await ReloadLogsAsync();
    }

    private async void ErrorLogs_Click(object sender, RoutedEventArgs e)
    {
        if (_errorsOnly) { ErrorLogsTab.IsChecked = true; return; }
        _errorsOnly = true;
        AllLogsTab.IsChecked = false;
        ErrorLogsTab.IsChecked = true;
        await ReloadLogsAsync();
    }

    private void Query_Changed(object sender, TextChangedEventArgs e) => _queryDebounce.Schedule(() => _ = ReloadLogsAsync());

    /// <summary>The error card lands the reader on the failing lines, not merely on the log panel.</summary>
    private async void ErrorLog_Click(object sender, RoutedEventArgs e)
    {
        _section = 2;
        RenderSections();
        if (!_errorsOnly)
        {
            _errorsOnly = true;
            AllLogsTab.IsChecked = false;
            ErrorLogsTab.IsChecked = true;
        }
        await ReloadLogsAsync();
        _ = LogList.Focus(FocusState.Keyboard);
    }

    private async void RefreshLogs_Click(object sender, RoutedEventArgs e) => await ReloadLogsAsync();

    private void Follow_Click(object sender, RoutedEventArgs e)
    {
        if (FollowCheck.IsChecked == true) _ = ReloadLogsAsync();
    }

    private async Task ReloadLogsAsync()
    {
        if (_service is null || !_attached || _section != 2) return;
        int request = ++_logRequest;
        try
        {
            var filter = new LocalServerFilter(_errorsOnly, LogQueryBox.Text.Trim());
            LocalServerLogPage page = await _service.ReadLogsAsync(filter, 240, _lifetime.Token);
            if (_lifetime.IsCancellationRequested || request != _logRequest || _section != 2) return;
            _hasLocalLogs = page.TotalCount > 0;
            ApplyLogRows(page.Lines.Select(LogRow.From).ToList());
            LogSummary.Text = page.TotalCount == 0
                ? string.Empty
                : page.TotalCount.ToString(CultureInfo.InvariantCulture) + " 行 · 错误 " +
                  page.ErrorCount.ToString(CultureInfo.InvariantCulture) + " 行";
            bool empty = _logRows.Count == 0;
            LogsEmpty.Visibility = empty ? Visibility.Visible : Visibility.Collapsed;
            LogList.Visibility = empty ? Visibility.Collapsed : Visibility.Visible;
            if (empty)
            {
                (LogsEmptyTitle.Text, LogsEmptyBody.Text) = !_hasLocalLogs
                    ? ("还没有日志", "")
                    : !string.IsNullOrEmpty(filter.Query)
                        ? ("没有匹配的日志", "试试其他关键词，或清空筛选。")
                        : ("没有错误日志", "切换到「全部」查看现有日志。");
                LogsEmptyBody.Visibility = LogsEmptyBody.Text.Length > 0 ? Visibility.Visible : Visibility.Collapsed;
            }
            else if (FollowCheck.IsChecked == true && _newestArrived)
                LogList.ScrollIntoView(_logRows[0]);
        }
        catch (Exception error) when (error is FilewayException or OperationCanceledException)
        {
            if (request == _logRequest && _attached && error is FilewayException)
            {
                LogSummary.Text = "读取失败，请刷新";
                if (_logRows.Count == 0) { LogsEmptyTitle.Text = "未能读取日志"; LogsEmptyBody.Text = "请检查本机服务状态后重试。"; LogsEmptyBody.Visibility = Visibility.Visible; }
            }
        }
    }

    /// <summary>Applies only the lines that actually changed; a full rebind every two seconds reads as a flicker.</summary>
    private void ApplyLogRows(List<LogRow> rows)
    {
        if (LogList.ItemsSource is null) LogList.ItemsSource = _logRows;
        int head = 0;
        while (head < _logRows.Count && head < rows.Count && _logRows[head] == rows[head]) head++;
        int lastOld = _logRows.Count - 1;
        int lastNew = rows.Count - 1;
        while (lastOld >= head && lastNew >= head && _logRows[lastOld] == rows[lastNew])
        {
            lastOld--;
            lastNew--;
        }

        _newestArrived = head == 0 && lastNew >= 0 && (_logRows.Count == 0 || _logRows[0] != rows[0]);
        while (lastOld >= head)
        {
            _logRows.RemoveAt(lastOld);
            lastOld--;
        }
        for (int index = head; index <= lastNew; index++) _logRows.Insert(index, rows[index]);
    }

    private void SetBusy(bool busy)
    {
        BusyRing.IsActive = busy;
        // An idle ProgressRing still reserves its slot and leaves a ghost arc in the header row.
        BusyRing.Visibility = busy ? Visibility.Visible : Visibility.Collapsed;
    }

    private void ShowNotice(string message, InfoBarSeverity severity)
    {
        NoticeRequested?.Invoke(message, severity);
    }

    /// <summary>One rendered log line; markers come from theme resources, not captured brushes.</summary>
    internal sealed record LogRow(string Time, string Text, string Tooltip, string Channel, Visibility PlainVisibility, Visibility AlertVisibility)
    {
        internal static LogRow From(LocalServerLogLine line)
        {
            bool alert = line.Severity == LocalServerLogSeverity.Error;
            string channel = line.Channel == LocalServerLogChannel.Diagnostic ? "诊断" : "运行";
            string body = line.Text;
            if (line.Timestamp is DateTimeOffset stamp)
            {
                string prefix = stamp.ToString("yyyy-MM-dd HH:mm:ss", CultureInfo.InvariantCulture);
                if (body.StartsWith(prefix, StringComparison.Ordinal)) body = body[prefix.Length..].TrimStart();
            }
            return new LogRow(
                line.Timestamp?.ToString("MM-dd HH:mm:ss", CultureInfo.InvariantCulture) ?? "—",
                body,
                line.Text,
                channel,
                alert ? Visibility.Collapsed : Visibility.Visible,
                alert ? Visibility.Visible : Visibility.Collapsed);
        }
    }

    /// <summary>Collapses rapid keystrokes into a single log reload.</summary>
    internal sealed class Debounce
    {
        private readonly DispatcherTimer _timer;
        private Action? _action;

        internal Debounce(TimeSpan interval)
        {
            _timer = new DispatcherTimer { Interval = interval };
            _timer.Tick += (_, _) => { _timer.Stop(); _action?.Invoke(); };
        }

        internal void Schedule(Action action)
        {
            _action = action;
            _timer.Stop();
            _timer.Start();
        }

        internal void Cancel() => _timer.Stop();
    }
}
