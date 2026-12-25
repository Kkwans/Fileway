using Fileway.App.Controls;
using Fileway.App.MediaSurfaces;
using Fileway.App.Windowing;
using Fileway.Core.Contracts;
using Microsoft.UI.Windowing;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Imaging;
using System.Runtime.InteropServices.WindowsRuntime;
using Windows.Foundation;
using Windows.Graphics;
using Windows.System;
using Windows.UI.Text;
using Windows.UI.ViewManagement;

namespace Fileway.App.Views;

/// <summary>A browsing window owns page loads. The playback service owns any session it accepts.</summary>
public sealed partial class CinemaWindow : Window, IDisposable
{
    private readonly ConnectionSession _session;
    private readonly ICinemaService _service;
    private readonly IPlaybackService _player;
    private readonly FramelessWindowChrome _chrome;
    private readonly CancellationTokenSource _lifetime = new();
    private readonly Stack<Destination> _back = [];
    private readonly Stack<Destination> _next = [];
    private readonly CinemaPageCache _pageCache = new();
    private readonly DispatcherTimer _carousel = new() { Interval = TimeSpan.FromSeconds(10) };
    private readonly SemaphoreSlim _images = new(5);
    private readonly Microsoft.UI.Dispatching.DispatcherQueue _cinemaDispatcher;
    private readonly UISettings _ui = new();
    private readonly AccessibilitySettings _access = new();
    private readonly List<Action<double>> _measure = [];
    private Button? _homeNavigationButton;
    private readonly string _preferencesKey;
    private CinemaPreferences _preferences;
    private int? _previewPosterWidth;
    private bool _savingDisplay;
    private bool? _changedSource;
    private WindowBounds? _bounds;
    private int _navigationDirection;
    private CinemaScope _scope;
    private CinemaHome? _searchHome;
    private bool SearchIsAuthorized => !_closed && CinemaSearchCopy.CanSearch(_scope, _searchHome?.Scope);
    private CancellationTokenSource? _current;
    private Destination _page = new();
    private bool _ready, _closed, _starting, _hovered;
    private bool _rotationWindowActive;
    private sealed record Destination(CinemaCard? Card = null, CinemaLibrary? Library = null, string? Query = null,
        string? Row = null, string? Season = null, double Offset = 0,
        CinemaQuery? Filter = null, CinemaPerson? Person = null, CinemaCollectionRef? Collection = null,
        SearchKind Kind = SearchKind.Works, CatalogFacetLabels? FacetLabels = null)
    {
        internal bool RequiresSearch => Card is null && Row is null && Person is null && Collection is null &&
            (Kind != SearchKind.Works ? Query is not null : Filter is { } filter ? filter.Text is not null :
                Library is null && Query is not null);
    }

    internal CinemaWindow(ConnectionSession session, ICinemaService service, IPlaybackService player)
    {
        _session = session;
        _service = service;
        _player = player;
        _preferencesKey = UiPreferences.CinemaKey(session.Account);
        _preferences = UiPreferences.ReadCinema(_preferencesKey);
        if (session.Permissions.Download)
        {
            _indexUnreadable = !UiPreferences.TryGetOfflineCopies(_preferencesKey, out var copies);
            _copies.AddRange(copies);
        }
        _scope = new(session.Account, session.Id, session.Permissions.Admin && _preferences.Green ? CinemaSource.UGreen : CinemaSource.Fileway);
        InitializeComponent();
        _cinemaDispatcher = DispatcherQueue;
        Title = "栖卷影视";
        Root.Children.Remove(CaptionContent);
        Chrome.SetBrowserMenu(CaptionContent, [HistoryBar, SearchRegion, DisplaySettings]);
        _chrome = new FramelessWindowChrome(this, Chrome);
        AppWindow.SetIcon(Path.Combine(AppContext.BaseDirectory, "Assets", "AppIcon.ico"));
        var scale = NativeVideoWindow.GetDpiForWindow(WinRT.Interop.WindowNative.GetWindowHandle(this)) / 96d;
        var saved = _preferences.Bounds;
        var area = saved is { } rect
            ? DisplayArea.GetFromPoint(new PointInt32(rect.X + rect.Width / 2, rect.Y + rect.Height / 2), DisplayAreaFallback.Primary).WorkArea
            : DisplayArea.GetFromWindowId(AppWindow.Id, DisplayAreaFallback.Primary).WorkArea;
        int w = Math.Min(area.Width, saved?.Width ?? (int)(1280 * scale));
        int h = Math.Min(area.Height, saved?.Height ?? (int)(820 * scale));
        int x = Math.Clamp(saved?.X ?? area.X + (area.Width - w) / 2, area.X, area.X + area.Width - w);
        int y = Math.Clamp(saved?.Y ?? area.Y + (area.Height - h) / 2, area.Y, area.Y + area.Height - h);
        AppWindow.MoveAndResize(new RectInt32(x, y, w, h));
        _bounds = new(x, y, w, h);
        if (AppWindow.Presenter is OverlappedPresenter presenter && _preferences.Maximized) presenter.Maximize();
        Sources.Items.Add("栖卷影视库");
        if (session.Permissions.Admin) Sources.Items.Add("绿联影视库");
        Sources.SelectedIndex = _scope.Source == CinemaSource.UGreen ? 1 : 0;
        Sources.IsEnabled = Sources.Items.Count > 1;
        var searchKey = new KeyboardAccelerator { Key = VirtualKey.K, Modifiers = VirtualKeyModifiers.Control };
        searchKey.Invoked += (_, args) =>
        {
            if (!SearchIsAuthorized) return;
            Search.Focus(FocusState.Keyboard);
            args.Handled = true;
        };
        // The title bar already labels Ctrl K. Do not let WinUI attach a
        // generated shortcut tooltip to every empty area of the root grid.
        Root.KeyboardAcceleratorPlacementMode = KeyboardAcceleratorPlacementMode.Hidden;
        Root.KeyboardAccelerators.Add(searchKey);
        _chrome.ExitRequested += (_, _) => RequestClose();
        AppWindow.Closing += HandleClosing;
        AppWindow.Changed += OnWindowChanged;
        Activated += OnCinemaActivated;
        _ui.TextScaleFactorChanged += OnCinemaTextScaleChanged;
        PopupMaterials.Changed += RefreshScenePolicy;
        UiPreferences.CinemaNumbersChanged += OnCinemaNumbersChanged;
        Closed += (_, _) => Dispose();
        Root.Loaded += (_, _) =>
        {
            if (_ready || _closed) return;
            _ready = true;
            _ = RenderAsync();
        };
    }

