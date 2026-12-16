using System.Text.Json;
using Fileway.Core.Contracts;
using Fileway.Core.Integration;
using Fileway.Infrastructure.Services;

namespace Fileway.Infrastructure.Tests.Services;

public sealed class CinemaDiscoveryTests
{
    private static CancellationToken Token => TestContext.Current.CancellationToken;
    private const string Root = "/api/media-library/v1";
    private const string Item = Root + "/libraries/lib/items/film";
    private static readonly string Checkpoint = new('a', 43);
    private static readonly string[] Filters = ["genre", "country", "year", "structureKind", "favorite"];
    private static object Card(string library = "lib", bool canEdit = true) => new
    {
        @ref = new { libraryId = library, itemId = "film" }, structureKind = "movie", title = "同名", availability = "available",
        userState = new { favorite = false, revision = 2 }, canActions = new { play = true, resume = true, favorite = canEdit, removeFromContinue = canEdit },
        officialCollection = new { id = "c", name = "合辑" },
    };
    private static object Variant() => new
    {
        itemId = "film", variantId = "cut", editionId = "edition", bindingId = "binding", sourceFileId = "file",
        fileRevision = 1, identityEpoch = 1, displayName = "同名.mkv", weakIdentity = false,
    };
    private static object Home(bool enabled = true) => new
    {
        state = "ready", capabilities = new { localCatalog = true, collections = enabled, favorites = enabled, search = enabled, watchState = enabled },
        catalogQueryCapabilities = new { filters = enabled ? Filters : [], favorites = enabled, facets = enabled },
        rows = new[] { new { id = "continue", state = "ready", endpoint = Root + "/home/rows/continue", continuing = new[] { new
        {
            card = Card(), variant = Variant(), positionMs = 30000, durationMs = 180000, revision = Checkpoint,
        } } } },
    };

    private static CoreReadHost Host(Func<HostCall, object> dispatch, bool enabled = true) => new()
    {
        Download = false,
        Dispatch = (request, _) => Task.FromResult(CoreReadHost.Endpoint(request) == Root + "/home"
            ? CoreReadHost.Http(Home(enabled)) : dispatch(request)),
    };

    private static async Task<CinemaHome> ConnectAsync(FilewayClientServices service)
    {
        var session = await service.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        return await service.GetHomeAsync(new(session.Account, session.Id, CinemaSource.Fileway), Token);
    }

    [Fact]
    public async Task PeopleCollectionsAndCardsRespectScopeWithoutDownloadPermission()
    {
        await using var host = Host(call =>
        {
            string endpoint = CoreReadHost.Endpoint(call);
            if (endpoint.Contains("/people?", StringComparison.Ordinal))
                return CoreReadHost.Http(new { pageState = "ready", hasMore = false,
                    items = new[] { new { @ref = new { libraryId = "lib", personId = "person" }, name = "主演", preview = new[] { Card() } } } });
            if (endpoint.Contains("/collections?", StringComparison.Ordinal))
                return CoreReadHost.Http(new { pageState = "ready", hasMore = false,
                    items = new[] { new { @ref = new { libraryId = "lib", collectionId = "c" }, name = "合辑", preview = new[] { Card() } } } });
            if (endpoint == Item)
                return CoreReadHost.Http(new { item = new { libraryId = "lib", id = "film" }, card = Card(),
                    credits = new[] { new { name = "主演", personId = "person", role = "演员" } } });
            if (endpoint is Root + "/catalog/people/person/works?libraryId=lib&limit=48" or Root + "/catalog/collections/c/works?libraryId=lib&limit=48")
                return CoreReadHost.Http(new { pageState = "ready", hasMore = false, items = new[] { Card() } });
            throw new InvalidOperationException();
        });
        await using var service = new FilewayClientServices(host);
        var scope = (await ConnectAsync(service)).Scope;
        var person = Assert.Single((await service.SearchPeopleAsync(scope, "主演", "lib", null, Token)).Items);
        var collection = Assert.Single((await service.SearchCollectionsAsync(scope, "合辑", "lib", null, Token)).Items);
        var film = Assert.Single((await service.GetPersonWorksAsync(person, null, Token)).Items);
        Assert.Equal(film.Ref, Assert.Single((await service.GetCollectionWorksAsync(collection, null, Token)).Items).Ref);
        var detail = await service.GetDetailAsync(film.Ref, Token);
        Assert.Equal("person", service.GetPerson(Assert.Single(detail.Credits))?.Id);
        Assert.Equal("c", service.GetCollection(detail.Card)?.Id);
        await Assert.ThrowsAsync<FilewayException>(() => service.GetPersonWorksAsync(person with { LibraryId = "other" }, null, Token));
    }

