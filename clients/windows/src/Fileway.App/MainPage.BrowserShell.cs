using System.ComponentModel;
using Fileway.App.Controls;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Windows.System;

namespace Fileway.App;

public sealed partial class MainPage
{
    private double _sidebarWidth = 224;
    private bool _sidebarCollapsed;
    private bool _sidebarOverlay;
    private bool _sidebarOpen;
    private WeakReference<Control>? _sidebarReturnFocus;
    private PathNavigationRequest? _pathNavigation;
    private Func<bool>? _resolvingFolder;
    private long _navigationRevision;
    private ScrollContentPresenter? _fileListViewport;
    private bool _fileListViewportListening;

    private void SetConnectionView(bool visible) => ShowPane(visible ? MainPane.Connection : MainPane.Browser);

    internal void AttachTitleBar(WindowTitleBar titleBar, Canvas compactNoticeLayer)
    {
        _applicationTitleBar = titleBar;
        Shell.Children.Remove(ApplicationCommandHost);
        _captionLayout.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        _captionLayout.ColumnDefinitions.Add(new ColumnDefinition());
        _captionLayout.Children.Add(ApplicationCommandHost);
        AttachWorkspaceNavigation(titleBar);
        titleBar.SetWelcomeMode(ConnectionPanel.Visibility == Visibility.Visible);
        _compactNoticeLayer = compactNoticeLayer;
        AddNavigationAccelerators(titleBar);
        titleBar.KeyDown += Overlay_KeyDown;
    }

    private void InitializeBrowserShell()
    {
        _sidebarCollapsed = UiPreferences.LoadSidebarCollapsed();
        SurfaceStyles.AttachPopup(BrowserSearchPopup, BrowserSearchSurface, NavigationHeader);
        AddNavigationAccelerators(this);
        KeyDown += Overlay_KeyDown;
        UpdateSidebarLayout();
        UpdateBreadcrumbs();
        FileList.ContextFlyout = CreateBrowserMenu();
        FileGrid.ContextFlyout = CreateBrowserMenu();
        FilesArea.ContextFlyout = CreateBrowserMenu();
        FileList.ContextFlyout.Opening += (_, _) => PopulateBrowserMenu((MenuFlyout)FileList.ContextFlyout);
        FileGrid.ContextFlyout.Opening += (_, _) => PopulateBrowserMenu((MenuFlyout)FileGrid.ContextFlyout);
        FilesArea.ContextFlyout.Opening += (_, _) => PopulateBrowserMenu((MenuFlyout)FilesArea.ContextFlyout);
    }

    private void AddNavigationAccelerators(UIElement owner)
    {
        owner.AddHandler(PointerPressedEvent, new PointerEventHandler(PreviewOutside_PointerPressed), true);
        AddSearchAccelerator(owner);
        AddClipboardAccelerators(owner);
        // These are application shortcuts, not a tooltip for the complete page or caption.
        owner.KeyboardAcceleratorPlacementMode = KeyboardAcceleratorPlacementMode.Hidden;
        var paneAccelerator = new KeyboardAccelerator { Key = VirtualKey.B, Modifiers = VirtualKeyModifiers.Control };
        paneAccelerator.Invoked += (_, args) =>
        {
            if (_disposed || IsStartupFailure || IsWorkspacePreviewOverlay) return;
            args.Handled = true;
            Pane_Click(this, new RoutedEventArgs());
        };
        owner.KeyboardAccelerators.Add(paneAccelerator);
        Add(VirtualKey.L, VirtualKeyModifiers.Control, () => BeginPathEdit());
        Add(VirtualKey.Left, VirtualKeyModifiers.Menu, async () => await NavigateHistoryAsync(forward: false, keyboard: true));
        Add(VirtualKey.Right, VirtualKeyModifiers.Menu, async () => await NavigateHistoryAsync(forward: true, keyboard: true));
        Add(VirtualKey.Up, VirtualKeyModifiers.Menu, () => Up_Click(this, new RoutedEventArgs()));
        Add(VirtualKey.F5, VirtualKeyModifiers.None, () => Refresh_Click(this, new RoutedEventArgs()));
        void Add(VirtualKey key, VirtualKeyModifiers modifiers, Action action)
        {
            var accelerator = new KeyboardAccelerator { Key = key, Modifiers = modifiers };
            accelerator.Invoked += (_, args) =>
            {
                if (args.Handled || _session is null || _connecting || _disposed || IsStartupFailure || IsSidebarModal || IsWorkspacePreviewOverlay) return;
                if (modifiers == VirtualKeyModifiers.Menu && !CanUseFolderShortcut()) return;
                args.Handled = true;
                action();
            };
            owner.KeyboardAccelerators.Add(accelerator);
        }
    }

