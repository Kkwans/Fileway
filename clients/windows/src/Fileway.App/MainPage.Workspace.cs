using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;

namespace Fileway.App;

public sealed partial class MainPage
{
    private readonly BrowserFolderHistory _history = new();
    private BrowserFolderHistory.Visit? _pendingVisit;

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
        ForwardButton.IsEnabled = _history.CanGoForward;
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
        var same = current is not null && current.Matches(session, next);
        _history.Leave(current, next);
        _trail.Clear();
        _trail.AddRange(trail);
        HideCollections();
        return await LoadAsync(next, same ? current : null);
    }

    private async void Back_Click(object sender, RoutedEventArgs args) => await NavigateHistoryAsync(forward: false);
    private async void Forward_Click(object sender, RoutedEventArgs args) => await NavigateHistoryAsync(forward: true);

    private async Task NavigateHistoryAsync(bool forward)
    {
        if (!BrowserReady) return;
        var target = _history.Move(SnapshotFolder(), forward);
        if (target is null) { UpdateFolderCommands(); return; }
        _trail.Clear();
        _trail.AddRange(target.Trail);
        await LoadAsync(target.Folder, target);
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
        BrowserReady && XamlRoot is { } root && !BrowserSearchPopup.IsOpen &&
        PathBox.Visibility != Visibility.Visible && !IsTextInput(FocusManager.GetFocusedElement(root) as DependencyObject) &&
        !VisualTreeHelper.GetOpenPopupsForXamlRoot(root).Any(p => p.IsOpen && p.Child is not ToolTip);

    private async Task RestoreFolderAsync(BrowserFolderHistory.Visit target, Task preferences, long generation, long navigation)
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

        first ??= view.SelectedItem as FileRow;
        if (first is null || !DispatcherQueue.TryEnqueue(() =>
        {
            if (!Current()) return;
            _pendingVisit = null;
            if (ReferenceEquals(view, ActiveFiles) && view.Items.Contains(first))
                view.ScrollIntoView(first, ScrollIntoViewAlignment.Leading);
        })) _pendingVisit = null;
    }
}
