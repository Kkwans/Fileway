using Fileway.Core.Contracts;
using Microsoft.UI.Windowing;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Fileway.App.Controls;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Windows.System;

namespace Fileway.App;

public sealed partial class MainPage
{
    private enum ConnectionAction { Connect, Restore, RetryRestore, SignIn, OpenWorkspace }
    private readonly Dictionary<Guid, ConnectionAction> _savedConnectionRecovery = [];
    private bool _applyingConnectionForm;
    private bool _pendingTextEdit;
    private bool _pendingAddressEdit;
    private bool _restoringConnection;
    private bool _openingWorkspace;
    private Guid? _workspaceRetrySession;
    private bool _composingConnectionField;
    private long _connectionCompositionRevision;

    private bool PasswordAuthentication => AuthenticationBox.SelectedIndex != 1;
    private bool ConnectionNetworkReady => SelectedConnectionNetwork != NetworkMode.EmbeddedTailnet ||
        _tailnetStatus?.State == EmbeddedTailnetState.Running;

    private void InitializeConnectionForm()
    {
        foreach (var box in new[] { ServerBox, ConnectionNameBox, UsernameBox })
        {
            // TextChanged can arrive after a queued action or a delayed layout.
            // Batch edits outside TextChanging; Enter can still consume them first.
            box.TextChanging += (field, _) =>
            {
                if (_applyingConnectionForm || _connecting || _disposed) return;
                _pendingAddressEdit |= ReferenceEquals(field, ServerBox);
                if (_pendingTextEdit) return;
                _pendingTextEdit = true;
                DispatcherQueue.TryEnqueue(ApplyPendingConnectionText);
            };
            box.TextCompositionStarted += (_, _) =>
            {
                ++_connectionCompositionRevision;
                _composingConnectionField = true;
            };
            box.TextCompositionEnded += (_, _) =>
            {
                var revision = ++_connectionCompositionRevision;
                DispatcherQueue.TryEnqueue(() =>
                {
                    if (revision == _connectionCompositionRevision) _composingConnectionField = false;
                });
            };
        }
        LoginNotice.RegisterPropertyChangedCallback(InfoBar.IsOpenProperty, (sender, _) =>
        {
            var notice = (InfoBar)sender;
            notice.Visibility = notice.IsOpen ? Visibility.Visible : Visibility.Collapsed;
            UpdateConnectionSecondaryActions();
        });
        UpdateConnectionPrimaryAction();
    }

    private bool _connectionDraftDialog;

    private (string Name, string Reason)[] ConnectionDrafts(Guid? profileId = null) => _textWindows
        .Where(window => profileId is null || window.ProfileId == profileId)
        .Select(window => window.ConnectionProtection()).Where(draft => draft.HasValue).Select(draft => draft.GetValueOrDefault())
        .OrderBy(draft => draft.Name, StringComparer.CurrentCulture).ToArray();

    private async Task ShowConnectionDraftsAsync((string Name, string Reason)[] drafts, string action = "切换连接")
    {
        _connectionDraftDialog = true;
        try
        {
            var dialog = DraftProtectionDialog(drafts, $"暂不能{action}", "取消",
                "请先在文档窗口处理草稿或核对保存结果。已断开的文档只能在本机处理，请复制需要的内容后关闭窗口。");
            if (!await ShowProtectedDocumentsAsync(dialog)) FocusConnectionField(ConnectButton);
        }
        finally { _connectionDraftDialog = false; }
    }

    private async Task<bool> ShowProtectedDocumentsAsync(ContentDialog dialog)
    {
        dialog.PrimaryButtonText = "查看文档";
        if (await ShowBrowserDialogAsync(dialog) != ContentDialogResult.Primary || _disposed ||
            _textWindows.FirstOrDefault(window => window.ConnectionProtection() is not null) is not { } document) return false;
        if (document.AppWindow.Presenter is OverlappedPresenter { State: OverlappedPresenterState.Minimized } presenter)
            presenter.Restore();
        document.Activate();
        return true;
    }

    internal async Task ShowExitDraftProtectionAsync((string Name, string Reason)[] drafts)
    {
        if (_disposed) return;
        if (_browserDialog is not null || _storageDialog is not null || CollectionsPanel.HasOpenDialog)
        {
            SetNotice("暂不能退出栖卷", "文档未关闭。请先关闭当前弹窗，处理草稿或核对保存结果后再退出。", InfoBarSeverity.Informational);
            return;
        }
        await ShowProtectedDocumentsAsync(DraftProtectionDialog(drafts, "暂不能退出栖卷", "返回栖卷",
            "文档仍然打开，栖卷没有退出。请先处理草稿、核对保存结果或完成当前操作，再退出。"));
    }

