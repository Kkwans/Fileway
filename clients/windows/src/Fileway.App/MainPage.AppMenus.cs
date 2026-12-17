using System.Reflection;
using Fileway.App.Branding;
using Fileway.App.Controls;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Automation.Peers;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Windows.System;

namespace Fileway.App;

public sealed partial class MainPage
{
    private WindowTitleBar? _applicationTitleBar;
    private ElementTheme _applicationTheme = UiPreferences.LoadTheme();
    private bool _compactDetailsRows = UiPreferences.LoadCompactDetailsRows();
    private bool _applicationMenusReady;
    private WeakReference<FileRow>? _menuReturnRow;
    private readonly List<(UIElement Element, long Token)> _applicationMenuViews = [];

    private void InitializeApplicationMenus()
    {
        _applicationMenusReady = true;
        MenuStandardDetailsSpacingItem.GroupName = MenuCompactDetailsSpacingItem.GroupName = Guid.NewGuid().ToString("N");
        AccessKeyManager.IsDisplayModeEnabledChanged += MenuKeyTips_Changed;
        var menuKey = new KeyboardAccelerator { Key = VirtualKey.F10 };
        menuKey.Invoked += (_, args) =>
        {
            if (!CanOpenWelcomeMenu()) return;
            args.Handled = true;
            ToggleApplicationMenus(FocusState.Keyboard);
        };
        ApplicationCommandHost.KeyboardAccelerators.Add(menuKey);
        // Collapsed items cannot receive a direct Alt+letter chord. Use each
        // existing item's own key and flyout; the workspace keeps native access.
        foreach (var item in ApplicationMenus.Items)
        {
            if (!Enum.TryParse<VirtualKey>(item.AccessKey, out var key)) continue;
            var shortcut = new KeyboardAccelerator { Key = key, Modifiers = VirtualKeyModifiers.Menu };
            shortcut.Invoked += (_, args) =>
            {
                if (!CanOpenWelcomeMenu() || ApplicationMenus.Visibility == Visibility.Visible || !item.IsEnabled) return;
                args.Handled = true;
                ShowApplicationMenus(true);
                ApplicationMenus.UpdateLayout();
                item.Focus(FocusState.Keyboard);
                if (FrameworkElementAutomationPeer.CreatePeerForElement(item) is MenuBarItemAutomationPeer peer)
                    peer.Expand();
            };
            ApplicationCommandHost.KeyboardAccelerators.Add(shortcut);
        }
        ((App)Application.Current).CloseToTraySaveCompleted += CloseToTraySaveCompleted;
        foreach (var view in new UIElement[] { Workspace, ConnectionPanel, RecentPane, TransfersPanel, CollectionsPanel, SearchPane, NasTasksPane, TrashPane, LocalServerPane, StorageToolsHost, SettingsPane, ServerUsersHost })
        {
            var token = view.RegisterPropertyChangedCallback(UIElement.VisibilityProperty, (_, _) => UpdateApplicationMenus());
            _applicationMenuViews.Add((view, token));
        }
        UpdateApplicationMenus();
    }

    private void DisposeApplicationMenus()
    {
        _applicationMenusReady = false;
        _menuReturnRow = null;
        AccessKeyManager.IsDisplayModeEnabledChanged -= MenuKeyTips_Changed;
        ((App)Application.Current).CloseToTraySaveCompleted -= CloseToTraySaveCompleted;
        foreach (var (element, token) in _applicationMenuViews)
            element.UnregisterPropertyChangedCallback(UIElement.VisibilityProperty, token);
        _applicationMenuViews.Clear();
    }

    private bool CanOpenWelcomeMenu() =>
        !_disposed && ApplicationMenuButton.IsLoaded && ApplicationMenuButton.Visibility == Visibility.Visible &&
        !_composingConnectionField && XamlRoot is { } root &&
        !VisualTreeHelper.GetOpenPopupsForXamlRoot(root).Any(p => p.IsOpen && p.Child is not ToolTip);

