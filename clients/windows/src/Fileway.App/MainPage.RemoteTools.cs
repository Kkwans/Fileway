using Fileway.Core.Contracts;
using Fileway.App.Controls;
using Fileway.App.Controls.StorageTools;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Windows.System;

namespace Fileway.App;

public sealed partial class MainPage
{
    private StorageAnalysisControl? _storageAnalysisView;
    private TextBox? _browserSearchInput;
    private int _browserSearchComposition;
    private bool _browserSearchComposing;
    private (long Generation, Guid Session, AccountKey Account)? _browserSearchContext;
    private bool CanShowRemoteTools => !_disposed && !_connecting && _session is not null &&
        _browserDialog is null && _storageDialog is null && !CollectionsPanel.HasOpenDialog && !NasTasksPane.HasOpenDialog && !TrashPane.HasOpenDialog &&
        _currentPane != MainPane.Connection && _currentPane != MainPane.LocalServer;

    private void InitializeRemoteTools()
    {
        SearchPane.OpenResourceAsync = OpenCollectionResourceAsync;
        SearchPane.CloseRequested += (_, _) => ReturnFromRemoteTools();
        NasTasksPane.CloseRequested += (_, _) => ReturnFromRemoteTools();
        TrashPane.CloseRequested += (_, _) => ReturnFromRemoteTools();
        UpdateRemoteToolsContext();
    }

    private void ReturnFromRemoteTools()
    {
        if (_disposed) return;
        var wasTrash = TrashPane.Visibility == Visibility.Visible;
        HideCollections();
        var generation = _generation;
        foreach (var item in _uploadItems.Values.ToArray()) TryRefreshCompletedUpload(item);
        ActiveFiles.Focus(FocusState.Keyboard);
        // Restoration returns display metadata, never a resource URL. Re-read the
        // original directory instead of deriving wire identity from that response.
        if (wasTrash && _generation == generation && _session is { } session && _directory is { } directory)
            _ = RefreshOriginAsync(session, directory, generation);
    }

    private void UpdateRemoteToolsContext()
    {
        if (SearchPane is null || NasTasksPane is null || TrashPane is null) return;
        var session = !_disposed && !_connecting ? _session : null;
        SearchPane.SetContext(_files as IServerSearchService, _files, session, _directory ?? _root);
        NasTasksPane.SetContext(_files as IServerTaskService, Operations, session);
        TrashPane.SetContext(_files as ITrashService, Operations, session);
        if (_storageAnalysisView is { } storage)
        {
            if (session is not null && storage.HasSession(session)) storage.SetPermissions(session.Permissions);
            else RetireStorageAnalysis();
        }
        if (session is null && _currentPane is MainPane.Search or MainPane.Tasks or MainPane.Trash or MainPane.Storage)
            ShowPane(MainPane.Connection);
    }

    private void RetireStorageAnalysis()
    {
        _storageAnalysisView?.Dispose();
        _storageAnalysisView = null;
        if (StorageToolsHost is not null) { StorageToolsHost.Visibility = Visibility.Collapsed; StorageToolsHost.Content = null; }
    }

    private async Task ShowSearchAsync(string? query = null)
    {
        if (!CanShowRemoteTools || _files is not IServerSearchService || (_directory ?? _root) is null) return;
        // Re-focusing an active search must not retire its stream or original results.
        if (SearchPane.Visibility == Visibility.Visible && string.IsNullOrWhiteSpace(query))
        { SearchPane.FocusQuery(); return; }
        CloseSidebarOverlay(); UpdateRemoteToolsContext();
        ShowPane(MainPane.Search);
        if (string.IsNullOrWhiteSpace(query)) SearchPane.FocusQuery();
        else await SearchPane.SearchAsync(query, SearchScope.Recursive);
    }

    private async void ServerSearch_Click(object sender, RoutedEventArgs args) => await ShowSearchAsync();

    private void OpenBrowserSearch()
    {
        if (!CanShowRemoteTools || !BrowserReady || _currentPane != MainPane.Browser ||
            _session is not { } session || _directory?.Account != session.Account) return;
        _browserSearchContext = (_generation, session.Id, session.Account);
        if (BrowserSearchPopup.IsOpen) { UpdateBrowserSearch(); FocusBrowserSearchInput(); }
        else
        {
            CloseSidebarOverlay();
            BrowserSearchPopup.IsOpen = true;
        }
    }

