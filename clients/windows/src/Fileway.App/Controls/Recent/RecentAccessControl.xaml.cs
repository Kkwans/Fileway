using System.Collections.ObjectModel;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Windows.System;

namespace Fileway.App.Controls.Recent;

/// <summary>A read-only server history view. Selection and refreshing never record an open.</summary>
public sealed partial class RecentAccessControl : UserControl, IDisposable
{
    internal FwPageHeader CaptionHeader => RecentHeader;
    private readonly RecentAccessListController _controller = new();
    private readonly ObservableCollection<RecentAccessRow> _rows = [];
    private bool _disposed;
    private bool _rendering;
    private bool _ready;
    public static Microsoft.UI.Xaml.Media.Imaging.SvgImageSource Artwork(RecentAccessEntry entry) =>
        FileTypePresentation.Artwork(entry.DisplayName, entry.IsDirectory);
    public static Visibility HintVisibility(string hint) => string.IsNullOrEmpty(hint) ? Visibility.Collapsed : Visibility.Visible;
    public event EventHandler? CloseRequested;
    public Func<RemoteFile, Task>? OpenResourceAsync { get; set; }

    public RecentAccessControl()
    {
        InitializeComponent(); Fileway.App.Controls.FloatingNotice.Attach(RecentError); RecentRecords.ItemsSource = _rows;
        WorkspaceListLayout.AlignHeader(RecentRecords, RecentHeaders, grid => WorkspaceListLayout.ResourceColumns(grid, includeSize: false));
        RecentHeader.BodyHost = CaptionHost;
        RecentHeader.KeyDown += Page_KeyDown;
        _ready = true;
        Render();
    }

    public void SetContext(IRecentAccessService? service, IFileRepository? files, ConnectionSession? session)
    {
        if (_disposed) return;
        var generation = _controller.Generation;
        _controller.SetContext(service, files, session);
        if (generation != _controller.Generation)
        {
            RecentRecords.SelectedItem = null;
            RecentSearch.Text = "";
            Render();
        }
        else UpdateCommands();
    }

    public async Task RefreshAsync()
    {
        if (_disposed || Visibility != Visibility.Visible || _controller.IsLoading) return;
        bool silent = _controller.HasLoaded;
        var before = _controller.Items;
        var pending = _controller.RefreshAsync();
        if (!silent) Render(synchronizeRows: false);
        await pending;
        if (!_disposed && Visibility == Visibility.Visible)
        {
            if (silent && _controller.ViewError is null && ReferenceEquals(before, _controller.Items))
                return;
            if (silent && _controller.ViewError is null && AreRecentEquivalent(before, _controller.Items))
                return;
            Render(synchronizeRows: _controller.ViewError is null || _rows.Count == 0);
        }
    }

    private static bool AreRecentEquivalent(IReadOnlyList<RecentAccessEntry> left, IReadOnlyList<RecentAccessEntry> right)
    {
        if (left.Count != right.Count) return false;
        for (int i = 0; i < left.Count; i++)
        {
            var a = left[i];
            var b = right[i];
            if (a.Id != b.Id || a.Account != b.Account || a.IsDirectory != b.IsDirectory ||
                a.AccessedAt != b.AccessedAt || a.DisplayName != b.DisplayName ||
                a.DisplayPath != b.DisplayPath || a.Resource?.WirePath != b.Resource?.WirePath)
                return false;
        }
        return true;
    }

    public void SuspendView()
    {
        if (!_disposed) _controller.SuspendView();
    }

