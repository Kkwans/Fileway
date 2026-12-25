using Fileway.App.Controls;
using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Automation.Peers;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using System.Globalization;

namespace Fileway.App.Views;

public sealed partial class CinemaWindow
{
    private enum SearchKind { Works, People, Collections }

    private async Task<IReadOnlyList<CinemaPageCache.HomeLibraryShelf>> GreenSectionsAsync(CinemaHome home, CancellationToken token)
    {
        if (home.Libraries.Count == 0)
        {
            ShowHomeEmptyState(home, token);
            return [];
        }
        // Keep the order in the source response. Each section completes and retries independently.
        var slots = home.Libraries.Take(4).Select(library => (library, slot: new ContentControl
        {
            HorizontalContentAlignment = HorizontalAlignment.Stretch,
            Content = Label($"正在读取 {library.Name}…", muted: true),
        })).ToArray();
        var shelves = new CinemaPageCache.HomeLibraryShelf?[slots.Length];
        foreach (var (_, slot) in slots) Sections.Children.Add(slot);
        bool showingHero = false;
        async Task FillAsync(int index, CinemaLibrary library, ContentControl slot)
        {
            try
            {
                var items = await _service.BrowseAsync(library, null, token);
                if (token.IsCancellationRequested) return;
                shelves[index] = new CinemaPageCache.HomeLibraryShelf(library, items.Items);
                if (!showingHero && !RowHidden("hero") && items.Items.Any(c => c.Backdrop != null))
                {
                    showingHero = true;
                    // Already-visible shelves keep their membership and scroll position.
                    ShowFeatured(items.Items.Where(c => c.Backdrop != null).Take(5).ToArray(), token);
                }
                slot.Content = items.Items.Count == 0
                    ? Label(library.Name + " · 暂无作品", muted: true)
                    : RailSection(library.Name, items.Items, false, () => Go(new(Library: library)), token, homeRail: true);
            }
            catch (Exception error)
            {
                if (token.IsCancellationRequested) return;
                var retry = new StackPanel { Spacing = 8 };
                retry.Children.Add(Label(Explain(error), muted: true));
                retry.Children.Add(Command("重新读取 " + library.Name, () =>
                {
                    slot.Content = Label("正在读取…");
                    _ = FillAsync(index, library, slot);
                }));
                slot.Content = retry;
            }
        }
        await Task.WhenAll(slots.Select((x, index) => FillAsync(index, x.library, x.slot)));
        return shelves.Where(s => s is not null).Cast<CinemaPageCache.HomeLibraryShelf>().ToArray();
    }

    private sealed record CatalogFacetLabels(CinemaFacet? Genre, CinemaFacet? Country);

    private static string? CatalogFacetLabel(string? id, CinemaFacet? display, string missing) =>
        id == null ? null : display?.Id == id ? display.Label : missing;

    private sealed record CatalogHeader(TextBlock Count, Button? FilterButton, bool HasFilters = false, bool HasSearchModes = false);

