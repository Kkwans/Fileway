using System.Globalization;
using System.Runtime.CompilerServices;
using System.Text;
using System.Text.Json;
using Fileway.Core.Contracts;

namespace Fileway.Infrastructure.Services;

public sealed partial class FilewayClientServices : ICinemaDiscoveryService
{
    private const string DiscoveryRoot = CinemaRoot + "/catalog/";
    private static readonly CinemaDiscoveryCapabilities NoDiscovery = new(false, false, false, false, false, false, false, false);
    private readonly ConditionalWeakTable<SessionState, DiscoveryAccess> _discoveryAccess = new();
    private readonly ConditionalWeakTable<CinemaItemRef, DiscoveryActions> _discoveryActions = new();
    private readonly ConditionalWeakTable<CinemaCredit, CinemaPerson> _cinemaCredits = new();
    private readonly ConditionalWeakTable<object, object> _cinemaSubjects = new();
    private sealed record DiscoveryAccess(CinemaDiscoveryCapabilities Capabilities, bool Search, bool WatchState);
    private sealed class DiscoveryActions(bool favorite, bool remove, CinemaCollectionRef? collection)
    {
        internal bool Favorite { get; } = favorite;
        internal bool Remove { get; } = remove;
        internal CinemaCollectionRef? Collection { get; } = collection;
        internal CinemaFavoriteState? Current { get; set; }
    }

    private void RememberDiscovery(CinemaScope scope, JsonElement home)
    {
        var available = Member(home, "capabilities");
        var options = Member(home, "catalogQueryCapabilities");
        bool local = CinemaFlag(available, "localCatalog");
        bool search = local && CinemaFlag(available, "search");
        bool collections = local && CinemaFlag(available, "collections");
        bool Supports(string filter) => local && RowsOf(options, "filters").Any(v => v.ValueKind == JsonValueKind.String && v.ValueEquals(filter));
        var capabilities = new CinemaDiscoveryCapabilities(search, collections, local && CinemaFlag(options, "facets"),
            Supports("genre"), Supports("country"), Supports("year"), Supports("structureKind"),
            CinemaFlag(available, "favorites") && CinemaFlag(options, "favorites") && Supports("favorite"));
        _discoveryAccess.AddOrUpdate(CinemaState(scope), new(capabilities, search, local && CinemaFlag(available, "watchState")));
    }

    private static FilewayException UnsupportedDiscovery() =>
        Safe(ErrorCode.CapabilityMissing, "当前影视来源不支持此操作。");

    public CinemaDiscoveryCapabilities GetDiscoveryCapabilities(CinemaScope scope) =>
        scope.Source == CinemaSource.Fileway && _discoveryAccess.TryGetValue(CinemaState(scope), out var access)
            ? access.Capabilities : NoDiscovery;

    private DiscoveryAccess RequireDiscovery(CinemaScope scope)
    {
        if (scope.Source != CinemaSource.Fileway || !_discoveryAccess.TryGetValue(CinemaState(scope), out var access))
            throw UnsupportedDiscovery();
        return access;
    }

    private static string DiscoveryText(string value, int limit)
    {
        string text = value.Trim();
        if (text.Length == 0 || text.Length > limit * 2 || text.EnumerateRunes().Count() > limit || text.Any(char.IsControl))
            throw Safe(ErrorCode.InvalidRequest, "请输入有效的影视查询条件。");
        return text;
    }

    private static string LibraryFilter(string? id) => id is null ? "" : "&libraryId=" + RouteId(id);

    private string DiscoveryRoute(CinemaQuery query, bool facets)
    {
        var access = RequireDiscovery(query.Scope);
        var capabilities = access.Capabilities;
        if (facets && !capabilities.Facets || query.FavoritesOnly && !capabilities.Favorites ||
            query.Text is not null && !access.Search || query.Genre is not null && !capabilities.Genre ||
            query.Country is not null && !capabilities.Country || query.StructureKind is not null && !capabilities.StructureKind ||
            (query.YearFrom.HasValue || query.YearTo.HasValue) && !capabilities.Year) throw UnsupportedDiscovery();
        if (query.YearFrom is < 1800 or > 2199 || query.YearTo is < 1800 or > 2199 || query.YearFrom > query.YearTo ||
            query.StructureKind is not (null or "movie" or "series" or "video"))
            throw Safe(ErrorCode.InvalidRequest, "请检查影视类型和年份范围。");
        var path = new StringBuilder(DiscoveryRoot).Append(facets ? "facets" : "items")
            .Append("?limit=48&sort=id").Append(LibraryFilter(query.LibraryId));
        if (query.StructureKind is not null) path.Append("&structureKind=").Append(query.StructureKind);
        if (query.Text is not null) path.Append("&q=").Append(Uri.EscapeDataString(DiscoveryText(query.Text, 200)));
        if (query.Genre is not null) path.Append("&genre=").Append(Uri.EscapeDataString(DiscoveryText(query.Genre, 100)));
        if (query.Country is not null) path.Append("&country=").Append(Uri.EscapeDataString(DiscoveryText(query.Country, 100)));
        if (query.YearFrom is int start) path.Append("&yearFrom=").Append(start.ToString(CultureInfo.InvariantCulture));
        if (query.YearTo is int end) path.Append("&yearTo=").Append(end.ToString(CultureInfo.InvariantCulture));
        if (query.FavoritesOnly) path.Append("&favorite=true");
        return path.ToString();
    }