    private bool _closePrompt;
    private bool _closeAuthorized;

    internal void CloseForAccountChange()
    {
        _closeAuthorized = true;
        Close();
    }

    private void HandleClosing(AppWindow sender, AppWindowClosingEventArgs args)
    {
        if (_closed || _closeAuthorized || _download == null) return;
        args.Cancel = true;
        RequestClose();
    }

    private async void RequestClose()
    {
        if (_closed || _closePrompt) return;
        if (_download == null) { Close(); return; }
        _closePrompt = true;
        try
        {
            var dialog = new ContentDialog
            {
                Title = "正在下载原画",
                Content = "关闭影视中心会取消未完成的下载。已经保存到本机的文件会保留。",
                PrimaryButtonText = "取消下载并关闭",
                CloseButtonText = "继续下载",
                DefaultButton = ContentDialogButton.Close,
                XamlRoot = Root.XamlRoot, RequestedTheme = ElementTheme.Dark,
            };
            if (await dialog.ShowAsync() == ContentDialogResult.Primary && !_closed)
            {
                _closeAuthorized = true;
                Close();
            }
        }
        catch (System.Runtime.InteropServices.COMException) { /* Another dialog already owns this window. */ }
        finally { _closePrompt = false; }
    }

    private void OnCinemaActivated(object sender, WindowActivatedEventArgs args) =>
        _rotationWindowActive = args.WindowActivationState != WindowActivationState.Deactivated;

    private void OnWindowChanged(AppWindow sender, AppWindowChangedEventArgs args)
    {
        if (_closed || sender.Presenter is not OverlappedPresenter presenter) return;
        if (presenter.State == OverlappedPresenterState.Restored && sender.Size.Width >= 800 && sender.Size.Height >= 600)
            _bounds = new(sender.Position.X, sender.Position.Y, sender.Size.Width, sender.Size.Height);
        if (presenter.State != OverlappedPresenterState.Minimized)
            _preferences = _preferences with { Bounds = _bounds, Maximized = presenter.State == OverlappedPresenterState.Maximized };
    }

    private void OnCinemaNumbersChanged(string key, bool numbers)
    {
        if (_closed || key != _preferencesKey || _preferences.Numbers == numbers) return;
        _preferences = _preferences with { Numbers = numbers };
        if (_page.Card != null && !_savingDisplay)
        {
            if (_refreshDetailEpisodeMode is { } refresh) refresh();
            else
            {
                _page = _page with { Offset = Scroll.VerticalOffset };
                _ = RenderAsync();
            }
        }
    }

    public void Dispose()
    {
        if (_closed) return;
        _closed = true;
        _unlistedManagedLibrary = null;
        _unlistedManagementReceipts.Clear();
        _retireDetailSeason?.Invoke();
        _retireDetailSeason = _refreshDetailEpisodeMode = null;
        _playbackNotice = null;
        FloatingNotice.Detach(Notice);
        AppWindow.Changed -= OnWindowChanged;
        Activated -= OnCinemaActivated;
        _ui.TextScaleFactorChanged -= OnCinemaTextScaleChanged;
        PopupMaterials.Changed -= RefreshScenePolicy;
        AppWindow.Closing -= HandleClosing;
        UiPreferences.CinemaNumbersChanged -= OnCinemaNumbersChanged;
        StopCarousel();
        _current?.Cancel();
        _current?.Dispose();
        _lifetime.Cancel();
        _lifetime.Dispose();
        // Persist placement only. The player or an open settings dialog may own newer values.
        UiPreferences.RememberCinemaWindow(_preferencesKey, _bounds, _preferences.Maximized, _changedSource);
        _chrome.Dispose();
        _measure.Clear();
        _pageCache.Clear();
        ClearArtworkCache();
        GC.SuppressFinalize(this);
    }

