using System.Collections.ObjectModel;
using System.Collections.Specialized;
using System.ComponentModel;
using Fileway.Core.Contracts;
using Fileway.App.Views;
using Fileway.App.Branding;
using Fileway.App.Controls.Browser;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Input;
using Windows.System;
using Windows.UI.ViewManagement;

namespace Fileway.App;

public sealed partial class MainPage : Page, IDisposable
{
    private IConnectionService? _connection;
    private IFileRepository? _files;
    private IResourceCollectionsService? _collections;
    private IBrowserPreferencesService? _browserPreferencesService;
    private BrowserPreferences _browserPreferences = new();
    private Task _preferenceSaves = Task.CompletedTask;
    private long _preferenceRevision;
    private bool _applyingPreferences;
    private IImageContentService? _images;
    private ITextContentService? _texts;
    private IArchiveBrowseService? _archiveBrowse;
    private IFileBytesService? _fileBytes;
    private IStorageAnalysisService? _storageAnalysis;
    private IAccountSecurityService? _accountSecurity;
    private int _sessionPasswordMinimum = 8;
    private IThumbnailContentService? _thumbnails;
    private readonly BrowserThumbnailController _thumbnailController;
    private IPlaybackService? _playback;
    private IConnectionCatalog? _catalog;
    private ILocalStorageSettingsService? _storageSettings;
    private nint _storageOwnerHwnd;
    private ContentDialog? _storageDialog;
    private StorageSettingsControl? _storageControl;
    private ConnectionProfile? _selectedProfile;
    private string? _workspaceAlias;
    private CancellationTokenSource? _connectionCancellation;
    private bool _refreshingSavedConnections;
    private Task _connectionOperation = Task.CompletedTask;
    public Task ConnectionCompletion => _connectionOperation;
    private ConnectionSession? _session;
    private RemoteResourceRef? _root;
    private RemoteResourceRef? _directory;
    private readonly List<RemoteResourceRef> _trail = [];
    private readonly List<RemoteFile> _items = [];
    private readonly BrowserRows _rows = new();
    private readonly BrowserDirectoryCache _directoryCache = new();
    private int _visibleFolderCount;
    private readonly UISettings _browserTextSettings = new();
    private readonly long _searchTextToken;
    private readonly TextBlock _unboundedNameMeasure = new() { FontSize = 13.5, TextWrapping = TextWrapping.Wrap };
    private (double Width, double Scale, int Revision) _unboundedMeasureKey;
    private int _unboundedRowsRevision;
    private double _unboundedNameHeight;
    private RemoteFile[]? _sortedItems;
    private (FileSortField Field, bool Descending) _sortedOrder;
    private readonly HashSet<ImageWindow> _imageWindows = [];
    private readonly HashSet<TextWindow> _textWindows = [];
    private readonly HashSet<ArchiveWindow> _archiveWindows = [];
    private readonly HashSet<PdfWindow> _pdfWindows = [];
    private const long ArchiveBrowseBudget = 64L * 1024 * 1024;
    private static bool IsPdf(FileRow row) => !row.File.IsDirectory &&
        (row.Name.EndsWith(".pdf", StringComparison.OrdinalIgnoreCase) ||
         row.File.MediaType?.Equals("application/pdf", StringComparison.OrdinalIgnoreCase) == true);

    private static bool IsZipArchive(FileRow row) => !row.File.IsDirectory &&
        (row.Name.EndsWith(".zip", StringComparison.OrdinalIgnoreCase) ||
         row.File.MediaType?.Equals("application/zip", StringComparison.OrdinalIgnoreCase) == true);
    private CancellationTokenSource? _loadCancellation;
    private readonly CancellationTokenSource _lifetime = new();
    private long _generation;
    private bool _connecting;
    private bool _disposed;
    private bool _changingView;
    private bool _detailsVisible;
    private string? _loadStateTitle;
    private string? _loadStateDescription;
    private ListViewBase ActiveFiles => FileGrid.Visibility == Visibility.Visible ? FileGrid : FileList;

    public MainPage()
    {
        Localization.ApplyCulture();
        InitializeComponent();
        ConfigurePopupMaterial(SortBox.Flyout);
        ConfigurePopupMaterial(TypeFilterBox.Flyout);
        ConfigurePopupMaterial(ViewOptionsButton.Flyout);
        ConfigurePopupMaterial(MoreBrowserActionsButton.Flyout);
        InitializePresentation();
        // RadioMenuFlyoutItem group names are shared across menu instances.
        // A second window must not uncheck this window's language.
        LanguageFollowItem.GroupName = LanguageChineseItem.GroupName = LanguageEnglishItem.GroupName = Guid.NewGuid().ToString("N");
        ApplyLocalization();
        // AutoSuggestBox debounces TextChanged. Mirror its value immediately
        // so the collapsed search icon and its UIA name never lag behind edits.
        _searchTextToken = SearchBox.RegisterPropertyChangedCallback(AutoSuggestBox.TextProperty, (_, _) =>
        {
            _pendingVisit = null;
            UpdateSearchLabel();
        });
        InitializeConnectionForm();
        _thumbnailController = new BrowserThumbnailController(_lifetime.Token, FileList, FileGrid);
        _thumbnailController.PreviewReady += WorkspaceThumbnailReady;
        CollectionsPanel.CloseRequested += (_, _) => HideCollections();
        CollectionsPanel.OpenResourceAsync = OpenCollectionResourceAsync;
        CollectionsPanel.SnapshotChanged += (_, snapshot) =>
        {
            if (_disposed || _session?.Account != snapshot.Account) return;
            SidebarCollections.SetSnapshot(snapshot); UpdateCollectionActions();
        };
        CollectionsPanel.StatusChanged += (_, status) =>
        {
            // Background synchronization succeeds quietly; warnings and failures remain visible.
            if (!_disposed && CollectionsPanel.Visibility != Visibility.Visible && status.Severity != InfoBarSeverity.Success)
                SetNotice("收藏与标签", status.Message, status.Severity);
        };
        CollectionsPanel.CommandsChanged += (_, _) => UpdateCollectionActions();
        CollectionsPanel.ReceiptWarningChanged += (_, warning) => RememberReceiptWarning(warning.Account, warning.Message);
        SidebarCollections.FavoriteRequested += async (_, favorite) =>
        {
            if (_disposed || _connecting || _session?.Account != favorite.Account) return;
            CloseSidebarOverlay();
            UpdateCollectionsContext(); await CollectionsPanel.OpenReferenceAsync(favorite.Reference);
        };
        SidebarCollections.TagRequested += async (_, tag) =>
        {
            if (_disposed || _connecting || _session?.Account != tag.Account) return;
            CloseSidebarOverlay();
            ShowPane(MainPane.Collections);
            UpdateCollectionsContext(); await CollectionsPanel.ShowTagResourcesAsync(tag.Id);
        };
        SidebarCollections.ManageRequested += (_, _) => Collections_Click(this, new RoutedEventArgs());
        FileList.ItemsSource = FileGrid.ItemsSource = _rows;
        FileGrid.Loaded += (_, _) => QueueGridMetricsUpdate();
        FileGrid.SizeChanged += (_, _) => UpdateGridMetrics();
        _browserTextSettings.TextScaleFactorChanged += BrowserTextScaleChanged;
        InitializeBrowserShell();
        RefreshFolderButton.LosingFocus += (_, _) => _fileFocusRevision++;
        InitializeTransferCenter();
        InitializeRecentAccess();
        InitializeRemoteTools();
        InitializeApplicationMenus();
        InitializeSettings();
        Controls.PaneMotion.AttachTactilePress(ConnectButton, 0.982f);
        Controls.PaneMotion.AttachTactilePress(NewButton, 0.976f);
        Controls.PaneMotion.AttachTactilePress(WorkspacePreviewOpen, 0.976f);
        ApplyBrowserPresentation();
        Localization.CultureChanged += ApplyLocalization;
        Loaded += (_, _) => { ApplyTheme(); UpdateThumbnailContext(); };
        Unloaded += (_, _) => _thumbnailController.SetContext(null, null);
    }

    public void SetStorageSettings(ILocalStorageSettingsService settings, nint ownerHwnd)
    {
        if (_disposed) return;
        _storageSettings = settings; _storageOwnerHwnd = ownerHwnd;
        StorageSettingsButton.IsEnabled = ownerHwnd != 0;
    }

    public void ShowStorageWarning(string message)
    {
        if (!_disposed) SetNotice("本地缓存暂不可用", message, InfoBarSeverity.Warning);
    }

    private async void StorageSettings_Click(object sender, RoutedEventArgs args) => await ShowStorageSettingsAsync(showUsage: false);

    private async Task ShowStorageSettingsAsync(bool showUsage)
    {
        if (_disposed || _storageSettings is null || _storageOwnerHwnd == 0 || _storageDialog is not null) return;
        using var control = new StorageSettingsControl(_storageSettings, _storageOwnerHwnd, _lifetime.Token);
        control.SetMaxContentHeight(Fileway.App.Controls.DialogOrdering.ContentMaxHeight(this, 560));
        if (showUsage) control.ShowCacheUsage();
        var dialog = new ContentDialog
        {
            XamlRoot = XamlRoot, Title = "缓存与存储", Content = control,
            RequestedTheme = Shell.RequestedTheme,
        };
        _storageDialog = dialog; _storageControl = control;
        RenderDownloadNotice();
        dialog.Opened += (_, _) => dialog.DispatcherQueue.TryEnqueue(control.FocusInitial);
        dialog.Closed += (_, _) => control.Dispose();
        control.CloseRequested += (_, _) => dialog.Hide();
        control.SaveRequested += async (_, _) => { try { await control.SaveAsync(); } catch (OperationCanceledException) { } };
        try
        {
            var completion = dialog.ShowAsync();
            _ = LoadStorageControlAsync();
            await completion;
        }
        catch (OperationCanceledException) { }
        catch (Exception) { if (!_disposed) SetNotice("存储设置未能打开", "请关闭其他对话框后重试。", InfoBarSeverity.Error); }
        finally
        {
            if (ReferenceEquals(_storageDialog, dialog))
            {
                _storageDialog = null; _storageControl = null;
                RenderDownloadNotice();
            }
        }
        async Task LoadStorageControlAsync()
        {
            try { await control.LoadAsync(); }
            catch (OperationCanceledException) { }
            catch (Exception)
            {
                if (!_disposed && ReferenceEquals(_storageDialog, dialog))
                    SetNotice("存储设置未能加载", "请关闭设置后重试。", InfoBarSeverity.Error);
            }
        }
    }
    public async Task SetServicesAsync(IConnectionService connection, IFileRepository files, IImageContentService images,
        IPlaybackService playback, IConnectionCatalog catalog, IThumbnailContentService? thumbnails = null,
        ITextContentService? texts = null, IArchiveBrowseService? archiveBrowse = null, IFileBytesService? fileBytes = null,
        IStorageAnalysisService? storageAnalysis = null, IAccountSecurityService? accountSecurity = null)
    {
        _connection = connection; _files = files; _collections = files as IResourceCollectionsService; _browserPreferencesService = files as IBrowserPreferencesService; _recentAccess = files as IRecentAccessService; _images = images; _playback = playback; _catalog = catalog; _thumbnails = thumbnails; _texts = texts; _archiveBrowse = archiveBrowse; _fileBytes = fileBytes; _storageAnalysis = storageAnalysis; _accountSecurity = accountSecurity; _sessionPasswordMinimum = Math.Clamp(_session?.Capabilities.MinimumPasswordLength ?? 0, 1, 128);
        UpdateNetworkPane();
        UpdateThumbnailContext();
        _connection.SessionUpdated += Connection_SessionUpdated;
        _connection.ConnectionIssue += Connection_Issue;
        NewConnectionButton.IsEnabled = true;
        LoginNotice.IsOpen = false;
        Notice.IsOpen = false;
        UpdateApplicationMenus();
        try
        {
            await RefreshSavedConnectionsAsync(selectMostRecent: true);
            if (SavedConnectionBox.SelectedItem is ConnectionChoice { Saved.KeepSignedIn: true })
                await RestoreSelectedAsync(silent: true);
        }
        catch (OperationCanceledException) { }
        catch (Exception exception) { LoginError(DescribeError(exception)); }
        finally
        {
            if (!_disposed)
            {
                if (_session is null || _directory is null) SetConnectionView(true);
                StartupPanel.Visibility = Visibility.Collapsed;
                if (ConnectionPanel.Visibility == Visibility.Visible) FocusConnectionForm();
            }
        }
    }
    internal void ShowStartupError(StartupFailureKind reason)
    {
        if (_disposed) return;
        LoginNotice.IsOpen = false;
        StartupPanel.Visibility = Visibility.Collapsed;
        var english = Localization.IsEnglish;
        (StartupRecoveryTitle.Text, StartupRecoveryBody.Text, StartupRecoverySteps.Text) = (reason, english) switch
        {
            (StartupFailureKind.DataInUse, false) => ("本机数据正在使用",
                "此窗口未启动，也尚未连接服务器。",
                "若栖卷已打开，请切回已有窗口。否则请关闭此窗口后手动重开。"),
            (StartupFailureKind.DataInUse, true) => ("Local data is in use",
                "This window couldn’t start or connect to a server.",
                "If Fileway is already open, switch to it. Otherwise close this window and reopen Fileway yourself."),
            (StartupFailureKind.CoreTimeout, false) => ("核心服务启动超时",
                "栖卷尚未完成本机服务的启动，不需要更改服务器设置。",
                "请退出后重新打开栖卷。如果仍无法启动，请检查安装是否完整。"),
            (StartupFailureKind.CoreTimeout, true) => ("Fileway’s core service timed out",
                "The local service hasn’t started. You don’t need to change server settings.",
                "Quit and reopen Fileway. If it still can’t start, check your installation."),
            (_, false) => ("栖卷未能启动",
                "本机组件没有完成启动，暂时不能连接服务器。",
                "请退出后重新打开栖卷。如果仍无法启动，请检查安装是否完整。"),
            (_, true) => ("Fileway couldn’t start",
                "A local component didn’t finish starting, so Fileway can’t connect to your server.",
                "Quit and reopen Fileway. If it still can’t start, check your installation."),
        };
        StartupRecoveryExit.Content = english ? "Close this window" : "关闭此窗口";
        ShowPane(MainPane.StartupFailure);
        DispatcherQueue.TryEnqueue(Microsoft.UI.Dispatching.DispatcherQueuePriority.Low, () =>
        {
            if (!_disposed && IsStartupFailure)
                StartupRecoveryExit.Focus(FocusState.Keyboard);
        });
    }
    public void ShowFileOpenError(string name, string message) => SetNotice("无法打开文件", $"{name}：{message}", InfoBarSeverity.Error);
    public void Shutdown() => Dispose();
    internal async Task ClosePdfViewersAsync()
    {
        var windows = _pdfWindows.ToArray();
        foreach (var window in windows) window.CloseIfOpen();
        await Task.WhenAll(windows.Select(window => window.DisposeAsync().AsTask()));
    }