    private void BrowserSearch_Click(object sender, RoutedEventArgs args) => OpenBrowserSearch();
    private void BrowserSearch_Opened(object sender, object args)
    {
        UpdateBrowserSearch();
        DispatcherQueue.TryEnqueue(() =>
        {
            Controls.PaneMotion.RevealFromTrigger(BrowserSearchSurface, 1f, 0f);
            FocusBrowserSearchInput();
        });
    }
    private void BrowserSearch_Closed(object sender, object args)
    {
        if (BrowserSearchPopup.IsOpen) return;
        _browserSearchContext = null;
        ++_browserSearchComposition;
        _browserSearchComposing = false;
    }

    private void CloseBrowserSearch_Click(object sender, RoutedEventArgs args)
    {
        BrowserSearchPopup.IsOpen = false;
        if (BrowserReady) BrowserSearchButton.Focus(FocusState.Keyboard);
    }
    private void BrowserSearchSurface_PreviewKeyDown(object sender, KeyRoutedEventArgs args)
    {
        if (args.Key != VirtualKey.Escape || _browserSearchComposing) return;
        args.Handled = true;
        CloseBrowserSearch_Click(sender, args);
    }

    private void FocusBrowserSearchInput()
    {
        if (_disposed || !BrowserSearchPopup.IsOpen) return;
        SearchBox.ApplyTemplate();
        if (SurfaceStyles.FindDescendant<TextBox>(SearchBox, "TextBox") is not { } input) return;
        if (!ReferenceEquals(_browserSearchInput, input))
        {
            _browserSearchInput = input;
            input.TextCompositionStarted += (_, _) =>
            {
                if (!BrowserSearchPopup.IsOpen || !ReferenceEquals(_browserSearchInput, input)) return;
                ++_browserSearchComposition;
                _browserSearchComposing = true;
                UpdateBrowserSearch();
            };
            input.TextCompositionEnded += (_, _) =>
            {
                if (!ReferenceEquals(_browserSearchInput, input)) return;
                var composition = ++_browserSearchComposition;
                DispatcherQueue.TryEnqueue(() =>
                {
                    if (_disposed || composition != _browserSearchComposition) return;
                    _browserSearchComposing = false;
                    UpdateBrowserSearch();
                });
            };
        }
        LabelNameFilterClear();
        if (input.Focus(FocusState.Keyboard)) input.SelectAll();
    }

    private void LabelNameFilterClear()
    {
        if (_browserSearchInput is not { } input ||
            SurfaceStyles.FindDescendant<Button>(input, "DeleteButton") is not { } clear) return;
        var label = BrowserText("清除名称筛选");
        AutomationProperties.SetName(clear, label);
        ToolTipService.SetToolTip(clear, label);
    }

    private bool SearchContextIsCurrent => BrowserReady && _currentPane == MainPane.Browser &&
        _session is { } session && _directory?.Account == session.Account &&
        _browserSearchContext == (_generation, session.Id, session.Account);

    private bool CanSearchSubfolders => BrowserSearchPopup.IsOpen && SearchContextIsCurrent &&
        !_browserSearchComposing && !LoadingRing.IsActive && CanShowRemoteTools &&
        _files is IServerSearchService && !string.IsNullOrWhiteSpace(SearchBox.Text);

    private void UpdateBrowserSearchLayout(double textScale)
    {
        // Accommodate long count strings and the localized recursive action
        // without changing either control's focus or replacing the live input.
        var width = Math.Min(560, Math.Round((_browserEnglish ? 452 : 408) * textScale));
        if (BrowserSearchSurface.Width != width) BrowserSearchSurface.Width = width;
        var stacked = textScale > (_browserEnglish ? 1.25 : 1.5);
        if (Grid.GetRow(SearchSubfoldersButton) == (stacked ? 1 : 0)) return;
        Grid.SetRow(SearchSubfoldersButton, stacked ? 1 : 0);
        Grid.SetColumn(SearchSubfoldersButton, stacked ? 0 : 1);
        Grid.SetColumnSpan(SearchSubfoldersButton, stacked ? 2 : 1);
    }

    private void UpdateBrowserSearch()
    {
        if (_disposed || !BrowserSearchPopup.IsOpen) return;
        // A command that arrived after a reload must not use a new directory or account.
        if (!SearchContextIsCurrent) { BrowserSearchPopup.IsOpen = false; return; }
        bool remote = _files is IServerSearchService;
        SearchSubfoldersButton.Visibility = remote ? Visibility.Visible : Visibility.Collapsed;
        SearchSubfoldersButton.IsEnabled = CanSearchSubfolders;
        AutomationProperties.SetName(SearchBox, BrowserText(remote
            ? "输入筛选当前列表，按 Enter 搜索当前目录及子目录" : "输入文件名筛选当前列表"));
        string count = $"{_rows.Count:N0} / {_items.Count:N0}";
        var scope = LoadingRing.IsActive || _loadStateTitle is not null ? "已加载" : "当前列表";
        BrowserSearchHint.Text = $"{BrowserText(scope)}  {count}";
    }

