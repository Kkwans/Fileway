namespace Fileway.Core.Contracts;

/// <summary>Capabilities observed on this session's last successful catalog home response.</summary>
public sealed record CinemaDiscoveryCapabilities(bool People, bool Collections, bool Facets,
    bool Genre, bool Country, bool Year, bool StructureKind, bool Favorites);

public sealed record CinemaQuery(CinemaScope Scope, string? LibraryId = null, string? Text = null,
    string? Genre = null, string? Country = null, int? YearFrom = null, int? YearTo = null,
    string? StructureKind = null, bool FavoritesOnly = false);
public sealed record CinemaFacet(string Id, string Label);
public sealed record CinemaFacets(IReadOnlyList<CinemaFacet> Genres, IReadOnlyList<CinemaFacet> Countries,
    IReadOnlyList<string> StructureKinds, string State, string? NextCursor);
public sealed record CinemaPerson(CinemaScope Scope, string LibraryId, string Id, string Name,
    IReadOnlyList<string> Roles, CinemaArtwork? Portrait, string? PreviewTitle, IReadOnlyList<CinemaCard> Preview);
public sealed record CinemaCollectionRef(CinemaScope Scope, string LibraryId, string Id, string Name, IReadOnlyList<CinemaCard> Preview);
public sealed record CinemaFavoriteState(CinemaItemRef Item, bool Favorite, long Revision);

public interface ICinemaDiscoveryService
{
    CinemaDiscoveryCapabilities GetDiscoveryCapabilities(CinemaScope scope);
    Task<CinemaPage<CinemaCard>> QueryAsync(CinemaQuery query, string? cursor, CancellationToken cancellationToken);
    Task<CinemaFacets> GetFacetsAsync(CinemaQuery query, string? cursor, CancellationToken cancellationToken);
    Task<CinemaPage<CinemaPerson>> SearchPeopleAsync(CinemaScope scope, string text, string? libraryId, string? cursor, CancellationToken cancellationToken);
    Task<CinemaPage<CinemaCollectionRef>> SearchCollectionsAsync(CinemaScope scope, string text, string? libraryId, string? cursor, CancellationToken cancellationToken);
    Task<CinemaPage<CinemaCard>> GetPersonWorksAsync(CinemaPerson person, string? cursor, CancellationToken cancellationToken);
    Task<CinemaPage<CinemaCard>> GetCollectionWorksAsync(CinemaCollectionRef collection, string? cursor, CancellationToken cancellationToken);
    CinemaPerson? GetPerson(CinemaCredit credit);
    CinemaCollectionRef? GetCollection(CinemaCard card);
    CinemaFavoriteState? GetFavorite(CinemaCard card);
    Task<CinemaFavoriteState> GetFavoriteAsync(CinemaItemRef item, CancellationToken cancellationToken);
    Task<CinemaFavoriteState> SetFavoriteAsync(CinemaFavoriteState current, bool favorite, CancellationToken cancellationToken);
    bool CanRemoveContinue(CinemaVersion version);
    Task RemoveContinueAsync(CinemaVersion version, CancellationToken cancellationToken);
}