    private long _fileViewerRevision;
    private void RetireFileViewers()
    {
        ++_fileViewerRevision;
        foreach (var window in _imageWindows.ToArray()) window.Close();
        foreach (var window in _archiveWindows.ToArray()) window.Close();
        foreach (var window in _pdfWindows.ToArray()) window.CloseIfOpen();
        foreach (var window in _textWindows.ToArray()) window.RetireConnection();
    }

    private bool _retiringTextViewers;

    internal (string Name, string Reason)[] AdmitExplicitExit()
    {
        var drafts = ConnectionDrafts();
        if (drafts.Length > 0) return drafts;
        // The preflight and admission are synchronous on the UI dispatcher.
        // No reader can begin editing in the async drain before destruction.
        _retiringTextViewers = true;
        foreach (var window in _textWindows) window.PrepareApplicationExit();
        return drafts;
    }

    public void BeginShutdown()
    {
        if (_disposed) return;
        IsEnabled = false;
        if (_connectionDraftDialog) _browserDialog?.Hide();
        _connectionCancellation?.Cancel();
        StopTailnetObservation();
        _tailnetActionCancellation?.Cancel();
        _loadCancellation?.Cancel();
        // Accepted transfer work shares the page lifetime. Let its application
        // service suspend writers before Dispose cancels that lifetime.
    }
    public void Dispose()
    {
        if (_disposed) return;
        FileGrid.LayoutUpdated -= FileGrid_LayoutUpdated;
        _thumbnailController.PreviewReady -= WorkspaceThumbnailReady;
        DetachFileListViewport();
        _history.Clear(); _pendingVisit = null;
        Localization.CultureChanged -= ApplyLocalization;
        SearchBox.UnregisterPropertyChangedCallback(AutoSuggestBox.TextProperty, _searchTextToken);
        _browserTextSettings.TextScaleFactorChanged -= BrowserTextScaleChanged;
        RemoveHandler(PointerPressedEvent, new PointerEventHandler(PreviewOutside_PointerPressed));
        _applicationTitleBar?.RemoveHandler(PointerPressedEvent, new PointerEventHandler(PreviewOutside_PointerPressed));
        _remoteClipboard.Clear();
        StopWorkspacePreview();
        _detailsReader.Dispose();
        DisposePresentation();
        DisposeApplicationMenus();
        DisposeUploadPresentation();
        DisposeDownloadPresentation();
        RetireStorageAnalysis();
        RetireServerUsers();
        TransfersPanel.Dispose();
        RetireChecksumDialog();
        _browserDialog?.Hide();
        _storageDialog?.Hide(); _storageControl?.Dispose();
        _disposed = true; CollectionsPanel.Dispose(); RecentPane.Dispose(); SearchPane.Dispose(); NasTasksPane.Dispose(); TrashPane.Dispose(); _thumbnailController.Dispose(); _lifetime.Cancel(); _loadCancellation?.Cancel();
        _connectionCancellation?.Cancel();
        if (_connection is not null)
        {
            _connection.SessionUpdated -= Connection_SessionUpdated;
            _connection.ConnectionIssue -= Connection_Issue;
        }
        RetireFileViewers();
        _connectionCancellation?.Dispose(); _loadCancellation?.Dispose(); _lifetime.Dispose();
    }

    private async void Connect_Click(object sender, RoutedEventArgs e) => await ExecutePrimaryConnectionActionAsync();

    private void ConnectionPanel_SizeChanged(object sender, SizeChangedEventArgs args)
    {
        if (ConnectionBrandHost is null || ConnectionBrandColumn is null || ConnectionCardColumn is null) return;
        var width = args.NewSize.Width;
        var wide = width >= 960;
        var compact = args.NewSize.Height < 610;
        var shortWindow = args.NewSize.Height < 690;
        int inset = compact ? 16 : shortWindow ? 24 : 36;
        var brandWidth = wide ? Math.Clamp(width * .39, 350, 540) : 0;
        var gap = wide ? Math.Clamp(width * .05, 32, 72) : 0;
        var side = width < 440 ? 12 : 20;
        var cardWidth = Math.Clamp(width - brandWidth - gap - 2 * side, 0, 536);
        ConnectionBrandHost.Visibility = wide ? Visibility.Visible : Visibility.Collapsed;
        ConnectionBrandColumn.Width = new GridLength(brandWidth);
        ConnectionCardColumn.Width = new GridLength(cardWidth);
        ConnectionFormGrid.ColumnSpacing = gap;
        ConnectionGlow.Visibility = ConnectionBrandHost.Visibility;
        var artSize = compact ? 240 : shortWindow ? 310 : Math.Min(420, brandWidth);
        bool stackActions = cardWidth < 425 || _browserTextSettings.TextScaleFactor > 1.2;
        WelcomeActionDivider.Visibility = stackActions ? Visibility.Collapsed : Visibility.Visible;
        Grid.SetColumnSpan(LocalServerFromConnectionButton, stackActions ? 3 : 1);
        Grid.SetColumnSpan(LocalMediaButton, stackActions ? 3 : 1);
        Grid.SetRow(LocalMediaButton, stackActions ? 1 : 0);
        Grid.SetColumn(LocalMediaButton, stackActions ? 0 : 2);
        ConnectionWelcomeArt.Width = ConnectionWelcomeArt.Height = artSize;
        // The source illustration has transparent upper/lower insets. Compensate
        // within its own stack so the image and headline read as one group.
        var opticalInset = Math.Round(artSize * .15);
        ConnectionWelcomeArt.Margin = new Thickness(0, -opticalInset, 0, -opticalInset);
        var outer = compact ? 8 : shortWindow ? 12 : 16;
        ConnectionFormGrid.Margin = new Thickness(side, outer, side, outer);
        ConnectionFormFields.Spacing = compact ? 8 : shortWindow ? 12 : 16;
        var cardSide = cardWidth < 400 ? 20 : compact ? 32 : 40;
        ConnectionFormCard.Padding = new Thickness(cardSide, inset, cardSide, inset);
        ConnectionModeTitle.Margin = new Thickness(0, 0, 0, compact ? 0 : 6);
        foreach (var field in new Control[] { ServerBox, ConnectionNameBox, ConnectionNetworkBox, AuthenticationBox, UsernameBox, PasswordBox })
            field.Height = shortWindow ? 36 : 40;
    }

    private async Task ConnectFromFormAsync()
    {
        if (_connection is null || _files is null || _connecting || _tailnetBusy) return;
        ApplyPendingConnectionText(); // Local-server handoff can also enter here directly.
        if (!TryReadConnectionAddress(out var address))
        {
            ShowAddressError();
            return;
        }
        if (PasswordAuthentication && string.IsNullOrWhiteSpace(UsernameBox.Text))
        {
            LoginError("请输入服务器用户名。");
            FocusConnectionField(UsernameBox);
            return;
        }
        if (PasswordAuthentication && PasswordBox.Password.Length == 0)
        {
            LoginError("请输入服务器密码。");
            FocusConnectionField(PasswordBox);
            return;
        }
        var login = !PasswordAuthentication
            ? new LoginInput(AuthenticationMode.NoAuthentication, KeepSignedIn: KeepSignedInBox.IsChecked == true)
            : new LoginInput(AuthenticationMode.Password, UsernameBox.Text, PasswordBox.Password, KeepSignedInBox.IsChecked == true);
        var displayName = string.IsNullOrWhiteSpace(ConnectionNameBox.Text) ? ConnectionChoice.DefaultDisplayName(address) : ConnectionNameBox.Text.Trim();
        var network = SelectedConnectionNetwork;
        if (!ConnectionNetworkReady)
        {
            LoginError("请先启动内嵌 Tailscale 并完成授权，再连接服务器。");
            return;
        }
        var profile = _selectedProfile is { } saved
            ? saved with { DisplayName = displayName, BaseAddress = address, Network = network,
                SourceRevision = saved.BaseAddress.AbsoluteUri == address.AbsoluteUri && saved.Network == network ? saved.SourceRevision : Guid.NewGuid() }
            : new ConnectionProfile(Guid.NewGuid(), Guid.NewGuid(), displayName, address, network, new ProxyPolicy(ProxyMode.Direct));
        await RunConnectionAsync(token => _connection.ConnectAsync(profile, login, token), profile.Id, alias: displayName);
    }

    private Task RunConnectionAsync(Func<CancellationToken, Task<ConnectionSession>> connect, Guid profileId,
        bool restoring = false, bool silent = false, bool openingOnly = false, string? alias = null)
        => _connectionOperation = RunConnectionCoreAsync(connect, profileId, restoring, silent, openingOnly, alias);

    private async Task RunConnectionCoreAsync(Func<CancellationToken, Task<ConnectionSession>> connect, Guid profileId,
        bool restoring, bool silent, bool openingOnly, string? alias)
    {
        if (_connection is null || _files is null || _connecting || _disposed || _retiringTextViewers ||
            _connectionDraftDialog || _browserDialog is not null) return;
        // A forced disconnect clears _session immediately but can leave detached local drafts.
        if (!openingOnly && ConnectionDrafts() is { Length: > 0 } drafts)
        {
            // Do not begin retirement, disable fields, clear credentials, or
            // authenticate elsewhere before the user resolves these windows.
            if (!silent) await ShowConnectionDraftsAsync(drafts, _session is null ? "登录" : "切换连接");
            return;
        }
        _connectionCancellation?.Dispose();
        _connectionCancellation = CancellationTokenSource.CreateLinkedTokenSource(_lifetime.Token);
        var token = _connectionCancellation.Token;
        _restoringConnection = restoring;
        _openingWorkspace = openingOnly;
        ConnectionSession? openingSession = null;
        bool workspaceShown = false;
        bool OpeningIsCurrent() => openingSession is null ||
            _session?.Id == openingSession.Id && _session.Account == openingSession.Account;
        Control? failureFocus = null;
        SetConnecting(true);
        if (silent)
            LoginNotice.IsOpen = false;
        else
        {
            LoginNotice.Title = "";
            LoginErrorDetailsButton.Visibility = Visibility.Collapsed;
            LoginNotice.Severity = InfoBarSeverity.Informational;
            LoginNotice.IsClosable = false;
            LoginNotice.Message = openingOnly ? "正在打开文件空间…" : restoring ? "正在恢复已保存连接…" : "正在连接服务器…";
            LoginNotice.IsOpen = true;
        }
        try
        {
            if (!openingOnly && _session is { } previous)
            {
                CloseCinema();
                RetireFileViewers();
                if (_playback is not null) await _playback.CloseAccountAsync(previous.Account, token);
                if (!OwnsSession(previous)) return;
                await _connection.DisconnectAsync(previous.Account, token);
                if (!OwnsSession(previous)) return;
                ClearActiveWorkspace();
            }
            token.ThrowIfCancellationRequested();
            openingSession = await connect(token);
            if (_disposed || _retiringTextViewers) return;
            _session = openingSession;
            if (!openingOnly) _workspaceAlias = alias;
            _savedConnectionRecovery.Remove(profileId);
            PasswordBox.Password = "";
            _sessionPasswordMinimum = Math.Clamp(_session.Capabilities.MinimumPasswordLength, 1, 128);
            token.ThrowIfCancellationRequested();
            _openingWorkspace = true;
            UpdateConnectionPrimaryAction();
            if (!silent)
            {
                LoginNotice.Message = "正在打开文件空间…";
                LoginNotice.IsOpen = true;
            }
            var root = await _files.GetRootAsync(openingSession, token);
            token.ThrowIfCancellationRequested();
            if (_disposed || !OpeningIsCurrent()) return;
            _root = root;
            var initialDirectory = root;
            if (_files is INavigationStateService navigation)
            {
                try { initialDirectory = await navigation.GetLastDirectoryAsync(openingSession.Account, token) ?? root; }
                catch (FilewayException error) when (error.Error.Code == ErrorCode.LocalStorageUnavailable)
                { SetNotice("已连接", "上次浏览位置暂不可用，已打开根目录。", InfoBarSeverity.Warning); }
            }
            token.ThrowIfCancellationRequested();
            if (_disposed || !OpeningIsCurrent()) return;
            _trail.Clear(); _trail.Add(root); ClearFolderHistory();
            if (initialDirectory.WirePath != root.WirePath) _trail.Add(initialDirectory);
            void ShowWorkspace()
            {
                if (workspaceShown || _disposed || token.IsCancellationRequested || !OpeningIsCurrent()) return;
                workspaceShown = true;
                _workspaceRetrySession = null;
                LoginNotice.IsOpen = false;
                ConnectionLabel.Text = _workspaceAlias ?? BrowserText("我的文件"); SidebarConnectionActionLabel.Text = "切换连接";
                LogoutButton.Visibility = Visibility.Visible;
                SetConnectionView(false);
                NavigationCommands.IsEnabled = !_connecting;
            }
            if (!await LoadAsync(initialDirectory, openingToken: token, firstPageReady: ShowWorkspace) &&
                !workspaceShown && initialDirectory.WirePath != root.WirePath && !_disposed && !token.IsCancellationRequested &&
                OpeningIsCurrent())
            {
                _trail.Clear(); _trail.Add(root);
                await LoadAsync(root, openingToken: token, firstPageReady: ShowWorkspace);
            }
            token.ThrowIfCancellationRequested();
            if (_disposed || !OpeningIsCurrent()) return;
            if (!workspaceShown)
            {
                _workspaceRetrySession = _session?.Id;
                _directory = null;
                SetConnectionView(true);
                PresentNotice(LoginNotice, LoginErrorDetailsButton, "已登录，暂时无法打开文件空间",
                    _loadStateDescription ?? "请重试打开文件空间。", InfoBarSeverity.Warning);
                failureFocus = ConnectButton;
                return;
            }
            try { await RefreshSavedConnectionsAsync(selectMostRecent: true); }
            catch (Exception exception) when (exception is not OperationCanceledException)
            { SetNotice("已连接，列表更新失败", exception, InfoBarSeverity.Warning); }
        }
        catch (Exception exception) when (exception is OperationCanceledException ||
            token.IsCancellationRequested && exception is FilewayException { Error.Code: ErrorCode.Canceled })
        {
            if (!_disposed && !workspaceShown && OpeningIsCurrent())
            {
                if (openingSession is not null)
                {
                    _workspaceRetrySession = _session?.Id;
                    _directory = null;
                }
                SetConnectionView(true);
                PresentNotice(LoginNotice, LoginErrorDetailsButton, "",
                    openingSession is not null ? "已登录，打开文件空间已取消。" : "连接已取消。", InfoBarSeverity.Informational);
                failureFocus = ConnectButton;
            }
        }
        catch (Exception exception)
        {
            if (_disposed || !OpeningIsCurrent()) return;
            if (silent || _session is null || _directory is null) SetConnectionView(true);
            var error = DescribeError(exception);
            if (openingSession is not null)
            {
                if (_directory is null) _workspaceRetrySession = _session?.Id;
                PresentNotice(LoginNotice, LoginErrorDetailsButton, "已登录，暂时无法打开文件空间",
                    error.Message, InfoBarSeverity.Error, error);
            }
            else
            {
                if (restoring) RememberConnectionRecovery(profileId, error);
                if (restoring && SelectedConnectionNetwork == NetworkMode.EmbeddedTailnet && error.Code == ErrorCode.CapabilityMissing)
                    PresentNotice(LoginNotice, LoginErrorDetailsButton, "内嵌网络需要处理", error.Message, InfoBarSeverity.Warning, error);
                else LoginError(error, automatic: silent, restoring: restoring);
            }
            failureFocus = openingSession is null && (error.Code is ErrorCode.AuthenticationExpired or ErrorCode.CredentialsUnavailable)
                ? PasswordAuthentication ? PasswordBox : AuthenticationBox : ConnectButton;
        }
        finally
        {
            _restoringConnection = false;
            _openingWorkspace = false;
            if (!_disposed)
            {
                PasswordBox.Password = "";
                LoginNotice.IsClosable = true;
                SetConnecting(false);
                if (!silent && failureFocus is not null) FocusConnectionField(failureFocus);
            }
        }
    }