    private void WindowLayoutChanged(object sender, SizeChangedEventArgs args)
    {
        if (Rail is null || BrandColumn is null || SearchRegion is null) return;
        double width = args.NewSize.Width;
        Rail.Width = new GridLength(Math.Clamp(Math.Round(width * .148), 164, 232));
        BrandColumn.Width = new GridLength(Rail.Width.Value);
        SearchRegion.Width = Math.Clamp(Math.Min(width * .37, width - Rail.Width.Value - 408), 166, 560);
        UpdateSearchHint();
        MeasureCinemaContent();
    }

    private void OnCinemaTextScaleChanged(UISettings sender, object args) =>
        _cinemaDispatcher.TryEnqueue(() =>
        {
            if (_closed || !_ready) return;
            MeasureCinemaContent();
        });

    private void MeasureCinemaContent()
    {
        var width = ContentWidth;
        foreach (var measure in _measure) measure(width);
    }

    private void SearchTextChanged(AutoSuggestBox sender, AutoSuggestBoxTextChangedEventArgs args) => UpdateSearchHint();

    private void UpdateSearchHint()
    {
        if (SearchKey is null || SearchRegion is null || Search is null) return;
        SearchKey.Visibility = SearchIsAuthorized && SearchRegion.Width >= 288 && Search.Text.Length == 0
            ? Visibility.Visible : Visibility.Collapsed;
    }

    private double ContentWidth => Math.Max(320, Root.ActualWidth - Rail.Width.Value - 48);
    private double _restoringSceneOffset;
    private double SceneOffset => _restoringSceneOffset > 0 ? _restoringSceneOffset : Scroll.VerticalOffset;

    private void ScrollChanged(object sender, ScrollViewerViewChangedEventArgs args)
    {
        // A new scroll while the page is loading supersedes the saved position.
        if (Scroll.VerticalOffset > 0) _restoringSceneOffset = 0;
        UpdateSceneFade();
    }

    private void SceneResized(object sender, SizeChangedEventArgs args) => UpdateSceneFade();

    private void UpdateSceneFade()
    {
        if (!_ready || _closed) return;
        SceneFade.Opacity = Math.Clamp(SceneOffset / Math.Max(1, Scene.Height * .8), 0, 1);
        if (_detailScene) UpdateDetailShelf();
    }

    private void SourceChanged(object sender, SelectionChangedEventArgs args)
    {
        if (!_ready || _closed) return;
        _preferences = _preferences with { Green = _session.Permissions.Admin && Sources.SelectedIndex == 1 };
        if (_session.Permissions.Admin) _changedSource = _preferences.Green;
        var nextScope = new CinemaScope(_session.Account, _session.Id, _preferences.Green ? CinemaSource.UGreen : CinemaSource.Fileway);
        if (_scope != nextScope)
        {
            _scope = nextScope;
            SetSearchAuthorization(null);
        }
        _homeNavigationButton = null;
        _navigationDirection = 0;
        _back.Clear(); _next.Clear(); Navigation.Children.Clear(); Utilities.Children.Clear();
        _pageCache.Clear();
        ClearArtworkCache();
        UpdateSearchLabel(CinemaSearchCopy.Default);
        Search.Text = "";
        _page = new();
        _ = RenderAsync();
    }

    private void Go(Destination page, Button? catalogFocusAnchor = null)
    {
        if (_closed || !CanVisit(page)) return;
        RememberVisit(_back);
        _next.Clear();
        _navigationDirection = 1;
        _page = page;
        _ = RenderAsync(catalogFocusAnchor);
    }
    private bool CanVisit(Destination page) => !page.RequiresSearch || SearchIsAuthorized;

    private void RememberVisit(Stack<Destination> history)
    {
        if (CanVisit(_page)) history.Push(_page with { Offset = Scroll.VerticalOffset });
    }

    private void UpdateHistoryCommands()
    {
        Back.IsEnabled = _back.Any(CanVisit);
        Forward.IsEnabled = _next.Any(CanVisit);
    }

    private void Traverse(Stack<Destination> source, Stack<Destination> destination)
    {
        if (_closed) return;
        while (source.TryPop(out var target))
        {
            if (!CanVisit(target)) continue;
            RememberVisit(destination);
            _navigationDirection = ReferenceEquals(source, _back) ? -1 : 1;
            _page = target;
            _ = RenderAsync();
            return;
        }
        UpdateHistoryCommands();
    }
    private void Back_Click(object sender, RoutedEventArgs args) => Traverse(_back, _next);
    private void Forward_Click(object sender, RoutedEventArgs args) => Traverse(_next, _back);
    private void Refresh_Click(object sender, RoutedEventArgs args)
    {
        if (_page.Row == LibraryManagementRow && _managementOperationActive) return;
        _navigationDirection = 0;
        _ = RenderAsync(preserveCurrentWhileRefreshing: true);
    }
    private void SubmitSearch(AutoSuggestBox sender, AutoSuggestBoxQuerySubmittedEventArgs args)
    {
        if (SearchIsAuthorized && !string.IsNullOrWhiteSpace(args.QueryText)) Go(new(Query: args.QueryText.Trim()));
    }
    private void SearchClick(object sender, RoutedEventArgs args)
    {
        if (!SearchIsAuthorized) return;
        if (string.IsNullOrWhiteSpace(Search.Text)) Search.Focus(FocusState.Keyboard);
        else Go(new(Query: Search.Text.Trim()));
    }

