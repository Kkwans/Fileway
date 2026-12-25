using Fileway.Core.Contracts;

namespace Fileway.App.Views;

/// <summary>
/// Scope-isolated bounded cache for Cinema Home, Catalog, and Detail routes.
/// Enables instant back/forward and tab rendering with silent background revalidation
/// and zero loading spinners when cached data is already available.
/// </summary>
internal sealed class CinemaPageCache
{
    private readonly int _maxCatalogs;
    private readonly int _maxDetails;
    private readonly object _gate = new();
    private readonly Dictionary<string, LinkedListNode<CatalogNode>> _catalogs = new(StringComparer.Ordinal);
    private readonly LinkedList<CatalogNode> _catalogLru = new();
    private readonly Dictionary<CinemaItemRef, LinkedListNode<DetailNode>> _details = [];
    private readonly LinkedList<DetailNode> _detailLru = new();
    private CinemaScope? _scope;
    private HomeSnapshot? _home;

    internal CinemaPageCache(int maxCatalogs = 32, int maxDetails = 48)
    {
        ArgumentOutOfRangeException.ThrowIfNegativeOrZero(maxCatalogs);
        ArgumentOutOfRangeException.ThrowIfNegativeOrZero(maxDetails);
        _maxCatalogs = maxCatalogs;
        _maxDetails = maxDetails;
    }

    internal sealed record HomeSnapshot(
        CinemaHome Home,
        IReadOnlyList<HomeLibraryShelf> GreenShelves,
        DateTimeOffset UpdatedAt);

    internal sealed record HomeLibraryShelf(
        CinemaLibrary Library,
        IReadOnlyList<CinemaCard> Items);

    internal sealed record CatalogSnapshot(
        string RouteKey,
        IReadOnlyList<CinemaCard> Items,
        string? NextCursor,
        DateTimeOffset UpdatedAt);

    internal sealed record DetailSnapshot(
        CinemaDetail Detail,
        IReadOnlyDictionary<string, IReadOnlyList<CinemaCard>> Seasons,
        DateTimeOffset UpdatedAt);

    private sealed class CatalogNode(string key, CatalogSnapshot snapshot)
    {
        internal string Key { get; } = key;
        internal CatalogSnapshot Snapshot { get; set; } = snapshot;
    }

    private sealed class DetailNode(CinemaItemRef key, DetailSnapshot snapshot)
    {
        internal CinemaItemRef Key { get; } = key;
        internal DetailSnapshot Snapshot { get; set; } = snapshot;
    }

    private void EnsureScopeLocked(CinemaScope scope)
    {
        if (_scope == scope) return;
        _scope = scope;
        _home = null;
        _catalogs.Clear();
        _catalogLru.Clear();
        _details.Clear();
        _detailLru.Clear();
    }

    internal void Clear()
    {
        lock (_gate)
        {
            _scope = null;
            _home = null;
            _catalogs.Clear();
            _catalogLru.Clear();
            _details.Clear();
            _detailLru.Clear();
        }
    }

    internal bool TryGetHome(CinemaScope scope, out HomeSnapshot snapshot)
    {
        lock (_gate)
        {
            if (_scope != scope || _home is null)
            {
                snapshot = default!;
                return false;
            }
            snapshot = _home;
            return true;
        }
    }

    internal void SetHome(CinemaScope scope, CinemaHome home, IReadOnlyList<HomeLibraryShelf>? greenShelves = null,
        DateTimeOffset? updatedAt = null)
    {
        ArgumentNullException.ThrowIfNull(home);
        if (home.Scope != scope) return;
        lock (_gate)
        {
            EnsureScopeLocked(scope);
            var shelves = greenShelves is null
                ? _home?.GreenShelves ?? Array.Empty<HomeLibraryShelf>()
                : Array.AsReadOnly(greenShelves.Select(s => new HomeLibraryShelf(s.Library, Array.AsReadOnly(s.Items.ToArray()))).ToArray());
            _home = new HomeSnapshot(home, shelves, updatedAt ?? DateTimeOffset.UtcNow);
        }
    }