    private void Shell_SizeChanged(object sender, SizeChangedEventArgs args)
    {
        if (Sidebar is null) return;
        BrowserSearchSurface.MaxWidth = Math.Max(0, args.NewSize.Width - 32);
        UpdateSidebarLayout(args.NewSize.Width);
    }

    private void FileListViewport_Loaded(object sender, RoutedEventArgs args)
    {
        if (_disposed) return;
        FileList.ApplyTemplate();
        _fileListViewportListening = true;
        UpdateBrowserDetailsLayout();
    }

    private void FileListViewport_Unloaded(object sender, RoutedEventArgs args) => DetachFileListViewport();

    private void DetachFileListViewport()
    {
        if (_fileListViewport is not null) _fileListViewport.SizeChanged -= FileListViewport_SizeChanged;
        _fileListViewport = null;
        _fileListViewportListening = false;
    }

    private static ScrollContentPresenter? FindFileListViewport(DependencyObject root)
    {
        if (root is ScrollContentPresenter presenter) return presenter;
        for (var i = 0; i < VisualTreeHelper.GetChildrenCount(root); i++)
            if (FindFileListViewport(VisualTreeHelper.GetChild(root, i)) is { } found) return found;
        return null;
    }

    private void FileListViewport_SizeChanged(object sender, SizeChangedEventArgs args)
    {
        if (ReferenceEquals(sender, _fileListViewport) && args.PreviousSize.Width != args.NewSize.Width)
            UpdateBrowserDetailsLayout();
    }

    private void UpdateBrowserDetailsLayout()
    {
        if (_disposed || FileList is null || ListHeader is null || FilesArea is null) return;
        if (FileList.Visibility != Visibility.Visible)
        {
            ListHeader.Visibility = Visibility.Collapsed;
            return;
        }

        // Use the actual list viewport rather than the window width: preview,
        // rail and the realized scrollbar can each claim part of the space.
        // If the first resize arrives before the presenter, give the name
        // priority until the measured viewport paints the matching header.
        if (_fileListViewportListening && _fileListViewport is null && FindFileListViewport(FileList) is { } presenter)
        {
            _fileListViewport = presenter;
            presenter.SizeChanged += FileListViewport_SizeChanged;
        }
        var width = _fileListViewport?.ActualWidth ?? 0;
        var layout = (BrowserDetailsLayout)Resources["BrowserDetailsColumns"];
        layout.Update(width, _browserTextSettings.TextScaleFactor);
        var gutter = width > 0 ? Math.Max(0, FileList.ActualWidth - width) : 0;
        var margin = new Thickness(0, 0, gutter, 4);
        if (!ListHeader.Margin.Equals(margin)) ListHeader.Margin = margin;
        ListHeader.Visibility = _rows.Count > 0 && !LoadingRing.IsActive && layout.DetailVisibility == Visibility.Visible
            ? Visibility.Visible : Visibility.Collapsed;
    }

    private (Button Button, TextBlock Label, string Key)[] SidebarCommands() =>
        [
            (MyFilesButton, MyFilesLabel, "我的文件"), (RecentAccessButton, RecentAccessLabel, "最近访问"),
            (CinemaButton, CinemaLabel, "影视中心"),
            (TransferCenterButton, TransferCenterLabel, "传输中心"), (NasTasksButton, NasTasksLabel, "文件任务"),
            (StorageToolsButton, StorageToolsLabel, "存储工具"), (TrashPageButton, TrashPageLabel, "回收站"),
            (ConnectionButton, SidebarConnectionActionLabel, _session is null ? "连接服务器" : "切换连接"),
            (LocalServerButton, LocalServerLabel, "本地服务端"), (SettingsButton, SettingsLabel, "设置"),
        ];