    private void SetConnecting(bool connecting)
    {
        _connecting = connecting;
        CollectionsButton.IsEnabled = !connecting && _session is not null && _collections is not null;
        SidebarCollections.IsEnabled = CollectionsButton.IsEnabled;
        if (connecting) { HideCollections(); CollectionsPanel.SetContext(null, null, null, null); SidebarCollections.SetSnapshot(null); }
        UpdateThumbnailContext();
        NewConnectionButton.IsEnabled = !connecting && _connection is not null;
        ForgetSavedButton.IsEnabled = SavedConnectionBox.IsEnabled = !connecting;
        LocalMediaButton.IsEnabled = ConnectionNameBox.IsEnabled = ServerBox.IsEnabled = AuthenticationBox.IsEnabled = !connecting;
        UpdateNetworkPane();
        UsernameBox.IsEnabled = PasswordBox.IsEnabled = KeepSignedInBox.IsEnabled = !connecting;
        CancelConnectionButton.Visibility = connecting ? Visibility.Visible : Visibility.Collapsed;
        DismissConnection.Visibility = !connecting && _session is not null && _directory is not null ? Visibility.Visible : Visibility.Collapsed;
        NavigationCommands.IsEnabled = !connecting && _session is not null;
        SortBox.IsEnabled = !connecting;
        UpdateSelection();
        UpdateBreadcrumbs();
        if (!connecting && _session is not null && _collections is not null) _ = CollectionsPanel.RefreshAsync();
    }

    private void CancelConnection_Click(object sender, RoutedEventArgs args) => _connectionCancellation?.Cancel();

    private async Task RefreshSavedConnectionsAsync(bool selectMostRecent = false)
    {
        if (_catalog is null || _disposed) return;
        var saved = await _catalog.ListAsync(_lifetime.Token);
        if (_disposed) return;
        var selected = _selectedProfile?.Id;
        _refreshingSavedConnections = true;
        try
        {
            var choices = saved.Select(item => new ConnectionChoice(item)).ToArray();
            SavedConnectionBox.ItemsSource = choices;
            SavedConnectionsPanel.Visibility = choices.Length == 0 ? Visibility.Collapsed : Visibility.Visible;
            SavedConnectionBox.SelectedItem = choices.FirstOrDefault(item => item.Saved.Profile.Id == selected)
                ?? (selectMostRecent ? choices.FirstOrDefault() : null);
        }
        finally { _refreshingSavedConnections = false; }
        FillSavedSelection();
    }

    private void SavedConnection_Changed(object sender, SelectionChangedEventArgs args)
    {
        if (!_refreshingSavedConnections && !_connecting) FillSavedSelection();
    }

    private void FillSavedSelection()
    {
        ResetConnectionTextEdits();
        _workspaceRetrySession = null;
        LoginNotice.IsOpen = false;
        if (SavedConnectionBox.SelectedItem is not ConnectionChoice choice)
        {
            _selectedProfile = null;
            ConnectionModeTitle.Text = "连接服务器";
            ForgetSavedButton.Visibility = Visibility.Collapsed;
            UpdateConnectionPrimaryAction();
            return;
        }
        var saved = choice.Saved;
        _selectedProfile = saved.Profile;
        ConnectionModeTitle.Text = "编辑已保存连接";
        _applyingConnectionForm = true;
        try
        {
            ConnectionNameBox.Text = choice.DisplayName;
            ServerBox.Text = saved.Profile.BaseAddress.AbsoluteUri;
            ConnectionNetworkBox.SelectedIndex = (int)saved.Profile.Network;
            AuthenticationBox.SelectedIndex = saved.AuthenticationMode == AuthenticationMode.NoAuthentication ? 1 : 0;
            UsernameBox.Text = saved.Username;
            PasswordBox.Password = "";
            KeepSignedInBox.IsChecked = saved.KeepSignedIn;
        }
        finally { _applyingConnectionForm = false; }
        ForgetSavedButton.Visibility = Visibility.Visible;
        UpdateNetworkPane();
    }

    private async Task RestoreSelectedAsync(bool silent = false)
    {
        if (_connection is null || SavedConnectionBox.SelectedItem is not ConnectionChoice choice || _connecting || _tailnetBusy) return;
        if (!choice.Saved.KeepSignedIn) { LoginError("此连接未保持登录，请输入密码重新连接。"); return; }
        // At startup the service can start a saved embedded network identity.
        // Manual actions use the currently observed network readiness.
        if (!silent && !ConnectionNetworkReady) return;
        await RunConnectionAsync(token => _connection.RestoreAsync(choice.Saved.Profile.Id, token),
            choice.Saved.Profile.Id, restoring: true, silent: silent, alias: choice.DisplayName);
    }

    private void NewConnection_Click(object sender, RoutedEventArgs args)
    {
        if (_connecting) return;
        ResetConnectionTextEdits();
        _workspaceRetrySession = null;
        _refreshingSavedConnections = _applyingConnectionForm = true;
        try
        {
            SavedConnectionBox.SelectedItem = null;
            _selectedProfile = null;
            ConnectionModeTitle.Text = "连接服务器";
            ConnectionNameBox.Text = string.Empty;
            ServerBox.Text = string.Empty;
            ConnectionNetworkBox.SelectedIndex = (int)NetworkMode.SystemNetwork;
            AuthenticationBox.SelectedIndex = 0;
            UsernameBox.Text = string.Empty;
            PasswordBox.Password = string.Empty;
            KeepSignedInBox.IsChecked = true;
        }
        finally { _refreshingSavedConnections = _applyingConnectionForm = false; }
        ForgetSavedButton.Visibility = Visibility.Collapsed;
        LoginNotice.IsOpen = false;
        UpdateNetworkPane();
        FocusConnectionField(ServerBox);
    }

    private bool OwnsSession(ConnectionSession session) =>
        !_disposed && _session?.Id == session.Id && _session.Account == session.Account;

    private bool CanEndConnection => !_disposed && !_retiringTextViewers && !_connecting &&
        !_connectionDraftDialog && _browserDialog is null;

    private async void ForgetSaved_Click(object sender, RoutedEventArgs args)
    {
        if (!CanEndConnection || _catalog is null || SavedConnectionBox.SelectedItem is not ConnectionChoice choice) return;
        var sessionId = _session?.Id;
        var confirm = new ContentDialog { Title = "忘记这个连接？", Content = "将移除本机连接档案与保存的会话。服务器上的文件不会删除。", PrimaryButtonText = "忘记连接", CloseButtonText = "取消", DefaultButton = ContentDialogButton.None };
        if (await ShowBrowserDialogAsync(confirm) != ContentDialogResult.Primary || !CanEndConnection ||
            _session?.Id != sessionId || !ReferenceEquals(SavedConnectionBox.SelectedItem, choice)) return;
        // Another window can edit while the confirmation is visible. Preflight after it closes.
        await (_connectionOperation = EndConnectionAsync(choice.Saved.Profile.Id, forget: true));
    }

    private async void Logout_Click(object sender, RoutedEventArgs args)
    {
        if (!CanEndConnection || _session is not { } session) return;
        await (_connectionOperation = EndConnectionAsync(session.Account.ProfileId, forget: false));
    }

    private async Task EndConnectionAsync(Guid profileId, bool forget)
    {
        if (_connection is null || _catalog is null) return;
        var retiring = _session?.Account.ProfileId == profileId ? _session : null;
        if (ConnectionDrafts(profileId) is { Length: > 0 } drafts)
        {
            await ShowConnectionDraftsAsync(drafts, forget ? "忘记连接" : "退出登录");
            return;
        }
        SetConnecting(true);
        CancelConnectionButton.Visibility = Visibility.Collapsed;
        ConnectButton.Content = forget ? "正在移除…" : "正在退出…";
        try
        {
            if (retiring is not null)
            {
                CloseCinema();
                RetireFileViewers();
            }
            try
            {
                if (forget) await _catalog.ForgetAsync(profileId, _lifetime.Token);
                else if (retiring is not null) await _connection.LogoutAsync(retiring.Account, _lifetime.Token);
                _savedConnectionRecovery.Remove(profileId);
            }
            catch (FilewayException error) when (forget && error.Error.Code == ErrorCode.Conflict)
            {
                // The protected-transfer/journal guard refused removal before logout.
                retiring = null;
                throw;
            }
            finally
            {
                // Local credential/cache cleanup can fail after the session is already retired.
                if (retiring is not null && OwnsSession(retiring))
                {
                    ClearActiveWorkspace();
                    SetConnectionView(true);
                    if (_playback is not null) await _playback.CloseAccountAsync(retiring.Account, _lifetime.Token);
                }
            }
            await RefreshSavedConnectionsAsync();
            if (!_disposed) PresentNotice(LoginNotice, LoginErrorDetailsButton, "",
                forget ? "本机连接已移除。" : "已退出登录。连接档案保留，保存的会话已清除。", InfoBarSeverity.Informational);
        }
        catch (OperationCanceledException) { }
        catch (Exception exception) { if (!_disposed) LoginError(DescribeError(exception)); }
        finally { if (!_disposed) SetConnecting(false); }
    }

    private void ClearActiveWorkspace()
    {
        _session = null; _root = null; _directory = null; ++_generation; _loadCancellation?.Cancel();
        StopWorkspacePreview();
        _browserDialog?.Hide();
        CloseCinema();
        RetireFileViewers();
        _workspaceRetrySession = null;
        _remoteClipboard.Clear();
        ClearFileMoveDrag();
        HideCollections();
        ClearUploadPresentation();
        ClearDownloadPresentation();
        Notice.IsOpen = false;
        ReceiptWarning.IsOpen = false;
        ResetToast(Notice);
        ResetToast(ReceiptWarning);
        CollectionsPanel.SetContext(null, null, null, null);
        SidebarCollections.SetSnapshot(null); SidebarCollections.IsEnabled = false;
        UpdateThumbnailContext();
        _directoryCache.Clear();
        _items.Clear(); _sortedItems = null; _rows.Clear(); _trail.Clear(); ClearFolderHistory(); SearchBox.Text = "";
        NavigationCommands.IsEnabled = false; LogoutButton.Visibility = DismissConnection.Visibility = Visibility.Collapsed;
        _workspaceAlias = null;
        ConnectionLabel.Text = "尚未连接"; SidebarConnectionActionLabel.Text = "连接服务器"; PathBox.Text = "尚未连接";
        UpdateBreadcrumbs(); ResetOperationContext();
        _loadStateTitle = _loadStateDescription = null;
        SetLoading(false); SetDetailsVisible(false); ApplyFilter();
    }

    private void Connection_SessionUpdated(object? sender, ConnectionSession session) => DispatcherQueue.TryEnqueue(() =>
    {
        if (OwnsSession(session) && _session is { } previous)
        {
            _session = session;
            if (session.Permissions != previous.Permissions)
            {
                _pendingVisit = null;
                _directoryCache.Clear();
                StopWorkspacePreview();
                CloseCinema();
                if (previous.Permissions.Download && !session.Permissions.Download)
                    RetireFileViewers();
                else if (previous.Permissions.Modify && !session.Permissions.Modify)
                    foreach (var window in _textWindows.ToArray()) window.RestrictEditing();
            }
            UpdateThumbnailContext();
            ConnectionLabel.Text = _workspaceAlias ?? BrowserText("我的文件");
            UpdateSelection();
        }
    });

    private void Connection_Issue(object? sender, ConnectionIssue issue) => DispatcherQueue.TryEnqueue(async () =>
    {
        if (_disposed || _session?.Id != issue.SessionId || _session.Account != issue.Account) return;
        if (!issue.SessionInvalidated)
        {
            SetNotice("连接状态需要处理", issue.Error, InfoBarSeverity.Warning);
            return;
        }
        bool preserveDraft = ConnectionPanel.Visibility == Visibility.Visible &&
            (SavedConnectionBox.SelectedItem is not ConnectionChoice choice || choice.Saved.Profile.Id != issue.Account.ProfileId ||
                HasSavedConnectionEdits(choice) || PasswordBox.Password.Length > 0);
        RememberConnectionRecovery(issue.Account.ProfileId, issue.Error);
        ClearActiveWorkspace();
        SetConnectionView(true);
        if (!preserveDraft && SelectSavedConnection(issue.Account.ProfileId))
        {
            LoginError(issue.Error);
            FocusConnectionForm();
        }
        else LoginError("原文件空间已断开。当前连接表单已保留。");
        if (_textWindows.Count != 0)
            LoginNotice.Message += " 请先在文档窗口复制需要的草稿，再关闭文档。";
        try { if (_playback is not null) await _playback.CloseAccountAsync(issue.Account, _lifetime.Token); }
        catch (OperationCanceledException) { }
        catch (Exception) { /* Session leases are already retired by the connection service. */ }
    });