    internal bool TryGetCatalog(CinemaScope scope, string routeKey, out CatalogSnapshot snapshot)
    {
        ArgumentException.ThrowIfNullOrEmpty(routeKey);
        lock (_gate)
        {
            if (_scope != scope || !_catalogs.TryGetValue(routeKey, out var node))
            {
                snapshot = default!;
                return false;
            }
            Promote(_catalogLru, node);
            snapshot = node.Value.Snapshot;
            return true;
        }
    }

    internal void SetCatalog(CinemaScope scope, string routeKey, IReadOnlyList<CinemaCard> items, string? nextCursor,
        DateTimeOffset? updatedAt = null)
    {
        ArgumentException.ThrowIfNullOrEmpty(routeKey);
        ArgumentNullException.ThrowIfNull(items);
        var snapshot = new CatalogSnapshot(routeKey, Array.AsReadOnly(items.ToArray()), nextCursor, updatedAt ?? DateTimeOffset.UtcNow);
        lock (_gate)
        {
            EnsureScopeLocked(scope);
            if (_catalogs.TryGetValue(routeKey, out var existing))
            {
                existing.Value.Snapshot = snapshot;
                Promote(_catalogLru, existing);
                return;
            }
            while (_catalogs.Count >= _maxCatalogs && _catalogLru.Last is { } oldest)
            {
                _catalogLru.RemoveLast();
                _catalogs.Remove(oldest.Value.Key);
            }
            var node = _catalogLru.AddFirst(new CatalogNode(routeKey, snapshot));
            _catalogs.Add(routeKey, node);
        }
    }

    internal bool TryGetDetail(CinemaScope scope, CinemaItemRef item, out DetailSnapshot snapshot)
    {
        if (item.Scope != scope)
        {
            snapshot = default!;
            return false;
        }
        lock (_gate)
        {
            if (_scope != scope || !_details.TryGetValue(item, out var node))
            {
                snapshot = default!;
                return false;
            }
            Promote(_detailLru, node);
            snapshot = node.Value.Snapshot;
            return true;
        }
    }

    internal void SetDetail(CinemaScope scope, CinemaDetail detail, DateTimeOffset? updatedAt = null)
    {
        ArgumentNullException.ThrowIfNull(detail);
        var item = detail.Card.Ref;
        if (item.Scope != scope) return;
        var stamp = updatedAt ?? DateTimeOffset.UtcNow;
        lock (_gate)
        {
            EnsureScopeLocked(scope);
            if (_details.TryGetValue(item, out var existing))
            {
                existing.Value.Snapshot = existing.Value.Snapshot with { Detail = detail, UpdatedAt = stamp };
                Promote(_detailLru, existing);
                return;
            }
            while (_details.Count >= _maxDetails && _detailLru.Last is { } oldest)
            {
                _detailLru.RemoveLast();
                _details.Remove(oldest.Value.Key);
            }
            var seasons = new Dictionary<string, IReadOnlyList<CinemaCard>>(StringComparer.Ordinal);
            var node = _detailLru.AddFirst(new DetailNode(item, new DetailSnapshot(detail, seasons, stamp)));
            _details.Add(item, node);
        }
    }

    internal void SetSeasonEpisodes(CinemaScope scope, CinemaItemRef item, string seasonId,
        IReadOnlyList<CinemaCard> episodes, DateTimeOffset? updatedAt = null)
    {
        if (item.Scope != scope || string.IsNullOrEmpty(seasonId)) return;
        ArgumentNullException.ThrowIfNull(episodes);
        var copy = Array.AsReadOnly(episodes.ToArray());
        var stamp = updatedAt ?? DateTimeOffset.UtcNow;
        lock (_gate)
        {
            if (_scope != scope || !_details.TryGetValue(item, out var node)) return;
            var map = new Dictionary<string, IReadOnlyList<CinemaCard>>(node.Value.Snapshot.Seasons, StringComparer.Ordinal)
            {
                [seasonId] = copy,
            };
            node.Value.Snapshot = node.Value.Snapshot with { Seasons = map, UpdatedAt = stamp };
            Promote(_detailLru, node);
        }
    }

