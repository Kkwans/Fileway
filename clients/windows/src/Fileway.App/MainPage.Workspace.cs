using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;

namespace Fileway.App;

public sealed partial class MainPage
{
    private readonly BrowserFolderHistory _history = new();
    private BrowserFolderHistory.Visit? _pendingVisit;
    private long _fileFocusRevision;
    private readonly record struct FolderFocus(long Revision, PermissionSet Permissions, BrowserFolderHistory.Mark? Row);

    private FolderFocus? ParkFolderFocus(bool rememberRow)
    {
        if (_session is not { } session || !CanUseFolderShortcut() ||
            XamlRoot is not { IsHostVisible: true } root ||
            ActiveBrowserWindow() != Microsoft.UI.Win32Interop.GetWindowFromWindowId(root.ContentIslandEnvironment.AppWindowId) ||
            FocusManager.GetFocusedElement(root) is not SelectorItem { FocusState: FocusState.Keyboard, Content: FileRow row } item ||
            ItemsControl.ItemsControlFromItemContainer(item) != ActiveFiles || !RefreshFolderButton.Focus(FocusState.Keyboard))
            return null;
        return new FolderFocus(_fileFocusRevision, session.Permissions, rememberRow ? BrowserFolderHistory.Mark.Of(row.File) : null);
    }

    private void ClearFolderHistory()
    {
        _history.Clear();
        _pendingVisit = null;
        _directoryTypeFilters.Clear();
        UpdateFolderCommands();
    }

    private void UpdateFolderCommands()
    {
        BackButton.IsEnabled = _history.CanGoBack;
        ForwardButton.IsEnabled = BrowserReady && _history.CanGoForward;
        UpButton.IsEnabled = _trail.Count > 1;
    }

    private BrowserFolderHistory.Visit? SnapshotFolder()
    {
        if (_session is not { } session || _root is null || _directory is null) return null;
        // Back then Forward may supersede a list still in flight. Do not replace
        // its bookmark with the temporarily empty first page.
        if (_pendingVisit is { } pending && pending.Matches(session, _directory)) return pending;
        var view = ActiveFiles;
        int first = view.ItemsPanelRoot switch
        {
            ItemsStackPanel list => list.FirstVisibleIndex,
            ItemsWrapGrid grid => grid.FirstVisibleIndex,
            _ => -1,
        };
        return BrowserFolderHistory.Capture(session, _root, _directory, _trail, SearchBox.Text,
            view.SelectedItems.Cast<FileRow>().Select(row => row.File),
            first >= 0 && first < _rows.Count ? _rows[first].File : null, _browserPreferences);
    }

    private async Task<bool> NavigateFolderAsync(List<RemoteResourceRef> trail)
    {
        if (_disposed || _connecting || _session is not { } session || _root is null || _files is null ||
            trail.Count == 0 || !BrowserFolderHistory.SameDirectory(_root, trail[0]) ||
            trail.Any(item => item.Account != session.Account)) return false;

        var next = trail[^1];
        var current = SnapshotFolder();
        if (current is not null)
        {
            _directoryCache.RememberViewState(session, current.Folder,
                new BrowserDirectoryCache.DirectoryViewState(current.Filter, current.Selection, current.FirstVisible, current.Preferences));
        }
        var same = current is not null && current.Matches(session, next);
        _history.Leave(current, next);
        _trail.Clear();
        _trail.AddRange(trail);
        HideCollections();
        return await LoadAsync(next, same ? current : null);
    }

    private async void Back_Click(object sender, RoutedEventArgs args) => await NavigateHistoryAsync(forward: false);
    private async void Forward_Click(object sender, RoutedEventArgs args) => await NavigateHistoryAsync(forward: true);

    private async Task NavigateHistoryAsync(bool forward, bool keyboard = false)
    {
        if (!BrowserReady) return;
        var currentSnapshot = SnapshotFolder();
        if (currentSnapshot is not null && _session is { } currentSession)
        {
            _directoryCache.RememberViewState(currentSession, currentSnapshot.Folder,
                new BrowserDirectoryCache.DirectoryViewState(currentSnapshot.Filter, currentSnapshot.Selection, currentSnapshot.FirstVisible, currentSnapshot.Preferences));
        }
        var target = _history.Move(currentSnapshot, forward);
        if (target is null) { UpdateFolderCommands(); return; }
        _trail.Clear();
        _trail.AddRange(target.Trail);
        // The outgoing row disappears when switching ListView ↔ GridView.
        // Move focus to a visible file command now, before any async work.
        // Only that keyboard path may reclaim it after restoring the viewport.
        var changesView = ReferenceEquals(ActiveFiles, FileList) != (target.Preferences.ViewMode == BrowserViewMode.Details);
        var returnFocus = keyboard && changesView ? ParkFolderFocus(rememberRow: false) : null;
        await LoadAsync(target.Folder, target, returnFocus);
    }

    private async void Root_Click(object sender, RoutedEventArgs args)
    {
        if (_root is null) { SetConnectionView(true); return; }
        await NavigateFolderAsync([_root]);
    }

    private async void Up_Click(object sender, RoutedEventArgs args)
    {
        if (BrowserReady && _trail.Count > 1)
            await NavigateFolderAsync(_trail.GetRange(0, _trail.Count - 1));
    }

    private bool CanUseFolderShortcut() =>
        BrowserReady && !IsWorkspacePreviewOverlay && XamlRoot is { } root && !BrowserSearchPopup.IsOpen &&
        PathBox.Visibility != Visibility.Visible && !IsTextInput(FocusManager.GetFocusedElement(root) as DependencyObject) &&
        !VisualTreeHelper.GetOpenPopupsForXamlRoot(root).Any(p => p.IsOpen && p.Child is not ToolTip);