    private void LocalizeSidebar()
    {
        foreach (var (button, label, key) in SidebarCommands())
        {
            label.Text = BrowserText(key);
            AutomationProperties.SetName(button, button == MyFilesButton ? BrowserText("我的文件根目录") : label.Text);
        }
        AutomationProperties.SetName(SidebarDismiss, BrowserText("关闭导航侧栏"));
        AutomationProperties.SetName(SidebarResize, BrowserText("调整导航侧栏宽度，方向键调整"));
        ToolTipService.SetToolTip(SidebarResize, BrowserText("拖动调整侧栏宽度，或使用左右方向键"));
        if (_applicationMenusReady)
        {
            var connectionView = ConnectionPanel.Visibility == Visibility.Visible;
            UpdateSidebarCurrent(connectionView, BrowserReady && !connectionView);
        }
        UpdateSidebarLayout();
    }

    private const double SidebarDockMinWidth = 960;

    // Expanded rail icons are centered at 12 + 12 + 18/2 DIP. Use the
    // same axis for the icon rail, its brand and the leading drawer toggle.
    private const double CompactRailWidth = 66;
    private double SidebarWidthFor(double width, bool compact) => compact ? CompactRailWidth :
        Math.Clamp(_sidebarWidth, 192, Math.Min(320, Math.Max(192, width - 480)));

    private bool ShouldOverlaySidebar(double shellWidth, bool wasOverlay, bool preservePreview,
        bool modal, double projectedContentWidth)
    {
        if (shellWidth <= 0) return wasOverlay;
        if (shellWidth < SidebarDockMinWidth) return true;
        // A docked sidebar is not displaced by turning on preview. Only defer
        // a new docking transition that would take away a visible preview.
        // Dismiss an existing modal through its normal focus-return path.
        return wasOverlay && (modal || preservePreview && projectedContentWidth < WorkspacePreviewMinWidth);
    }

    private double ProjectedDockedContentWidth(double shellWidth) =>
        shellWidth - Workspace.Padding.Left - Workspace.Padding.Right - SidebarWidthFor(shellWidth, _sidebarCollapsed);