    private async Task<bool> LoadAsync(RemoteResourceRef directory, BrowserFolderHistory.Visit? visit = null, FolderFocus? returnFocus = null,
        Action? firstPageReady = null, Action<ErrorInfo>? refreshFailed = null, CancellationToken openingToken = default)
    {
        if (_files is null || _session is not { } session || _disposed || directory.Account != session.Account) return false;
        if (visit is not null && !visit.Matches(session, directory)) return false;
        var refreshing = refreshFailed is not null;
        var keepSearch = refreshing && BrowserSearchPopup.IsOpen && SearchContextIsCurrent;
        var isSameDirectory = _directory is { } currentDir && BrowserFolderHistory.SameDirectory(currentDir, directory);
        BrowserDirectoryCache.DirectoryCacheEntry? warmCache = null;
        var hasWarmCache = !refreshing && _directoryCache.TryGet(session, directory, out warmCache);
        var isSilentInPlaceRefresh = refreshing && isSameDirectory && _items.Count > 0;
        var silentMode = hasWarmCache || isSilentInPlaceRefresh;
        _pendingVisit = null;
        var visitNavigation = _navigationRevision;
        ClearFileMoveDrag();
        _loadCancellation?.Cancel(); _loadCancellation?.Dispose();
        _loadCancellation = CancellationTokenSource.CreateLinkedTokenSource(_lifetime.Token, openingToken);
        var token = _loadCancellation.Token;
        var generation = ++_generation;
        if (keepSearch) _browserSearchContext = (generation, session.Id, session.Account);
        if (!silentMode) _thumbnailController.Invalidate(dropPreviews: true);
        bool CurrentLoad() => !_disposed && generation == _generation && _session?.Id == session.Id && _session.Account == session.Account;
        _loadStateTitle = _loadStateDescription = null;
        var preferenceRevision = ++_preferenceRevision;
        if (hasWarmCache && warmCache is not null)
        {
            // Render the cached directory immediately with no spinner, no blanking,
            // and restored view state, then revalidate silently in the background.
            _directory = directory;
            PathBox.Text = directory.DisplayPath;
            UpdateBreadcrumbs();
            CloseSidebarOverlay();
            var rememberedView = visit is not null
                ? new BrowserDirectoryCache.DirectoryViewState(visit.Filter, visit.Selection, visit.FirstVisible, visit.Preferences)
                : warmCache.ViewState;
            SearchBox.Text = rememberedView?.Filter ?? "";
            RestoreDirectoryTypeFilters(directory);
            _browserPreferences = rememberedView?.Preferences ?? new BrowserPreferences();
            ApplyBrowserPresentation();
            UpdateFolderCommands();
            _items.Clear();
            _items.AddRange(warmCache.Items);
            _sortedItems = null;
            _pendingVisit = visit;
            Notice.IsOpen = false;
            SetLoading(false);
            ApplyFilter(rebuild: !isSameDirectory);
            firstPageReady?.Invoke();
            firstPageReady = null;
            if (visit is not null && _navigationRevision == visitNavigation && BrowserReady)
                _ = RestoreFolderAsync(visit, Task.CompletedTask, generation, visitNavigation, returnFocus);
            else if (rememberedView is not null && _navigationRevision == visitNavigation && BrowserReady && _trail.Count > 0)
            {
                var synthetic = new BrowserFolderHistory.Visit(
                    session.Id, _trail.ToArray(), rememberedView.Filter, rememberedView.Preferences,
                    rememberedView.Selection, Incomplete: false, rememberedView.FirstVisible);
                _pendingVisit = synthetic;
                _ = RestoreFolderAsync(synthetic, Task.CompletedTask, generation, visitNavigation, returnFocus);
            }
        }
        else if (isSilentInPlaceRefresh || refreshing)
        {
            // Keep this window's live filters, path draft and presentation.
            // A stored preference can be older or belong to another window.
            if (!isSilentInPlaceRefresh)
            {
                _items.Clear(); _sortedItems = null;
                _rows.Clear();
            }
        }
        else
        {
            _items.Clear(); _sortedItems = null;
            _directory = directory; PathBox.Text = directory.DisplayPath; UpdateBreadcrumbs(); CloseSidebarOverlay();
            _rows.Clear(); SearchBox.Text = visit?.Filter ?? "";
            RestoreDirectoryTypeFilters(directory);
            _browserPreferences = visit?.Preferences ?? new BrowserPreferences();
            ApplyBrowserPresentation();
            UpdateFolderCommands();
        }
        if (!hasWarmCache) _pendingVisit = visit;
        var preferences = refreshing || hasWarmCache ? Task.CompletedTask : ReadBrowserPreferencesAsync(directory, session, generation, preferenceRevision, token);
        if (!silentMode) { SetLoading(true); Notice.IsOpen = false; EmptyState.Visibility = Visibility.Collapsed; }
        bool loaded = false;
        try
        {
            var query = Query();
            string? cursor = null;
            var seenCursors = new HashSet<string>(StringComparer.Ordinal);
            var incoming = silentMode ? new List<RemoteFile>(_items.Count) : null;
            // Show page one immediately, then coalesce fast pages before sorting and
            // rebuilding virtualized rows. Slow responses still make visible progress.
            long nextVisibleCount = 1;
            long lastPublished = Environment.TickCount64;
            do
            {
                var page = await _files.ListAsync(directory, query with { Cursor = cursor }, token);
                if (!CurrentLoad()) return false;
                if (refreshing && _session?.Permissions != session.Permissions) return false;
                token.ThrowIfCancellationRequested();
                if (page.Directory.Account != session.Account || page.Items.Any(file => file.Resource.Account != session.Account))
                    throw new FilewayException(new ErrorInfo(ErrorCode.SourceChanged, "文件列表与当前连接不一致。"));
                if (visit is not null && !visit.Matches(session, page.Directory))
                    throw new FilewayException(new ErrorInfo(ErrorCode.SourceChanged, "目录已变化，请重新打开。"));
                if (incoming is not null)
                {
                    incoming.AddRange(page.Items);
                }
                else
                {
                    _items.AddRange(page.Items); _sortedItems = null;
                }
                cursor = page.NextCursor;
                if (cursor is not null && !seenCursors.Add(cursor)) throw new FilewayException(new ErrorInfo(ErrorCode.ProtocolMismatch, "服务器返回了重复的分页标记。"));
                if (incoming is null && (cursor is null || firstPageReady != null || _items.Count >= nextVisibleCount ||
                    Environment.TickCount64 - lastPublished >= 500))
                {
                    ApplyFilter();
                    firstPageReady?.Invoke();
                    firstPageReady = null;
                    nextVisibleCount = Math.Max(1, (long)_items.Count * 2);
                    lastPublished = Environment.TickCount64;
                }
            } while (cursor is not null);
            if (incoming is not null)
            {
                if (BrowserDirectoryCache.AreEquivalentUnordered(_items, incoming))
                {
                    // Zero perceptible change when the backend matches our cached view.
                    _directoryCache.Touch(session, directory);
                }
                else
                {
                    _directoryCache.Set(session, directory, incoming);
                    _items.Clear();
                    _items.AddRange(incoming);
                    _sortedItems = null;
                    ReconcileFilterRows();
                }
            }
            else
            {
                _directoryCache.Set(session, directory, _items);
            }
            loaded = true;
            if (!refreshing && CurrentLoad() && _files is INavigationStateService navigation)
            {
                var historyNavigation = _navigationRevision;
                try { await navigation.RememberDirectoryAsync(directory, token); }
                catch (FilewayException error) when (error.Error.Code == ErrorCode.LocalStorageUnavailable)
                { if (CurrentLoad()) SetNotice("目录已打开", "浏览位置未能保存，下次启动可能回到根目录。", InfoBarSeverity.Warning); }
                catch (Exception error) when (token.IsCancellationRequested &&
                    (error is OperationCanceledException or FilewayException { Error.Code: ErrorCode.Canceled }))
                {
                    // The listing is complete; cancelling the local save must not turn its empty state into a listing error.
                    if (CurrentLoad() && _currentPane == MainPane.Browser && _navigationRevision == historyNavigation)
                        SetNotice("目录已打开", "浏览位置未能保存，下次启动可能回到根目录。", InfoBarSeverity.Warning);
                }
            }
        }
        catch (Exception exception) when (exception is OperationCanceledException ||
            token.IsCancellationRequested && exception is FilewayException { Error.Code: ErrorCode.Canceled })
        {
            if (CurrentLoad() && !silentMode)
            {
                _loadStateTitle = "加载已取消";
                _loadStateDescription = "可重新加载当前目录。已取得的项目会保留。";
                if (refreshFailed is not null) refreshFailed(new(ErrorCode.Canceled, _loadStateDescription));
                else if (firstPageReady is null) SetNotice(_loadStateTitle, _loadStateDescription, InfoBarSeverity.Informational);
            }
            else if (CurrentLoad() && refreshFailed is not null)
            {
                refreshFailed(new(ErrorCode.Canceled, "目录刷新已取消。"));
            }
        }
        catch (Exception exception)
        {
            if (CurrentLoad())
            {
                var error = DescribeError(exception);
                if (silentMode)
                {
                    // Keep cached items visible without blanking or flashing an error page.
                    if (refreshFailed is not null) refreshFailed(error);
                }
                else
                {
                    _loadStateTitle = "无法加载目录";
                    _loadStateDescription = error.Message;
                    if (refreshFailed is not null) refreshFailed(error);
                    else if (firstPageReady is null) SetNotice(_loadStateTitle, error, InfoBarSeverity.Error);
                }
            }
        }
        finally { if (CurrentLoad() && !silentMode) { SetLoading(false); ApplyFilter(); } }
        if (!hasWarmCache && visit is not null && CurrentLoad() && ReferenceEquals(_pendingVisit, visit))
        {
            if (_navigationRevision != visitNavigation || !BrowserReady) _pendingVisit = null;
            else if (loaded && !token.IsCancellationRequested)
                await RestoreFolderAsync(visit, preferences, generation, visitNavigation, returnFocus);
        }
        return loaded && CurrentLoad();
    }
    private DirectoryQuery Query() => new(_browserPreferences.SortBy, _browserPreferences.Descending);
    private void ReconcileFilterRows()
    {
        var filter = string.IsNullOrWhiteSpace(SearchBox.Text) ? "" : SearchBox.Text;
        var sorted = GetSortedFiles();
        var matching = filter.Length == 0 && _typeFilters.Count == 0
            ? sorted
            : sorted.Where(item => item.Resource.DisplayName.Contains(filter, StringComparison.CurrentCultureIgnoreCase) && MatchesTypeFilters(item)).ToArray();

        _visibleFolderCount = matching.Count(item => item.IsDirectory);
        var existingByPath = new Dictionary<string, FileRow>(_rows.Count, StringComparer.Ordinal);
        foreach (var row in _rows)
            existingByPath.TryAdd(row.File.Resource.WirePath, row);
        var targetPaths = new HashSet<string>(matching.Length, StringComparer.Ordinal);
        foreach (var file in matching)
            targetPaths.Add(file.Resource.WirePath);

        _changingView = true;
        try
        {
            for (int i = _rows.Count - 1; i >= 0; i--)
            {
                if (!targetPaths.Contains(_rows[i].File.Resource.WirePath))
                    _rows.RemoveAt(i);
            }

            for (int i = 0; i < matching.Length; i++)
            {
                var file = matching[i];
                if (i < _rows.Count && string.Equals(_rows[i].File.Resource.WirePath, file.Resource.WirePath, StringComparison.Ordinal))
                {
                    if (!BrowserDirectoryCache.AreFileEquivalent(_rows[i].File, file))
                    {
                        var wasSelected = ActiveFiles.SelectedItems.Contains(_rows[i]);
                        var replacement = new FileRow(file, _browserPreferences);
                        _rows[i] = replacement;
                        if (wasSelected) ActiveFiles.SelectedItems.Add(replacement);
                    }
                    continue;
                }
                var existingIndex = -1;
                for (int j = i + 1; j < _rows.Count; j++)
                {
                    if (string.Equals(_rows[j].File.Resource.WirePath, file.Resource.WirePath, StringComparison.Ordinal))
                    {
                        existingIndex = j;
                        break;
                    }
                }
                if (existingIndex >= 0)
                {
                    var moved = _rows[existingIndex];
                    if (!BrowserDirectoryCache.AreFileEquivalent(moved.File, file))
                    {
                        var wasSelected = ActiveFiles.SelectedItems.Contains(moved);
                        moved = new FileRow(file, _browserPreferences);
                        _rows.Move(existingIndex, i);
                        _rows[i] = moved;
                        if (wasSelected) ActiveFiles.SelectedItems.Add(moved);
                    }
                    else
                    {
                        _rows.Move(existingIndex, i);
                    }
                }
                else
                {
                    _rows.Insert(i, new FileRow(file, _browserPreferences));
                }
            }
        }
        finally { _changingView = false; }

        if (_browserPreferences.ViewMode == BrowserViewMode.WindowsIcons)
        {
            ++_unboundedRowsRevision;
            QueueGridMetricsUpdate();
        }
        UpdateSelection();
        UpdateBrowserSearch();
        UpdateBrowserEmptyState();
    }

    private void ApplyFilter(bool rebuild = false)
    {
        // Match the same literal query submitted to the server, including spaces.
        var filter = string.IsNullOrWhiteSpace(SearchBox.Text) ? "" : SearchBox.Text;
        var sorted = GetSortedFiles();
        var matching = filter.Length == 0 && _typeFilters.Count == 0
            ? sorted
            : sorted.Where(item => item.Resource.DisplayName.Contains(filter, StringComparison.CurrentCultureIgnoreCase) && MatchesTypeFilters(item)).ToArray();
        var prefixMatches = !rebuild && _rows.Count <= matching.Length;
        for (int index = 0; prefixMatches && index < _rows.Count; index++)
            prefixMatches = ReferenceEquals(_rows[index].File, matching[index]);
        if (!prefixMatches || _rows.Count != matching.Length)
        {
            // Derive the overview from the same visible snapshot, never on a
            // selection change, thumbnail callback or live window resize.
            _visibleFolderCount = matching.Count(item => item.IsDirectory);
            _changingView = true;
            try
            {
                if (!prefixMatches || _rows.Count == 0)
                {
                    var selected = ActiveFiles.SelectedItems.Cast<FileRow>().Select(row => row.File.Resource.WirePath).ToHashSet(StringComparer.Ordinal);
                    _thumbnailController.Invalidate();
                    _rows.ReplaceAll(matching.Select(file => new FileRow(file, _browserPreferences)));
                    if (selected.Count > 0)
                        foreach (var row in _rows.Where(row => selected.Contains(row.File.Resource.WirePath)))
                            ActiveFiles.SelectedItems.Add(row);
                }
                else
                    for (int index = _rows.Count; index < matching.Length; index++)
                        _rows.Add(new FileRow(matching[index], _browserPreferences));
            }
            finally { _changingView = false; }
            if (_browserPreferences.ViewMode == BrowserViewMode.WindowsIcons)
            {
                ++_unboundedRowsRevision;
                QueueGridMetricsUpdate();
            }
        }
        UpdateSelection();
        UpdateBrowserSearch();
        UpdateBrowserEmptyState();
    }