    private ContentDialog DraftProtectionDialog((string Name, string Reason)[] drafts, string title, string close,
        string introduction)
    {
        const int inlineLimit = 8;
        var panel = new StackPanel { Spacing = 10, MaxWidth = 440 };
        panel.Children.Add(new TextBlock
        {
            Text = introduction,
            TextWrapping = TextWrapping.Wrap,
        });
        foreach (var (name, reason) in drafts.Take(inlineLimit))
        {
            var row = new StackPanel { Spacing = 2 };
            row.Children.Add(new TextBlock { Text = name, TextWrapping = TextWrapping.Wrap, IsTextSelectionEnabled = true });
            row.Children.Add(new TextBlock
            {
                Text = reason, TextWrapping = TextWrapping.Wrap, Style = SurfaceGeometry.Style("FwCaptionTextStyle"),
            });
            panel.Children.Add(row);
        }
        if (drafts.Length > inlineLimit)
            panel.Children.Add(new TextBlock
            {
                Text = $"另有 {drafts.Length - inlineLimit} 个文档需要处理。",
                TextWrapping = TextWrapping.Wrap,
            });
        var dialog = new ContentDialog
        {
            Title = title, CloseButtonText = close,
            Content = new ScrollViewer
            {
                Content = panel, MaxHeight = DialogOrdering.ContentMaxHeight(this, 430),
                HorizontalScrollMode = ScrollMode.Disabled, HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled,
            },
        };
        DialogOrdering.FocusCloseButton(dialog);
        return dialog;
    }

    private ConnectionAction PrimaryConnectionAction()
    {
        if (_workspaceRetrySession is { } session && _session?.Id == session)
            return ConnectionAction.OpenWorkspace;
        if (SavedConnectionBox.SelectedItem is not ConnectionChoice { Saved.KeepSignedIn: true } choice ||
            HasSavedConnectionEdits(choice))
            return ConnectionAction.Connect;
        if (_savedConnectionRecovery.TryGetValue(choice.Saved.Profile.Id, out var recovery) && recovery == ConnectionAction.SignIn)
            return recovery;
        if (PasswordBox.Password.Length > 0) return ConnectionAction.Connect;
        return recovery == ConnectionAction.RetryRestore ? recovery : ConnectionAction.Restore;
    }

    private bool HasSavedConnectionEdits(ConnectionChoice choice)
    {
        var saved = choice.Saved;
        return !TryReadConnectionAddress(out var address) ||
            address.AbsoluteUri != saved.Profile.BaseAddress.AbsoluteUri ||
            !string.Equals(ConnectionNameBox.Text.Trim(), choice.DisplayName, StringComparison.Ordinal) ||
            SelectedConnectionNetwork != saved.Profile.Network ||
            PasswordAuthentication != (saved.AuthenticationMode == AuthenticationMode.Password) ||
            PasswordAuthentication && !string.Equals(UsernameBox.Text, saved.Username, StringComparison.Ordinal) ||
            (KeepSignedInBox.IsChecked == true) != saved.KeepSignedIn;
    }

    private bool TryReadConnectionAddress([System.Diagnostics.CodeAnalysis.NotNullWhen(true)] out Uri? address) =>
        Uri.TryCreate(ServerBox.Text.Trim(), UriKind.Absolute, out address) &&
        (address.Scheme is "http" or "https") && address.UserInfo.Length == 0 &&
        address.Query.Length == 0 && address.Fragment.Length == 0;

    private void UpdateConnectionPrimaryAction()
    {
        if (ConnectButton is null || _disposed) return;
        var action = PrimaryConnectionAction();
        ConnectButton.Content = _connecting ? (_openingWorkspace ? "正在打开…" :
            _restoringConnection ? "正在恢复…" : "正在连接…")
            : action switch
            {
                ConnectionAction.Restore => "恢复登录",
                ConnectionAction.RetryRestore => "重试恢复登录",
                ConnectionAction.SignIn => PasswordAuthentication ? "重新登录" : "重新连接",
                ConnectionAction.OpenWorkspace => "重试打开文件空间",
                _ => "连接并浏览",
            };
        CancelConnectionButton.Content = _openingWorkspace ? "取消打开" : "取消连接";
        bool networkReady = ConnectionNetworkReady;
        // Reopening an authenticated workspace uses its session, not the address draft.
        bool needsAddress = action != ConnectionAction.OpenWorkspace && string.IsNullOrWhiteSpace(ServerBox.Text);
        ConnectButton.IsEnabled = !_connecting && !_tailnetBusy && _connection is not null && networkReady && !needsAddress;
        AutomationProperties.SetIsRequiredForForm(ServerBox, action != ConnectionAction.OpenWorkspace);
        AutomationProperties.SetItemStatus(ServerBox, AddressHint.Text.Length > 0
            ? AddressHint.Text : needsAddress ? "尚未填写" : string.Empty);
        AutomationProperties.SetHelpText(ConnectButton, needsAddress ? "请先填写服务器地址。" : "");
        UpdateConnectionSecondaryActions();
    }