    // Keep the original WinUI menu and its access keys, not a second set of commands.
    private void MenuKeyTips_Changed(object? sender, object args)
    {
        if (_disposed || !ApplicationMenuButton.IsLoaded || ApplicationMenuButton.Visibility != Visibility.Visible) return;
        if (AccessKeyManager.IsDisplayModeEnabled && CanOpenWelcomeMenu()) ShowApplicationMenus(true);
        else DismissMenusWhenFocusLeaves();
    }

    private void ApplicationMenu_Click(object sender, RoutedEventArgs args) =>
        ToggleApplicationMenus(ApplicationMenuButton.FocusState == FocusState.Keyboard ? FocusState.Keyboard : FocusState.Programmatic);

    private void ToggleApplicationMenus(FocusState focus)
    {
        var show = ApplicationMenus.Visibility != Visibility.Visible;
        ShowApplicationMenus(show);
        if (show) ApplicationMenus.Items[0].Focus(focus);
        else ApplicationMenuButton.Focus(focus);
    }

    private void ShowApplicationMenus(bool show)
    {
        if (_disposed || ApplicationMenuButton.Visibility != Visibility.Visible || show == (ApplicationMenus.Visibility == Visibility.Visible)) return;
        if (show) UpdateApplicationMenus();
        ApplicationMenus.Visibility = show ? Visibility.Visible : Visibility.Collapsed;
        AutomationProperties.SetItemStatus(ApplicationMenuButton, BrowserText(show ? "已展开" : "已收起"));
    }

    private void ApplicationCommands_KeyDown(object sender, KeyRoutedEventArgs args)
    {
        if (args.Handled || args.Key != VirtualKey.Escape || ApplicationMenus.Visibility != Visibility.Visible) return;
        if (ApplicationMenuButton.Visibility == Visibility.Visible)
        {
            args.Handled = true;
            ShowApplicationMenus(false);
            ApplicationMenuButton.Focus(FocusState.Keyboard);
            return;
        }

        // The first Escape belongs to the flyout. On the bare menu bar,
        // return to the invoking file only if its container is still current.
        if (args.OriginalSource is not MenuBarItem || !BrowserReady || LoadingRing.IsActive || _currentPane != MainPane.Browser ||
            (_sidebarOverlay && _sidebarOpen) || _browserSearchComposing || PathBox.Visibility == Visibility.Visible ||
            _browserDialog is not null || _storageDialog is not null || XamlRoot is not { } root ||
            VisualTreeHelper.GetOpenPopupsForXamlRoot(root).Any(p => p.IsOpen && p.Child is not ToolTip) ||
            _menuReturnRow is not { } target) return;
        _menuReturnRow = null;
        if (target.TryGetTarget(out var row) && ActiveFiles.ContainerFromItem(row) is SelectorItem item &&
            item.IsLoaded && ReferenceEquals(ActiveFiles.ItemFromContainer(item), row))
            args.Handled = item.Focus(FocusState.Keyboard);
    }

    private void ApplicationCommands_LostFocus(object sender, RoutedEventArgs args) => DismissMenusWhenFocusLeaves();

    private void DismissMenusWhenFocusLeaves()
    {
        if (_disposed || ApplicationMenuButton.Visibility != Visibility.Visible || ApplicationMenus.Visibility != Visibility.Visible) return;
        DispatcherQueue.TryEnqueue(() =>
        {
            if (_disposed || XamlRoot is null || AccessKeyManager.IsDisplayModeEnabled) return;
            // A MenuBar flyout lives outside the caption's visual subtree. Do not
            // let an unrelated field dropdown, tooltip or dialog pin the strip.
            if (ApplicationMenus.Items.Any(menu => menu.Items.Any(item => item.IsLoaded))) return;
            for (var node = FocusManager.GetFocusedElement(XamlRoot) as DependencyObject; node is not null;
                 node = VisualTreeHelper.GetParent(node))
                if (node == ApplicationCommandHost) return;
            ShowApplicationMenus(false);
        });
    }