    private void UpdateBrowserEmptyState()
    {
        UpdateBrowserDetailsLayout();
        if (LoadingRing.IsActive) return;
        EmptyState.Visibility = _rows.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
        bool filtering = !string.IsNullOrWhiteSpace(SearchBox.Text) || _typeFilters.Count > 0;
        bool failed = _session is not null && _loadStateTitle is not null;
        bool canClear = _session is not null && !failed && filtering && _items.Count > 0;
        EmptyState.Title = _session is null ? BrowserText("尚未连接") :
            _loadStateTitle ?? BrowserText(canClear ? "没有匹配的文件" : "这个目录还没有文件");
        EmptyState.Description = failed ? _loadStateDescription ?? string.Empty : string.Empty;
        RetryLoadButton.Visibility = failed ? Visibility.Visible : Visibility.Collapsed;
        ClearBrowserFiltersButton.Visibility = canClear ? Visibility.Visible : Visibility.Collapsed;
        BrowserEmptyActions.Visibility = failed || canClear ? Visibility.Visible : Visibility.Collapsed;
    }

    private void SetLanguage(AppLanguage language)
    {
        if (_disposed) return;
        if (Localization.TrySetLanguage(language)) return;
        // RadioMenuFlyoutItem updates before Click. Restore the last confirmed
        // choice and keep any unrelated notice or operation action untouched.
        RefreshLanguageMenu();
        _ = ShowBrowserDialogAsync(new ContentDialog
        {
            Title = BrowserText("语言未保存"),
            Content = BrowserText("仍使用原来的语言。请检查设置权限后重试。"),
            CloseButtonText = BrowserText("关闭"),
        });
    }

    private void RefreshLanguageMenu()
    {
        var language = Localization.Language;
        LanguageFollowItem.IsChecked = language == AppLanguage.FollowSystem;
        LanguageChineseItem.IsChecked = language == AppLanguage.Chinese;
        LanguageEnglishItem.IsChecked = language == AppLanguage.English;
    }

    private void LanguageFollow_Click(object sender, RoutedEventArgs args) => SetLanguage(AppLanguage.FollowSystem);
    private void LanguageChinese_Click(object sender, RoutedEventArgs args) => SetLanguage(AppLanguage.Chinese);
    private void LanguageEnglish_Click(object sender, RoutedEventArgs args) => SetLanguage(AppLanguage.English);

    /// <summary>Applies the active language to the named menu surfaces; keys fall back to Chinese.</summary>
    private void ApplyLocalization()
    {
        if (!DispatcherQueue.HasThreadAccess)
        {
            DispatcherQueue.TryEnqueue(ApplyLocalization);
            return;
        }
        if (_disposed) return;
        Localization.ApplyCurrentCulture();
        RefreshLanguageMenu();
        var wasEnglish = _browserEnglish;
        _browserEnglish = Localization.IsEnglish;
        if (wasEnglish != _browserEnglish)
        {
            foreach (var row in _rows) row.RefreshDisplayLanguage();
            if (ActiveFiles.SelectedItems.Count == 1 && ActiveFiles.SelectedItem is FileRow selected)
                DetailsKindText.Text = selected.TypeLabel;
        }
        string T(string key) => BrowserText(key);
        ConnectionBrandTitle.Text = T("连接你的文件空间");
        ConnectionDeployLabel.Text = T("部署本地服务端");
        LocalMediaLabel.Text = Localization.IsEnglish ? "Play local media" : "打开本机媒体";
        AutomationProperties.SetName(LocalMediaButton, Localization.IsEnglish ? "Open local media" : "打开本机媒体文件");
        ToolTipService.SetToolTip(LocalMediaButton, Localization.IsEnglish
            ? "Play a local video or audio file without connecting" : "无需连接服务器，直接播放本机视频或音频");
        AutomationProperties.SetName(LocalServerFromConnectionButton, T("打开本地服务端页面"));
        ToolTipService.SetToolTip(LocalServerFromConnectionButton, T("在这台电脑上配置和管理共享服务"));
        LocalizeApplicationMenus();
        LocalizeSidebar();
        // Keep the existing breadcrumb controls and any path edit in progress.
        _rootBreadcrumb?.UpdateRootLabel(T("我的文件"));
        AutomationProperties.SetName(FileGrid, T("文件网格"));
        CancelButton.Content = T("取消加载");
        StatusText.Text = _session is null ? T("尚未连接") :
            FileStatusText(_rows.Count, ActiveFiles.SelectedItems.Count, LoadingRing.IsActive);
        LocalizeBrowserCommands();
        AutomationProperties.SetName(QuickList, T("详细列表"));
        AutomationProperties.SetName(QuickGrid, T("详细网格"));
        ToolTipService.SetToolTip(ViewOptionsButton, T("文件布局"));
        ToolTipService.SetToolTip(StatusText, T("双击或按 Enter 打开"));
        UpdateWorkspacePreview();
        if (DownloadHistoryButton is not null) DownloadHistoryButton.Text = T("下载记录");
        if (UploadHistoryButton is not null) UploadHistoryButton.Text = T("上传记录");
        if (FavoriteActionButton is not null) FavoriteActionButton.Text = T(CollectionsPanel.IsCurrentResourceFavorite ? "取消收藏" : "收藏");
        if (TagActionButton is not null) TagActionButton.Text = T("标记");
    }

    private async Task OpenSelectedAsync()
    {
        if (_disposed || _connecting || _session is not { } session || ActiveFiles.SelectedItem is not FileRow row) return;
        await OpenFileAsync(row, _rows.Where(item => item.IsImage).Select(item => item.File.Resource).ToArray());
    }
    // The compact notification shows only its title; keep the limit visible there.
    // Download advice must not imply another account or a stale session can fetch this file.
    private void PreviewUnavailable(string title)
    {
        var advice = _session?.Permissions.Download != true ? "当前账号没有下载权限。" :
            ActiveDownloadContext is null ? "下载尚未就绪，请检查当前连接。" :
            LoadingRing.IsActive ? "目录仍在加载，请稍候。" :
            _downloadOperationBusy || _downloadPreparing ? "下载操作进行中，请稍候。" :
            "可下载后使用本机应用打开。";
        SetNotice(BrowserText(title), BrowserText(advice), InfoBarSeverity.Informational);
    }

    private async Task OpenFileAsync(FileRow row, IReadOnlyList<RemoteResourceRef> images)
    {
        if (_disposed || _retiringTextViewers || _connecting || _session is not { } session || row.File.Resource.Account != session.Account) return;
        var generation = _generation;
        var navigation = _navigationRevision;
        bool CurrentOpen() => !_connecting && !_retiringTextViewers && generation == _generation &&
            navigation == _navigationRevision && OwnsSession(session);
        if (row.File.IsDirectory) { await NavigateFolderAsync([.. _trail, row.File.Resource]); return; }
        try
        {
            // Use the same classification for preferences and the viewer, even if
            // the server's MIME hint conflicts with the file extension.
            var category = CategoryOf(row);
            if (category is { } openCategory)
            {
                var preferences = OpenWith;
                var preference = preferences.For(openCategory);
                if (preference == OpenPreference.SystemDefault ||
                    (openCategory == OpenWithCategory.Markdown && preference == OpenPreference.SelectedApplication))
                {
                    await OpenWithExternalAsync(row, CurrentOpen, preference, preferences.MarkdownApplicationPath);
                    return;
                }
            }
            if (!session.Permissions.Download && category is OpenWithCategory.Image or OpenWithCategory.Pdf or
                OpenWithCategory.Archive or OpenWithCategory.Text or OpenWithCategory.Markdown)
            {
                PreviewUnavailable("没有下载权限，仅显示文件信息。");
                return;
            }
            if (category == OpenWithCategory.Image)
            {
                if (_images is null) { PreviewUnavailable("预览服务不可用"); return; }
                var window = new ImageWindow(_images, row.File.Resource, images, _files as IRecentAccessService); _imageWindows.Add(window);
                window.SetTheme(Shell.RequestedTheme);
                window.Closed += (_, _) => _imageWindows.Remove(window); window.Activate();
            }
            else if (category is OpenWithCategory.Video or OpenWithCategory.Audio)
            {
                if (_playback is null) { PreviewUnavailable("预览服务不可用"); return; }
                var openingTitle = row.IsAudio ? "正在打开音频" : "正在打开视频";
                SetNotice(openingTitle, string.Empty, InfoBarSeverity.Informational);
                try
                {
                    await _playback.OpenAsync(new PlaybackOpenRequest(new RemotePlaybackInput(row.File.Resource)), _lifetime.Token);
                }
                finally
                {
                    if (CurrentOpen() && Notice.Title == openingTitle && string.IsNullOrEmpty(Notice.Message))
                        Notice.IsOpen = false;
                }
            }
            else if (category == OpenWithCategory.Pdf)
            {
                if (row.File.Size > PdfWindow.MaximumPdfBytes) { PreviewUnavailable("PDF 超过 64 MiB"); return; }
                if (_fileBytes is not { } pdfBytes) { PreviewUnavailable("预览服务不可用"); return; }
                var viewerRevision = _fileViewerRevision;
                var window = new PdfWindow(pdfBytes, row.File.Resource); _pdfWindows.Add(window);
                window.SetTheme(Shell.RequestedTheme);
                window.Closed += async (_, _) =>
                {
                    try { await window.DisposeAsync(); }
                    catch (Exception error)
                    {
                        if (CurrentOpen() && viewerRevision == _fileViewerRevision) ShowFileOpenError(row.Name, ErrorMessage(error));
                    }
                    finally { _pdfWindows.Remove(window); }
                };
                window.Activate();
            }
            else if (category == OpenWithCategory.Archive)
            {
                if (row.File.Size > ArchiveBrowseBudget) { PreviewUnavailable("ZIP 超过 64 MiB"); return; }
                if (_archiveBrowse is not { } archives || _storageSettings is not { } settings)
                { PreviewUnavailable("预览服务不可用"); return; }
                var window = new ArchiveWindow(archives, settings, row.File.Resource); _archiveWindows.Add(window);
                window.SetTheme(Shell.RequestedTheme);
                window.Closed += (_, _) => _archiveWindows.Remove(window); window.Activate();
            }
            else if (category is OpenWithCategory.Text or OpenWithCategory.Markdown)
            {
                if (row.File.Size > TextWindow.MaximumTextBytes) { PreviewUnavailable("文本超过 4 MiB"); return; }
                if (_texts is not { } texts) { PreviewUnavailable("预览服务不可用"); return; }
                var window = new TextWindow(texts, row.File.Resource); _textWindows.Add(window);
                if (!session.Permissions.Modify) window.RestrictEditing();
                window.SetTheme(Shell.RequestedTheme);
                window.Closed += (_, _) => _textWindows.Remove(window); window.Activate();
            }
            else PreviewUnavailable("暂不支持打开此文件");
        }
        catch (OperationCanceledException) { if (CurrentOpen()) SetNotice("打开已取消", "可以重新选择文件。", InfoBarSeverity.Informational); }
        catch (Exception exception) { if (CurrentOpen()) SetNotice("无法打开文件", exception, InfoBarSeverity.Error); }
    }
    private async void ChangePassword_Click(object sender, RoutedEventArgs args)
    {
        if (_disposed || _connecting || _session is not { } session || _accountSecurity is not { } service) return;
        var account = session.Account;
        var current = new PasswordBox { Header = "当前密码" };
        var next = new PasswordBox { Header = "新密码（至少 " + _sessionPasswordMinimum + " 位）" };
        var again = new PasswordBox { Header = "确认新密码" };
        var panel = new StackPanel { Spacing = 12, MinWidth = 320 };
        panel.Children.Add(new TextBlock { Text = "修改当前连接账户（" + session.DisplayName + "）的登录密码。修改后需要用新密码重新登录其他设备。", TextWrapping = TextWrapping.Wrap });
        panel.Children.Add(current); panel.Children.Add(next); panel.Children.Add(again);
        var confirm = new ContentDialog { Title = "修改密码", Content = panel, PrimaryButtonText = "修改", CloseButtonText = "取消", DefaultButton = ContentDialogButton.Primary, IsPrimaryButtonEnabled = false };
        void Validate(object? s, object e) => confirm.IsPrimaryButtonEnabled =
            current.Password.Length > 0 && next.Password.Length >= _sessionPasswordMinimum && next.Password == again.Password;
        current.PasswordChanged += (_, _) => Validate(null, null!);
        next.PasswordChanged += (_, _) => Validate(null, null!);
        again.PasswordChanged += (_, _) => Validate(null, null!);
        var choice = await ShowBrowserDialogAsync(confirm);
        if (choice != ContentDialogResult.Primary || _connecting || !OwnsSession(session)) return;
        SetNotice("正在修改密码", "如修改成功，当前连接保持有效。", InfoBarSeverity.Informational);
        try
        {
            var result = await service.ChangePasswordAsync(account, current.Password, next.Password, _lifetime.Token);
            if (_connecting || !OwnsSession(session)) return;
            SetNotice("密码已修改", result.LocalCredentialUpdateFailed
                ? "服务器密码已更新，但本机自动登录凭据未能更新，请重新登录一次。"
                : result.Username + " 的登录密码已更新。", result.LocalCredentialUpdateFailed ? InfoBarSeverity.Warning : InfoBarSeverity.Success);
        }
        catch (OperationCanceledException) { }
        catch (Exception error) { if (!_connecting && OwnsSession(session)) SetNotice("密码修改未完成", error, InfoBarSeverity.Error); }
    }

