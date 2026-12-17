using Fileway.App.Controls.Settings;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Fileway.App;

public sealed partial class MainPage
{
    private MainPane _settingsReturn = MainPane.Connection;
    private Guid? _settingsSession;
    private AccountKey? _settingsAccount;
    private WeakReference<Control>? _settingsFocus;

    private void InitializeSettings()
    {
        SettingsPane.CloseRequested += (_, _) => ReturnFromSettings();
        SettingsPane.OpenConnectionRequested += (_, _) =>
        {
            if (CurrentSettingsAccess().CanOpenConnection)
                Connection_Click(this, new RoutedEventArgs());
        };
        SettingsPane.OpenWithRequested += (_, _) => OpenWithSettings_Click(this, new RoutedEventArgs());
        SettingsPane.StorageRequested += (_, _) => StorageSettings_Click(this, new RoutedEventArgs());
        SettingsPane.CacheGalleryRequested += (_, _) =>
        {
            if (CurrentSettingsAccess().CanCache) CacheGallery_Click(this, new RoutedEventArgs());
        };
        SettingsPane.ServerToolsRequested += (_, _) =>
        {
            if (CurrentSettingsAccess().HasStorage) StorageTools_Click(this, new RoutedEventArgs());
        };
        SettingsPane.ServerSettingsRequested += (_, _) =>
        {
            if (CurrentSettingsAccess().CanConfigure) ServerSettings_Click(this, new RoutedEventArgs());
        };
        SettingsPane.ServerUsersRequested += (_, _) => OpenServerUsers();
        SettingsPane.ServerSharesRequested += (_, _) =>
        {
            if (CurrentSettingsAccess().CanManageShares) ShareManager_Click(this, new RoutedEventArgs());
        };
        SettingsPane.LocalServerRequested += (_, _) => LocalServer_Click(this, new RoutedEventArgs());
        SettingsPane.AboutRequested += (_, _) => AboutApplication_Click(this, new RoutedEventArgs());
        SettingsPane.ThemeRequested += (_, theme) => RequestApplicationTheme(theme);
        SettingsPane.TrayRequested += (_, on) => ((App)Application.Current).TrySetCloseToTray(on);
        SettingsPane.PopupMaterialRequested += (_, material) =>
        {
            var app = (App)Application.Current;
            try { app.SetPopupMaterial(material); }
            catch { SettingsPane.ShowPopupMaterialSaveError(app.PopupMaterial); }
        };
    }

    private void Settings_Click(object sender, RoutedEventArgs e)
    {
        if (_disposed || _connecting || IsStartupFailure) return;
        var fromSidebarDrawer = IsSidebarModal;
        if (_currentPane is not (MainPane.Settings or MainPane.ServerUsers))
        {
            _settingsReturn = _currentPane;
            _settingsSession = _session?.Id;
            _settingsAccount = _session?.Account;
            _settingsFocus = fromSidebarDrawer ? new(PaneButton) :
                Microsoft.UI.Xaml.Input.FocusManager.GetFocusedElement(XamlRoot) is Control target ? new(target) : null;
        }
        CloseSidebarOverlay();
        var app = (App)Application.Current;
        SettingsPane.Initialize(_applicationTheme, app.CloseToTray, app.PopupMaterial);
        ShowPane(MainPane.Settings);
        if (fromSidebarDrawer) SettingsPane.FocusBackButton();
    }

    private void UpdateSettingsAvailability()
    {
        var back = SettingsReturnTarget() switch
        {
            MainPane.Connection => "返回连接页", MainPane.Search => "返回搜索", MainPane.Recent => "返回最近访问",
            MainPane.Tasks => "返回文件任务", MainPane.Trash => "返回回收站", MainPane.Transfers => "返回传输中心",
            MainPane.Storage => "返回存储工具", MainPane.LocalServer => "返回本地服务端",
            MainPane.Collections => "返回收藏与标签", _ => "返回文件",
        };
        SettingsPane.Context(CurrentSettingsAccess(), back);
    }

    private SettingsAccess CurrentSettingsAccess()
    {
        if (_disposed || _currentPane != MainPane.Settings) return default;
        var session = !_connecting ? _session : null;
        bool admin = session?.Permissions.Admin == true;
        return new(
            Connected: session is not null,
            Connecting: _connecting,
            CanOpenConnection: !_connecting && _connection is not null && session is null,
            HasStorage: session is not null && _storageAnalysis is not null && (_directory ?? _root)?.Account == session.Account,
            CanCache: session?.Permissions.Download == true && _files is ILocalCacheGalleryService,
            CanConfigure: admin && _files is IServerSettingsService,
            CanManageUsers: admin && ServerAdminUsers is not null,
            CanManageShares: session?.Permissions is { Share: true, Download: true } && _files is IShareService);
    }

    private MainPane SettingsReturnTarget()
    {
        if (_settingsReturn == MainPane.LocalServer) return MainPane.LocalServer;
        if (_session is null || _directory?.Account != _session.Account) return MainPane.Connection;
        if (_settingsSession != _session.Id || _settingsAccount != _session.Account) return MainPane.Browser;
        if (_settingsReturn == MainPane.Storage && !CurrentSettingsAccess().HasStorage) return MainPane.Browser;
        if (_settingsReturn == MainPane.Transfers && ActiveUploadContext is null && ActiveDownloadContext is null)
            return MainPane.Browser;
        return _settingsReturn;
    }

    private void ReturnFromSettings()
    {
        if (_disposed || _connecting) return;
        var target = SettingsReturnTarget();
        if (target == MainPane.LocalServer) { LocalServer_Click(this, new RoutedEventArgs()); return; }
        if (target == MainPane.Storage) { StorageTools_Click(this, new RoutedEventArgs()); return; }
        if (target == MainPane.Search) { ServerSearch_Click(this, new RoutedEventArgs()); return; }
        if (target == MainPane.Trash) { TrashPage_Click(this, new RoutedEventArgs()); return; }
        if (target == MainPane.Tasks) { NasTasks_Click(this, new RoutedEventArgs()); return; }
        if (target == MainPane.Recent) { RecentAccess_Click(this, new RoutedEventArgs()); return; }
        if (target == MainPane.Transfers) { TransferCenter_Click(this, new RoutedEventArgs()); return; }
        ShowPane(target);
        if (target == _settingsReturn && _settingsSession == _session?.Id && _settingsAccount == _session?.Account &&
            _settingsFocus != null && _settingsFocus.TryGetTarget(out var focus) && focus.IsLoaded &&
            focus.Focus(FocusState.Keyboard)) return;
        if (target == MainPane.Connection) FocusConnectionForm();
        if (_currentPane == MainPane.Browser) ActiveFiles.Focus(FocusState.Keyboard);
    }
}