    private void UpdateSidebarLayout(double? shellWidth = null)
    {
        if (SidebarColumn is null || Sidebar is null || CinemaLaunchGlyph is null ||
            Shell is null || Workspace is null || WorkspacePreviewPanel is null) return;
        if (_currentPane is MainPane.Settings or MainPane.StartupFailure || ConnectionPanel is { Visibility: Visibility.Visible })
        {
            ResetSidebarOverlayMode();
            SidebarColumn.Width = new GridLength(0);
            Sidebar.Visibility = Visibility.Collapsed;
            SidebarResize.Visibility = Visibility.Collapsed;
            SidebarDismiss.Visibility = Visibility.Collapsed;
            UpdateCaptionLayout(shellWidth ?? Shell.ActualWidth, 0);
            return;
        }
        var widthAvailable = shellWidth ?? Shell.ActualWidth;
        var projectedContentWidth = ProjectedDockedContentWidth(widthAvailable);
        var preservePreview = _currentPane == MainPane.Browser && _workspacePreviewRequested && !IsWorkspacePreviewOverlay &&
            WorkspacePreviewPanel.Visibility == Visibility.Visible;
        var overlay = ShouldOverlaySidebar(widthAvailable, _sidebarOverlay, preservePreview,
            IsSidebarModal, projectedContentWidth);
        if (overlay != _sidebarOverlay)
        {
            _sidebarOverlay = overlay;
            _sidebarOpen = false;
            _sidebarReturnFocus = null;
        }
        var rail = !_sidebarOverlay && _sidebarCollapsed;
        var width = SidebarWidthFor(widthAvailable, rail);
        UpdateCaptionLayout(widthAvailable, _sidebarOverlay ? 0 : width);
        SidebarColumn.Width = new GridLength(_sidebarOverlay ? 0 : width);
        Sidebar.Width = _sidebarOverlay ? width : double.NaN;
        Sidebar.HorizontalAlignment = _sidebarOverlay ? HorizontalAlignment.Left : HorizontalAlignment.Stretch;
        Grid.SetColumnSpan(Sidebar, _sidebarOverlay ? 2 : 1);
        Sidebar.Visibility = !_sidebarOverlay || _sidebarOpen ? Visibility.Visible : Visibility.Collapsed;
        SidebarOverlayBackground.Visibility = _sidebarOverlay ? Visibility.Visible : Visibility.Collapsed;
        SidebarApplicationMenuButton.Visibility = rail || _sidebarOverlay ? Visibility.Visible : Visibility.Collapsed;
        SidebarWordmark.Visibility = SidebarMenuChevron.Visibility = rail ? Visibility.Collapsed : Visibility.Visible;
        CinemaLaunchGlyph.Visibility = rail || width < 214 ? Visibility.Collapsed : Visibility.Visible;
        var labelVisibility = rail ? Visibility.Collapsed : Visibility.Visible;
        ConnectionLabel.Visibility = SidebarCollections.Visibility = labelVisibility;
        foreach (var (button, label, _) in SidebarCommands())
        {
            var tip = button == CinemaButton ? BrowserText("在独立窗口打开影视中心") : label.Text;
            label.Visibility = labelVisibility;
            button.HorizontalContentAlignment = rail ? HorizontalAlignment.Center :
                button == CinemaButton ? HorizontalAlignment.Stretch : HorizontalAlignment.Left;
            button.Padding = rail ? new Thickness(0) : new Thickness(12, 0, 12, 0);
            ToolTipService.SetToolTip(button, rail || button == CinemaButton ? tip : null);
            ToolTipService.SetPlacement(button, rail ? Microsoft.UI.Xaml.Controls.Primitives.PlacementMode.Right : Microsoft.UI.Xaml.Controls.Primitives.PlacementMode.Top);
        }
        var paneAction = BrowserText(_sidebarOverlay ? _sidebarOpen ? "隐藏导航侧栏" : "显示导航侧栏"
            : rail ? "展开导航侧栏" : "折叠导航侧栏");
        AutomationProperties.SetName(PaneButton, paneAction);
        ToolTipService.SetToolTip(PaneButton, paneAction + " (Ctrl+B)");
        SidebarDismiss.Visibility = IsSidebarModal ? Visibility.Visible : Visibility.Collapsed;
        Sidebar.TabFocusNavigation = IsSidebarModal ? KeyboardNavigationMode.Cycle : KeyboardNavigationMode.Local;
        SidebarResize.IsTabStop = !IsSidebarModal;
        SidebarResize.Visibility = !rail && Sidebar.Visibility == Visibility.Visible ? Visibility.Visible : Visibility.Collapsed;
        // The transparent 8 DIP target straddles the actual material boundary.
        SidebarResize.Margin = new Thickness(width - 4, 0, 0, 0);
    }

    private void Pane_Click(object sender, RoutedEventArgs args)
    {
        if (_disposed || _currentPane is MainPane.Settings or MainPane.StartupFailure || ConnectionPanel is { Visibility: Visibility.Visible }) return;
        if (_sidebarOverlay)
        {
            var fromButton = ReferenceEquals(sender, PaneButton);
            var state = fromButton && PaneButton.FocusState == FocusState.Pointer ? FocusState.Pointer : FocusState.Keyboard;
            if (IsSidebarModal) CloseSidebarOverlay(restoreOrigin: true, focusState: state);
            else OpenSidebarOverlay(fromButton ? PaneButton : GetSidebarRootFocus(), state);
            return;
        }
        _sidebarCollapsed = !_sidebarCollapsed;
        UiPreferences.SaveSidebarCollapsed(_sidebarCollapsed);
        UpdateSidebarLayout();
    }

    private bool IsSidebarModal => _sidebarOverlay && _sidebarOpen;

    private Control? GetSidebarRootFocus() => XamlRoot is { } root ? FocusManager.GetFocusedElement(root) as Control : null;