    private async void Collections_Click(object sender, RoutedEventArgs e)
    {
        if (_disposed || _connecting || _session is null || _collections is null) return;
        CloseSidebarOverlay(); ShowPane(MainPane.Collections);
        _thumbnailController.SetContext(null, null);
        UpdateCollectionsContext();
        CollectionsPanel.EnterManagementView();
        await CollectionsPanel.RefreshAsync();
    }
    private void UpdateCollectionsContext() => CollectionsPanel.SetContext(_collections, _files, _connecting ? null : _session,
        ActiveFiles.SelectedItems.Count == 1 && ActiveFiles.SelectedItem is FileRow selected ? selected.File.Resource : null);
    private void UpdateCollectionActions()
    {
        if (FavoriteActionButton is null) return;
        var enabled = !_disposed && !_connecting && CollectionsPanel.CanManageCurrentResource;
        SidebarCollections.IsEnabled = !_disposed && !_connecting && CollectionsPanel.CanNavigate;
        FavoriteActionButton.IsEnabled = TagActionButton.IsEnabled = DetailsFavoriteButton.IsEnabled = DetailsTagButton.IsEnabled = enabled;
        var favorite = CollectionsPanel.IsCurrentResourceFavorite;
        WorkspaceFavoriteStar.Glyph = favorite ? "\uE735" : "\uE734";
        FavoriteActionButton.Text = BrowserText(favorite ? "取消收藏" : "收藏");
        ToolTipService.SetToolTip(DetailsFavoriteButton, favorite ? "取消收藏" : "收藏");
        Microsoft.UI.Xaml.Automation.AutomationProperties.SetName(DetailsFavoriteButton, favorite ? "取消收藏" : "收藏");
    }
    private async void FavoriteResource_Click(object sender, RoutedEventArgs args)
    {
        if (_disposed || _connecting) return;
        SetDetailsVisible(false);
        UpdateCollectionsContext(); await CollectionsPanel.ToggleCurrentFavoriteAsync();
    }
    private async void TagResource_Click(object sender, RoutedEventArgs args)
    {
        if (_disposed || _connecting) return;
        SetDetailsVisible(false);
        UpdateCollectionsContext(); await CollectionsPanel.ManageCurrentResourceTagsAsync();
    }
    private void HideCollections() => ReturnToBrowserOrConnection();
    private async Task OpenCollectionResourceAsync(RemoteFile file)
    {
        if (_disposed || _connecting || _session is not { } session || file.Resource.Account != session.Account) return;
        if (file.IsDirectory)
        {
            await NavigateToResourceAsync(file.Resource);
        }
        else await OpenFileAsync(new FileRow(file), [file.Resource]);
    }
    private void SetLoading(bool loading)
    {
        LoadingRing.IsActive = loading;
        UpdateWorkspacePreview();
        UpdateBrowserSearch();
        LoadingRing.Visibility = CancelButton.Visibility = loading ? Visibility.Visible : Visibility.Collapsed;
        UpdateBrowserDetailsLayout();
        if (loading) StatusText.Text = BrowserText("正在加载目录…");
        UpdateDownloadAvailability();
        UpdateApplicationMenus();
    }
    private void Authentication_Changed(object sender, SelectionChangedEventArgs e)
    {
        if (CredentialFields is null) return;
        CredentialFields.Visibility = AuthenticationBox.SelectedIndex == 1 ? Visibility.Collapsed : Visibility.Visible;
        if (RetentionDescription is not null)
        {
            string saved = AuthenticationBox.SelectedIndex == 1 ? "会话" : "密码和会话";
            RetentionDescription.Text = $"加密保存{saved}，共用电脑请取消勾选。";
        }
        if (AuthenticationBox.SelectedIndex == 1) PasswordBox.Password = "";
        ConnectionDraftChanged(sender, e);
    }
    private void Connection_Click(object sender, RoutedEventArgs e)
    {
        if (IsStartupFailure) return;
        CloseSidebarOverlay(); SetConnectionView(true); FocusConnectionForm();
    }
    private void DismissConnection_Click(object sender, RoutedEventArgs e) => SetConnectionView(false);
    private void Search_Changed(AutoSuggestBox sender, AutoSuggestBoxTextChangedEventArgs args)
    {
        if (FileList is null) return;
        ApplyFilter();
    }
    private void Sort_Click(object sender, RoutedEventArgs args)
    {
        if (_applyingPreferences || FileList is null || sender is not ToggleButton { Tag: string tag }) return;
        var (field, descending) = tag switch
        {
            "ModifiedAsc" => (FileSortField.Modified, false),
            "ModifiedDesc" => (FileSortField.Modified, true),
            "SizeAsc" => (FileSortField.Size, false),
            "SizeDesc" => (FileSortField.Size, true),
            "TypeAsc" => (FileSortField.Type, false),
            "TypeDesc" => (FileSortField.Type, true),
            "NameDesc" => (FileSortField.Name, true),
            _ => (FileSortField.Name, false),
        };
        ChangeBrowserPreferences(_browserPreferences with { SortBy = field, Descending = descending });
        UpdateSortMenu();
        if (SortBox.Flyout is Flyout flyout) flyout.Hide();
    }