    private async Task<(JsonElement Data, string? Next)> DiscoveryPageAsync(CinemaScope scope, string route,
        string? cursor, CancellationToken token)
    {
        string? previous = PageValue(scope, route, cursor);
        var data = await CinemaReadAsync(scope, AppendCursor(route, previous), token).ConfigureAwait(false);
        string? next = OptionalText(data, "nextCursor");
        string state = TextOf(data, "pageState");
        if (state is not ("ready" or "partial" or "preparing" or "deferred") ||
            CinemaFlag(data, "hasMore") != (next is not null) || state is "partial" or "preparing" && next is null)
            throw InvalidResponse();
        if (state == "deferred" && next is null) throw Safe(ErrorCode.Busy, "影视目录正在更新，请稍后刷新。");
        return (data, NextPage(scope, route, next, previous));
    }

    public Task<CinemaPage<CinemaCard>> QueryAsync(CinemaQuery query, string? cursor, CancellationToken cancellationToken) =>
        DiscoveryCardsAsync(query.Scope, DiscoveryRoute(query, false), query.LibraryId, cursor, cancellationToken);

    private async Task<CinemaPage<CinemaCard>> DiscoveryCardsAsync(CinemaScope scope, string route, string? libraryId,
        string? cursor, CancellationToken token)
    {
        var (data, next) = await DiscoveryPageAsync(scope, route, cursor, token).ConfigureAwait(false);
        var cards = RowsOf(data, "items").Select(x => LocalCard(scope, x)).ToArray();
        if (cards.Length > 48 || libraryId is not null && cards.Any(c => c.Ref.LibraryId != libraryId)) throw InvalidResponse();
        return new(cards, next);
    }

    public async Task<CinemaFacets> GetFacetsAsync(CinemaQuery query, string? cursor, CancellationToken cancellationToken)
    {
        var (data, next) = await DiscoveryPageAsync(query.Scope, DiscoveryRoute(query, true), cursor, cancellationToken).ConfigureAwait(false);
        static CinemaFacet[] Values(JsonElement data, string key)
        {
            var rows = RowsOf(data, key).Select(x => new CinemaFacet(DiscoveryText(TextOf(x, "id"), 100),
                DiscoveryText(TextOf(x, "label"), 100))).ToArray();
            if (rows.Length > 10000 || rows.DistinctBy(f => f.Id).Count() != rows.Length) throw InvalidResponse();
            return rows;
        }
        var kinds = RowsOf(data, "structureKinds").Select(RequiredText).Where(k => k is "movie" or "series" or "video").ToArray();
        return new(Values(data, "genres"), Values(data, "countries"), kinds, TextOf(data, "pageState"), next);
    }

    private T BindSubject<T>(T value) where T : class
    {
        _cinemaSubjects.Add(value, this);
        return value;
    }

    private CinemaCard[] DiscoveryPreview(CinemaScope scope, string libraryId, JsonElement row)
    {
        var cards = RowsOf(row, "preview").Select(x => LocalCard(scope, x)).ToArray();
        if (cards.Length > 3 || cards.Any(c => c.Ref.LibraryId != libraryId)) throw InvalidResponse();
        return cards;
    }