    private static string CatalogRouteKey(Destination route)
    {
        var filter = route.Filter;
        return string.Join("|",
            route.Kind.ToString(),
            route.Library?.Id ?? "",
            route.Row ?? "",
            route.Query ?? "",
            route.Person?.Id ?? "",
            route.Collection?.Id ?? "",
            filter?.FavoritesOnly == true ? "fav" : "",
            filter?.StructureKind ?? "",
            filter?.Genre ?? "",
            filter?.Country ?? "",
            filter?.YearFrom?.ToString(System.Globalization.CultureInfo.InvariantCulture) ?? "",
            filter?.YearTo?.ToString(System.Globalization.CultureInfo.InvariantCulture) ?? "");
    }

    private bool HasWarmPageCache(Destination page)
    {
        if (page.Row == LibraryManagementRow || page.Row == DownloadsRow) return false;
        if (page.Card is not null) return _pageCache.TryGetDetail(_scope, page.Card.Ref, out _);
        if (page.RequiresSearch && !CanVisit(page)) return false;
        if (page.Library != null || page.Query != null || page.Row != null || page.Filter != null || page.Person != null || page.Collection != null)
            return page.Kind == SearchKind.Works && _pageCache.TryGetCatalog(_scope, CatalogRouteKey(page), out _);
        return _pageCache.TryGetHome(_scope, out _);
    }

    private async Task RenderAsync(Button? catalogFocusAnchor = null, bool preserveCurrentWhileRefreshing = false)
    {
        if (_closed) return;
        _retireDetailSeason?.Invoke();
        _retireDetailSeason = _refreshDetailEpisodeMode = null;
        _current?.Cancel(); _current?.Dispose();
        _current = CancellationTokenSource.CreateLinkedTokenSource(_lifetime.Token);
        var token = _current.Token;
        var page = _page;
        bool warmCache = HasWarmPageCache(page);
        if (preserveCurrentWhileRefreshing && warmCache)
            page = page with { Offset = Scroll.VerticalOffset };
        StopCarousel();
        SetSceneRoute((page with { Offset = 0 }) == new Destination(), page.Card is not null);
        Sections.Spacing = page.Card is null ? 18 : 15;
        _measure.Clear();
        Sections.Children.Clear();
        _playbackNotice = null;
        Notice.IsOpen = false;
        Busy.Visibility = warmCache ? Visibility.Collapsed : Visibility.Visible;
        Busy.IsActive = !warmCache;
        UpdateHistoryCommands();
        Search.Text = page.Query ?? "";
        foreach (var item in Navigation.Children.Concat(Utilities.Children).OfType<Button>())
            SelectNavigation(item, page);
        if (!warmCache || page.Offset <= 0)
            Scroll.ChangeView(null, 0, null, true);
        // Artwork can arrive before the season list has restored the scroll extent.
        // Keep the saved fade until the real scroll position is available.
        bool restoreScene = (_homeScene || _detailScene) && page.Offset > 0;
        _restoringSceneOffset = restoreScene ? page.Offset : 0;
        UpdateSceneFade();
        try
        {
            if (page.Row == LibraryManagementRow) await ShowLibraryManagementAsync(token);
            else if (page.Row == DownloadsRow && CanDownload) ShowDownloads();
            else if (page.Card is not null) await DetailAsync(page.Card, token);
            else if (page.RequiresSearch && !CanVisit(page)) ShowSearchRecovery();
            else if (page.Library != null || page.Query != null || page.Row != null || page.Filter != null || page.Person != null || page.Collection != null)
            {
                await ShowCatalogAsync(page, catalogFocusAnchor, token);
            }
            else await HomeAsync(token);
            if (token.IsCancellationRequested) return;
            if (page.Offset > 0 && !DispatcherQueue.TryEnqueue(() =>
            {
                if (token.IsCancellationRequested || restoreScene && _restoringSceneOffset <= 0) return;
                _restoringSceneOffset = 0;
                if (!Scroll.ChangeView(null, page.Offset, null, true)) UpdateSceneFade();
            }))
            {
                _restoringSceneOffset = 0;
                UpdateSceneFade();
            }
        }
        catch (Exception error)
        {
            if (token.IsCancellationRequested) return;
            _restoringSceneOffset = 0;
            UpdateSceneFade();
            StopCarousel();
            _measure.Clear();
            ApplyBackdrop(null);
            Sections.Children.Clear();
            if (page.RequiresSearch && !CanVisit(page)) ShowSearchRecovery();
            else ShowMessage("暂时无法读取影视内容", Explain(error), () => _ = RenderAsync());
        }
        finally
        {
            if (!token.IsCancellationRequested)
            {
                Busy.IsActive = false;
                Busy.Visibility = Visibility.Collapsed;
                var direction = _navigationDirection;
                _navigationDirection = 0;
                if (direction != 0) PaneMotion.RevealDirectional(Sections, direction);
            }
        }
    }

    private void ShowSearchRecovery()
    {
        var page = _page;
        var requested = _scope;
        void Recover()
        {
            if (_closed || !ReferenceEquals(page, _page) || _scope != requested || SearchIsAuthorized) return;
            // Replacement, not a new visit: keep the non-search Back/Forward entries.
            _page = new();
            _ = RenderAsync();
        }

        _measure.Clear();
        Sections.Children.Clear();
        ShowMessage("暂时无法搜索", "请返回首页核对当前影视来源的搜索权限。", Recover, "返回首页核对");
    }