    private void ApplicationMenus_GettingFocus(UIElement sender, GettingFocusEventArgs args)
    {
        UpdateApplicationMenus();
        // WinUI hands focus back through its Popup after closing a menu.
        if (args.OldFocusedElement is MenuBarItem or MenuFlyoutItemBase or Popup { Child: MenuFlyoutPresenter }) return;
        _menuReturnRow = args.InputDevice == FocusInputDeviceKind.Keyboard && BrowserReady && !LoadingRing.IsActive &&
            args.OldFocusedElement is SelectorItem item && ItemsControl.ItemsControlFromItemContainer(item) == ActiveFiles &&
            ActiveFiles.ItemFromContainer(item) is FileRow row ? new(row) : null;
    }
    private void ApplicationMenus_PointerEntered(object sender, PointerRoutedEventArgs args) => UpdateApplicationMenus();

    // Labels may change while the window is open. Preserve the original menu
    // objects, access keys, selection groups, and command handlers.
    private void LocalizeApplicationMenus()
    {
        string T(string key) => BrowserText(key);
        AutomationProperties.SetName(ApplicationMenus, T("应用菜单"));
        AutomationProperties.SetName(ApplicationMenuButton, T("应用菜单"));
        ToolTipService.SetToolTip(ApplicationMenuButton, T("应用菜单") + " (F10)");
        AutomationProperties.SetItemStatus(ApplicationMenuButton,
            T(ApplicationMenus.Visibility == Visibility.Visible ? "已展开" : "已收起"));

        FileApplicationMenu.Title = T("文件");
        EditApplicationMenu.Title = T("编辑");
        ViewApplicationMenu.Title = T("视图");
        ToolsApplicationMenu.Title = T("工具");
        HelpApplicationMenu.Title = T("帮助");

        MenuOpenItem.Text = T("打开");
        MenuNewItem.Text = T("新建");
        MenuNewFolderItem.Text = T("文件夹…");
        MenuNewFileItem.Text = T("空文件…");
        MenuUploadItem.Text = T("上传文件…");
        MenuDownloadItem.Text = T("下载到默认目录…");
        MenuSaveAsItem.Text = T("下载另存为…");
        LogoutButton.Text = T("退出登录");
        MenuExitItem.Text = T("退出");

        MenuClipboardCopyItem.Text = T("复制");
        MenuClipboardCutItem.Text = T("剪切");
        MenuClipboardPasteItem.Text = T("粘贴");
        MenuCopyItem.Text = T("复制到…");
        MenuMoveItem.Text = T("移动到…");
        MenuTrashItem.Text = T("移入回收站…");
        MenuSelectAllItem.Text = T("全选");
        MenuClearSelectionItem.Text = T("取消选择");

        MenuRefreshItem.Text = T("刷新");
        MenuDetailsItem.Text = T("详细信息");
        MenuLayoutItem.Text = T("文件布局");
        MenuMosaicItem.Text = T("详细网格");
        MenuCompactGridItem.Text = T("紧凑网格");
        MenuWindowsIconsItem.Text = T("无界网格");
        MenuDetailsViewItem.Text = T("详细列表");
        MenuCompactListItem.Text = T("紧凑列表");
        MenuDetailsSpacingItem.Text = T("详表行距");
        MenuStandardDetailsSpacingItem.Text = T("标准");
        MenuCompactDetailsSpacingItem.Text = T("紧凑");
        MenuThemeItem.Text = T("界面主题");
        MenuSystemThemeItem.Text = T("跟随系统");
        MenuLightThemeItem.Text = T("浅色");
        MenuDarkThemeItem.Text = T("深色");

        MenuPresentationItem.Text = T("外观与交互…");
        MenuOpenWithItem.Text = T("打开方式…");
        MenuCloseToTrayItem.Text = T("关闭窗口后保留在托盘");
        MenuServerSearchItem.Text = T("服务器搜索");
        MenuRecentItem.Text = T("最近访问");
        MenuTransfersItem.Text = T("传输中心");
        MenuNasTasksItem.Text = T("文件任务");
        MenuTrashPageItem.Text = T("回收站");
        MenuLocalServerItem.Text = T("本地服务端…");
        CollectionsButton.Text = T("管理收藏与标签…");
        MenuShareManagerItem.Text = T("分享管理…");
        ChangePasswordButton.Text = T("修改密码…");
        StorageSettingsButton.Text = T("缓存与存储…");
        MenuSettingsItem.Text = T("设置…");

        KeyboardHelpItem.Text = T("键盘快捷键");
        AboutApplicationItem.Text = T("关于");
        LanguageFollowItem.Text = T("语言：跟随系统");
        LanguageChineseItem.Text = T("语言：简体中文");
        LanguageEnglishItem.Text = T("语言：英语（部分翻译）");

        AutomationProperties.SetName(CollectionsButton, T("管理收藏与标签"));
        AutomationProperties.SetName(MenuShareManagerItem, T("分享管理"));
        AutomationProperties.SetName(ChangePasswordButton, T("修改当前账户密码"));
        AutomationProperties.SetName(StorageSettingsButton, T("缓存与存储设置"));
        AutomationProperties.SetName(MenuSettingsItem, T("打开设置页"));
        UpdateDynamicMenuLabels(ActiveFiles.SelectedItems.Count);
    }

