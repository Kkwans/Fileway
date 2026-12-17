using Fileway.Core.Contracts;
using Fileway.App.Controls;
using Fileway.App.Controls.StorageTools;
using Microsoft.UI.Xaml;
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
        foreach (var item in _uploadItems.Values.ToArray()) TryRefreshCompletedUpload(item);
        ActiveFiles.Focus(FocusState.Keyboard);
        // Restoration returns display metadata, never a resource URL. Re-read the
        // original directory instead of deriving wire identity from that response.
        if (wasTrash && BrowserReady && _directory is { } directory) _ = LoadAsync(directory);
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
        if (!CanShowRemoteTools || _currentPane != MainPane.Browser || _directory is null) return;
        if (BrowserSearchPopup.IsOpen) FocusBrowserSearchInput();
        else
        {
            CloseSidebarOverlay();
            BrowserSearchPopup.IsOpen = true;
        }
    }

    private void BrowserSearch_Click(object sender, RoutedEventArgs args) => OpenBrowserSearch();
    private void BrowserSearch_Opened(object sender, object args) => DispatcherQueue.TryEnqueue(FocusBrowserSearchInput);
    private void BrowserSearch_Closed(object sender, object args)
    {
        ++_browserSearchComposition;
        _browserSearchComposing = false;
    }

    private void CloseBrowserSearch_Click(object sender, RoutedEventArgs args) => BrowserSearchPopup.IsOpen = false;
    private void BrowserSearchSurface_PreviewKeyDown(object sender, KeyRoutedEventArgs args)
    {
        if (args.Key != VirtualKey.Escape || _browserSearchComposing) return;
        args.Handled = true;
        BrowserSearchPopup.IsOpen = false;
    }

    private void FocusBrowserSearchInput()
    {
        if (_disposed || !BrowserSearchPopup.IsOpen) return;
        SearchBox.ApplyTemplate();
        if (SurfaceStyles.FindDescendant<TextBox>(SearchBox, "TextBox") is not { } input) return;
        if (!ReferenceEquals(_browserSearchInput, input))
        {
            _browserSearchInput = input;
            input.TextCompositionStarted += (_, _) => { ++_browserSearchComposition; _browserSearchComposing = true; };
            input.TextCompositionEnded += (_, _) =>
            {
                var composition = ++_browserSearchComposition;
                DispatcherQueue.TryEnqueue(() =>
                {
                    if (composition == _browserSearchComposition) _browserSearchComposing = false;
                });
            };
        }
        if (input.Focus(FocusState.Keyboard)) input.SelectAll();
    }

    private async void Search_QuerySubmitted(AutoSuggestBox sender, AutoSuggestBoxQuerySubmittedEventArgs args)
    {
        // Explicit submission starts NAS search; typing alone remains a local list filter.
        // AutoSuggestBox suppresses submission while the input method is composing text.
        if (string.IsNullOrWhiteSpace(args.QueryText) || _files is not IServerSearchService) return;
        BrowserSearchPopup.IsOpen = false;
        await ShowSearchAsync(args.QueryText);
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
                args.Handled = FocusSettingsSearch();
                return;
            }
            if (!CanShowRemoteTools) return;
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