    [Fact]
    public async Task FilteringEscapesKeywordsAndBindsCursorToAllConditions()
    {
        await using var host = Host(call =>
        {
            string path = CoreReadHost.Endpoint(call);
            if (path.Contains("/facets?", StringComparison.Ordinal)) return CoreReadHost.Http(new
            {
                pageState = "ready", hasMore = false, genres = new[] { new { id = "comedy", label = "Comedy" } },
                countries = new[] { new { id = "cn", label = "CN" } },
            });
            return CoreReadHost.Http(new { pageState = "partial", hasMore = true, nextCursor = "page2", items = new[] { Card() } });
        });
        await using var service = new FilewayClientServices(host);
        var scope = (await ConnectAsync(service)).Scope;
        var query = new CinemaQuery(scope, "lib", "a&b", "comedy", "cn", 2020, 2025, "movie", true);
        var facets = await service.GetFacetsAsync(query, null, Token);
        Assert.Equal("comedy", Assert.Single(facets.Genres).Id);
        Assert.Equal("CN", Assert.Single(facets.Countries).Label);
        var page = await service.QueryAsync(query, null, Token);
        Assert.NotNull(page.NextCursor);
        Assert.Contains(host.Calls, c => c.Operation == "request" && CoreReadHost.Endpoint(c).EndsWith(
            "libraryId=lib&structureKind=movie&q=a%26b&genre=comedy&country=cn&yearFrom=2020&yearTo=2025&favorite=true", StringComparison.Ordinal));
        await Assert.ThrowsAsync<FilewayException>(() => service.QueryAsync(query with { YearFrom = 2021 }, page.NextCursor, Token));
        await Assert.ThrowsAsync<FilewayException>(() => service.QueryAsync(query with { YearFrom = 2026 }, null, Token));
        await Assert.ThrowsAsync<FilewayException>(() => service.SearchCollectionsAsync(scope, " ", null, null, Token));
    }

    [Fact]
    public async Task UnsupportedDiscoveryOrDeniedCardsNeverDispatch()
    {
        await using var host = Host(_ => throw new InvalidOperationException(), false);
        await using var service = new FilewayClientServices(host);
        var home = await ConnectAsync(service);
        var card = Assert.Single(Assert.Single(home.Rows).Page.Items);
        int before = host.Calls.Count;
        Assert.False(service.CanRemoveContinue(card.ContinueVersion!));
        Assert.False(service.GetDiscoveryCapabilities(home.Scope with { Source = CinemaSource.UGreen }).People);
        Assert.Null(service.GetFavorite(card));
        await Assert.ThrowsAsync<FilewayException>(() => service.GetFacetsAsync(new(home.Scope), null, Token));
        await Assert.ThrowsAsync<FilewayException>(() => service.SearchPeopleAsync(home.Scope, "人", null, null, Token));
        await Assert.ThrowsAsync<FilewayException>(() => service.GetFavoriteAsync(card.Ref, Token));
        Assert.Equal(before, host.Calls.Count);
    }

    [Fact]
    public async Task FavoriteReconcilesLostAcknowledgementAndUnfavoritesWithObservedRevision()
    {
        var writes = new List<JsonElement>();
        await using var host = Host(call =>
        {
            var p = call.Parameters!.Value;
            if (p.GetProperty("method").GetString() == "GET") return CoreReadHost.Http(new { revision = 3, favorite = true });
            writes.Add(p.GetProperty("body"));
            return writes.Count == 1 ? CoreReadHost.Http(new { code = "write_outcome_unknown" }, 503)
                : CoreReadHost.Http(new { revision = 4, favorite = false });
        });
        await using var service = new FilewayClientServices(host);
        var card = Assert.Single(Assert.Single((await ConnectAsync(service)).Rows).Page.Items);
        var initial = service.GetFavorite(card)!;
        var added = await service.SetFavoriteAsync(initial, true, Token);
        Assert.True(added.Favorite);
        Assert.Single(writes);
        await Assert.ThrowsAsync<FilewayException>(() => service.SetFavoriteAsync(initial, false, Token));
        var removed = await service.SetFavoriteAsync(added, false, Token);
        Assert.False(removed.Favorite);
        Assert.Equal(2, writes.Count);
        Assert.Equal(3, writes[1].GetProperty("expectedRevision").GetInt64());
        Assert.NotEqual(writes[0].GetProperty("operationId").GetString(), writes[1].GetProperty("operationId").GetString());
        Assert.False(writes[1].TryGetProperty("manualWatched", out _));
    }

    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public async Task RemoveContinueChecksExactVersionAndDoesNotReplayAnUnknownWrite(bool incomplete)
    {
        var writes = new List<JsonElement>();
        await using var host = Host(call =>
        {
            string path = CoreReadHost.Endpoint(call);
            if (path == Item + "/remove-continue")
            {
                writes.Add(call.Parameters!.Value.GetProperty("body"));
                return CoreReadHost.Http(new { code = "write_outcome_unknown" }, 503);
            }
            if (path == Root + "/home/rows/continue") return CoreReadHost.Http(new
            {
                state = "ready", id = "continue", endpoint = path, hasMore = incomplete,
            });
            if (path.StartsWith(Item + "/variants?", StringComparison.Ordinal)) return CoreReadHost.Http(new { items = new[] { Variant() } });
            throw new InvalidOperationException();
        });
        await using var service = new FilewayClientServices(host);
        var version = Assert.Single(Assert.Single((await ConnectAsync(service)).Rows).Page.Items).ContinueVersion!;
        Assert.True(service.CanRemoveContinue(version));
        Assert.False(service.CanRemoveContinue(version with { Id = "other" }));
        if (incomplete)
        {
            var error = await Assert.ThrowsAsync<FilewayException>(() => service.RemoveContinueAsync(version, Token));
            Assert.Equal(ErrorCode.OutcomeUnknown, error.Error.Code);
        }
        else await service.RemoveContinueAsync(version, Token);
        Assert.False(service.CanRemoveContinue(version));
        var body = Assert.Single(writes);
        Assert.Equal(Checkpoint, body.GetProperty("expectedRevision").GetString());
        Assert.Equal("cut", body.GetProperty("variantId").GetString());
        Assert.Equal("binding", body.GetProperty("bindingId").GetString());
    }
}