    private void UpdateDynamicMenuLabels(int selected)
    {
        MenuConnectionItem.Text = BrowserText(_session is null ? "连接服务器…" : "切换连接…");
        MenuRenameItem.Text = BrowserText(selected > 1 ? "批量重命名…" : "重命名…");
    }

    private void UpdateApplicationMenus()
    {
        if (!_applicationMenusReady || _disposed) return;
        var connectionView = ConnectionPanel.Visibility == Visibility.Visible;
        _applicationTitleBar?.SetWelcomeMode(connectionView);
        var compact = connectionView ? Visibility.Visible : Visibility.Collapsed;
        if (ApplicationMenuButton.Visibility != compact)
        {
            ApplicationMenuButton.Visibility = compact;
            ApplicationMenus.Visibility = connectionView ? Visibility.Collapsed : Visibility.Visible;
            AutomationProperties.SetItemStatus(ApplicationMenuButton, BrowserText("已收起"));
        }
        var browser = BrowserReady && !connectionView;
        if (!browser || LoadingRing.IsActive) _menuReturnRow = null;
        var selected = SelectedRows();
        var hasSelection = browser && selected.Length > 0;
        var connected = !_connecting && _session is not null;

        UpdateDynamicMenuLabels(selected.Length);
        SidebarConnectionActionLabel.Text = BrowserText(_session is null ? "连接服务器" : "切换连接");
        AutomationProperties.SetName(ConnectionButton, SidebarConnectionActionLabel.Text);
        var connectionTip = !_sidebarOverlay && _sidebarCollapsed ? SidebarConnectionActionLabel.Text : null;
        ToolTipService.SetToolTip(ConnectionButton, connectionTip);
        ToolTipService.SetPlacement(ConnectionButton, connectionTip is null ? Microsoft.UI.Xaml.Controls.Primitives.PlacementMode.Top : Microsoft.UI.Xaml.Controls.Primitives.PlacementMode.Right);
        MenuConnectionItem.IsEnabled = ConnectionButton.IsEnabled = _connection is not null && !_connecting;
        MenuOpenItem.IsEnabled = browser && selected.Length == 1;
        MenuNewItem.IsEnabled = browser && CanWrite(p => p.Create);
        MenuNewFileItem.IsEnabled = FileManagement is not null;
        MenuUploadItem.IsEnabled = browser && CanSubmitUpload;
        MenuDownloadItem.IsEnabled = browser && CanDownloadSelection;
        AutomationProperties.SetHelpText(MenuDownloadItem, DownloadDisabledReason() ?? "");
        MenuSaveAsItem.IsEnabled = browser && CanDownloadSaveAsSelection;
        MenuRenameItem.IsEnabled = hasSelection && CanWrite(p => p.Rename) && (selected.Length == 1 || FileManagement is not null);
        MenuCopyItem.IsEnabled = hasSelection && FileManagement is not null && CanWrite(p => p.Create);
        MenuMoveItem.IsEnabled = hasSelection && FileManagement is not null && CanWrite(p => p.Create && p.Rename);
        MenuClipboardCopyItem.IsEnabled = CanCaptureClipboard(FileTransferAction.Copy);
        MenuClipboardCutItem.IsEnabled = CanCaptureClipboard(FileTransferAction.Move);
        MenuClipboardPasteItem.IsEnabled = CanPasteClipboard;
        MenuTrashItem.IsEnabled = hasSelection && CanWrite(p => p.Delete);
        MenuSelectAllItem.IsEnabled = browser && _rows.Count > 0;
        MenuClearSelectionItem.IsEnabled = hasSelection;
        MenuRefreshItem.IsEnabled = connected && !connectionView;
        MenuDetailsItem.IsEnabled = MenuLayoutItem.IsEnabled = browser;
        MenuDetailsItem.IsChecked = _detailsVisible;
        MyFilesButton.IsEnabled = connected && !connectionView;
        RecentAccessButton.IsEnabled = connected && !connectionView && _recentAccess is not null && _files is not null;
        CinemaButton.IsEnabled = connected && !connectionView && _files is ICinemaService && _playback is not null;
        TransferCenterButton.IsEnabled = connected && !connectionView && (ActiveUploadContext is not null || ActiveDownloadContext is not null);
        SidebarCollections.IsEnabled = connected && !connectionView && CollectionsPanel.CanNavigate;
        MenuRecentItem.IsEnabled = RecentAccessButton.IsEnabled;
        MenuTransfersItem.IsEnabled = TransferCenterButton.IsEnabled;
        MenuServerSearchItem.IsEnabled = connected && !connectionView && _files is IServerSearchService && (_directory ?? _root) is not null;
        MenuNasTasksItem.IsEnabled = NasTasksButton.IsEnabled = connected && !connectionView && _files is IServerTaskService;
        MenuTrashPageItem.IsEnabled = TrashPageButton.IsEnabled = connected && !connectionView && _files is ITrashService;
        StorageToolsButton.IsEnabled = connected && !connectionView && _storageAnalysis is not null && (_directory ?? _root) is not null;
        LocalServerButton.IsEnabled = MenuLocalServerItem.IsEnabled = !_connecting;
        CollectionsButton.IsEnabled = connected && _collections is not null && !connectionView;
        LogoutButton.IsEnabled = connected;
        ChangePasswordButton.Visibility = connected && _session is { } session &&
            session.Capabilities.AuthMethod.Equals("json", StringComparison.OrdinalIgnoreCase)
            ? Visibility.Visible : Visibility.Collapsed;

        MenuMosaicItem.IsChecked = _browserPreferences.ViewMode == BrowserViewMode.Mosaic;
        MenuCompactGridItem.IsChecked = _browserPreferences.ViewMode == BrowserViewMode.CompactGrid;
        MenuWindowsIconsItem.IsChecked = _browserPreferences.ViewMode == BrowserViewMode.WindowsIcons;
        MenuDetailsViewItem.IsChecked = _browserPreferences.ViewMode == BrowserViewMode.Details;
        MenuCompactListItem.IsChecked = _browserPreferences.ViewMode == BrowserViewMode.CompactList;
        MenuDetailsSpacingItem.IsEnabled = browser && _browserPreferences.ViewMode == BrowserViewMode.Details;
        RefreshDetailsSpacingMenu();
        RefreshThemeMenu();
        RefreshCloseBehavior();

        PathLocationHost.Visibility = browser ? Visibility.Visible : Visibility.Collapsed;
        NavigationCommands.Visibility = NavigationHeader.Visibility = browser ? Visibility.Visible : Visibility.Collapsed;
        WorkspaceTitle.Visibility = Visibility.Collapsed;
        WorkspaceTitle.Text = connectionView ? "连接服务器" : LocalServerPane.Visibility == Visibility.Visible ? "本地服务端"
            : RecentPane.Visibility == Visibility.Visible ? "最近访问"
            : SearchPane.Visibility == Visibility.Visible ? "搜索结果" : NasTasksPane.Visibility == Visibility.Visible ? "文件任务"
            : TrashPane.Visibility == Visibility.Visible ? "回收站"
            : TransfersPanel.Visibility == Visibility.Visible ? "传输中心" : CollectionsPanel.Visibility == Visibility.Visible ? "收藏与标签"
            : _currentPane == MainPane.ServerUsers ? "用户管理" : SettingsPane.Visibility == Visibility.Visible ? "设置" : "我的文件";
        BrowserSearchButton.IsEnabled = BrowserCommands.IsEnabled = browser;
        if (!browser) BrowserSearchPopup.IsOpen = false;
        UpdateSidebarCurrent(connectionView, browser);
        SettingsButton.IsEnabled = !_connecting;
    }