    private async Task<T> ReadCatalogPageAsync<T>(Destination route, Func<Task<T>> read, CancellationToken token)
    {
        var requested = _scope;
        try
        {
            return await read();
        }
        catch (FilewayException error) when (route.RequiresSearch && CinemaSearchCopy.WithdrawsSearch(error))
        {
            if (ReferenceEquals(route, _page) && CinemaSearchCopy.StateIsCurrent(requested, _scope, _closed, token.IsCancellationRequested))
            {
                SetSearchAuthorization(null);
                UpdateSearchLabel(CinemaSearchCopy.Default);
            }
            throw;
        }
    }

    private static string Explain(Exception e) => e is FilewayException known ? known.Error.Message : "请检查连接后重试。";
    private void ShowMessage(string title, string body, Action? retry = null, string retryLabel = "重新加载")
    {
        var panel = new StackPanel { Spacing = 12, HorizontalAlignment = HorizontalAlignment.Center, Margin = new Thickness(0, 108, 0, 0) };
        panel.Children.Add(Label(title, 22, true));
        panel.Children.Add(Label(body, 14, muted: true, lines: 4));
        if (retry != null) panel.Children.Add(Command(retryLabel, retry));
        Sections.Children.Add(panel);
    }

    private void Warn(string message)
    {
        _playbackNotice = null;
        Notice.Severity = InfoBarSeverity.Warning;
        Notice.Title = message;
        FloatingNotice.Show(Notice);
    }

    private static string RowName(string id) => id switch
    {
        "continue" => "继续观看", "recently-added" => "最近添加", "recently-updated-series" => "最近更新剧集",
        "hero" => "精选推荐", "movies" => "电影", "series" => "电视剧", _ => "更多作品",
    };

    private static TextBlock Label(string value, double size = 14, bool strong = false, bool muted = false, int lines = 1) =>
        new() { Text = value, FontSize = size, FontWeight = strong ? Microsoft.UI.Text.FontWeights.SemiBold : Microsoft.UI.Text.FontWeights.Normal,
            TextWrapping = TextWrapping.Wrap, TextTrimming = TextTrimming.CharacterEllipsis, MaxLines = lines,
            VerticalAlignment = VerticalAlignment.Center, Opacity = muted ? .78 : 1 };