    private CatalogHeader BuildCatalogHeader(Destination route, CancellationToken token)
    {
        var filter = route.Filter;
        var title = route.Library?.Name ?? route.Person?.Name ?? route.Collection?.Name ??
            (route.Row != null ? RowName(route.Row) : route.Query != null ? $"搜索 · {route.Query}" :
                filter?.FavoritesOnly == true ? "我的收藏" : filter?.StructureKind switch { "movie" => "电影", "series" => "电视剧", _ => "全部作品" });
        var line = new Grid { ColumnSpacing = 12, MinHeight = 42 };
        line.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        line.ColumnDefinitions.Add(new ColumnDefinition());
        line.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var heading = Label(title, 28, true, lines: 2);
        heading.MaxWidth = 360;
        AutomationProperties.SetHeadingLevel(heading, AutomationHeadingLevel.Level1);
        ToolTipService.SetToolTip(heading, title);
        line.Children.Add(heading);
        var count = Label("", 13, muted: true);
        count.Visibility = Visibility.Collapsed;
        Grid.SetColumn(count, 1);
        line.Children.Add(count);
        var header = new StackPanel { Spacing = 8 };
        header.Children.Add(line);
        Sections.Children.Add(header);
        if (_service is not ICinemaDiscoveryService discovery || _scope.Source != CinemaSource.Fileway ||
            route.Row != null || route.Person != null || route.Collection != null)
            return new(count, null);
        var caps = discovery.GetDiscoveryCapabilities(_scope);
        bool searchModes = route.Query != null && (caps.People || caps.Collections);
        if (route.Query != null)
        {
            var tabs = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8 };
            void Tab(SearchKind mode, string name)
            {
                bool selected = mode == route.Kind;
                var option = Command(name, () =>
                {
                    if (selected || _closed || token.IsCancellationRequested || !ReferenceEquals(route, _page)) return;
                    Go(route with { Kind = mode, Offset = 0 });
                }, primary: selected);
                if (selected) AutomationProperties.SetItemStatus(option, "当前搜索类型");
                tabs.Children.Add(option);
            }
            Tab(SearchKind.Works, "作品");
            if (caps.People) Tab(SearchKind.People, "人物");
            if (caps.Collections) Tab(SearchKind.Collections, "合集");
            header.Children.Add(tabs);
        }
        if (route.Kind != SearchKind.Works) return new(count, null, HasSearchModes: searchModes);
        Button? facetButton = null;
        if (caps.Year || caps.Facets)
        {
            facetButton = CatalogAction("筛选");
            facetButton.Click += (_, _) => _ = EditFiltersAsync(discovery, route, facetButton, token);
            Grid.SetColumn(facetButton, 2);
            line.Children.Add(facetButton);
        }
        if (filter != null && (filter.Genre != null || filter.Country != null || filter.YearFrom.HasValue || filter.YearTo.HasValue))
        {
            var year = filter.YearFrom == filter.YearTo ? filter.YearFrom?.ToString(CultureInfo.CurrentCulture) :
                string.Join("–", new[] { filter.YearFrom, filter.YearTo }.OfType<int>());
            var active = string.Join(" · ", new[]
            {
                CatalogFacetLabel(filter.Genre, route.FacetLabels?.Genre, "已保留的类型"),
                CatalogFacetLabel(filter.Country, route.FacetLabels?.Country, "已保留的地区"),
                year,
            }.Where(t => !string.IsNullOrWhiteSpace(t)));
            var remove = CatalogAction("清除筛选");
            remove.Click += (_, _) =>
            {
                var next = route with { Offset = 0, Filter = WithoutFacets(filter), FacetLabels = null };
                GoCatalogFilter(next, remove, remove.FocusState == FocusState.Keyboard, token);
            };
            var status = new Grid { ColumnSpacing = 8 };
            status.ColumnDefinitions.Add(new ColumnDefinition());
            status.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            var summary = Label("已筛选 · " + active, 13, muted: true, lines: 2);
            ToolTipService.SetToolTip(summary, summary.Text);
            status.Children.Add(summary);
            Hint(remove, "清除筛选");
            Grid.SetColumn(remove, 1);
            status.Children.Add(remove);
            header.Children.Add(status);
            return new(count, facetButton, HasFilters: true, HasSearchModes: searchModes);
        }
        return new(count, facetButton, HasSearchModes: searchModes);
    }

    private static CinemaQuery WithoutFacets(CinemaQuery filter) =>
        filter with { Genre = null, Country = null, YearFrom = null, YearTo = null };

    private Button CatalogAction(string text, Action? action = null)
    {
        var button = Command(text, action ?? (() => { }));
        button.Style = (Style)Root.Resources["CinemaDetailActionButtonStyle"];
        button.MinHeight = 34;
        return button;
    }

    private bool _filterOpen;
    private async Task EditFiltersAsync(ICinemaDiscoveryService discovery, Destination route, Button opener, CancellationToken token)
    {
        if (_filterOpen || token.IsCancellationRequested || !CanVisit(route)) return;
        _filterOpen = true;
        bool applied = false;
        var returnFocus = opener.FocusState == FocusState.Pointer ? FocusState.Pointer : FocusState.Keyboard;
        try
        {
            var original = route.Filter ?? new CinemaQuery(_scope, route.Library?.Id, route.Query);
            var caps = discovery.GetDiscoveryCapabilities(original.Scope);
            var fields = new StackPanel { Spacing = 12 };
            var description = Label("仅筛选当前浏览范围。", 13, muted: true, lines: 2);
            description.Margin = new Thickness(0, 0, 0, 5);
            fields.Children.Add(description);
            var genres = new List<CinemaFacet>();
            var countries = new List<CinemaFacet>();
            if (caps.Facets)
            {
                var seen = new HashSet<string>(StringComparer.Ordinal);
                string? cursor = null;
                do
                {
                    var page = await ReadCatalogFacetsAsync(discovery, route, original, cursor, token);
                    if (token.IsCancellationRequested || !ReferenceEquals(route, _page) || !CanVisit(route)) return;
                    genres.AddRange(page.Genres);
                    countries.AddRange(page.Countries);
                    cursor = page.NextCursor;
                } while (cursor != null && seen.Count < 32 && seen.Add(cursor));
            }

            Grid Field(string title, Control input)
            {
                var row = new Grid { ColumnSpacing = 12 };
                row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(56) });
                row.ColumnDefinitions.Add(new ColumnDefinition());
                var label = Label(title, lines: 2);
                AutomationProperties.SetAccessibilityView(label, AccessibilityView.Raw);
                row.Children.Add(label);
                AutomationProperties.SetName(input, title);
                input.HorizontalAlignment = HorizontalAlignment.Stretch;
                Grid.SetColumn(input, 1);
                row.Children.Add(input);
                fields.Children.Add(row);
                return row;
            }

            ComboBox? Facet(string title, List<CinemaFacet> values, string? initial, CinemaFacet? previous)
            {
                if (initial == null && values.Count == 0) return null;
                // Use the same native popup and whole-row selection as the season picker.
                var choice = (ComboBox)((DataTemplate)Root.Resources["CinemaDetailSeasonChooser"]).LoadContent();
                choice.ClearValue(FrameworkElement.MinWidthProperty);
                choice.ClearValue(FrameworkElement.MaxWidthProperty);
                choice.Items.Add(new ComboBoxItem { Content = "全部" });
                choice.SelectedIndex = 0;
                void Add(CinemaFacet value)
                {
                    var item = new ComboBoxItem { Content = value.Label, Tag = value };
                    ToolTipService.SetToolTip(item, value.Label);
                    choice.Items.Add(item);
                    if (value.Id == initial) choice.SelectedItem = item;
                }
                foreach (var value in values.DistinctBy(x => x.Id)) Add(value);
                if (initial != null && choice.SelectedIndex == 0)
                    Add(new CinemaFacet(initial, CatalogFacetLabel(initial, previous, "当前已选 · 暂无名称")!));
                Field(title, choice);
                return choice;
            }

            var unsupported = new List<string>(3);
            if (!caps.Genre && original.Genre != null) unsupported.Add("类型");
            if (!caps.Country && original.Country != null) unsupported.Add("地区");
            if (!caps.Year && (original.YearFrom.HasValue || original.YearTo.HasValue)) unsupported.Add("年份");
            if (unsupported.Count > 0)
                fields.Children.Add(Label($"当前来源不再支持{string.Join("、", unsupported)}筛选。应用后会移除这些条件。",
                    13, muted: true, lines: 3));
            var genre = caps.Genre ? Facet("类型", genres, original.Genre, route.FacetLabels?.Genre) : null;
            var country = caps.Country ? Facet("地区", countries, original.Country, route.FacetLabels?.Country) : null;
            var year = (TextBox)((DataTemplate)Root.Resources["CinemaCatalogYearInput"]).LoadContent();
            string initialYear = (original.YearFrom ?? original.YearTo)?.ToString(CultureInfo.InvariantCulture) ?? "";
            year.Text = initialYear;
            const string yearError = "请输入 1800 到 2199 之间的四位年份，或留空。";
            var validation = Label(yearError, 12, lines: 3);
            validation.Visibility = Visibility.Collapsed;
            AutomationProperties.SetLiveSetting(validation, AutomationLiveSetting.Polite);
            if (!_access.HighContrast) validation.Foreground = new SolidColorBrush(Windows.UI.Color.FromArgb(255, 251, 183, 170));
            if (caps.Year)
            {
                var row = Field("年份", year);
                row.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
                row.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
                validation.Margin = new Thickness(0, 5, 0, 0);
                Grid.SetColumn(validation, 1);
                Grid.SetRow(validation, 1);
                row.Children.Add(validation);
            }
            if (genre == null && country == null && !caps.Year && unsupported.Count == 0)
            {
                Warn("当前目录没有可用的筛选条件。");
                return;
            }

            var dialog = (ContentDialog)((DataTemplate)Root.Resources["CinemaDetailSourceDialog"]).LoadContent();
            dialog.XamlRoot = Root.XamlRoot;
            dialog.Title = "筛选影视";
            dialog.Content = new ScrollViewer
            {
                Content = fields, Width = Math.Clamp(Root.ActualWidth - 96, 200, 320),
                MaxHeight = DialogOrdering.ContentMaxHeight(Root, 420),
                HorizontalScrollMode = ScrollMode.Disabled, HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled,
                VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
            };
            dialog.PrimaryButtonText = "应用";
            dialog.SecondaryButtonText = "重置";
            dialog.CloseButtonText = "取消";
            dialog.DefaultButton = ContentDialogButton.None;
            bool ValidYear() => !caps.Year || year.Text.Length == 0 ||
                year.Text.Length == 4 && int.TryParse(year.Text, NumberStyles.None, CultureInfo.InvariantCulture, out var n) && n is >= 1800 and <= 2199;
            void UpdateYear()
            {
                bool valid = ValidYear();
                dialog.IsPrimaryButtonEnabled = valid;
                AutomationProperties.SetHelpText(year, valid ? "" : yearError);
                var visibility = valid ? Visibility.Collapsed : Visibility.Visible;
                if (validation.Visibility == visibility) return;
                validation.Visibility = visibility;
                if (!valid && validation.IsLoaded && FrameworkElementAutomationPeer.CreatePeerForElement(validation) is { } peer)
                    peer.RaiseAutomationEvent(AutomationEvents.LiveRegionChanged);
            }
            year.TextChanged += (_, _) => UpdateYear();
            UpdateYear();

            bool reset = false;
            dialog.SecondaryButtonClick += (_, args) =>
            {
                args.Cancel = true;
                reset = true;
                if (genre != null) genre.SelectedIndex = 0;
                if (country != null) country.SelectedIndex = 0;
                year.Text = "";
                UpdateYear();
            };
            bool keyboardApply = false;
            dialog.PrimaryButtonClick += (_, args) =>
            {
                args.Cancel = !ValidYear();
                // Sample the native confirm button before WinUI closes the popup and
                // restores the opener. Its modality can differ from how we opened.
                keyboardApply = !args.Cancel &&
                    FocusManager.GetFocusedElement(dialog.XamlRoot) is Button
                        { Name: "PrimaryButton", FocusState: FocusState.Keyboard };
            };
            // Native controls release their ContentDialog slot in Closed, after the dismissing transition.
            var closed = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
            dialog.Closed += (_, _) => closed.TrySetResult();
            var result = await dialog.ShowAsync().AsTask(token);
            await closed.Task.WaitAsync(token);
            if (result != ContentDialogResult.Primary || token.IsCancellationRequested || !ValidYear()) return;

            static CinemaFacet? Selected(ComboBox? control) => (control?.SelectedItem as ComboBoxItem)?.Tag as CinemaFacet;
            var selectedGenre = Selected(genre);
            var selectedCountry = Selected(country);
            int? selectedYear = caps.Year && int.TryParse(year.Text, NumberStyles.None, CultureInfo.InvariantCulture, out int y) ? y : null;
            bool preserveYear = !reset && caps.Year && year.Text == initialYear;
            var query = original with
            {
                Genre = caps.Genre ? selectedGenre?.Id : null,
                Country = caps.Country ? selectedCountry?.Id : null,
                YearFrom = preserveYear ? original.YearFrom : selectedYear,
                YearTo = preserveYear ? original.YearTo : selectedYear,
            };
            var labels = new CatalogFacetLabels(selectedGenre, selectedCountry);
            applied = true;
            GoCatalogFilter(route with { Filter = query, FacetLabels = labels, Offset = 0 },
                opener, keyboardApply, token);
        }
        catch (Exception error)
        {
            HandleCatalogFacetsFailure(route, error, token);
        }
        finally
        {
            _filterOpen = false;
            if (!applied && !token.IsCancellationRequested && !_closed && opener.IsLoaded)
                opener.Focus(returnFocus);
        }
    }

    private Task<CinemaFacets> ReadCatalogFacetsAsync(ICinemaDiscoveryService discovery, Destination route,
        CinemaQuery filter, string? cursor, CancellationToken token) => ReadCatalogPageAsync(route,
            () => discovery.GetFacetsAsync(WithoutFacets(filter), cursor, token), token);

    private void HandleCatalogFacetsFailure(Destination route, Exception error, CancellationToken token)
    {
        if (token.IsCancellationRequested || !ReferenceEquals(route, _page)) return;
        if (route.RequiresSearch && !CanVisit(route)) ShowSearchRecovery();
        else Warn(Explain(error));
    }

    private void GoCatalogFilter(Destination next, Button origin, bool keyboard, CancellationToken token)
    {
        if (_closed || token.IsCancellationRequested || next.Filter?.Scope != _scope) return;
        Button? anchor = null;
        // Detaching the current header would discard its focus. Park on the existing
        // title-bar refresh temporarily, only when this command still owns focus.
        var currentFocus = FocusManager.GetFocusedElement(Root.XamlRoot);
        if (keyboard && (ReferenceEquals(currentFocus, origin) || currentFocus == null) &&
            CatalogRefresh.Focus(FocusState.Keyboard))
            anchor = CatalogRefresh;
        Go(next, anchor);
    }

    private Task<CinemaPage<CinemaCard>> CatalogPageAsync(Destination route, string? cursor, CancellationToken token)
    {
        if (_service is ICinemaDiscoveryService discovery)
        {
            if (route.Person != null) return discovery.GetPersonWorksAsync(route.Person, cursor, token);
            if (route.Collection != null) return discovery.GetCollectionWorksAsync(route.Collection, cursor, token);
            if (route.Filter != null) return discovery.QueryAsync(route.Filter, cursor, token);
        }
        if (route.Library != null) return _service.BrowseAsync(route.Library, cursor, token);
        return route.Row is { } row ? _service.GetRowAsync(_scope, row, cursor, token) :
            SearchWorksAsync(route.Query!, cursor, token);
    }

    private async Task<CinemaPage<CinemaCard>> SearchWorksAsync(string query, string? cursor, CancellationToken token)
    {
        if (_searchHome is not { } home || !SearchIsAuthorized)
            throw new FilewayException(new(ErrorCode.PermissionDenied, "请返回首页核对搜索权限。"));
        var page = await _service.SearchAsync(home.Scope, query, cursor, token);
        token.ThrowIfCancellationRequested();
        if (home.Scope.Source != CinemaSource.UGreen) return page;

        // Search spans all libraries on this connection. Never present a result
        // under an old connection or outside the visible library list.
        if (!ReferenceEquals(home, _searchHome) || home.Libraries.Count == 0 ||
            page.Items.Any(card => card.Ref.Scope != home.Scope ||
                card.Ref.ConnectionRevision != home.Libraries[0].ConnectionRevision))
            throw new FilewayException(new(ErrorCode.SourceChanged, "绿联媒体库已变化，请返回首页刷新。"));
        var visible = page.Items.Where(card => home.Libraries.Any(library => library.Scope == home.Scope &&
            library.Id == card.Ref.LibraryId && library.ConnectionRevision == card.Ref.ConnectionRevision)).ToArray();
        return new(visible, page.NextCursor);
    }

    private Button SubjectResult(string name, string? roles, FrameworkElement icon, Action open)
    {
        var row = new Grid { ColumnSpacing = 12 };
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        row.ColumnDefinitions.Add(new ColumnDefinition());
        row.Children.Add(icon);
        var text = new StackPanel { Spacing = 3, VerticalAlignment = VerticalAlignment.Center };
        Grid.SetColumn(text, 1);
        row.Children.Add(text);
        var title = Label(name, 15, true);
        HintTruncatedText(title);
        text.Children.Add(title);
        var result = new Button
        {
            Style = (Style)Root.Resources["CinemaEpisodeArtworkButtonStyle"],
            Content = row, Padding = new Thickness(6), Background = CinemaTransparent, BorderThickness = new Thickness(0),
            HorizontalContentAlignment = HorizontalAlignment.Stretch, HorizontalAlignment = HorizontalAlignment.Stretch,
            CornerRadius = new CornerRadius(9),
        };
        AutomationProperties.SetName(result, name);
        if (!string.IsNullOrWhiteSpace(roles))
        {
            var subtitle = Label(roles, 13, muted: true);
            HintTruncatedText(subtitle);
            text.Children.Add(subtitle);
            AutomationProperties.SetHelpText(result, roles);
        }
        result.Click += (_, _) => open();
        return result;
    }

    private async Task AppendSubjectsAsync(Destination route, CancellationToken token)
    {
        if (_service is not ICinemaDiscoveryService discovery || route.Query == null || !CanVisit(route)) return;
        var scope = _scope;
        var more = new Button { Content = "加载更多" };
        AutomationProperties.SetName(more, "加载更多");
        AutomationProperties.SetAutomationId(more, "CinemaSubjectLoadMore");
        StackPanel? emptyState = null;
        bool hasResults = false, loading = false;
        string? currentCursor = null;

        bool OwnsPage(string? requestedCursor) =>
            !_closed && !token.IsCancellationRequested && ReferenceEquals(route, _page) && scope == _scope &&
            (requestedCursor == null || Sections.Children.IndexOf(more) >= 0);

        bool MayShowPage(string? requestedCursor)
        {
            token.ThrowIfCancellationRequested();
            if (!OwnsPage(requestedCursor)) return false;
            if (CanVisit(route)) return true;
            if (route.RequiresSearch) ShowSearchRecovery();
            return false;
        }

        void PlaceAboveFooter(UIElement element)
        {
            int index = Sections.Children.IndexOf(more);
            if (index >= 0) Sections.Children.Insert(index, element);
            else Sections.Children.Add(element);
        }

        more.Click += (_, _) =>
        {
            if (currentCursor is { } next) _ = LoadPageAsync(next);
        };
        await LoadPageAsync(null);

        async Task LoadPageAsync(string? requestedCursor)
        {
            if (loading || !OwnsPage(requestedCursor) || !CanVisit(route)) return;
            loading = true;
            if (requestedCursor != null)
            {
                // Keep the button enabled so loading and retry do not clear keyboard focus.
                more.Content = "正在加载…";
                AutomationProperties.SetItemStatus(more, "正在加载");
            }
            try
            {
                string? next;
                var list = new StackPanel { Spacing = 8 };
                if (route.Kind == SearchKind.People)
                {
                    var people = await ReadCatalogPageAsync(route,
                        () => discovery.SearchPeopleAsync(scope, route.Query, route.Library?.Id, requestedCursor, token), token);
                    if (!MayShowPage(requestedCursor)) return;
                    foreach (var person in people.Items)
                    {
                        var portrait = PersonPortrait(person.Name, person.Portrait, token);
                        portrait.Width = 44;
                        portrait.Height = 66;
                        list.Children.Add(SubjectResult(person.Name, string.Join(" / ", person.Roles.Take(3)), portrait,
                            () => Go(new(Person: person))));
                    }
                    next = people.NextCursor;
                }
                else
                {
                    var groups = await ReadCatalogPageAsync(route,
                        () => discovery.SearchCollectionsAsync(scope, route.Query, route.Library?.Id, requestedCursor, token), token);
                    if (!MayShowPage(requestedCursor)) return;
                    foreach (var group in groups.Items)
                    {
                        var item = SubjectResult(group.Name, null, new LucideIcon { IconName = "film-strip", Width = 22, Height = 22 },
                            () => Go(new(Collection: group)));
                        list.Children.Add(item);
                        if (group.Preview.Count != 0) list.Children.Add(RailSection("作品预览", group.Preview, false, () => Go(new(Collection: group)), token));
                    }
                    next = groups.NextCursor;
                }
                hasResults |= list.Children.Count != 0;
                if (hasResults)
                {
                    if (emptyState != null) emptyState.Visibility = Visibility.Collapsed;
                    if (list.Children.Count != 0) PlaceAboveFooter(list);
                }
                else
                {
                    // A visibility-filtered or budget-limited page can be empty but still
                    // return a cursor. Reuse one notice until results arrive or search ends.
                    if (emptyState == null)
                    {
                        emptyState = new StackPanel { Spacing = 10, Margin = new Thickness(0, 24, 0, 0) };
                        PlaceAboveFooter(emptyState);
                    }
                    emptyState.Children.Clear();
                    var heading = Label(next != null ? "暂未加载到匹配项" : "未找到匹配项", 19, true, lines: 2);
                    AutomationProperties.SetHeadingLevel(heading, AutomationHeadingLevel.Level2);
                    emptyState.Children.Add(heading);
                    emptyState.Children.Add(Label(next != null ? "可继续加载下一页。" : "请尝试其他名称，或切换搜索类型。",
                        muted: true, lines: 4));
                }
                currentCursor = next;
                if (currentCursor == null && requestedCursor != null && more.FocusState == FocusState.Keyboard &&
                    ReferenceEquals(FocusManager.GetFocusedElement(Root.XamlRoot), more))
                {
                    // Relocate only the vanishing keyboard footer, never a dialog or a newer selection.
                    Control target = list.Children.OfType<Button>().FirstOrDefault() ?? (Control)Search;
                    target.Focus(FocusState.Keyboard);
                }
                if (currentCursor == null && requestedCursor != null)
                    Sections.Children.Remove(more);
                else if (currentCursor != null && requestedCursor == null)
                    Sections.Children.Add(more);
            }
            catch (Exception error) when (requestedCursor != null)
            {
                if (!OwnsPage(requestedCursor)) return;
                if (route.RequiresSearch && !CanVisit(route)) ShowSearchRecovery();
                else Warn(Explain(error));
            }
            finally
            {
                loading = false;
                if (requestedCursor != null && OwnsPage(requestedCursor))
                {
                    more.Content = "加载更多";
                    AutomationProperties.SetItemStatus(more, "");
                }
            }
        }
    }

    private void AddRelationships(CinemaCard card, Panel actions, CancellationToken token, bool hero = false)
    {
        if (_service is not ICinemaDiscoveryService discovery || _scope.Source != CinemaSource.Fileway) return;
        if (discovery.GetFavorite(card) is { } current)
        {
            var favorite = hero ? HeroButton("heart", "收藏作品")
                : new Button { Style = (Style)Application.Current.Resources["FwIconButtonStyle"] };
            var normal = favorite.Background;
            void Update()
            {
                favorite.Content = new FontIcon { Glyph = current.Favorite ? "\uEB52" : "\uEB51", FontSize = 18 };
                favorite.Background = current.Favorite && !_access.HighContrast
                    ? new SolidColorBrush(Windows.UI.Color.FromArgb(112, 23, 103, 232)) : normal;
                Hint(favorite, current.Favorite ? "取消收藏作品" : "收藏作品");
            }
            Update();
            favorite.Click += async (_, _) =>
            {
                if (!favorite.IsEnabled || token.IsCancellationRequested) return;
                favorite.IsEnabled = false;
                try
                {
                    current = await discovery.SetFavoriteAsync(current, !current.Favorite, token);
                    if (!token.IsCancellationRequested) { Update(); favorite.IsEnabled = true; }
                }
                catch (Exception error)
                {
                    if (token.IsCancellationRequested) return;
                    Warn(Explain(error));
                    try
                    {
                        current = await discovery.GetFavoriteAsync(card.Ref, token);
                        if (!token.IsCancellationRequested) { Update(); favorite.IsEnabled = true; }
                    }
                    catch (Exception) { /* A new write requires a verified state. Refresh is still available. */ }
                }
            };
            actions.Children.Add(favorite);
        }
        var menu = new MenuFlyout();
        if (discovery.GetCollection(card) is { } collection)
        {
            var view = new MenuFlyoutItem { Text = "查看合集" };
            view.Click += (_, _) => { if (!token.IsCancellationRequested) Go(new(Collection: collection)); };
            menu.Items.Add(view);
        }
        if (card.ContinueVersion is { } version && discovery.CanRemoveContinue(version))
        {
            var remove = new MenuFlyoutItem { Text = "移出继续观看" };
            remove.Click += async (_, _) =>
            {
                if (!remove.IsEnabled || token.IsCancellationRequested) return;
                remove.IsEnabled = false;
                try
                {
                    await discovery.RemoveContinueAsync(version, token);
                    if (token.IsCancellationRequested) return;
                    if (_page.Card != null) _page = _page with { Card = card with { ContinueVersion = null, Position = null, Progress = null } };
                    await RenderAsync();
                }
                catch (Exception e) { if (!token.IsCancellationRequested) Warn(Explain(e)); }
            };
            Hint(remove, "从继续观看移除，不删除文件");
            menu.Items.Add(remove);
        }
        if (menu.Items.Count != 0)
        {
            var more = hero ? HeroButton("dots-three", "更多操作") : new Button
            {
                Content = new Controls.LucideIcon { IconName = "dots-three", Width = 20, Height = 20 },
                Style = (Style)Application.Current.Resources["FwIconButtonStyle"],
            };
            more.Flyout = menu;
            Hint(more, "更多操作 · " + card.Title);
            actions.Children.Add(more);
        }
    }
}