    private void UpdateSidebarCurrent(bool connectionView, bool browser)
    {
        SetSidebarCurrent(MyFilesButton, browser);
        SetSidebarCurrent(RecentAccessButton, !connectionView && RecentPane.Visibility == Visibility.Visible);
        SetSidebarCurrent(TransferCenterButton, !connectionView && TransfersPanel.Visibility == Visibility.Visible);
        SetSidebarCurrent(NasTasksButton, !connectionView && NasTasksPane.Visibility == Visibility.Visible);
        SetSidebarCurrent(TrashPageButton, !connectionView && TrashPane.Visibility == Visibility.Visible);
        SetSidebarCurrent(LocalServerButton, LocalServerPane.Visibility == Visibility.Visible);
        SetSidebarCurrent(SettingsButton, _currentPane is MainPane.Settings or MainPane.ServerUsers);
    }

    private void SetSidebarCurrent(Button button, bool current)
    {
        button.Style = (Style)Resources[current ? "SidebarSelectedNavigationButtonStyle" : "SidebarNavigationButtonStyle"];
        AutomationProperties.SetItemStatus(button, current ? BrowserText("当前位置") : "");
    }

    private void CopySelection_Click(object sender, RoutedEventArgs args) => Transfer_Click(FileTransferAction.Copy);
    private void MoveSelection_Click(object sender, RoutedEventArgs args) => Transfer_Click(FileTransferAction.Move);
    private void SelectAll_Click(object sender, RoutedEventArgs args) { if (BrowserReady) ActiveFiles.SelectAll(); }
    private void ClearSelection_Click(object sender, RoutedEventArgs args) { if (BrowserReady) ActiveFiles.SelectedItems.Clear(); }
    private void ApplicationExit_Click(object sender, RoutedEventArgs args) => ((App)Application.Current).RequestExit();
    private void CloseToTray_Click(object sender, RoutedEventArgs args) =>
        ((App)Application.Current).TrySetCloseToTray(MenuCloseToTrayItem.IsChecked);