    private static void Promote<T>(LinkedList<T> list, LinkedListNode<T> node)
    {
        if (ReferenceEquals(list.First, node)) return;
        list.Remove(node);
        list.AddFirst(node);
    }

    internal static bool AreCardsEquivalent(IReadOnlyList<CinemaCard> left, IReadOnlyList<CinemaCard> right)
    {
        if (left.Count != right.Count) return false;
        for (int i = 0; i < left.Count; i++)
        {
            if (!AreCardEquivalent(left[i], right[i])) return false;
        }
        return true;
    }

    internal static bool AreCardEquivalent(CinemaCard left, CinemaCard right)
    {
        if (ReferenceEquals(left, right)) return true;
        return left.Ref == right.Ref &&
            string.Equals(left.Title, right.Title, StringComparison.Ordinal) &&
            string.Equals(left.OriginalTitle, right.OriginalTitle, StringComparison.Ordinal) &&
            left.Year == right.Year &&
            left.Rating == right.Rating &&
            left.SeasonNumber == right.SeasonNumber &&
            left.EpisodeNumber == right.EpisodeNumber &&
            left.EpisodeCount == right.EpisodeCount &&
            left.CanPlay == right.CanPlay &&
            left.Progress == right.Progress &&
            left.Position == right.Position &&
            left.ContinueVersion?.Id == right.ContinueVersion?.Id &&
            left.ContinueVersion?.Position == right.ContinueVersion?.Position &&
            left.Poster == right.Poster &&
            left.Backdrop == right.Backdrop &&
            string.Equals(left.Overview, right.Overview, StringComparison.Ordinal) &&
            string.Equals(left.GenreLabel, right.GenreLabel, StringComparison.Ordinal);
    }

    internal static bool AreHomeEquivalent(HomeSnapshot left, HomeSnapshot right)
    {
        if (left.Home.Scope != right.Home.Scope ||
            !string.Equals(left.Home.State, right.Home.State, StringComparison.Ordinal) ||
            left.Home.CanSearch != right.Home.CanSearch ||
            left.Home.CanManageLibraries != right.Home.CanManageLibraries)
            return false;
        if (left.Home.Libraries.Count != right.Home.Libraries.Count) return false;
        for (int i = 0; i < left.Home.Libraries.Count; i++)
        {
            if (left.Home.Libraries[i] != right.Home.Libraries[i]) return false;
        }
        if (left.Home.Rows.Count != right.Home.Rows.Count) return false;
        for (int i = 0; i < left.Home.Rows.Count; i++)
        {
            var ls = left.Home.Rows[i];
            var rs = right.Home.Rows[i];
            if (!string.Equals(ls.Id, rs.Id, StringComparison.Ordinal) ||
                !string.Equals(ls.State, rs.State, StringComparison.Ordinal) ||
                !AreCardsEquivalent(ls.Page.Items, rs.Page.Items))
                return false;
        }
        if (left.GreenShelves.Count != right.GreenShelves.Count) return false;
        for (int i = 0; i < left.GreenShelves.Count; i++)
        {
            if (left.GreenShelves[i].Library != right.GreenShelves[i].Library ||
                !AreCardsEquivalent(left.GreenShelves[i].Items, right.GreenShelves[i].Items))
                return false;
        }
        return true;
    }

    internal static bool AreDetailEquivalent(CinemaDetail left, CinemaDetail right)
    {
        if (!AreCardEquivalent(left.Card, right.Card) ||
            left.CanDownload != right.CanDownload ||
            left.CanFavorite != right.CanFavorite ||
            left.CanManage != right.CanManage ||
            left.HasOfflineMetadata != right.HasOfflineMetadata ||
            left.Seasons.Count != right.Seasons.Count ||
            left.Credits.Count != right.Credits.Count)
            return false;
        for (int i = 0; i < left.Seasons.Count; i++)
        {
            if (left.Seasons[i] != right.Seasons[i]) return false;
        }
        for (int i = 0; i < left.Credits.Count; i++)
        {
            if (left.Credits[i] != right.Credits[i]) return false;
        }
        return true;
    }
}