    private void UpdateSortMenu()
    {
        var (label, key) = _browserPreferences.SortBy switch
        {
            FileSortField.Modified => ("修改时间", _browserPreferences.Descending ? "ModifiedDesc" : "ModifiedAsc"),
            FileSortField.Size => ("大小", _browserPreferences.Descending ? "SizeDesc" : "SizeAsc"),
            FileSortField.Type => ("类型", _browserPreferences.Descending ? "TypeDesc" : "TypeAsc"),
            _ => ("名称", _browserPreferences.Descending ? "NameDesc" : "NameAsc"),
        };
        if (SortBox is not null)
        {
            label = BrowserText(label);
            var arrow = _browserPreferences.Descending ? " ↓" : " ↑";
            SortBox.Content = label + arrow;
            string Header(string key, FileSortField field) =>
                BrowserText(key) + (_browserPreferences.SortBy == field ? arrow : "");
            ListNameHeader.Text = Header("名称", FileSortField.Name);
            ListTypeHeader.Text = Header("类型", FileSortField.Type);
            ListSizeHeader.Text = Header("大小", FileSortField.Size);
            ListModifiedHeader.Text = Header("修改时间", FileSortField.Modified);
            var direction = BrowserText(_browserPreferences.Descending ? "降序" : "升序");
            var tip = _browserEnglish ? $"Sort by {label}, {direction}" : $"排序：{label}{direction}";
            ToolTipService.SetToolTip(SortBox, tip);
            AutomationProperties.SetHelpText(SortBox, tip);
        }
        if (_sortOptions is null) return;
        foreach (var choice in _sortOptions.Children.OfType<ToggleButton>())
            choice.IsChecked = (choice.Tag as string) == key;
    }
    private async void Refresh_Click(object sender, RoutedEventArgs e)
    {
        if (TransfersPanel.Visibility == Visibility.Visible) { await RefreshTransferCenterAsync(); return; }
        if (RecentPane.Visibility == Visibility.Visible) { await RecentPane.RefreshAsync(); return; }
        if (SearchPane.Visibility == Visibility.Visible) { await SearchPane.RefreshAsync(); return; }
        if (NasTasksPane.Visibility == Visibility.Visible) { await NasTasksPane.RefreshAsync(); return; }
        if (TrashPane.Visibility == Visibility.Visible) { await TrashPane.RefreshAsync(); return; }
        if (BrowserReady) await LoadAsync(_directory!, SnapshotFolder(),
            refreshFailed: error => SetNotice("无法刷新目录", error, InfoBarSeverity.Error));
        if (!_disposed && !_connecting && _session is not null) { UpdateCollectionsContext(); await CollectionsPanel.RefreshAsync(); }
    }
    private void Cancel_Click(object sender, RoutedEventArgs e) => _loadCancellation?.Cancel();
    private async void FileList_DoubleTapped(object sender, DoubleTappedRoutedEventArgs e)
    {
        var source = e.OriginalSource as DependencyObject;
        while (source is not null && !ReferenceEquals(source, sender) && source is not SelectorItem)
            source = Microsoft.UI.Xaml.Media.VisualTreeHelper.GetParent(source);
        if (source is SelectorItem item && sender is ListViewBase view)
        {
            view.SelectedItem = item.Content;
            await OpenSelectedAsync();
        }
    }
    private void FileList_KeyDown(object sender, KeyRoutedEventArgs e)
    {
        if (e.Handled || IsTextInput(e.OriginalSource as DependencyObject)) return;
        var control = Microsoft.UI.Input.InputKeyboardSource.GetKeyStateForCurrentThread(VirtualKey.Control).HasFlag(Windows.UI.Core.CoreVirtualKeyStates.Down);
        if (control && e.Key == VirtualKey.A) { e.Handled = true; ActiveFiles.SelectAll(); return; }
        if (e.Key == VirtualKey.F2) { e.Handled = true; Rename_Click(sender, e); return; }
        if (e.Key == VirtualKey.Delete) { e.Handled = true; Trash_Click(sender, e); return; }
        if (e.Key == VirtualKey.Back) { e.Handled = true; Up_Click(sender, e); return; }
        if (e.Key == VirtualKey.Escape && _detailsVisible) { e.Handled = true; SetDetailsVisible(false); }
    }
    private void Details_Click(object sender, RoutedEventArgs e) { SetDetailsVisible(!_detailsVisible); UpdateSelection(); }
    private void CloseDetails_Click(object sender, RoutedEventArgs e) { SetDetailsVisible(false); ActiveFiles.Focus(FocusState.Keyboard); }
    private void DetailsPanel_KeyDown(object sender, KeyRoutedEventArgs e)
    {
        if (e.Handled || e.Key != VirtualKey.Escape) return;
        e.Handled = true; CloseDetails_Click(sender, e);
    }
    private async void DetailsOpen_Click(object sender, RoutedEventArgs e) { SetDetailsVisible(false); await OpenSelectedAsync(); }
    private void FileList_SelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        // Restore operations suspend commands, but must still update the
        // visual marks for both visible and virtualized list rows.
        if (ReferenceEquals(sender, ActiveFiles))
        {
            foreach (var removed in e.RemovedItems)
                if (removed is FileRow previous) previous.SetListMark(false);
            foreach (var added in e.AddedItems)
                if (added is FileRow current) current.SetListMark(true);
        }
        if (StatusText is not null && !_changingView && ReferenceEquals(sender, ActiveFiles))
        {
            _pendingVisit = null;
            UpdateSelection();
        }
    }
    private string FileStatusText(int total, int selected, bool loading)
    {
        var culture = System.Globalization.CultureInfo.CurrentCulture;
        var items = total == 1 ? BrowserText("1 个项目") : string.Format(culture, BrowserText("{0} 个项目"), total);
        if (loading) return BrowserText("正在加载目录…") + " · " + items;
        if (total == 0) return items;
        var selection = selected > 0 ? " · " + string.Format(culture, BrowserText("已选择 {0} 个"), selected) : "";
        return selected == 1 && ActiveFiles.SelectedItem is FileRow { File.IsDirectory: false } row
            ? $"{items}{selection} · {row.Size}"
            : items + selection;
    }

    private void UpdateSelection()
    {
        if (DetailsName is null) return;
        UpdateActiveNameFilter();
        var count = ActiveFiles.SelectedItems.Count;
        var row = count == 1 ? ActiveFiles.SelectedItem as FileRow : null;
        StatusText.Text = FileStatusText(_rows.Count, count, LoadingRing.IsActive);
        DetailsName.Text = row?.Name ?? (count > 1 ? $"已选择 {count} 个项目" : "选择一个项目");
        DetailsKindText.Text = row?.TypeLabel ?? (count > 1 ? $"{count} 个项目" : "—");
        DetailsSizeText.Text = row?.Size ?? "—";
        bool folder = row?.File.IsDirectory == true;
        DetailsSizeText.Visibility = row is not null && !folder ? Visibility.Visible : Visibility.Collapsed;
        DetailsLocationButton.IsEnabled = row is not null && !_connecting;
        DetailsChecksumButton.IsEnabled = CanChecksumSelection;
        var path = row?.File.Resource.DisplayPath ?? "";
        if (_detailsVisible && DetailsScroll.VerticalOffset > 0 && DetailsPath.Text != path)
            DetailsScroll.ChangeView(null, 0, null, disableAnimation: true);
        DetailsPath.Text = path;
        DetailsOpenButton.IsEnabled = row is not null && !_connecting;
        if (_detailsVisible)
            DetailsFileIcon.Source = row?.Artwork ?? FileTypePresentation.Artwork("", false);
        DetailsCopyButton.IsEnabled = CanCaptureClipboard(FileTransferAction.Copy);
        DetailsCutButton.IsEnabled = CanCaptureClipboard(FileTransferAction.Move);
        DetailsRenameButton.IsEnabled = row is not null && CanWrite(p => p.Rename);
        DetailsMoveButton.IsEnabled = row is not null && FileManagement is not null && CanWrite(CanMoveToFolder);
        DetailsTrashButton.IsEnabled = row is not null && CanWrite(p => p.Delete);
        CollectionsButton.IsEnabled = !_connecting && _session is not null && _collections is not null;
        SidebarCollections.IsEnabled = CollectionsButton.IsEnabled;
        MenuShareManagerItem.IsEnabled = !_connecting && _session is { } shareSession && shareSession.Permissions.Share && shareSession.Permissions.Download && _files is IShareService;
        UpdateCollectionsContext(); UpdateCollectionActions(); UpdateBrowserCommands(); UpdateUploadContext(); UpdateDownloadContext(); UpdateRecentAccessContext(); UpdateRemoteToolsContext(); UpdateChecksumContext(); UpdateShareContext(); UpdateMediaInfoContext(); UpdateCacheGalleryContext();
        UpdateServerSettingsContext();
        UpdateApplicationMenus();
        UpdateWorkspacePreview();
    }
    private void ViewMode_Click(object sender, RoutedEventArgs e)
    {
        if (_applyingPreferences || sender is not FrameworkElement { Tag: string mode } || !Enum.TryParse<BrowserViewMode>(mode, out var view)) return;
        if (sender is ToggleButton && ViewOptionsButton.Flyout is Flyout { IsOpen: true } menu)
            menu.Hide();
        if (view == _browserPreferences.ViewMode)
        {
            if (sender is ToggleButton choice) choice.IsChecked = true;
            return;
        }
        ChangeBrowserPreferences(_browserPreferences with { ViewMode = view });
    }
    private void IconSize_Click(object sender, RoutedEventArgs e)
    {
        if (_applyingPreferences || sender is not FrameworkElement { Tag: string value } || !Enum.TryParse<BrowserIconSize>(value, out var size)) return;
        ChangeBrowserPreferences(_browserPreferences.ViewMode == BrowserViewMode.WindowsIcons ? _browserPreferences with { WindowsIconSize = size } : _browserPreferences with { CompactGridSize = size });
    }
    private void ChangeBrowserPreferences(BrowserPreferences preferences)
    {
        _pendingVisit = null;
        ++_preferenceRevision; _browserPreferences = preferences; ApplyBrowserPresentation(); RebuildPresentation(); QueuePreferenceSave();
    }
    private void ApplyBrowserPresentation()
    {
        ClearFileMoveDrag();
        if (FileList is null) return;
        var selected = ActiveFiles.SelectedItems.Cast<FileRow>().Select(row => row.File.Resource).ToHashSet();
        _changingView = true;
        _applyingPreferences = true;
        try
        {
            var mode = _browserPreferences.ViewMode;
            var grid = mode != BrowserViewMode.Details;
            FileGrid.Visibility = grid ? Visibility.Visible : Visibility.Collapsed;
            FileList.Visibility = grid ? Visibility.Collapsed : Visibility.Visible;
            UpdateBrowserDetailsLayout();
            FileGrid.ItemTemplate = (DataTemplate)Resources[mode switch
            {
                BrowserViewMode.Mosaic => "BrowserMosaicTemplate",
                BrowserViewMode.CompactList => "BrowserCompactListTemplate",
                BrowserViewMode.WindowsIcons => "BrowserUnboundedGridTemplate",
                _ => "BrowserGridTemplate",
            }];
            FileGrid.ItemContainerStyle = (Style)Resources[mode switch
            {
                BrowserViewMode.Mosaic => "BrowserMosaicItemStyle",
                BrowserViewMode.CompactList => "BrowserCompactListItemStyle",
                BrowserViewMode.WindowsIcons => "BrowserUnboundedGridItemStyle",
                _ => "BrowserGridItemStyle",
            }];
            MosaicViewItem.IsChecked = mode == BrowserViewMode.Mosaic; CompactGridViewItem.IsChecked = mode == BrowserViewMode.CompactGrid; WindowsIconsViewItem.IsChecked = mode == BrowserViewMode.WindowsIcons; DetailsViewItem.IsChecked = mode == BrowserViewMode.Details; CompactListViewItem.IsChecked = mode == BrowserViewMode.CompactList;
            QuickList.IsChecked = mode == BrowserViewMode.Details;
            QuickGrid.IsChecked = mode == BrowserViewMode.Mosaic;
            IconSizesMenu.Visibility = mode is BrowserViewMode.CompactGrid or BrowserViewMode.WindowsIcons ? Visibility.Visible : Visibility.Collapsed;
            var size = mode == BrowserViewMode.WindowsIcons ? _browserPreferences.WindowsIconSize : _browserPreferences.CompactGridSize;
            SmallIconItem.IsChecked = size == BrowserIconSize.Small; MediumIconItem.IsChecked = size == BrowserIconSize.Medium; LargeIconItem.IsChecked = size == BrowserIconSize.Large; ExtraLargeIconItem.IsChecked = size == BrowserIconSize.ExtraLarge;
            UpdateTypeFilterMenu();
            UpdateViewLabel();
            UpdateFileCommandLabels();
            UpdateSortMenu();
            ActiveFiles.SelectedItems.Clear();
            foreach (var row in _rows.Where(row => selected.Contains(row.File.Resource))) ActiveFiles.SelectedItems.Add(row);
        }
        finally { _applyingPreferences = false; _changingView = false; }
        QueueGridMetricsUpdate();
        _thumbnailController.RefreshVisibility();
        UpdateSelection();
    }
    private void QueueGridMetricsUpdate()
    {
        // Changing the template can retire ItemsPanelRoot until the next layout.
        // One pending handler applies the latest preference to the new panel.
        FileGrid.LayoutUpdated -= FileGrid_LayoutUpdated;
        FileGrid.LayoutUpdated += FileGrid_LayoutUpdated;
        FileGrid.InvalidateMeasure();
    }
    private void FileGrid_LayoutUpdated(object? sender, object e)
    {
        if (_disposed || FileGrid.Visibility != Visibility.Visible)
        { FileGrid.LayoutUpdated -= FileGrid_LayoutUpdated; return; }
        if (FileGrid.ItemsPanelRoot is not ItemsWrapGrid) return;
        FileGrid.LayoutUpdated -= FileGrid_LayoutUpdated;
        UpdateGridMetrics();
    }
    private void BrowserTextScaleChanged(UISettings sender, object args) => DispatcherQueue.TryEnqueue(() =>
    {
        if (_disposed) return;
        RefreshCaptionNavigation(BrowserReady);
        UpdateFileCommandLabels();
        UpdateBrowserDetailsLayout();
        UpdateWorkspacePreview();
        QueueGridMetricsUpdate();
    });

    private void UpdateGridMetrics()
    {
        if (FileGrid.ItemsPanelRoot is not ItemsWrapGrid panel) return;
        var mode = _browserPreferences.ViewMode;
        var size = mode == BrowserViewMode.WindowsIcons ? _browserPreferences.WindowsIconSize : _browserPreferences.CompactGridSize;
        var visual = FileRow.IconSize(mode, size);
        // GridViewItem keeps its 4px side margins inside the ItemsWrapGrid slot, so
        // the slot pitch equals ItemWidth. Splitting the viewport exactly by the
        // column count keeps the outer margins symmetric and leaves no trailing strip.
        if (FilesArea.ActualWidth <= 0) return;
        // The GridView viewport loses this strip to its vertical scrollbar once
        // content overflows; excluding it keeps the last column from wrapping.
        const double scrollbarAllowance = 10;
        var available = Math.Max(1, FilesArea.ActualWidth - scrollbarAllowance);
        var textScale = Math.Max(1, _browserTextSettings.TextScaleFactor);
        if (mode == BrowserViewMode.CompactList)
        {
            var columns = available >= 650 + (textScale - 1) * 400 ? 2 : 1;
            panel.ItemWidth = Math.Max(1, available / columns);
            ((BrowserDetailsLayout)Resources["BrowserCompactColumns"]).Update(panel.ItemWidth, textScale);
        }
        else
        {
            var preferred = mode == BrowserViewMode.Mosaic ? 180 : mode == BrowserViewMode.WindowsIcons ? size switch { BrowserIconSize.Small => 112, BrowserIconSize.Large => 224, BrowserIconSize.ExtraLarge => 288, _ => 160 } : size switch { BrowserIconSize.Small => 100, BrowserIconSize.Large => 168, BrowserIconSize.ExtraLarge => 228, _ => 124 };
            var textWidth = mode == BrowserViewMode.Mosaic ? 128 : 80;
            var targetWidth = Math.Max(preferred, 20 + textWidth * textScale);
            var columns = Math.Max(1, (int)(available / targetWidth));
            panel.ItemWidth = Math.Max(1, available / columns);
        }
        // Grow the text region with accessibility scaling while keeping the chosen icon size.
        var (height, textHeight) = mode switch
        {
            BrowserViewMode.CompactList => (36d, 22d),
            BrowserViewMode.Mosaic => (178d, 48d),
            _ => (visual + 80, 40d),
        };
        panel.ItemHeight = mode == BrowserViewMode.WindowsIcons
            ? visual + 48 + MeasureUnboundedNameHeight(panel.ItemWidth, textScale)
            : height + Math.Ceiling((textScale - 1) * textHeight);
    }

    private double MeasureUnboundedNameHeight(double itemWidth, double textScale)
    {
        var key = (Math.Max(1, Math.Floor(itemWidth) - 40), textScale, _unboundedRowsRevision);
        if (_unboundedMeasureKey == key) return _unboundedNameHeight;
        // Reserve both the container and template insets when measuring wrapped names.
        _unboundedNameMeasure.FontSize = 13.5 * textScale;
        _unboundedNameMeasure.IsTextScaleFactorEnabled = false;
        var available = new Windows.Foundation.Size(key.Item1, double.PositiveInfinity);
        double height = 20 * textScale;
        foreach (var row in _rows)
        {
            _unboundedNameMeasure.Text = row.Name;
            _unboundedNameMeasure.Measure(available);
            height = Math.Max(height, _unboundedNameMeasure.DesiredSize.Height);
        }
        _unboundedMeasureKey = key;
        return _unboundedNameHeight = Math.Ceiling(height);
    }
    private void RebuildPresentation() => ApplyFilter(rebuild: true);

    private RemoteFile[] GetSortedFiles()
    {
        var orderKey = (_browserPreferences.SortBy, _browserPreferences.Descending);
        if (_sortedItems is not null && _sortedOrder == orderKey) return _sortedItems;
        var comparer = Comparer<RemoteFile>.Create((left, right) =>
        {
            if (left.IsDirectory != right.IsDirectory) return left.IsDirectory ? -1 : 1;
            var order = orderKey.SortBy switch
            {
                FileSortField.Size => left.Size.CompareTo(right.Size),
                FileSortField.Modified => Nullable.Compare(left.Modified, right.Modified),
                FileSortField.Type => StringComparer.OrdinalIgnoreCase.Compare(left.MediaType, right.MediaType),
                // Keep the old wire-path tie-break for equivalent names, including case-only variations.
                _ => StringComparer.OrdinalIgnoreCase.Equals(left.Resource.DisplayName, right.Resource.DisplayName)
                    ? 0 : NaturalNameComparer.Instance.Compare(left.Resource.DisplayName, right.Resource.DisplayName),
            };
            if (order == 0) order = StringComparer.Ordinal.Compare(left.Resource.WirePath, right.Resource.WirePath);
            return orderKey.Descending ? -Math.Sign(order) : order;
        });
        _sortedOrder = orderKey;
        return _sortedItems = _items.OrderBy(item => item, comparer).ToArray();
    }

    private sealed class BrowserRows : ObservableCollection<FileRow>
    {
        internal void ReplaceAll(IEnumerable<FileRow> rows)
        {
            CheckReentrancy();
            Items.Clear();
            foreach (var row in rows) Items.Add(row);
            OnPropertyChanged(new PropertyChangedEventArgs(nameof(Count)));
            OnPropertyChanged(new PropertyChangedEventArgs("Item[]"));
            OnCollectionChanged(new NotifyCollectionChangedEventArgs(NotifyCollectionChangedAction.Reset));
        }
    }
    private async Task ReadBrowserPreferencesAsync(RemoteResourceRef directory, ConnectionSession session, long generation, long revision, CancellationToken token)
    {
        if (_browserPreferencesService is not { } service) return;
        bool CurrentRead() => !_disposed && !token.IsCancellationRequested && _generation == generation && _preferenceRevision == revision && _directory == directory && _session?.Id == session.Id && _session.Account == session.Account;
        try
        {
            await _preferenceSaves;
            if (!CurrentRead()) return;
            var preferences = await service.ReadBrowserPreferencesAsync(directory, token);
            if (!CurrentRead()) return;
            _browserPreferences = preferences; ApplyBrowserPresentation(); RebuildPresentation();
        }
        catch (OperationCanceledException) { }
        catch (Exception) { if (CurrentRead()) SetNotice("视图偏好未能读取", "已保留当前视图；仍可继续浏览和调整布局。", InfoBarSeverity.Warning); }
    }
    private void QueuePreferenceSave()
    {
        if (_browserPreferencesService is not { } service || _directory is not { } directory || _session is not { } session) return;
        var previous = _preferenceSaves;
        var preferences = _browserPreferences; var revision = _preferenceRevision; var generation = _generation;
        _preferenceSaves = SaveAfterPreviousAsync();
        async Task SaveAfterPreviousAsync()
        {
            await previous;
            if (_disposed || _session?.Id != session.Id || _session.Account != session.Account) return;
            try { await service.SaveBrowserPreferencesAsync(directory, preferences, _lifetime.Token); }
            catch (OperationCanceledException) { }
            catch (Exception)
            {
                if (!_disposed && _session?.Id == session.Id && _session.Account == session.Account && _directory == directory && _generation == generation && _preferenceRevision == revision)
                    SetNotice("视图偏好未保存", "本次已应用，未保存。可以继续浏览，稍后调整视图时会再次保存。", InfoBarSeverity.Warning);
            }
        }
    }
    private void UpdateThumbnailContext()
    {
        var visible = !_connecting && ConnectionPanel.Visibility != Visibility.Visible && Workspace.Visibility == Visibility.Visible;
        _thumbnailController.SetContext(visible ? _thumbnails : null, visible ? _session : null);
    }
    private void SetDetailsVisible(bool visible)
    {
        if (!visible) { _detailsPopup?.Dispose(); _detailsPopup = null; _detailsVisible = false; UpdateFileDetailsContext(); return; }
        if (_detailsPopup is not null || _storageOwnerHwnd == 0 || XamlRoot is null) return;
        _detailsVisible = true; DetailsPanel.Visibility = Visibility.Visible;
        try
        {
            _detailsPopup = new MediaSurfaces.PlayerSettingsWindow(_storageOwnerHwnd, DetailsPanel, null,
                () => { _detailsPopup = null; _detailsVisible = false; UpdateFileDetailsContext(); if (!_disposed) UpdateApplicationMenus(); },
                theme: ActualTheme == ElementTheme.Dark ? ElementTheme.Dark : ElementTheme.Light, wrapContent: false, lightDismiss: false, movable: true);
            _detailsPopup.Title = "详细信息";
            _detailsPopup.ShowCentered();
            DetailsScroll.ChangeView(null, 0, null, disableAnimation: true);
        }
        catch (Exception) { _detailsPopup?.Dispose(); _detailsPopup = null; _detailsVisible = false; SetNotice("详情未能打开", "请重新选择项目后重试。", InfoBarSeverity.Warning); }
    }
    private void BrowserBody_SizeChanged(object sender, SizeChangedEventArgs e) { UpdateWorkspacePreviewFromLayout(); UpdateGridMetrics(); }
    private void FilesArea_SizeChanged(object sender, SizeChangedEventArgs e)
    {
        UpdateBrowserDetailsLayout();
        UpdateGridMetrics();
    }
    private void ApplyTheme()
    {
        if (Shell is null) return;
        var theme = _applicationTheme;
        if (XamlRoot?.Content is FrameworkElement windowRoot) windowRoot.RequestedTheme = theme;
        Shell.RequestedTheme = theme;
        if (_uploadDialog is not null) _uploadDialog.RequestedTheme = theme;
        if (_downloadDialog is not null) _downloadDialog.RequestedTheme = theme;
        foreach (var window in _imageWindows) window.SetTheme(theme);
        UpdateApplicationMenus();
    }
    private void Workspace_SizeChanged(object sender, SizeChangedEventArgs e)
    {
        UpdateWorkspacePreviewFromLayout();
        UpdateFileCommandLabels();
    }

    private void UpdateFileCommandLabels()
    {
        if (NewButtonLabel is null || UploadFileButtonLabel is null || DownloadFileButtonLabel is null) return;
        var textScale = Math.Max(1, _browserTextSettings.TextScaleFactor);
        var width = Workspace.ActualWidth - Workspace.Padding.Left - Workspace.Padding.Right;
        var stackFilterCount = width < 430 + (textScale - 1) * 270;
        Grid.SetRow(BrowserActiveNameFilterCount, stackFilterCount ? 1 : 0);
        Grid.SetColumn(BrowserActiveNameFilterCount, stackFilterCount ? 0 : 1);
        // The widest English selectors are Modified, Config files and Windows
        // icons. Reserve the scaled label runs as well as the fixed icon slots.
        var scaleDelta = textScale - 1;
        // Leave a deliberate gap between creation/transfer and display controls;
        // both groups begin on the workspace axis when they must use two rows.
        // The 36 DIP preview toggle and its separator remain reachable in a drawer layout.
        var wrap = width > 0 && width < (_browserEnglish ? 596 + scaleDelta * 232 : 580 + scaleDelta * 225);
        Grid.SetRow(BrowserCommands, wrap ? 1 : 0);
        Grid.SetColumn(BrowserCommands, wrap ? 0 : 1);
        Grid.SetColumnSpan(BrowserCommands, wrap ? 2 : 1);
        BrowserCommands.HorizontalAlignment = wrap ? HorizontalAlignment.Left : HorizontalAlignment.Right;
        // Each group has an independent fallback. Compact layouts retain the
        // five-mode selector, menu commands and keyboard shortcuts.
        var room = width - scaleDelta * (_browserEnglish ? 390 : 320) - (_browserEnglish ? 72 : 0);
        // A compact or unbounded view keeps its full localized menu label
        // alongside the shortcuts, in place of the small layout chevron.
        var standardView = _browserPreferences.ViewMode is BrowserViewMode.Details or BrowserViewMode.Mosaic;
        var commandRoom = room - (standardView ? 0 : _browserEnglish ? 94 : 60);
        var shortcuts = commandRoom >= 750;
        var edit = commandRoom >= 865;
        var expanded = commandRoom >= 955;
        var showSymbols = room >= 690;
        if (!shortcuts && (QuickList.FocusState == FocusState.Keyboard || QuickGrid.FocusState == FocusState.Keyboard))
            ViewOptionsButton.Focus(FocusState.Keyboard);
        BrowserViewShortcuts.Visibility = shortcuts ? Visibility.Visible : Visibility.Collapsed;
        // The selector template already reserves 8 DIP before its 12 DIP
        // chevron. Balance that inset when it is the only visible content.
        ViewOptionsButton.Padding = shortcuts && standardView ? new Thickness(0, 0, 8, 0) : new Thickness(8, 0, 8, 0);
        ViewOptionsButton.ContentTemplate = shortcuts && standardView
            ? (DataTemplate)Resources["BrowserLayoutChevron"] : null;
        var iconOnly = width < (_browserEnglish ? 390 + scaleDelta * 340 : 360 + scaleDelta * 270);
        SortBox.ContentTemplate = iconOnly ? (DataTemplate)Resources["BrowserSortIcon"] :
            showSymbols ? (DataTemplate)Resources["BrowserSortLabel"] : null;
        TypeFilterBox.ContentTemplate = iconOnly ? (DataTemplate)Resources["BrowserFilterIcon"] :
            showSymbols ? (DataTemplate)Resources["BrowserFilterLabel"] : null;

        // Only display actions the current selection can use. The same menu
        // items remain reachable through More, including in narrow windows.
        bool Show(Button button, bool fits)
        {
            bool visible = fits && button.IsEnabled;
            if (!visible && button.FocusState == FocusState.Keyboard)
                MoreBrowserActionsButton.Focus(FocusState.Keyboard);
            button.Visibility = visible ? Visibility.Visible : Visibility.Collapsed;
            return visible;
        }
        var any = Show(QuickCut, edit);
        any |= Show(QuickCopy, edit);
        any |= Show(QuickTrash, edit);
        any |= Show(QuickPaste, expanded || commandRoom >= 790 && !any);
        QuickFileActions.Visibility = any ? Visibility.Visible : Visibility.Collapsed;
        NewButtonLabel.Visibility = width >= 600 + scaleDelta * (_browserEnglish ? 268 : 250) ? Visibility.Visible : Visibility.Collapsed;
        UploadFileButtonLabel.Visibility = DownloadFileButtonLabel.Visibility =
            width >= 700 + scaleDelta * (_browserEnglish ? 372 : 320) ? Visibility.Visible : Visibility.Collapsed;
    }
}

