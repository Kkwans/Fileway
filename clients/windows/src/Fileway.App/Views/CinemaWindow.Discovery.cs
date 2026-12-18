using Fileway.Core.Contracts;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Automation.Peers;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;
using System.Globalization;

namespace Fileway.App.Views;

public sealed partial class CinemaWindow
{
    private enum SearchKind { Works, People, Collections }

    private async Task GreenSectionsAsync(CinemaHome home, CancellationToken token)
    {
        if (home.Libraries.Count == 0)
        {
            ShowMessage("没有可访问的绿联媒体库", "请检查当前影视来源的配置与授权。", () => _ = RenderAsync());
            return;
        }
        // Keep the order in the source response. Each section completes and retries independently.
        var slots = home.Libraries.Take(4).Select(library => (library, slot: new ContentControl
        {
            HorizontalContentAlignment = HorizontalAlignment.Stretch,
            Content = Label($"正在读取 {library.Name}…", muted: true),
        })).ToArray();
        foreach (var (_, slot) in slots) Sections.Children.Add(slot);
        bool showingHero = false;
        async Task FillAsync(CinemaLibrary library, ContentControl slot)
        {
            try
            {
                var items = await _service.BrowseAsync(library, null, token);
                if (token.IsCancellationRequested) return;
                if (!showingHero && !RowHidden("hero") && items.Items.Any(c => c.Backdrop != null))
                {
                    showingHero = true;
                    foreach (var entry in slots) Sections.Children.Remove(entry.slot);
                    ShowFeatured(items.Items.Where(c => c.Backdrop != null).Take(5).ToArray(), token);
                    foreach (var entry in slots) Sections.Children.Add(entry.slot);
                }
                slot.Content = items.Items.Count == 0
                    ? Label(library.Name + " · 暂无作品", muted: true)
                    : RailSection(library.Name, items.Items, false, () => Go(new(Library: library)), token);
            }
            catch (Exception error)
            {
                if (token.IsCancellationRequested) return;
                var retry = new StackPanel { Spacing = 8 };
                retry.Children.Add(Label(Explain(error), muted: true));
                retry.Children.Add(Command("重新读取 " + library.Name, () =>
                {
                    slot.Content = Label("正在读取…");
                    _ = FillAsync(library, slot);
                }));
                slot.Content = retry;
            }
        }
        await Task.WhenAll(slots.Select(x => FillAsync(x.library, x.slot)));
    }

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
                var option = Command(name, () => Go(route with { Kind = mode, Offset = 0 }), primary: mode == route.Kind);
                tabs.Children.Add(option);
            }
            Tab(SearchKind.Works, "作品");
            if (caps.People) Tab(SearchKind.People, "人物");
            if (caps.Collections) Tab(SearchKind.Collections, "合集");
            header.Children.Add(tabs);
        }
        if (route.Kind != SearchKind.Works || !(caps.Year || caps.Facets)) return new(count, null, HasSearchModes: searchModes);
        var facetButton = CatalogAction("筛选", () => _ = EditFiltersAsync(discovery, caps, route, token));
        Grid.SetColumn(facetButton, 2);
        line.Children.Add(facetButton);
        if (filter != null && (filter.Genre != null || filter.Country != null || filter.YearFrom.HasValue || filter.YearTo.HasValue))
        {
            var year = filter.YearFrom == filter.YearTo ? filter.YearFrom?.ToString(CultureInfo.CurrentCulture) :
                string.Join("–", new[] { filter.YearFrom, filter.YearTo }.OfType<int>());
            var active = string.Join(" · ", new[] { filter.Genre, filter.Country, year }
                .Where(t => !string.IsNullOrWhiteSpace(t)));
            void Clear() => Go(route with { Offset = 0, Filter = WithoutFacets(filter) });
            var status = new Grid { ColumnSpacing = 8 };
            status.ColumnDefinitions.Add(new ColumnDefinition());
            status.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            var summary = Label("已筛选 · " + active, 13, muted: true, lines: 2);
            ToolTipService.SetToolTip(summary, summary.Text);
            status.Children.Add(summary);
            var remove = CatalogAction("清除筛选", Clear);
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

    private Button CatalogAction(string text, Action action)
    {
        var button = Command(text, action);
        button.Style = (Style)Root.Resources["CinemaDetailActionButtonStyle"];
        button.MinHeight = 34;
        return button;
    }

    private bool _filterOpen;
    private async Task EditFiltersAsync(ICinemaDiscoveryService discovery, CinemaDiscoveryCapabilities caps,
        Destination route, CancellationToken token)
    {
        if (_filterOpen || token.IsCancellationRequested) return;
        _filterOpen = true;
        try
        {
            var original = route.Filter ?? new CinemaQuery(_scope, route.Library?.Id, route.Query);
            var fields = new StackPanel { Spacing = 16, MinWidth = 320 };
            var genres = new List<CinemaFacet>();
            var countries = new List<CinemaFacet>();
            if (caps.Facets)
            {
                var baseQuery = original with { Genre = null, Country = null, YearFrom = null, YearTo = null };
                var seen = new HashSet<string>(StringComparer.Ordinal);
                string? cursor = null;
                do
                {
                    var page = await discovery.GetFacetsAsync(baseQuery, cursor, token);
                    token.ThrowIfCancellationRequested();
                    genres.AddRange(page.Genres);
                    countries.AddRange(page.Countries);
                    cursor = page.NextCursor;
                } while (cursor != null && seen.Count < 32 && seen.Add(cursor));
            }
            ComboBox Facet(string title, List<CinemaFacet> values, string? initial)
            {
                var choice = new ComboBox { Header = title, HorizontalAlignment = HorizontalAlignment.Stretch };
                choice.Items.Add(new ComboBoxItem { Content = "全部" });
                choice.SelectedIndex = 0;
                foreach (var value in values.DistinctBy(x => x.Id))
                {
                    var option = new ComboBoxItem { Content = value.Label, Tag = value.Id };
                    choice.Items.Add(option);
                    if (value.Id == initial) choice.SelectedItem = option;
                }
                if (values.Count > 0) fields.Children.Add(choice);
                return choice;
            }
            var genre = Facet("类型", genres, original.Genre);
            var country = Facet("地区", countries, original.Country);
            var year = new TextBox { Header = "年份", MaxLength = 4, PlaceholderText = "不限",
                Text = original.YearFrom?.ToString(CultureInfo.InvariantCulture) ?? "" };
            if (caps.Year) fields.Children.Add(year);
            if (fields.Children.Count == 0) { Warn("当前目录没有可用的筛选条件。"); return; }
            var dialog = new ContentDialog { Title = "筛选影视", XamlRoot = Root.XamlRoot, RequestedTheme = ElementTheme.Dark,
                Content = fields, PrimaryButtonText = "应用", SecondaryButtonText = "重置", CloseButtonText = "取消" };
            year.TextChanged += (_, _) => dialog.IsPrimaryButtonEnabled = year.Text.Length == 0 ||
                int.TryParse(year.Text, NumberStyles.None, CultureInfo.InvariantCulture, out var n) && n is >= 1800 and <= 2199;
            var result = await dialog.ShowAsync().AsTask(token);
            if (result == ContentDialogResult.None || token.IsCancellationRequested) return;
            bool apply = result == ContentDialogResult.Primary;
            int? selectedYear = apply && int.TryParse(year.Text, NumberStyles.None, CultureInfo.InvariantCulture, out int y) ? y : null;
            var query = original with
            {
                Genre = apply ? (genre.SelectedItem as ComboBoxItem)?.Tag as string : null,
                Country = apply ? (country.SelectedItem as ComboBoxItem)?.Tag as string : null,
                YearFrom = selectedYear, YearTo = selectedYear,
            };
            Go(route with { Filter = query, Offset = 0 });
        }
        catch (Exception error) { if (!token.IsCancellationRequested) Warn(Explain(error)); }
        finally { _filterOpen = false; }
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
            _service.SearchAsync(_scope, route.Query!, cursor, token);
    }

    private async Task AppendSubjectsAsync(Destination route, string? cursor, CancellationToken token)
    {
        if (_service is not ICinemaDiscoveryService discovery || route.Query == null) return;
        string? next;
        var list = new StackPanel { Spacing = 8 };
        if (route.Kind == SearchKind.People)
        {
            var people = await discovery.SearchPeopleAsync(_scope, route.Query, route.Library?.Id, cursor, token);
            token.ThrowIfCancellationRequested();
            foreach (var person in people.Items)
            {
                var label = person.Name + (person.Roles.Count > 0 ? "  ·  " + string.Join(" / ", person.Roles.Take(3)) : "");
                list.Children.Add(Command(label, () => Go(new(Person: person))));
            }
            next = people.NextCursor;
        }
        else
        {
            var groups = await discovery.SearchCollectionsAsync(_scope, route.Query, route.Library?.Id, cursor, token);
            token.ThrowIfCancellationRequested();
            foreach (var group in groups.Items)
            {
                var item = Command(group.Name, () => Go(new(Collection: group)), "film-strip");
                list.Children.Add(item);
                if (group.Preview.Count != 0) list.Children.Add(RailSection("作品预览", group.Preview, false, () => Go(new(Collection: group)), token));
            }
            next = groups.NextCursor;
        }
        if (list.Children.Count == 0 && cursor == null) ShowMessage("未找到匹配项", "请尝试其他名称。");
        Sections.Children.Add(list);
        if (next != null)
        {
            var more = new Button { Content = "加载更多" };
            more.Click += async (_, _) =>
            {
                if (!more.IsEnabled || token.IsCancellationRequested) return;
                more.IsEnabled = false;
                try { await AppendSubjectsAsync(route, next, token); if (!token.IsCancellationRequested) Sections.Children.Remove(more); }
                catch (Exception e) { if (!token.IsCancellationRequested) { Warn(Explain(e)); more.IsEnabled = true; } }
            };
            Sections.Children.Add(more);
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