    private void Render(bool synchronizeRows = true)
    {
        if (_disposed) return;
        if (synchronizeRows)
        {
            var previous = (RecentRecords.SelectedItem as RecentAccessRow)?.Entry;
            var restoreFocus = previous is not null && XamlRoot is { } root &&
                FocusManager.GetFocusedElement(root) is ListViewItem { FocusState: FocusState.Keyboard } focused &&
                ReferenceEquals(focused.Content, RecentRecords.SelectedItem);
            _rendering = true;
            try
            {
                _rows.Clear();
                var query = RecentSearch.Text.Trim();
                foreach (var entry in _controller.Items)
                    if (entry.DisplayPath.Contains(query, StringComparison.CurrentCultureIgnoreCase) ||
                        entry.DisplayName.Contains(query, StringComparison.CurrentCultureIgnoreCase))
                        _rows.Add(new RecentAccessRow(entry) { FileWasMissing = _controller.FileWasMissing(entry) });
                if (previous?.Resource is { } resource)
                {
                    // A history ID may now refer to a different file. Never restore by display name.
                    var match = _rows.FirstOrDefault(row => row.Entry.Id == previous.Id &&
                        row.Entry.Account == previous.Account && row.Entry.IsDirectory == previous.IsDirectory &&
                        row.Entry.Resource?.WirePath == resource.WirePath && row.CanOpen);
                    RecentRecords.SelectedItem = match;
                    if (restoreFocus && match is not null)
                    {
                        RecentRecords.ScrollIntoView(match);
                        RecentRecords.Focus(FocusState.Keyboard);
                    }
                }
            }
            finally { _rendering = false; }
        }
        else
        {
            foreach (var row in _rows) row.FileWasMissing = _controller.FileWasMissing(row.Entry);
        }
        RecentLoadingRing.IsActive = _controller.IsLoading || _controller.IsOpening;
        RecentLoadingRing.Visibility = RecentLoadingRing.IsActive ? Visibility.Visible : Visibility.Collapsed;
        RecentRefreshGlyph.Visibility = RecentLoadingRing.Visibility == Visibility.Visible ? Visibility.Collapsed : Visibility.Visible;
        RecentRefreshButton.IsEnabled = !RecentLoadingRing.IsActive;
        RecentSearch.IsEnabled = !_controller.IsOpening;
        var viewError = _controller.ViewError;
        if (RecentError.Message != viewError)
        {
            RecentError.Message = viewError;
            RecentError.IsOpen = viewError is not null;
        }
        RecentHeaders.Visibility = _rows.Count == 0 ? Visibility.Collapsed : Visibility.Visible;
        RecentEmptyState.Visibility = _rows.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
        RecentEmptyState.Title = _controller.IsLoading ? "正在读取最近访问" : viewError is not null ? "记录暂不可用" : "暂无最近访问";
        RetryRecent.Visibility = _rows.Count == 0 && viewError is not null && !RecentLoadingRing.IsActive
            ? Visibility.Visible : Visibility.Collapsed;
        var total = _controller.Items.Count;
        if (_rows.Count == 0 && total > 0 && !_controller.IsLoading && viewError is null)
            RecentEmptyState.Title = "没有匹配的访问记录";
        RecentCount.Visibility = total == 0 ? Visibility.Collapsed : Visibility.Visible;
        RecentCount.Text = RecentSearch.Text.Trim().Length > 0 ? $"{_rows.Count} / {total} 条" : $"{total} 条";
        UpdateCommands();
    }

    private void UpdateCommands()
    {
        OpenSelectedButton.Visibility = RecentRecords.SelectedItem is RecentAccessRow ? Visibility.Visible : Visibility.Collapsed;
        OpenSelectedButton.IsEnabled = !_disposed && OpenResourceAsync is not null
            && RecentRecords.SelectedItem is RecentAccessRow row && _controller.CanOpen(row.Entry);
    }

    private async Task OpenSelectedAsync()
    {
        if (_disposed || Visibility != Visibility.Visible || OpenResourceAsync is not { } open
            || RecentRecords.SelectedItem is not RecentAccessRow row || !_controller.CanOpen(row.Entry)) return;
        var pending = _controller.OpenAsync(row.Entry, open);
        Render(synchronizeRows: false);
        await pending;
        if (!_disposed && Visibility == Visibility.Visible) Render(synchronizeRows: false);
    }

    private void Close_Click(object sender, RoutedEventArgs e) => CloseRequested?.Invoke(this, EventArgs.Empty);
    private async void Refresh_Click(object sender, RoutedEventArgs e) => await RefreshAsync();
    private async void Open_Click(object sender, RoutedEventArgs e) => await OpenSelectedAsync();
    private void Record_Changed(object sender, SelectionChangedEventArgs e) { if (!_rendering) UpdateCommands(); }
    private async void Records_PreviewKeyDown(object sender, KeyRoutedEventArgs e)
    {
        if (e.Handled || e.Key != VirtualKey.Enter || e.KeyStatus.WasKeyDown) return;
        foreach (var modifier in new[] { VirtualKey.Control, VirtualKey.Menu, VirtualKey.Shift })
            if (Microsoft.UI.Input.InputKeyboardSource.GetKeyStateForCurrentThread(modifier)
                .HasFlag(Windows.UI.Core.CoreVirtualKeyStates.Down)) return;
        e.Handled = true;
        await OpenSelectedAsync();
    }
    private async void Records_DoubleTapped(object sender, DoubleTappedRoutedEventArgs e)
    {
        var source = e.OriginalSource as DependencyObject;
        while (source is not null && !ReferenceEquals(source, RecentRecords) && source is not SelectorItem) source = VisualTreeHelper.GetParent(source);
        if (source is not SelectorItem item) return;
        RecentRecords.SelectedItem = item.Content;
        await OpenSelectedAsync();
    }
    private void ResourceColumns_Changed(object sender, SizeChangedEventArgs e) =>
        WorkspaceListLayout.ResourceColumns((Grid)sender, includeSize: false);
    private void RecentSearch_Changed(object sender, TextChangedEventArgs e)
    {
        if (_ready && !_rendering) Render();
    }
    internal void FocusSearch()
    {
        if (_disposed || !RecentSearch.IsEnabled || Visibility != Visibility.Visible) return;
        if (RecentSearch.Focus(FocusState.Keyboard)) RecentSearch.SelectAll();
    }

    private void Page_KeyDown(object sender, KeyRoutedEventArgs args)
    {
        if (args.Handled || _disposed) return;
        if (args.Key == VirtualKey.Escape)
        {
            args.Handled = true;
            if (RecentSearch.Text.Length > 0) RecentSearch.Text = "";
            else Close_Click(this, new());
        }
    }
    public void Dispose()
    {
        if (_disposed) return;
        _disposed = true; FloatingNotice.Detach(RecentError); _controller.Dispose(); _rows.Clear(); OpenResourceAsync = null;
    }
}