    [System.Runtime.InteropServices.DllImport("user32.dll", EntryPoint = "GetActiveWindow", ExactSpelling = true)]
    private static extern nint ActiveBrowserWindow();

    private async Task RestoreFolderAsync(BrowserFolderHistory.Visit target, Task preferences, long generation, long navigation, FolderFocus? returnFocus)
    {
        // Listing and per-folder presentation read in parallel. Don't hold the
        // loading spinner (or any commands) open just to wait for a local read.
        await preferences;
        bool Current()
        {
            if (_generation != generation || !ReferenceEquals(_pendingVisit, target)) return false;
            if (BrowserReady && _navigationRevision == navigation && target.Matches(_session!, _directory!) &&
                SearchBox.Text == target.Filter) return true;
            _pendingVisit = null;
            return false;
        }
        if (!Current()) return;

        var (selected, anchor) = target.Resolve(_items);
        // Keyboard focus may be on an unselected row in a multi-selection.
        // Resolve it with exactly the same identity and duplicate checks.
        var focused = returnFocus?.Row is { } mark ? (target with { FirstVisible = mark }).Resolve(_items).Anchor : null;
        var view = ActiveFiles;
        FileRow? first = null;
        _changingView = true;
        try
        {
            view.SelectedItems.Clear();
            foreach (var row in _rows)
            {
                if (selected.Contains(row.File)) view.SelectedItems.Add(row);
                if (ReferenceEquals(row.File, anchor)) first = row;
            }
        }
        finally { _changingView = false; }
        UpdateSelection();
        if (!Notice.IsOpen && (target.Incomplete || target.Selection.Count != view.SelectedItems.Count))
            SetNotice("部分选择未恢复", target.Incomplete ? "选择数量较多或有重复项，请重新选择。" :
                "项目已变化或不再可见，请确认当前选择。", InfoBarSeverity.Informational);

        first ??= focused is null ? null : _rows.FirstOrDefault(row => ReferenceEquals(row.File, focused));
        first ??= view.SelectedItem as FileRow;
        if (first is null || !DispatcherQueue.TryEnqueue(() =>
        {
            if (!Current()) return;
            _pendingVisit = null;
            if (!ReferenceEquals(view, ActiveFiles) || !view.Items.Contains(first)) return;
            view.ScrollIntoView(first, ScrollIntoViewAlignment.Leading);
            if (returnFocus is not { } focus || (focus.Row is not null ? focused is null : view.SelectedItems.Count == 0)) return;

            // The virtualized containers from ScrollIntoView are not available
            // synchronously. Recheck ownership after WinUI realizes them.
            DispatcherQueue.TryEnqueue(Microsoft.UI.Dispatching.DispatcherQueuePriority.Low, () =>
            {
                if (_fileFocusRevision != focus.Revision || _session?.Permissions != focus.Permissions ||
                    _generation != generation || _navigationRevision != navigation ||
                    !CanUseFolderShortcut() || !ReferenceEquals(view, ActiveFiles) || (_sidebarOverlay && _sidebarOpen) ||
                    _browserDialog is not null || _storageDialog is not null || XamlRoot is not { IsHostVisible: true } root ||
                    RefreshFolderButton.FocusState != FocusState.Keyboard ||
                    !ReferenceEquals(FocusManager.GetFocusedElement(root), RefreshFolderButton) ||
                    ActiveBrowserWindow() != Microsoft.UI.Win32Interop.GetWindowFromWindowId(root.ContentIslandEnvironment.AppWindowId)) return;

                var (start, end) = view.ItemsPanelRoot switch
                {
                    ItemsStackPanel list => (list.FirstVisibleIndex, list.LastVisibleIndex),
                    ItemsWrapGrid grid => (grid.FirstVisibleIndex, grid.LastVisibleIndex),
                    _ => (-1, -1),
                };
                for (int i = start; i >= 0 && i <= end && i < view.Items.Count; i++)
                {
                    if (view.ContainerFromIndex(i) is not SelectorItem { IsLoaded: true } item ||
                        view.ItemFromContainer(item) is not FileRow row ||
                        (focused is not null ? !ReferenceEquals(row.File, focused) : !item.IsSelected || !selected.Contains(row.File))) continue;
                    var top = item.TransformToVisual(view).TransformPoint(default).Y;
                    if (top < -0.5 || top + item.ActualHeight > view.ActualHeight + 0.5) continue;
                    FocusVisibleItem(item);
                    break;
                }
            });
        })) _pendingVisit = null;
    }

    private void FocusVisibleItem(SelectorItem item)
    {
        // WinUI requests an extra focus margin even for a fully visible row.
        // Suppress only this request, never the user's next scroll or key.
        void KeepAnchor(UIElement sender, BringIntoViewRequestedEventArgs args)
        {
            if (!ReferenceEquals(args.TargetElement, item)) return;
            item.BringIntoViewRequested -= KeepAnchor;
            args.Handled = true;
        }

        item.BringIntoViewRequested += KeepAnchor;
        if (!item.Focus(FocusState.Keyboard) ||
            !DispatcherQueue.TryEnqueue(Microsoft.UI.Dispatching.DispatcherQueuePriority.Low, () => item.BringIntoViewRequested -= KeepAnchor))
            item.BringIntoViewRequested -= KeepAnchor;
    }
}