    private void CloseToTraySaveCompleted(bool saved)
    {
        if (_disposed) return;
        RefreshCloseBehavior();
        if (!saved)
            SetNotice("设置未保存", ((App)Application.Current).TrayAvailable
                ? "无法保存关闭偏好，请检查当前用户的设置权限。"
                : "系统托盘当前不可用，关闭窗口将退出应用。", InfoBarSeverity.Error);
    }

    private void RefreshCloseBehavior()
    {
        var app = (App)Application.Current;
        MenuCloseToTrayItem.IsEnabled = app.TrayAvailable;
        MenuCloseToTrayItem.IsChecked = app.CloseToTray;
        SettingsPane.SetCloseBehavior(MenuCloseToTrayItem.IsChecked, app.TrayAvailable);
    }

    private void RefreshDetailsSpacingMenu()
    {
        MenuStandardDetailsSpacingItem.IsChecked = !_compactDetailsRows;
        MenuCompactDetailsSpacingItem.IsChecked = _compactDetailsRows;
    }

    private void DetailsSpacing_Click(object sender, RoutedEventArgs args)
    {
        if (_disposed || !MenuDetailsSpacingItem.IsEnabled ||
            sender is not RadioMenuFlyoutItem { Tag: string tag } || tag is not ("Standard" or "Compact")) return;
        bool compact = tag == "Compact";
        if (compact == _compactDetailsRows) return;

        // WinUI checks a radio item before its Click callback. On a failed write
        // restore the displayed choice and leave the current rows unchanged.
        string error = BrowserText("详表行距未保存");
        if (!UiPreferences.TrySaveCompactDetailsRows(compact))
        {
            RefreshDetailsSpacingMenu();
            SetNotice(error, BrowserText("已保留原行距，请检查本机设置文件和写入权限。"), InfoBarSeverity.Error);
            return;
        }

        _compactDetailsRows = compact;
        ApplyDetailsSpacing();
        RefreshDetailsSpacingMenu();
        if (Notice.IsOpen && Notice.Title == error) Notice.IsOpen = false;
    }