    private bool InSidebar(DependencyObject? target)
    {
        for (var item = target; item is not null; item = VisualTreeHelper.GetParent(item))
            if (ReferenceEquals(item, Sidebar)) return true;
        return false;
    }

    private void ResetSidebarOverlayMode()
    {
        _sidebarOpen = false;
        _sidebarReturnFocus = null;
        Sidebar.TabFocusNavigation = KeyboardNavigationMode.Local;
        SidebarResize.IsTabStop = true;
    }

    private void OpenSidebarOverlay(Control? origin, FocusState state)
    {
        if (_disposed || IsStartupFailure || XamlRoot is null || SidebarHasTransientSurface()) return;
        _sidebarReturnFocus = origin is not null && !InSidebar(origin) ? new(origin) : null;
        _sidebarOpen = true;
        UpdateSidebarLayout();
        PaneMotion.Reveal(Sidebar, fromEdge: -1);
        if (FocusSidebarEntry(state)) return;
        // Newly visible controls may not have reached their first layout.
        DispatcherQueue.TryEnqueue(() =>
        {
            if (!_disposed && IsSidebarModal && !InSidebar(GetSidebarRootFocus())) FocusSidebarEntry(state);
        });
    }

    private bool FocusSidebarEntry(FocusState state)
    {
        var first = FocusManager.FindFirstFocusableElement(Sidebar) as Control;
        return (first ?? MyFilesButton).Focus(state);
    }

    private void PaneDismiss_Click(object sender, RoutedEventArgs args) =>
        CloseSidebarOverlay(restoreOrigin: true, focusState: FocusState.Pointer);

    private void CloseSidebarOverlay(bool restoreOrigin = false, FocusState focusState = FocusState.Keyboard)
    {
        if (!_sidebarOpen) return;
        var origin = _sidebarReturnFocus;
        ResetSidebarOverlayMode();
        UpdateSidebarLayout();
        if (restoreOrigin && origin is not null && origin.TryGetTarget(out var opener) &&
            opener.IsLoaded && opener.XamlRoot == XamlRoot && opener.Focus(focusState)) return;
        PaneButton.Focus(focusState);
    }

    private bool SidebarHasTransientSurface() =>
        _browserDialog is not null || _storageDialog is not null || CollectionsPanel.HasOpenDialog ||
        XamlRoot is { } root && VisualTreeHelper.GetOpenPopupsForXamlRoot(root).Any(p => p.IsOpen && p.Child is not ToolTip);

    private bool TryDismissSidebarWithEscape(DependencyObject? source)
    {
        if (!IsSidebarModal || IsTextInput(source) || SidebarHasTransientSurface()) return false;
        CloseSidebarOverlay(restoreOrigin: true);
        return true;
    }

    private void Overlay_KeyDown(object sender, KeyRoutedEventArgs args)
    {
        if (!args.Handled && args.Key == VirtualKey.Escape)
        {
            if (IsWorkspacePreviewOverlay) WorkspacePreview_KeyDown(sender, args);
            else args.Handled = TryDismissSidebarWithEscape(args.OriginalSource as DependencyObject);
        }
    }
    private void SidebarResize_DragDelta(object sender, DragDeltaEventArgs args)
    {
        if (IsStartupFailure || _sidebarCollapsed && !_sidebarOverlay) return;
        _sidebarWidth = Math.Clamp(_sidebarWidth + args.HorizontalChange, 192, 320);
        UpdateSidebarLayout();
    }
    private void SidebarResize_KeyDown(object sender, KeyRoutedEventArgs args)
    {
        if (IsStartupFailure || _sidebarCollapsed && !_sidebarOverlay) return;
        if (args.Key is not (VirtualKey.Left or VirtualKey.Right or VirtualKey.Home or VirtualKey.End)) return;
        args.Handled = true;
        _sidebarWidth = args.Key switch { VirtualKey.Home => 192, VirtualKey.End => 320, VirtualKey.Left => Math.Max(192, _sidebarWidth - 8), _ => Math.Min(320, _sidebarWidth + 8) };
        UpdateSidebarLayout();
    }

    private BreadcrumbEntry? _rootBreadcrumb;