    private async void Search_QuerySubmitted(AutoSuggestBox sender, AutoSuggestBoxQuerySubmittedEventArgs args) =>
        await SubmitBrowserSearchAsync(args.QueryText);

    private async void SearchSubfolders_Click(object sender, RoutedEventArgs args) =>
        await SubmitBrowserSearchAsync(SearchBox.Text);

    private async Task SubmitBrowserSearchAsync(string query)
    {
        if (!CanSearchSubfolders || query != SearchBox.Text) return;
        // Keep the exact draft and dismiss before handing off: a delayed second event is inert.
        BrowserSearchPopup.IsOpen = false;
        await ShowSearchAsync(query);
    }

    private void StorageTools_Click(object sender, RoutedEventArgs args)
    {
        if (!CanShowRemoteTools || _storageAnalysis is null || _session is not { } session || (_directory ?? _root) is not { } directory) return;
        if (StorageToolsHost.Visibility == Visibility.Visible) return;
        CloseSidebarOverlay(); UpdateRemoteToolsContext();
        if (_storageAnalysisView is { } existing && existing.HasSession(session) && existing.HasDirectory(directory))
        {
            ShowPane(MainPane.Storage);
            return;
        }
        RetireStorageAnalysis();
        // A scope has one session and directory. Hide pauses reads; a new scope retires the old view.
        var view = new StorageAnalysisControl();
        view.CloseRequested += (_, _) => ReturnFromRemoteTools();
        view.Attach(_storageAnalysis, _storageAnalysis as IDuplicateAnalysisService);
        view.SetContext(directory, session);
        _storageAnalysisView = view;
        StorageToolsHost.Content = view;
        ShowPane(MainPane.Storage);
    }

    private async void NasTasks_Click(object sender, RoutedEventArgs args) => await ShowNasTasksAsync();

    private async Task ShowNasTasksAsync(ServerTaskRef? submittedTask = null)
    {
        if (!CanShowRemoteTools || _files is not IServerTaskService) return;
        CloseSidebarOverlay(); UpdateRemoteToolsContext();
        ShowPane(MainPane.Tasks);
        if (Notice.Title is TaskSubmissionUnknownTitle or WriteGateNoticeTitle) Notice.IsOpen = false;
        await NasTasksPane.RefreshAsync();
        if (_currentPane == MainPane.Tasks && submittedTask is { } task) NasTasksPane.SelectSubmittedTask(task);
    }

    private bool FocusSettingsSearch() =>
        _currentPane == MainPane.Settings && !_disposed && !_connecting &&
        _browserDialog is null && _storageDialog is null && SettingsPane.FocusSearch();

    private void AddSearchAccelerator(UIElement owner)
    {
        var accelerator = new KeyboardAccelerator { Key = VirtualKey.F, Modifiers = VirtualKeyModifiers.Control };
        accelerator.Invoked += async (_, args) =>
        {
            if (_currentPane == MainPane.Settings)
            {
                DismissApplicationMenu();
                args.Handled = FocusSettingsSearch();
                return;
            }
            if (_currentPane is MainPane.Recent or MainPane.Trash)
            {
                // Stay in the local filter even when opening a row or waiting for a dialog.
                args.Handled = true;
                if (IsSidebarModal || !CanShowRemoteTools) return;
                if (_currentPane == MainPane.Recent) RecentPane.FocusSearch();
                else TrashPane.FocusSearch();
                return;
            }
            if (IsSidebarModal || IsWorkspacePreviewOverlay || !CanShowRemoteTools) return;
            if (_currentPane == MainPane.Browser)
            {
                args.Handled = true;
                OpenBrowserSearch();
                return;
            }
            if (_files is not IServerSearchService) return;
            args.Handled = true;
            await ShowSearchAsync();
        };
        owner.KeyboardAccelerators.Add(accelerator);
    }

    private async void TrashPage_Click(object sender, RoutedEventArgs args)
    {
        if (!CanShowRemoteTools || _files is not ITrashService) return;
        CloseSidebarOverlay(); UpdateRemoteToolsContext();
        ShowPane(MainPane.Trash);
        await TrashPane.RefreshAsync();
    }
}