    public async Task<CinemaPage<CinemaPerson>> SearchPeopleAsync(CinemaScope scope, string text, string? libraryId,
        string? cursor, CancellationToken cancellationToken)
    {
        if (!RequireDiscovery(scope).Capabilities.People) throw UnsupportedDiscovery();
        string route = DiscoveryRoot + "people?q=" + Uri.EscapeDataString(DiscoveryText(text, 200)) + "&limit=20&preview=1" + LibraryFilter(libraryId);
        var (data, next) = await DiscoveryPageAsync(scope, route, cursor, cancellationToken).ConfigureAwait(false);
        List<CinemaPerson> people = [];
        foreach (var row in RowsOf(data, "items"))
        {
            var reference = Member(row, "ref");
            string library = IdOf(reference, "libraryId");
            if (libraryId is not null && library != libraryId || people.Count == 20) throw InvalidResponse();
            var roles = RowsOf(row, "roles").Select(RequiredText).ToArray();
            if (roles.Length > 20) throw InvalidResponse();
            people.Add(BindSubject(new CinemaPerson(scope, library, IdOf(reference, "personId"), TextOf(row, "name"),
                roles, Artwork(scope, Member(row, "portrait"), library), OptionalText(row, "previewTitle"),
                DiscoveryPreview(scope, library, row))));
        }
        return new(people, next);
    }

    public async Task<CinemaPage<CinemaCollectionRef>> SearchCollectionsAsync(CinemaScope scope, string text, string? libraryId,
        string? cursor, CancellationToken cancellationToken)
    {
        if (!RequireDiscovery(scope).Capabilities.Collections || !RequireDiscovery(scope).Search) throw UnsupportedDiscovery();
        string route = DiscoveryRoot + "collections?q=" + Uri.EscapeDataString(DiscoveryText(text, 200)) + "&limit=20" + LibraryFilter(libraryId);
        var (data, next) = await DiscoveryPageAsync(scope, route, cursor, cancellationToken).ConfigureAwait(false);
        List<CinemaCollectionRef> collections = [];
        foreach (var row in RowsOf(data, "items"))
        {
            var reference = Member(row, "ref");
            string library = IdOf(reference, "libraryId");
            var preview = DiscoveryPreview(scope, library, row);
            if (libraryId is not null && library != libraryId || collections.Count == 20 || preview.Length == 0) throw InvalidResponse();
            collections.Add(BindSubject(new CinemaCollectionRef(scope, library, IdOf(reference, "collectionId"), TextOf(row, "name"), preview)));
        }
        return new(collections, next);
    }

    public Task<CinemaPage<CinemaCard>> GetPersonWorksAsync(CinemaPerson person, string? cursor, CancellationToken cancellationToken)
    {
        if (!RequireDiscovery(person.Scope).Capabilities.People) throw UnsupportedDiscovery();
        if (!_cinemaSubjects.TryGetValue(person, out _)) throw CinemaChanged();
        return DiscoveryCardsAsync(person.Scope, $"{DiscoveryRoot}people/{person.Id}/works?libraryId={person.LibraryId}&limit=48",
            person.LibraryId, cursor, cancellationToken);
    }

    public Task<CinemaPage<CinemaCard>> GetCollectionWorksAsync(CinemaCollectionRef collection, string? cursor, CancellationToken cancellationToken)
    {
        if (!RequireDiscovery(collection.Scope).Capabilities.Collections) throw UnsupportedDiscovery();
        if (!_cinemaSubjects.TryGetValue(collection, out _)) throw CinemaChanged();
        return DiscoveryCardsAsync(collection.Scope, $"{DiscoveryRoot}collections/{collection.Id}/works?libraryId={collection.LibraryId}&limit=48",
            collection.LibraryId, cursor, cancellationToken);
    }

    public CinemaPerson? GetPerson(CinemaCredit credit) => _cinemaCredits.TryGetValue(credit, out var person) &&
        GetDiscoveryCapabilities(person.Scope).People ? person : null;

    public CinemaCollectionRef? GetCollection(CinemaCard card) => _discoveryActions.TryGetValue(card.Ref, out var actions) &&
        GetDiscoveryCapabilities(card.Ref.Scope).Collections ? actions.Collection : null;

    private CinemaCredit LocalCredit(CinemaItemRef item, JsonElement row)
    {
        string? role = OptionalText(row, "role");
        var credit = new CinemaCredit(TextOf(row, "name"), role, Artwork(item.Scope, Member(row, "portrait"), item.LibraryId));
        if (OptionalText(row, "personId") is { Length: > 0 } id)
            _cinemaCredits.Add(credit, BindSubject(new CinemaPerson(item.Scope, item.LibraryId, RouteId(id), credit.Name,
                string.IsNullOrWhiteSpace(role) ? [] : [role], credit.Portrait, null, [])));
        return credit;
    }
}