    private void UpdateConnectionSecondaryActions()
    {
        if (LoginErrorDetailsButton is null || ConnectionFooter is null || _disposed) return;
        bool hasDetails = !_connecting && LoginNotice.IsOpen && LoginErrorDetailsButton.Tag is ErrorInfo;
        LoginErrorDetailsButton.Visibility = hasDetails ? Visibility.Visible : Visibility.Collapsed;
        ConnectionFooter.Visibility = !_connecting && !hasDetails && _session is null
            ? Visibility.Visible : Visibility.Collapsed;
    }

    private void ResetConnectionTextEdits()
    {
        _pendingTextEdit = _pendingAddressEdit = false;
        AddressHint.Text = string.Empty;
    }

    private void ApplyPendingConnectionText()
    {
        if (!_pendingTextEdit || _disposed) return;
        _pendingTextEdit = false;
        if (_pendingAddressEdit)
        {
            _pendingAddressEdit = false;
            AddressHint.Text = string.Empty;
        }
        UpdateConnectionDraft();
    }

    private void ConnectionDraftChanged(object sender, RoutedEventArgs args)
    {
        if (sender is TextBox) ApplyPendingConnectionText();
        else UpdateConnectionDraft(sender);
    }

    private void UpdateConnectionDraft(object? sender = null)
    {
        if (_applyingConnectionForm || _connecting || _disposed || ConnectButton is null) return;
        // WinUI can deliver PasswordChanged after the operation has cleared a failed password.
        if (ReferenceEquals(sender, PasswordBox) && PasswordBox.Password.Length == 0 ||
            SavedConnectionBox.SelectedItem is ConnectionChoice choice && !HasSavedConnectionEdits(choice) && PasswordBox.Password.Length == 0)
        {
            UpdateConnectionPrimaryAction();
            return;
        }
        _workspaceRetrySession = null;
        LoginNotice.IsOpen = false;
        UpdateConnectionPrimaryAction();
    }

    private void RememberConnectionRecovery(Guid profileId, ErrorInfo error)
    {
        if (error.Code is ErrorCode.AuthenticationExpired or ErrorCode.CredentialsUnavailable)
            _savedConnectionRecovery[profileId] = ConnectionAction.SignIn;
        else if (error.Code is ErrorCode.NetworkUnavailable or ErrorCode.Timeout or ErrorCode.HostExited)
            _savedConnectionRecovery[profileId] = ConnectionAction.RetryRestore;
    }

    private bool SelectSavedConnection(Guid profileId)
    {
        if (SavedConnectionBox.ItemsSource is not IEnumerable<ConnectionChoice> choices ||
            choices.FirstOrDefault(choice => choice.Saved.Profile.Id == profileId) is not { } selected)
            return false;
        _refreshingSavedConnections = true;
        try { SavedConnectionBox.SelectedItem = selected; }
        finally { _refreshingSavedConnections = false; }
        FillSavedSelection();
        return true;
    }

    private Task ExecutePrimaryConnectionActionAsync()
    {
        if (_disposed || _connecting || _connectionDraftDialog || _composingConnectionField || _tailnetBusy || !ConnectionNetworkReady ||
            _connection is null || ConnectionPanel.Visibility != Visibility.Visible) return Task.CompletedTask;
        // Consume the last keystroke before choosing restore vs. connect.
        // A later TextChanged must not erase validation or workspace retry.
        ApplyPendingConnectionText();
        var action = PrimaryConnectionAction();
        // Enter can still reach the form when the default action is disabled.
        if (action != ConnectionAction.OpenWorkspace && string.IsNullOrWhiteSpace(ServerBox.Text))
        {
            ShowAddressError();
            return Task.CompletedTask;
        }
        if (!ConnectButton.IsEnabled) return Task.CompletedTask;
        return action switch
        {
            ConnectionAction.Restore or ConnectionAction.RetryRestore => RestoreSelectedAsync(),
            ConnectionAction.OpenWorkspace when _session is { } session => RunConnectionAsync(_ => Task.FromResult(session),
                session.Account.ProfileId, openingOnly: true),
            _ => ConnectFromFormAsync(),
        };
    }

