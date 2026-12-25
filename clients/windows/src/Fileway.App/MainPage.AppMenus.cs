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
    private bool _applicationMenusReady;
    private WeakReference<FileRow>? _menuReturnRow;
    private WeakReference<Control>? _menuReturnControl;
    private readonly List<(UIElement Element, long Token)> _applicationMenuViews = [];

    private MenuFlyoutSubItem? _menuShortcut;
    private Button? _menuAnchor;

    private void InitializeApplicationMenus()
    {
        _applicationMenusReady = true;
        SurfaceStyles.Attach(ApplicationMenus);
        FileApplicationMenu.Icon = LucideIcon.Action("folder");
        EditApplicationMenu.Icon = LucideIcon.Action("pencil-simple");
        ViewApplicationMenu.Icon = LucideIcon.Action("eye");
        ToolsApplicationMenu.Icon = LucideIcon.Action("gear");
        HelpApplicationMenu.Icon = LucideIcon.Action("info");
        ApplicationMenus.Opening += (_, _) => UpdateApplicationMenus();
        ApplicationMenus.Opened += (_, _) => ApplicationMenuOpened();
        ApplicationMenus.Closed += (_, _) => ApplicationMenuClosed();
        AccessKeyManager.IsDisplayModeEnabledChanged += MenuKeyTips_Changed;
        AddMenuShortcut(VirtualKey.F10, VirtualKeyModifiers.None, null);
        foreach (var group in ApplicationMenus.Items.OfType<MenuFlyoutSubItem>())
            if (Enum.TryParse<VirtualKey>(group.AccessKey, out var key))
                AddMenuShortcut(key, VirtualKeyModifiers.Menu, group);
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
        DismissApplicationMenu();
        AccessKeyManager.IsDisplayModeEnabledChanged -= MenuKeyTips_Changed;
        ((App)Application.Current).CloseToTraySaveCompleted -= CloseToTraySaveCompleted;
        foreach (var (element, token) in _applicationMenuViews)
            element.UnregisterPropertyChangedCallback(UIElement.VisibilityProperty, token);
        _applicationMenuViews.Clear();
    }

    // A closed drawer still has a visible caption anchor for keyboard access.
    // PaneButton itself always has just one pointer action, toggling the pane.
    private Button CurrentMenuAnchor() =>
        ApplicationMenuButton.Visibility == Visibility.Visible ? ApplicationMenuButton :
        Sidebar.Visibility == Visibility.Visible && SidebarApplicationMenuButton.Visibility == Visibility.Visible
            ? SidebarApplicationMenuButton : PaneButton;

    private bool CanOpenApplicationMenu() =>
        !_disposed && !IsStartupFailure && !IsWorkspacePreviewOverlay && CurrentMenuAnchor() is { IsLoaded: true, Visibility: Visibility.Visible } &&
        !_composingConnectionField && !_browserSearchComposing && XamlRoot is { } root &&
        !VisualTreeHelper.GetOpenPopupsForXamlRoot(root).Any(p => p.IsOpen && p.Child is not ToolTip);

    private void SidebarApplicationMenu_Click(object sender, RoutedEventArgs args)
    {
        if (CanOpenApplicationMenu()) OpenApplicationMenu(null);
    }

    private void AddMenuShortcut(VirtualKey key, VirtualKeyModifiers modifiers, MenuFlyoutSubItem? group)
    {
        var shortcut = new KeyboardAccelerator { Key = key, Modifiers = modifiers };
        shortcut.Invoked += (_, args) =>
        {
            if (args.Handled || _disposed || group is { IsEnabled: false }) return;
            if (ApplicationMenus.IsOpen)
            {
                args.Handled = true;
                if (group is null) ApplicationMenus.Hide();
                else FocusApplicationGroup(group);
                return;
            }
            if (!CanOpenApplicationMenu()) return;
            args.Handled = true;
            OpenApplicationMenu(group);
        };
        ApplicationCommandHost.KeyboardAccelerators.Add(shortcut);
    }

    private void MenuKeyTips_Changed(object? sender, object args)
    {
        if (AccessKeyManager.IsDisplayModeEnabled && !ApplicationMenus.IsOpen && CanOpenApplicationMenu())
            OpenApplicationMenu(null);
    }

    private void OpenApplicationMenu(MenuFlyoutSubItem? group)
    {
        _menuShortcut = group;
        _menuAnchor = CurrentMenuAnchor();
        var focused = FocusManager.GetFocusedElement(XamlRoot);
        _menuReturnControl = focused is Control control and not SelectorItem && !ReferenceEquals(control, _menuAnchor)
            ? new(control) : null;
        _menuReturnRow = BrowserReady && !LoadingRing.IsActive &&
            focused is SelectorItem item && ItemsControl.ItemsControlFromItemContainer(item) == ActiveFiles &&
            ActiveFiles.ItemFromContainer(item) is FileRow row ? new(row) : null;
        ApplicationMenus.ShowAt(_menuAnchor);
    }

    private void ApplicationMenuOpened()
    {
        _menuAnchor ??= ApplicationMenuButton;
        UpdateMenuStatus(true);
        var group = _menuShortcut;
        _menuShortcut = null;
        if (group is not null) FocusApplicationGroup(group);
    }

    private static void FocusApplicationGroup(MenuFlyoutSubItem group)
    {
        if (!group.IsLoaded || !group.IsEnabled) return;
        group.Focus(FocusState.Keyboard);
        if (FrameworkElementAutomationPeer.CreatePeerForElement(group)?.GetPattern(PatternInterface.ExpandCollapse)
            is Microsoft.UI.Xaml.Automation.Provider.IExpandCollapseProvider provider)
            provider.Expand();
    }

    private void DismissApplicationMenu()
    {
        _menuShortcut = null;
        _menuReturnRow = null;
        _menuReturnControl = null;
        if (ApplicationMenus.IsOpen) ApplicationMenus.Hide();
    }

    private void ApplicationMenuClosed()
    {
        if (_disposed) return;
        var anchor = _menuAnchor;
        _menuAnchor = null;
        UpdateMenuStatus(false);
        var target = _menuReturnRow;
        var previousControl = _menuReturnControl;
        _menuReturnRow = null;
        _menuReturnControl = null;
        _menuShortcut = null;
        // Light dismiss and commands can deliberately move focus elsewhere.
        // Only correct the native fallback to the anchor after keyboard use.
        if (IsSidebarModal || XamlRoot is null || anchor is null ||
            !ReferenceEquals(FocusManager.GetFocusedElement(XamlRoot), anchor)) return;
        if (BrowserReady && !LoadingRing.IsActive && _currentPane == MainPane.Browser &&
            !_browserSearchComposing && PathBox.Visibility != Visibility.Visible &&
            target is not null && target.TryGetTarget(out var row) &&
            ActiveFiles.ContainerFromItem(row) is SelectorItem item && item.IsLoaded &&
            ReferenceEquals(ActiveFiles.ItemFromContainer(item), row) && item.Focus(FocusState.Keyboard)) return;
        if (previousControl is not null && previousControl.TryGetTarget(out var previous) &&
            previous.IsLoaded && previous.IsEnabled && previous.Visibility == Visibility.Visible)
            previous.Focus(FocusState.Keyboard);
    }

    private void UpdateMenuStatus(bool open)
    {
        var state = BrowserText(open ? "已展开" : "已收起");
        AutomationProperties.SetItemStatus(ApplicationMenuButton, state);
        AutomationProperties.SetItemStatus(SidebarApplicationMenuButton, state);
    }

    // Labels may change while the window is open. Preserve the original menu
    // objects, access keys, selection groups, and command handlers.
    private void LocalizeApplicationMenus()
    {
        string T(string key) => BrowserText(key);
        AutomationProperties.SetName(ApplicationMenuButton, T("应用菜单"));
        ToolTipService.SetToolTip(ApplicationMenuButton, T("应用菜单") + " (F10)");
        var sidebarMenu = _browserEnglish ? "Fileway application menu" : "栖卷应用菜单";
        AutomationProperties.SetName(SidebarApplicationMenuButton, sidebarMenu);
        ToolTipService.SetToolTip(SidebarApplicationMenuButton, sidebarMenu + " (F10)");
        UpdateMenuStatus(ApplicationMenus.IsOpen);

        FileApplicationMenu.Text = T("文件");
        EditApplicationMenu.Text = T("编辑");
        ViewApplicationMenu.Text = T("视图");
        ToolsApplicationMenu.Text = T("工具");
        HelpApplicationMenu.Text = T("帮助");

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
        if (IsStartupFailure)
        {
            DismissApplicationMenu();
            ApplicationMenuButton.Visibility = Visibility.Collapsed;
            return;
        }
        var connectionView = ConnectionPanel.Visibility == Visibility.Visible;
        _applicationTitleBar?.SetWelcomeMode(connectionView);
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
        MenuMoveItem.IsEnabled = hasSelection && FileManagement is not null && CanWrite(CanMoveToFolder);
        MenuClipboardCopyItem.IsEnabled = CanCaptureClipboard(FileTransferAction.Copy);
        MenuClipboardCutItem.IsEnabled = CanCaptureClipboard(FileTransferAction.Move);
        MenuClipboardPasteItem.IsEnabled = CanPasteClipboard;
        MenuTrashItem.IsEnabled = hasSelection && CanWrite(p => p.Delete);
        MenuSelectAllItem.IsEnabled = browser && _rows.Count > 0;
        MenuClearSelectionItem.IsEnabled = hasSelection;
        UpdateFolderCommands();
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
        RefreshThemeMenu();
        RefreshCloseBehavior();

        PathLocationHost.Visibility = browser ? Visibility.Visible : Visibility.Collapsed;
        NavigationCommands.Visibility = browser ? Visibility.Visible : Visibility.Collapsed;
        RefreshCaptionNavigation(browser);
        BrowserSearchButton.IsEnabled = BrowserCommands.IsEnabled = browser;
        if (!browser) BrowserSearchPopup.IsOpen = false;
        UpdateSidebarCurrent(connectionView, browser);
        SettingsButton.IsEnabled = !_connecting;
    }

    private void UpdateSidebarCurrent(bool connectionView, bool browser)
    {
        SetSidebarCurrent(MyFilesButton, browser);
        SetSidebarCurrent(CinemaButton, false);
        SetSidebarCurrent(ConnectionButton, false);
        SetSidebarCurrent(StorageToolsButton, _currentPane == MainPane.Storage);
        SetSidebarCurrent(RecentAccessButton, !connectionView && RecentPane.Visibility == Visibility.Visible);
        SetSidebarCurrent(TransferCenterButton, !connectionView && TransfersPanel.Visibility == Visibility.Visible);
        SetSidebarCurrent(NasTasksButton, !connectionView && NasTasksPane.Visibility == Visibility.Visible);
        SetSidebarCurrent(TrashPageButton, !connectionView && TrashPane.Visibility == Visibility.Visible);
        SetSidebarCurrent(LocalServerButton, LocalServerPane.Visibility == Visibility.Visible);
        SetSidebarCurrent(SettingsButton, _currentPane is MainPane.Settings or MainPane.ServerUsers);
    }

    private void SetSidebarCurrent(Button button, bool current)
    {
        var key = current ? "ModernRailSelection" : "ModernRailAction";
        var style = (Style)Resources[key];
        if (!ReferenceEquals(button.Style, style)) button.Style = style;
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