    private static Button Command(string text, Action action, string? icon = null, bool primary = false)
    {
        var content = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8 };
        if (icon != null) content.Children.Add(new LucideIcon { IconName = icon, Width = 17, Height = 17,
            VerticalAlignment = VerticalAlignment.Center, Margin = icon == "play" ? new Thickness(2, 0, 0, 0) : new Thickness(0) });
        content.Children.Add(Label(text, 14, primary));
        var button = new Button { Content = content, MinHeight = 38, Padding = new Thickness(12, 0, 14, 0),
            Style = (Style)Application.Current.Resources[primary ? "FwPrimaryButtonStyle" : "FwTextIconButtonStyle"] };
        if (primary && !new AccessibilitySettings().HighContrast)
        {
            button.Background = Accent;
            button.Foreground = new SolidColorBrush(Microsoft.UI.Colors.White);
        }
        button.Click += (_, _) => action();
        AutomationProperties.SetName(button, text);
        ToolTipService.SetToolTip(button, text);
        return button;
    }

    private void SetSearchAuthorization(CinemaHome? home)
    {
        _searchHome = home is { CanSearch: true } && home.Scope == _scope ? home : null;
        Search.IsEnabled = CinemaSearchSubmit.IsEnabled = SearchIsAuthorized;
        if (!SearchIsAuthorized)
        {
            // Drop only routes that would replay a search. Restoring top order
            // preserves scroll anchors and the user's neighboring non-search visits.
            CinemaSearchCopy.RemoveVisits(_back, static visit => visit.RequiresSearch);
            CinemaSearchCopy.RemoveVisits(_next, static visit => visit.RequiresSearch);
        }
        UpdateHistoryCommands();
        UpdateSearchHint();
    }

    private void UpdateSearchLabel(string label)
    {
        if (Search.PlaceholderText != label) Search.PlaceholderText = label;
        if (AutomationProperties.GetName(Search) != label) AutomationProperties.SetName(Search, label);
    }

    private void ShowNavigation(CinemaHome home)
    {
        _managementHome = home;
        // Keep the mounted Home button through a same-source response. Replacing
        // it would discard a keyboard focus even though its destination is unchanged.
        bool keepHome = _homeNavigationButton is { } mountedHome && Navigation.Children.Count > 0 &&
            ReferenceEquals(Navigation.Children[0], mountedHome);
        if (keepHome)
        {
            for (int i = Navigation.Children.Count - 1; i > 0; i--)
                Navigation.Children.RemoveAt(i);
        }
        else Navigation.Children.Clear();
        Utilities.Children.Clear();
        Button Add(string name, Destination? page, string icon, bool utility = false)
        {
            var button = Command(name, () =>
            {
                if (page != null) Go(page);
            });
            button.Style = (Style)Root.Resources["CinemaNavigationButtonStyle"];
            button.HorizontalAlignment = button.HorizontalContentAlignment = HorizontalAlignment.Stretch;
            button.Padding = new Thickness(16, 0, 6, 0);
            button.CornerRadius = new CornerRadius(7);
            button.MinHeight = button.Height = 37;
            button.Tag = page;
            var line = new Grid { ColumnSpacing = 12 };
            line.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(20) });
            line.ColumnDefinitions.Add(new ColumnDefinition());
            FrameworkElement glyph = icon switch
            {
                "home" => new SymbolIcon(Symbol.Home),
                "heart" => new FontIcon { Glyph = "\uEB51", FontSize = 17 },
                _ => new LucideIcon { IconName = icon, Width = 18, Height = 18 },
            };
            glyph.VerticalAlignment = VerticalAlignment.Center;
            line.Children.Add(glyph);
            var text = Label(name, 15);
            text.Margin = new Thickness(0, 0, 8, 0);
            Grid.SetColumn(text, 1);
            line.Children.Add(text);
            button.Content = line;
            SelectNavigation(button, _page);
            (utility ? Utilities : Navigation).Children.Add(button);
            return button;
        }
        if (_homeNavigationButton is { } homeButton && keepHome) SelectNavigation(homeButton, _page);
        else _homeNavigationButton = Add("首页", new(), "home");
        if (home.Rows.Any(x => x.Id == "continue"))
            Add("继续观看", new(Row: "continue"), "clock");
        CinemaDiscoveryCapabilities? searchCapabilities = null;
        if (_service is ICinemaDiscoveryService discovery)
        {
            var capabilities = discovery.GetDiscoveryCapabilities(home.Scope);
            searchCapabilities = capabilities;
            if (capabilities.Favorites) Add("我的收藏", new(Filter: new CinemaQuery(home.Scope, FavoritesOnly: true)), "heart");
            if (capabilities.StructureKind)
            {
                Add("全部电影", new(Filter: new CinemaQuery(home.Scope, StructureKind: "movie")), "film-strip");
                Add("全部电视剧", new(Filter: new CinemaQuery(home.Scope, StructureKind: "series")), "list-video");
            }
        }
        UpdateSearchLabel(CinemaSearchCopy.Label(_scope, home, searchCapabilities));
        if (CanDownload) Add("下载管理", new(Row: DownloadsRow), "download-simple", utility: true);
        if (CanManageLibraries) Add("媒体库管理", new(Row: LibraryManagementRow), "gear", utility: true);
        if (home.Libraries.Count > 0)
        {
            var group = Label("媒体库", 13, muted: true);
            group.Margin = new Thickness(14, 20, 0, 5);
            Navigation.Children.Add(group);
        }
        foreach (var library in home.Libraries)
        {
            var button = Add(library.Name, new(Library: library), "folder");
            Hint(button, $"打开媒体库「{library.Name}」");
        }
    }

    private void SelectNavigation(Button button, Destination page)
    {
        bool selected = button.Tag is Destination target && MatchesNavigation(target, page);
        bool contrast = _access.HighContrast;
        button.Background = selected && !contrast ? CinemaNavSelectedSurface : CinemaTransparent;
        button.BorderBrush = selected
            ? contrast ? new SolidColorBrush(_ui.UIElementColor(UIElementType.WindowText)) : CinemaNavSelectedStroke
            : CinemaTransparent;
        button.BorderThickness = selected ? new Thickness(contrast ? 2 : 1) : new Thickness(0);
        if (button.Content is Grid line && line.Children[1] is TextBlock label)
            ApplyNavigationLabel(label, selected, contrast);
        AutomationProperties.SetItemStatus(button, selected ? "当前位置" : "");
    }

    private static bool MatchesNavigation(Destination target, Destination page)
    {
        if (target == (page with { Offset = 0, FacetLabels = null })) return true;
        if (page.Card != null)
            return target.Library?.Id == page.Card.Ref.LibraryId;
        if (page.Kind != SearchKind.Works || page.Query != null || page.Row != null || page.Person != null || page.Collection != null)
            return false;
        if (target.Library is { } library)
            return page.Library is { } current && current.Id == library.Id && current.Scope == library.Scope &&
                (page.Filter == null || page.Filter.LibraryId == library.Id && page.Filter.Scope == library.Scope);
        return target.Filter != null && page.Filter != null && page.Library == null &&
            target == (page with { Offset = 0, Filter = WithoutFacets(page.Filter), FacetLabels = null });
    }

    private static void ApplyNavigationLabel(TextBlock label, bool selected, bool highContrast)
    {
        label.FontWeight = selected ? Microsoft.UI.Text.FontWeights.SemiBold : Microsoft.UI.Text.FontWeights.Normal;
        // Drop the previous ordinary brush so the current system theme can supply the text color.
        if (highContrast) label.ClearValue(TextBlock.ForegroundProperty);
        else label.Foreground = selected ? HeroTitleBrush : HeroSecondaryBrush;
    }

    private void RenderHomeContent(CinemaHome home, CancellationToken token)
    {
        var rows = home.Rows.ToList();
        var featured = rows.FirstOrDefault(r => r.Id == "hero")?.Page.Items ?? [];
        if (featured.Count == 0) featured = rows.SelectMany(r => r.Page.Items).Where(x => x.Backdrop != null).DistinctBy(x => x.Ref).Take(5).ToArray();
        if (featured.Count > 0 && !RowHidden("hero")) ShowFeatured(featured, token);
        foreach (var row in rows.Where(x => x.Id != "hero" && !RowHidden(x.Id)).OrderBy(x => RowOrder(x.Id)))
        {
            var data = row.Page;
            if (data.Items.Count == 0) continue;
            var library = _scope.Source == CinemaSource.UGreen ? home.Libraries.FirstOrDefault(l => l.Id == row.Id) : null;
            Sections.Children.Add(RailSection(library?.Name ?? RowName(row.Id), data.Items, row.Id == "continue",
                () => Go(library == null ? new(Row: row.Id) : new(Library: library)), token, homeRail: true));
        }
        if (Sections.Children.Count == 0) ShowHomeEmptyState(home, token);
    }

    private async Task HomeAsync(CancellationToken token)
    {
        var requested = _scope;
        if (_pageCache.TryGetHome(requested, out var cachedHome))
        {
            // Render the cached Home immediately with zero spinner, restore scroll,
            // and revalidate silently in the background.
            SetSearchAuthorization(cachedHome.Home);
            ShowNavigation(cachedHome.Home);
            if (requested.Source == CinemaSource.UGreen)
            {
                if (cachedHome.GreenShelves.Count > 0)
                {
                    var heroCandidates = cachedHome.GreenShelves.SelectMany(s => s.Items).Where(c => c.Backdrop != null).Take(5).ToArray();
                    if (heroCandidates.Length > 0 && !RowHidden("hero")) ShowFeatured(heroCandidates, token);
                    foreach (var shelf in cachedHome.GreenShelves)
                    {
                        Sections.Children.Add(shelf.Items.Count == 0
                            ? Label(shelf.Library.Name + " · 暂无作品", muted: true)
                            : RailSection(shelf.Library.Name, shelf.Items, false, () => Go(new(Library: shelf.Library)), token, homeRail: true));
                    }
                }
                else ShowHomeEmptyState(cachedHome.Home, token);
            }
            else
            {
                RenderHomeContent(cachedHome.Home, token);
            }
            _ = RevalidateHomeSilentlyAsync(requested, cachedHome, token);
            return;
        }
        // Until this Home response is confirmed, don't advertise its previous discovery modes.
        UpdateSearchLabel(CinemaSearchCopy.Default);
        CinemaHome home;
        try
        {
            home = await _service.GetHomeAsync(requested, token);
        }
        catch (FilewayException error) when (CinemaSearchCopy.WithdrawsSearch(error))
        {
            // A delayed failure from an old scope cannot revoke the current authorization.
            if (CinemaSearchCopy.StateIsCurrent(requested, _scope, _closed, token.IsCancellationRequested))
                SetSearchAuthorization(null);
            throw;
        }
        if (!CinemaSearchCopy.StateIsCurrent(requested, _scope, _closed, token.IsCancellationRequested)) return;
        if (home.Scope != requested)
        {
            SetSearchAuthorization(null);
            throw new FilewayException(new(ErrorCode.SourceChanged, "媒体来源已变化。"));
        }
        SetSearchAuthorization(home);
        ShowNavigation(home);
        if (_scope.Source == CinemaSource.UGreen)
        {
            var shelves = await GreenSectionsAsync(home, token);
            if (!token.IsCancellationRequested && CinemaSearchCopy.StateIsCurrent(requested, _scope, _closed, token.IsCancellationRequested))
                _pageCache.SetHome(requested, home, shelves);
            return;
        }
        var rows = home.Rows.ToList();
        var resolvedRows = new List<CinemaRow>(rows.Count);
        var featured = rows.FirstOrDefault(r => r.Id == "hero")?.Page.Items ?? [];
        if (featured.Count == 0) featured = rows.SelectMany(r => r.Page.Items).Where(x => x.Backdrop != null).DistinctBy(x => x.Ref).Take(5).ToArray();
        if (featured.Count > 0 && !RowHidden("hero")) ShowFeatured(featured, token);
        foreach (var row in rows.Where(x => x.Id != "hero" && !RowHidden(x.Id)).OrderBy(x => RowOrder(x.Id)))
        {
            var data = row.Page;
            if (row.State == "deferred")
            {
                try { data = await _service.GetRowAsync(_scope, row.Id, null, token); }
                catch (FilewayException) { if (!token.IsCancellationRequested) Sections.Children.Add(Command($"重试加载{RowName(row.Id)}", () => Go(new(Row: row.Id)))); continue; }
            }
            resolvedRows.Add(row with { State = "loaded", Page = data });
            token.ThrowIfCancellationRequested();
            if (data.Items.Count == 0) continue;
            var library = _scope.Source == CinemaSource.UGreen ? home.Libraries.FirstOrDefault(l => l.Id == row.Id) : null;
            Sections.Children.Add(RailSection(library?.Name ?? RowName(row.Id), data.Items, row.Id == "continue",
                () => Go(library == null ? new(Row: row.Id) : new(Library: library)), token, homeRail: true));
        }
        if (Sections.Children.Count == 0) ShowHomeEmptyState(home, token);
        if (!token.IsCancellationRequested)
        {
            var heroRow = rows.FirstOrDefault(r => r.Id == "hero");
            if (heroRow != null) resolvedRows.Insert(0, heroRow);
            _pageCache.SetHome(requested, home with { Rows = resolvedRows });
        }
    }

    private async Task RevalidateHomeSilentlyAsync(CinemaScope requested, CinemaPageCache.HomeSnapshot previous, CancellationToken token)
    {
        try
        {
            var fresh = await _service.GetHomeAsync(requested, token);
            if (!CinemaSearchCopy.StateIsCurrent(requested, _scope, _closed, token.IsCancellationRequested)) return;
            if (fresh.Scope != requested)
            {
                SetSearchAuthorization(null);
                return;
            }
            if (requested.Source == CinemaSource.UGreen)
            {
                var shelves = new List<CinemaPageCache.HomeLibraryShelf>();
                foreach (var lib in fresh.Libraries.Take(4))
                {
                    var items = await _service.BrowseAsync(lib, null, token);
                    if (!CinemaSearchCopy.StateIsCurrent(requested, _scope, _closed, token.IsCancellationRequested)) return;
                    shelves.Add(new(lib, items.Items));
                }
                var nextSnap = new CinemaPageCache.HomeSnapshot(fresh, shelves, DateTimeOffset.UtcNow);
                _pageCache.SetHome(requested, fresh, shelves);
                if (CinemaPageCache.AreHomeEquivalent(previous, nextSnap)) return;
                if (!token.IsCancellationRequested && _current?.Token == token && (_page with { Offset = 0 }) == new Destination())
                {
                    _page = _page with { Offset = Scroll.VerticalOffset };
                    _ = RenderAsync();
                }
                return;
            }
            var resolvedRows = new List<CinemaRow>(fresh.Rows.Count);
            foreach (var row in fresh.Rows)
            {
                if (row.Id != "hero" && row.State == "deferred" && !RowHidden(row.Id))
                {
                    try
                    {
                        var data = await _service.GetRowAsync(requested, row.Id, null, token);
                        resolvedRows.Add(row with { State = "loaded", Page = data });
                    }
                    catch (FilewayException) { resolvedRows.Add(row); }
                }
                else resolvedRows.Add(row);
            }
            if (!CinemaSearchCopy.StateIsCurrent(requested, _scope, _closed, token.IsCancellationRequested)) return;
            var freshHome = fresh with { Rows = resolvedRows };
            var freshSnap = new CinemaPageCache.HomeSnapshot(freshHome, [], DateTimeOffset.UtcNow);
            _pageCache.SetHome(requested, freshHome);
            if (CinemaPageCache.AreHomeEquivalent(previous, freshSnap)) return;
            if (!token.IsCancellationRequested && _current?.Token == token && (_page with { Offset = 0 }) == new Destination())
            {
                var offset = Scroll.VerticalOffset;
                SetSearchAuthorization(freshHome);
                ShowNavigation(freshHome);
                StopCarousel();
                _measure.Clear();
                Sections.Children.Clear();
                RenderHomeContent(freshHome, token);
                DispatcherQueue.TryEnqueue(() =>
                {
                    if (!token.IsCancellationRequested) Scroll.ChangeView(null, offset, null, true);
                });
            }
        }
        catch (FilewayException error) when (CinemaSearchCopy.WithdrawsSearch(error))
        {
            if (CinemaSearchCopy.StateIsCurrent(requested, _scope, _closed, token.IsCancellationRequested))
                SetSearchAuthorization(null);
        }
        catch (Exception)
        {
            // Keep cached Home intact on transient background failures.
        }
    }

    private void ShowHomeEmptyState(CinemaHome home, CancellationToken token)
    {
        bool IsCurrent() => CinemaSearchCopy.StateIsCurrent(home.Scope, _scope, _closed, token.IsCancellationRequested);

        void Refresh()
        {
            if (IsCurrent()) _ = RenderAsync();
        }

        void OpenManagement()
        {
            if (IsCurrent() && CanManageLibraries) Go(new(Row: LibraryManagementRow));
        }

        if (!IsCurrent()) return;
        if (home.Scope.Source == CinemaSource.UGreen)
        {
            if (home.State == "restricted")
                ShowMessage("没有可访问的绿联媒体库", "请在绿联云核对当前影视来源账号的媒体库授权。");
            else if (home.State == "no_libraries")
                ShowMessage("绿联影视来源暂无媒体库", "在绿联云添加媒体库后，再回到这里刷新。", Refresh);
            else
                ShowMessage("没有可访问的绿联媒体库", "请检查当前影视来源的配置与授权。", Refresh);
            return;
        }

        if (home.State == "restricted")
        {
            ShowMessage("暂无可浏览的作品", "当前账号没有足够的媒体库访问权限。");
            return;
        }

        if (home.Libraries.Count == 0)
        {
            if (home.State == "no_libraries" && CanManageLibraries)
                ShowMessage("还没有媒体库", "添加媒体库并关联影视目录后，扫描到的作品会显示在这里。", OpenManagement, "打开媒体库管理");
            else
                ShowMessage("没有可访问的媒体库", "请核对来源与账号授权，或请管理员添加媒体库。");
            return;
        }

        if (home.State == "scanning")
            ShowMessage("正在扫描影视目录", "扫描到的作品会显示在这里。稍后可刷新查看。", Refresh);
        else
            ShowMessage("还没有可浏览的影视", "可选择左侧媒体库查看，或刷新首页。", Refresh);
    }
}