public sealed record ConnectionChoice(SavedConnection Saved)
{
    public string DisplayName => string.Equals(Saved.Profile.DisplayName, Saved.Profile.BaseAddress.Host, StringComparison.OrdinalIgnoreCase)
        ? DefaultDisplayName(Saved.Profile.BaseAddress) : Saved.Profile.DisplayName;

    public string Label => string.IsNullOrWhiteSpace(Saved.Username)
        ? $"{DisplayName} · 无需认证"
        : $"{DisplayName} · {Saved.Username}";

    internal static string DefaultDisplayName(Uri address) =>
        System.Net.IPAddress.TryParse(address.IdnHost, out var ip)
            ? System.Net.IPAddress.IsLoopback(ip) ? "本地文件空间" : "服务器文件空间"
            : address.IdnHost;
    public override string ToString() => "ConnectionChoice (profile redacted)";
}

public sealed class FileRow(RemoteFile file, BrowserPreferences? preferences = null) : INotifyPropertyChanged
{
    private readonly BrowserPreferences _presentation = preferences ?? new();
    internal static readonly HashSet<string> ImageExtensions = FileTypePresentation.ImageExtensions;
    internal static readonly HashSet<string> AudioExtensions = new(StringComparer.OrdinalIgnoreCase) { ".mp3", ".flac", ".wav", ".aac", ".ogg", ".opus", ".m4a", ".wma", ".ape", ".mka", ".aiff" };
    internal static readonly HashSet<string> TextExtensions = new(StringComparer.OrdinalIgnoreCase)
    {
        ".txt", ".md", ".markdown", ".log", ".json", ".xml", ".yaml", ".yml", ".toml", ".ini", ".cfg", ".conf",
        ".csv", ".tsv", ".srt", ".ass", ".vtt", ".lrc", ".py", ".cs", ".go", ".js", ".ts", ".c", ".h", ".cpp",
        ".hpp", ".java", ".kt", ".rs", ".sh", ".bat", ".cmd", ".ps1", ".sql", ".html", ".htm", ".css", ".properties",
    };
    public RemoteFile File { get; } = file;
    public string Name => File.Resource.DisplayName;
    public bool IsImage => !File.IsDirectory && FileTypePresentation.IsImage(Path.GetExtension(Name), File.MediaType);
    public bool IsVideo => !File.IsDirectory && FileTypePresentation.IsVideo(Path.GetExtension(Name), File.MediaType);
    public bool IsAudio => !File.IsDirectory && (FileTypePresentation.HasAudioMediaType(File.MediaType) || AudioExtensions.Contains(Path.GetExtension(Name)));
    public bool IsMedia => IsVideo || IsAudio;
    public bool IsText => !File.IsDirectory && (File.MediaType?.StartsWith("text/", StringComparison.OrdinalIgnoreCase) == true ||
        !IsMedia && TextExtensions.Contains(Path.GetExtension(Name)));
    public string Glyph => File.IsDirectory ? "\uE8B7" : IsImage ? "\uEB9F" : IsVideo ? "\uE714" : "\uE8A5";
    public Microsoft.UI.Xaml.Media.Imaging.SvgImageSource Artwork => FileTypePresentation.Artwork(Name, File.IsDirectory, File.MediaType);
    public string IconName => FileTypePresentation.ResolveIconName(Name, File.IsDirectory, File.MediaType);
    // Keep each row and its selection/scroll anchor intact. Only realized
    // one-way bindings subscribe; no row subscribes to a static language event.
    public event PropertyChangedEventHandler? PropertyChanged;
    internal void RefreshDisplayLanguage() => PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(string.Empty));

    public string Kind
    {
        get
        {
            var english = Localization.IsEnglish;
            if (File.IsDirectory) return Localization.T("文件夹", english);
            if (IsImage) return Localization.ImageKind(english);
            if (IsVideo) return Localization.T("视频", english);
            if (IsAudio) return Localization.T("音频", english);
            if (IsText) return Localization.T("文本", english);
            var extension = Path.GetExtension(Name);
            return string.IsNullOrEmpty(extension) ? Localization.T("文件", english) :
                string.Format(System.Globalization.CultureInfo.CurrentCulture, Localization.T("{0} 文件", english), extension.TrimStart('.').ToUpperInvariant());
        }
    }
    public string TypeLabel
    {
        get
        {
            var extension = Path.GetExtension(Name);
            if (File.IsDirectory || extension.Length is < 2 or > 9) return Kind;
            var type = extension[1..].ToUpperInvariant();
            if (IsImage || IsMedia) return $"{type} {Kind}";
            var english = Localization.IsEnglish;
            return type switch
            {
                "MD" or "MDOWN" or "MARKDOWN" => english ? "Markdown document" : "Markdown 文档",
                "PDF" => english ? "PDF document" : "PDF 文档",
                "XLS" or "XLSX" => english ? "Excel worksheet" : "Excel 工作表",
                "DOC" or "DOCX" => english ? "Word document" : "Word 文档",
                "ZIP" or "7Z" or "RAR" or "TAR" => english ? $"{type} archive" : "压缩文件",
                _ => IsText ? $"{type} {Kind}" : Kind,
            };
        }
    }
    public string Size => File.IsDirectory ? "—" : FormatSize(File.Size);
    public string CompactSummary => File.IsDirectory ? Kind : Size;
    public string MosaicMetadata => File.IsDirectory ? Modified : $"{Size} · {Modified}";
    public Visibility VideoBadgeVisibility => IsVideo ? Visibility.Visible : Visibility.Collapsed;
    public Visibility ListMarkVisibility { get; private set; } = Visibility.Collapsed;
    internal void SetListMark(bool selected)
    {
        ListMarkVisibility = selected ? Visibility.Visible : Visibility.Collapsed;
        PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(ListMarkVisibility)));
    }
    public string Metadata => File.IsDirectory ? $"{Kind} · {Modified}" : $"{TypeLabel} · {Size} · {Modified}";
    public double VisualSize => IconSize(_presentation.ViewMode, _presentation.ViewMode == BrowserViewMode.WindowsIcons ? _presentation.WindowsIconSize : _presentation.CompactGridSize);
    public override string ToString() => Name;
    public static double IconSize(BrowserViewMode mode, BrowserIconSize size) => mode == BrowserViewMode.Mosaic ? 72 : mode == BrowserViewMode.WindowsIcons
        ? size switch { BrowserIconSize.Small => 48, BrowserIconSize.Large => 160, BrowserIconSize.ExtraLarge => 256, _ => 96 }
        : size switch { BrowserIconSize.Small => 48, BrowserIconSize.Large => 104, BrowserIconSize.ExtraLarge => 156, _ => 72 };
    public static (string Glyph, string Kind) NameTypeHint(string name)
    {
        var extension = Path.GetExtension(name);
        return ImageExtensions.Contains(extension) ? ("\uEB9F", "图片") : FileTypePresentation.VideoExtensions.Contains(extension) ? ("\uE714", "视频") : string.IsNullOrEmpty(extension) ? ("\uE8B7", "文件或文件夹") : ("\uE8A5", extension.TrimStart('.').ToUpperInvariant() + " 文件");
    }
    private static readonly Dictionary<BrowserFileTypeFilter, HashSet<string>> TypeExtensions = new()
    {
        [BrowserFileTypeFilter.Image] = new(["jpg", "jpeg", "png", "gif", "webp", "bmp", "svg", "avif"], StringComparer.OrdinalIgnoreCase),
        [BrowserFileTypeFilter.Audio] = new(["mp3", "m4a", "aac", "flac", "wav", "ogg", "opus"], StringComparer.OrdinalIgnoreCase),
        [BrowserFileTypeFilter.Video] = new(["mp4", "mkv", "avi", "mov", "webm", "m4v", "ts"], StringComparer.OrdinalIgnoreCase),
        [BrowserFileTypeFilter.Pdf] = new(["pdf"], StringComparer.OrdinalIgnoreCase),
        [BrowserFileTypeFilter.Markdown] = new(["md", "markdown", "mdown", "mkd"], StringComparer.OrdinalIgnoreCase),
        [BrowserFileTypeFilter.Config] = new(["json", "json5", "yaml", "yml", "toml", "ini", "conf", "config", "env", "xml", "properties"], StringComparer.OrdinalIgnoreCase),
        [BrowserFileTypeFilter.Code] = new(["java", "py", "go", "js", "jsx", "ts", "tsx", "vue", "rs", "c", "h", "cpp", "hpp", "cs", "php", "rb", "kt", "kts", "swift", "sh", "ps1", "sql"], StringComparer.OrdinalIgnoreCase),
    };
    public static bool MatchesType(RemoteFile file, BrowserFileTypeFilter filter)
    {
        if (filter == BrowserFileTypeFilter.All) return true;
        if (file.IsDirectory || !TypeExtensions.TryGetValue(filter, out var extensions)) return false;
        var name = file.Resource.DisplayName;
        var extension = name.StartsWith('.') && !name.AsSpan(1).Contains('.') ? name[1..] : name.LastIndexOf('.') is var index && index >= 0 ? name[(index + 1)..] : "";
        return extensions.Contains(extension);
    }
    public string Modified => File.Modified?.LocalDateTime.ToString("yyyy/M/d HH:mm", System.Globalization.CultureInfo.CurrentCulture) ?? "—";
    private static string FormatSize(long bytes) => bytes < 1024 ? $"{bytes} B" : bytes < 1024 * 1024 ? $"{bytes / 1024d:0.#} KB" : bytes < 1024L * 1024 * 1024 ? $"{bytes / (1024d * 1024):0.#} MB" : $"{bytes / (1024d * 1024 * 1024):0.#} GB";
}