    private void RefreshThemeMenu()
    {
        MenuSystemThemeItem.IsChecked = _applicationTheme == ElementTheme.Default;
        MenuLightThemeItem.IsChecked = _applicationTheme == ElementTheme.Light;
        MenuDarkThemeItem.IsChecked = _applicationTheme == ElementTheme.Dark;
    }

    private void ApplicationTheme_Click(object sender, RoutedEventArgs args)
    {
        if (sender is RadioMenuFlyoutItem { Tag: string value } && Enum.TryParse<ElementTheme>(value, out var theme))
            RequestApplicationTheme(theme);
    }

    private void RequestApplicationTheme(ElementTheme theme)
    {
        if (_disposed || !Enum.IsDefined(theme) || theme == _applicationTheme) return;

        // Radio controls change before raising Click/Checked. Publish a new window
        // theme only after the atomic write; undo both optimistic choices on failure.
        const string errorTitle = "主题未保存";
        if (!UiPreferences.TrySaveTheme(theme))
        {
            RefreshThemeMenu();
            if (SettingsPane.Visibility == Visibility.Visible) SettingsPane.SetThemeChoice(_applicationTheme);
            SetNotice(errorTitle, "已保留原主题，请检查本机设置文件和写入权限。", InfoBarSeverity.Error);
            return;
        }

        _applicationTheme = theme;
        ApplyTheme();
        if (SettingsPane.Visibility == Visibility.Visible) SettingsPane.SetThemeChoice(theme);
        if (Notice.IsOpen && Notice.Title == errorTitle) Notice.IsOpen = false;
    }

    private async void KeyboardHelp_Click(object sender, RoutedEventArgs args)
    {
        if (_disposed) return;
        var shortcuts = new Fileway.App.Controls.KeyboardShortcutsContent();
        shortcuts.SetMaxContentHeight(Fileway.App.Controls.DialogOrdering.ContentMaxHeight(this, 440));
        await ShowBrowserDialogAsync(new ContentDialog
        {
            Title = "键盘快捷键",
            Content = shortcuts,
            CloseButtonText = "关闭",
        });
    }

    private async void AboutApplication_Click(object sender, RoutedEventArgs args)
    {
        if (_disposed) return;
        var version = typeof(App).Assembly.GetCustomAttribute<AssemblyFileVersionAttribute>()?.Version;
        await ShowAboutApplicationAsync(version, new Fileway.Infrastructure.Services.GitHubAppUpdateService());
    }

    private async Task ShowAboutApplicationAsync(string? version, IAppUpdateService updates)
    {
        if (_disposed || XamlRoot is not { } root || _browserDialog is not null) return;
        using var content = new Fileway.App.Controls.AboutContent(version, updates, _lifetime.Token);
        var dialog = new ContentDialog { Content = content };
        var textSettings = new Windows.UI.ViewManagement.UISettings();
        void UpdateViewport() => content.SetViewport(root.Size.Width, root.Size.Height, textSettings.TextScaleFactor);
        void RootChanged(XamlRoot sender, XamlRootChangedEventArgs args) => UpdateViewport();
        void ScaleChanged(Windows.UI.ViewManagement.UISettings sender, object args) =>
            DispatcherQueue.TryEnqueue(() => { if (content.IsLoaded) UpdateViewport(); });
        AutomationProperties.SetName(dialog, content.DialogName);
        content.CloseRequested += (_, _) => dialog.Hide();
        UpdateViewport();
        root.Changed += RootChanged;
        textSettings.TextScaleFactorChanged += ScaleChanged;
        try { await ShowBrowserDialogAsync(dialog); }
        finally
        {
            root.Changed -= RootChanged;
            textSettings.TextScaleFactorChanged -= ScaleChanged;
        }
    }
}