    private void UpdateBreadcrumbs()
    {
        if (PathBreadcrumb is null) return;
        var entries = _trail.Select((resource, index) =>
            new BreadcrumbEntry(index == 0 ? BrowserText("我的文件") : resource.DisplayName, resource, index == _trail.Count - 1)).ToArray();
        _rootBreadcrumb = entries.FirstOrDefault();
        PathBreadcrumb.ItemsSource = entries;
        EditPathButton.IsEnabled = _directory is not null && !_connecting;
        if (_directory is null) EndPathEdit();
    }
    private void PathEntryArea_SizeChanged(object sender, SizeChangedEventArgs args)
    {
        if (PathBreadcrumb is null || EditPathButton is null) return;
        // Refresh has its own column. Measure only the area the breadcrumb
        // can actually use and leave room for the independently focused pen.
        var insets = PathEntryArea.Padding.Left + PathEntryArea.Padding.Right;
        PathBreadcrumb.MaxWidth = Math.Max(1, args.NewSize.Width - insets - EditPathButton.Width - EditPathButton.Margin.Left);
    }

    private bool _pointerInPath;

    private void PathEntryArea_PointerEntered(object sender, PointerRoutedEventArgs args)
    {
        _pointerInPath = true;
        UpdateEditPathGlyph();
    }

    private void PathEntryArea_PointerExited(object sender, PointerRoutedEventArgs args)
    {
        _pointerInPath = false;
        UpdateEditPathGlyph();
    }

    private void EditPathButton_FocusChanged(object sender, RoutedEventArgs args) => UpdateEditPathGlyph();

    private void UpdateEditPathGlyph() =>
        EditPathGlyph.Opacity = _pointerInPath || EditPathButton.FocusState != FocusState.Unfocused ? 1 : 0;

    private void EditPath_Click(object sender, RoutedEventArgs args) => BeginPathEdit();
    private void PathEntryArea_Tapped(object sender, TappedRoutedEventArgs args)
    {
        if (PathBox.Visibility == Visibility.Visible) return;
        for (var source = args.OriginalSource as DependencyObject;
             source is not null && source != PathEntryArea;
             source = VisualTreeHelper.GetParent(source))
            if (source is BreadcrumbBarItem or ButtonBase) return;

        BeginPathEdit();
        args.Handled = PathBox.Visibility == Visibility.Visible;
    }

    private void BeginPathEdit()
    {
        if (_directory is null || _disposed || _connecting || Workspace.Visibility != Visibility.Visible || ConnectionPanel.Visibility == Visibility.Visible) return;
        if (PathBox.Visibility != Visibility.Visible) PathBox.Text = _directory.DisplayPath;
        PathBreadcrumb.Visibility = PathEditSurface.Visibility = EditPathButton.Visibility = Visibility.Collapsed;
        PathBox.Visibility = Visibility.Visible;
        PathBox.Focus(FocusState.Keyboard); PathBox.SelectAll();
    }
    private void EndPathEdit()
    {
        _pathNavigation = null;
        PathBox.Visibility = Visibility.Collapsed;
        PathBreadcrumb.Visibility = PathEditSurface.Visibility = EditPathButton.Visibility = Visibility.Visible;
    }
    private void PathBox_LostFocus(object sender, RoutedEventArgs args)
    {
        if (_pathNavigation is null) EndPathEdit();
    }

    private async void PathBox_KeyDown(object sender, KeyRoutedEventArgs args)
    {
        if (args.Key == VirtualKey.Escape)
        {
            args.Handled = true;
            CancelPathEdit();
        }
        else if (args.Key == VirtualKey.Enter && _pathNavigation is null)
        {
            args.Handled = true;
            await NavigateEnteredPathAsync();
        }
    }

    private sealed class PathNavigationRequest { }

    private void CancelPathEdit()
    {
        // Withdraw just this address entry. A listing that already began
        // remains ordinary folder navigation; do not roll it back or stop it.
        EndPathEdit();
        ActiveFiles.Focus(FocusState.Keyboard);
    }