    private void ShowAddressError()
    {
        var value = ServerBox.Text.Trim();
        AddressHint.Text = value.Length == 0 ? "请填写地址" :
            Uri.TryCreate(value, UriKind.Absolute, out var uri) && uri.Scheme is "http" or "https"
                ? "请移除账号、查询参数或片段"
                : "请检查 HTTP 或 HTTPS 地址";
        AutomationProperties.SetItemStatus(ServerBox, AddressHint.Text);
        FocusConnectionField(ServerBox);
    }

    private async void ConnectionField_KeyDown(object sender, KeyRoutedEventArgs args)
    {
        if (args.Handled || args.Key != VirtualKey.Enter || args.KeyStatus.WasKeyDown || _composingConnectionField) return;
        foreach (var modifier in new[] { VirtualKey.Control, VirtualKey.Menu, VirtualKey.Shift })
            if (Microsoft.UI.Input.InputKeyboardSource.GetKeyStateForCurrentThread(modifier)
                .HasFlag(Windows.UI.Core.CoreVirtualKeyStates.Down)) return;
        args.Handled = true;
        await ExecutePrimaryConnectionActionAsync();
    }

    private void FocusConnectionField(Control target)
    {
        if (_disposed || _connecting || ConnectionPanel.Visibility != Visibility.Visible) return;
        if (!target.Focus(FocusState.Programmatic))
            DispatcherQueue.TryEnqueue(() =>
            {
                if (!_disposed && !_connecting && ConnectionPanel.Visibility == Visibility.Visible)
                    target.Focus(FocusState.Programmatic);
            });
    }

    private async void OpenLocalMedia_Click(object sender, RoutedEventArgs args)
    {
        if (_disposed || _connecting || _storageOwnerHwnd == 0 || _playback is null || !LocalMediaButton.IsEnabled) return;
        LocalMediaButton.IsEnabled = false;
        try
        {
            var picker = new Windows.Storage.Pickers.FileOpenPicker
            {
                SuggestedStartLocation = Windows.Storage.Pickers.PickerLocationId.VideosLibrary,
                CommitButtonText = Localization.IsEnglish ? "Play" : "播放",
            };
            WinRT.Interop.InitializeWithWindow.Initialize(picker, _storageOwnerHwnd);
            foreach (var extension in FileTypePresentation.VideoExtensions.Concat(FileRow.AudioExtensions))
                picker.FileTypeFilter.Add(extension);
            var file = await picker.PickSingleFileAsync().AsTask(_lifetime.Token);
            if (file == null || _disposed || _connecting || _currentPane != MainPane.Connection) return;
            if (!Path.IsPathFullyQualified(file.Path) || file.Path.StartsWith(@"\\", StringComparison.Ordinal) || !File.Exists(file.Path))
            {
                LoginError("请选择本机可直接读取的媒体文件。");
                return;
            }
            await _playback.OpenAsync(new PlaybackOpenRequest(new LocalPlaybackInput(file.Path, file.Name)), _lifetime.Token);
        }
        catch (OperationCanceledException) { }
        catch (Exception error) { if (!_disposed) LoginError(error is FilewayException known ? known.Error.Message : "本机文件未能打开，请重新选择。"); }
        finally { if (!_disposed) LocalMediaButton.IsEnabled = !_connecting; }
    }

    private void FocusConnectionForm()
    {
        if (!ConnectionNetworkReady)
        {
            FocusConnectionField(TailnetAuthorizeButton is { IsEnabled: true, Visibility: Visibility.Visible }
                ? TailnetAuthorizeButton : TailnetStartButton is { IsEnabled: true, Visibility: Visibility.Visible }
                    ? TailnetStartButton : TailnetReadButton is { IsEnabled: true, Visibility: Visibility.Visible }
                        ? TailnetReadButton : ConnectionNetworkBox);
            return;
        }
        var action = PrimaryConnectionAction();
        FocusConnectionField(action switch
        {
            ConnectionAction.SignIn => PasswordAuthentication ? PasswordBox : AuthenticationBox,
            ConnectionAction.Restore or ConnectionAction.RetryRestore or ConnectionAction.OpenWorkspace => ConnectButton,
            _ => ServerBox,
        });
    }
}