    private async Task NavigateEnteredPathAsync()
    {
        if (_pathNavigation is not null || _directory is not { } directory) return;
        if (!TryResolveEnteredPath(PathBox.Text, directory, out var target))
        {
            SetNotice("目录路径无效", "请使用以 / 开头的完整目录路径，目录名之间用 / 分隔。", InfoBarSeverity.Warning);
            return;
        }
        var request = new PathNavigationRequest();
        _pathNavigation = request;
        try
        {
            if (await NavigateToResourceAsync(target, request) && ReferenceEquals(_pathNavigation, request))
                EndPathEdit();
        }
        finally
        {
            if (ReferenceEquals(_pathNavigation, request)) _pathNavigation = null;
        }
    }

    private static bool TryResolveEnteredPath(string displayPath, RemoteResourceRef current, out RemoteResourceRef target)
    {
        target = current;
        // Keep the server identity when resubmitting an unchanged display alias.
        if (string.Equals(displayPath, current.DisplayPath, StringComparison.Ordinal)) return true;
        if (displayPath.Length == 0 || displayPath[0] != '/' || displayPath.Any(char.IsControl)) return false;
        if (displayPath == "/")
        {
            target = new RemoteResourceRef(current.Account, "/", "根目录", "/");
            return true;
        }

        var segments = displayPath[1..].Split('/');
        if (segments.Any(segment => segment is "" or "." or "..")) return false;
        // Input is literal display text. Escape each new segment once, including
        // any percent sign that happens to be followed by hexadecimal digits.
        var wirePath = "/" + string.Join('/', segments.Select(Uri.EscapeDataString));
        target = new RemoteResourceRef(current.Account, wirePath, segments[^1], displayPath);
        return true;
    }
    private async void Breadcrumb_Click(BreadcrumbBar sender, BreadcrumbBarItemClickedEventArgs args)
    {
        if (args.Item is BreadcrumbEntry entry) await NavigateToResourceAsync(entry.Resource);
    }

    private async Task<bool> NavigateToResourceAsync(RemoteResourceRef requested, PathNavigationRequest? pathRequest = null)
    {
        if (_files is null || _root is not { } root || _session is not { } session || _connecting || requested.Account != session.Account) return false;
        var generation = _generation; var navigation = ++_navigationRevision;
        bool Current() => !_disposed && !_connecting && _generation == generation && _navigationRevision == navigation
            && _session?.Id == session.Id && _session.Account == session.Account
            && (pathRequest is null || ReferenceEquals(_pathNavigation, pathRequest));
        // A background receipt must not supersede the user's navigation while
        // its trail is still being resolved against the outgoing generation.
        Func<bool> resolving = Current;
        _resolvingFolder = resolving;
        try
        {
            if (!IsValidRawPath(requested.WirePath)) throw new FilewayException(new ErrorInfo(ErrorCode.InvalidRequest, "目录路径无效。"));
            var trail = new List<RemoteResourceRef> { root };
            if (requested.WirePath != root.WirePath)
            {
                // Split only at server path boundaries. Display labels never become identities.
                var segments = requested.WirePath.Split('/').Skip(1).ToArray();
                var prefix = "";
                foreach (var segment in segments)
                {
                    prefix += "/" + segment;
                    var metadata = await _files.GetAsync(new RemoteResourceRef(session.Account, prefix, segment, prefix), _lifetime.Token);
                    if (!Current()) return false;
                    if (!metadata.IsDirectory) throw new FilewayException(new ErrorInfo(ErrorCode.InvalidRequest, "目标不是文件夹。"));
                    if (metadata.Resource.Account != session.Account)
                        throw new FilewayException(new ErrorInfo(ErrorCode.SourceChanged, "此目录不属于当前连接。"));
                    trail.Add(metadata.Resource);
                }
            }
            if (!Current()) return false;
            return await NavigateFolderAsync(trail);
        }
        catch (OperationCanceledException) { return false; }
        catch (Exception error) { if (Current()) SetNotice("无法导航到目录", ErrorMessage(error), InfoBarSeverity.Error); return false; }
        finally { if (ReferenceEquals(_resolvingFolder, resolving)) _resolvingFolder = null; }
    }

    private static bool IsValidRawPath(string raw)
    {
        if (raw.Length == 0 || raw[0] != '/' || raw.Any(c => c is '?' or '#' or '\\' || char.IsControl(c))) return false;
        if (raw == "/") return true;
        foreach (var segment in raw.Split('/').Skip(1))
        {
            if (segment.Length == 0) return false;
            var validation = new List<int>();
            for (var i = 0; i < segment.Length; i++)
            {
                var value = (int)segment[i];
                if (value == '%')
                {
                    if (i + 2 >= segment.Length || !byte.TryParse(segment.AsSpan(i + 1, 2), System.Globalization.NumberStyles.HexNumber, System.Globalization.CultureInfo.InvariantCulture, out var parsed)) return false;
                    value = parsed; i += 2;
                }
                if (value is 0 or 47) return false;
                validation.Add(value);
            }
            if (validation.Count is 1 or 2 && validation.All(value => value == '.')) return false;
        }
        return true;
    }

    private sealed class BreadcrumbEntry(string label, RemoteResourceRef resource, bool isCurrent) : INotifyPropertyChanged
    {
        public string Label { get; private set; } = label;
        public RemoteResourceRef Resource { get; } = resource;
        public Windows.UI.Text.FontWeight Weight => isCurrent ? Microsoft.UI.Text.FontWeights.Bold : Microsoft.UI.Text.FontWeights.Normal;
        public event PropertyChangedEventHandler? PropertyChanged;

        public void UpdateRootLabel(string text)
        {
            if (Label == text) return;
            Label = text;
            PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(Label)));
        }

        public override string ToString() => Label;
    }
}

// Page-local and non-static. Bindings are owned by the header and the
// virtualized detail rows; neither list mode nor item identity is replaced.
public sealed class BrowserDetailsLayout : INotifyPropertyChanged
{
    private int _mode;
    private double _textScale = 1;

    private static double KindColumnWidth(double scale) => 12 + 76 * scale;
    private static double SizeColumnWidth(double scale) => 12 + 78 * scale;
    private static double ModifiedColumnWidth(double scale) => 32 + 120 * scale;
    private static double NameColumnMinimum(double scale) => 152 + 42 * (scale - 1);

    // The type column may borrow surplus width only after the name has its
    // scaled minimum. Inline metadata gives the full remaining width back.
    public double NameMinimum => _mode == 0 ? 0 : NameColumnMinimum(_textScale);
    public GridLength TypeGutter => _mode == 2 ? new GridLength(0.8, GridUnitType.Star) : new GridLength(0);

    public GridLength KindWidth => new(_mode == 2 ? KindColumnWidth(_textScale) : 0);
    public GridLength SizeWidth => new(_mode != 0 ? SizeColumnWidth(_textScale) : 0);
    public GridLength ModifiedWidth => new(_mode != 0 ? ModifiedColumnWidth(_textScale) : 0);
    public Visibility KindVisibility => _mode == 2 ? Visibility.Visible : Visibility.Collapsed;
    public Visibility DetailVisibility => _mode != 0 ? Visibility.Visible : Visibility.Collapsed;
    public Visibility InlineKindVisibility => _mode == 1 ? Visibility.Visible : Visibility.Collapsed;
    public Visibility SummaryVisibility => _mode == 0 ? Visibility.Visible : Visibility.Collapsed;

    public event PropertyChangedEventHandler? PropertyChanged;

    internal void Update(double viewportWidth, double textScale)
    {
        // 10+16 insets and 48 DIP for artwork, its badge and the name gap.
        // Give the name 152 DIP + 42 DIP per added scale unit of text.
        var scale = Math.Max(1, textScale);
        var nameFloor = NameColumnMinimum(scale);
        var withDetails = 26 + 48 + nameFloor + SizeColumnWidth(scale) + ModifiedColumnWidth(scale);
        var mode = viewportWidth >= withDetails + KindColumnWidth(scale) ? 2
            : viewportWidth >= withDetails ? 1
            : 0;
        if (_mode == mode && _textScale == scale) return;
        _mode = mode;
        _textScale = scale;
        PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(string.Empty));
    }
}
