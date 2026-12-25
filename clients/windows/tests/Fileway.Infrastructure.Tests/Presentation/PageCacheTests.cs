using System.Globalization;
using Fileway.App;
using Fileway.App.Views;
using Fileway.Core.Contracts;

namespace Fileway.Infrastructure.Tests.Presentation;

public sealed class PageCacheTests
{
    private static readonly AccountKey AccountA = new(Guid.Parse("11111111-1111-1111-1111-111111111111"), Guid.Parse("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"), "user-a");
    private static readonly AccountKey AccountB = new(Guid.Parse("22222222-2222-2222-2222-222222222222"), Guid.Parse("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"), "user-b");
    private static readonly PermissionSet FullPermissions = new(true, true, true, true, true, true, true, true);
    private static readonly PermissionSet ReadOnlyPermissions = new(true, false, false, false, false, false, false, false);
    private static readonly DateTimeOffset BaseTime = DateTimeOffset.Parse("2026-12-01T00:00:00Z", CultureInfo.InvariantCulture);

    private static ConnectionSession MakeSession(AccountKey account, Guid sessionId, PermissionSet permissions) =>
        new(sessionId, account, "测试空间", permissions, new ServerCapabilities());

    private static RemoteResourceRef MakeRef(AccountKey account, string wirePath, string name, string? version = "v1") =>
        new(account, wirePath, name, "/" + name.TrimStart('/'), version);

    private static RemoteFile MakeFile(AccountKey account, string wirePath, string name, bool isDir = false, long size = 100, string? version = "v1") =>
        new(MakeRef(account, wirePath, name, version), isDir, size, BaseTime, isDir ? null : "text/plain", Created: BaseTime.AddDays(-1));

    [Fact]
    public void BrowserDirectoryCacheIsolatesByAccountSessionAndPermissions()
    {
        var cache = new BrowserDirectoryCache(capacity: 8);
        var sessionA1 = MakeSession(AccountA, Guid.NewGuid(), FullPermissions);
        var sessionA2 = MakeSession(AccountA, Guid.NewGuid(), FullPermissions);
        var sessionReadOnly = MakeSession(AccountA, sessionA1.Id, ReadOnlyPermissions);
        var sessionB = MakeSession(AccountB, Guid.NewGuid(), FullPermissions);

        var dirA = MakeRef(AccountA, "/docs", "docs");
        var fileA = MakeFile(AccountA, "/docs/a.txt", "a.txt");
        cache.Set(sessionA1, dirA, [fileA]);

        Assert.True(cache.TryGet(sessionA1, dirA, out var hit));
        Assert.Single(hit.Items);
        Assert.Equal("a.txt", hit.Items[0].Resource.DisplayName);

        Assert.False(cache.TryGet(sessionA2, dirA, out _));
        Assert.False(cache.TryGet(sessionReadOnly, dirA, out _));
        Assert.False(cache.TryGet(sessionB, MakeRef(AccountB, "/docs", "docs"), out _));
    }

    [Fact]
    public void BrowserDirectoryCacheEvictsLeastRecentlyUsedAndRetainsViewState()
    {
        var cache = new BrowserDirectoryCache(capacity: 2);
        var session = MakeSession(AccountA, Guid.NewGuid(), FullPermissions);
        var d1 = MakeRef(AccountA, "/d1", "d1");
        var d2 = MakeRef(AccountA, "/d2", "d2");
        var d3 = MakeRef(AccountA, "/d3", "d3");

        cache.Set(session, d1, [MakeFile(AccountA, "/d1/1.txt", "1.txt")]);
        cache.Set(session, d2, [MakeFile(AccountA, "/d2/2.txt", "2.txt")]);

        // Promote d1 so d2 becomes least recently used.
        Assert.True(cache.TryGet(session, d1, out _));
        var viewState = new BrowserDirectoryCache.DirectoryViewState(
            "abc",
            new Dictionary<string, BrowserFolderHistory.Mark>(),
            null,
            new BrowserPreferences());
        cache.RememberViewState(session, d1, viewState);

        cache.Set(session, d3, [MakeFile(AccountA, "/d3/3.txt", "3.txt")]);

        Assert.Equal(2, cache.Count);
        Assert.False(cache.TryGet(session, d2, out _));
        Assert.True(cache.TryGet(session, d1, out var hit1));
        Assert.Equal("abc", hit1.ViewState?.Filter);
        Assert.True(cache.TryGet(session, d3, out _));
    }

    [Fact]
    public void BrowserDirectoryCacheDetectsEquivalenceAndChanges()
    {
        var f1 = MakeFile(AccountA, "/docs/a.txt", "a.txt", size: 100);
        var f2 = MakeFile(AccountA, "/docs/b.txt", "b.txt", size: 200);
        var f1Copy = MakeFile(AccountA, "/docs/a.txt", "a.txt", size: 100);
        var f1Resized = MakeFile(AccountA, "/docs/a.txt", "a.txt", size: 101);

        Assert.True(BrowserDirectoryCache.AreEquivalent([f1, f2], [f1Copy, f2]));
        Assert.True(BrowserDirectoryCache.AreEquivalentUnordered([f1, f2], [f2, f1Copy]));
        Assert.False(BrowserDirectoryCache.AreEquivalent([f1, f2], [f1Resized, f2]));
        Assert.False(BrowserDirectoryCache.AreEquivalentUnordered([f1, f2], [f1Resized, f2]));
        Assert.False(BrowserDirectoryCache.AreEquivalentUnordered([f1, f2], [f1]));
    }

    [Fact]
    public void CinemaPageCacheClearsOnScopeChangeAndDetectsProgressDiffs()
    {
        var scope1 = new CinemaScope(AccountA, Guid.NewGuid(), CinemaSource.Fileway);
        var scope2 = new CinemaScope(AccountA, scope1.SessionId, CinemaSource.UGreen);
        var cache = new CinemaPageCache(maxCatalogs: 2, maxDetails: 2);

        var itemRef = new CinemaItemRef(scope1, "lib1", "m1", "movie");
        var card1 = new CinemaCard(itemRef, "Sample", 2026, "Overview", null, null, 8.5, TimeSpan.FromMinutes(100), true, "available", Progress: 0.25);
        var card1Same = card1 with { };
        var card1Progressed = card1 with { Progress = 0.55 };

        var home1 = new CinemaHome(scope1, "ready", [], [new CinemaRow("continue", "loaded", new([card1]))], true, false);
        cache.SetHome(scope1, home1);

        Assert.True(cache.TryGetHome(scope1, out var hitHome));
        Assert.True(CinemaPageCache.AreHomeEquivalent(
            hitHome,
            new CinemaPageCache.HomeSnapshot(home1 with { Rows = [new CinemaRow("continue", "loaded", new([card1Same]))] }, [], DateTimeOffset.UtcNow)));
        Assert.False(CinemaPageCache.AreHomeEquivalent(
            hitHome,
            new CinemaPageCache.HomeSnapshot(home1 with { Rows = [new CinemaRow("continue", "loaded", new([card1Progressed]))] }, [], DateTimeOffset.UtcNow)));

        // Switching scope clears cached data completely.
        var home2 = new CinemaHome(scope2, "ready", [], [], true, false);
        cache.SetHome(scope2, home2);
        Assert.False(cache.TryGetHome(scope1, out _));
        Assert.True(cache.TryGetHome(scope2, out _));
    }

    [Fact]
    public void CinemaPageCacheCachesDetailAndSeasonEpisodes()
    {
        var scope = new CinemaScope(AccountA, Guid.NewGuid(), CinemaSource.Fileway);
        var cache = new CinemaPageCache();
        var itemRef = new CinemaItemRef(scope, "lib1", "s1", "series");
        var card = new CinemaCard(itemRef, "Series", 2026, "Desc", null, null, 9.0, null, true, "available");
        var season = new CinemaSeason(itemRef, "season-1", 1, "第 1 季");
        var detail = new CinemaDetail(card, [], [season], CanDownload: true, CanFavorite: true, CanManage: false);
        var ep1 = new CinemaCard(new CinemaItemRef(scope, "lib1", "e1", "episode"), "Ep 1", 2026, null, null, null, null, TimeSpan.FromMinutes(45), true, "available", SeasonNumber: 1, EpisodeNumber: 1);

        cache.SetDetail(scope, detail);
        cache.SetSeasonEpisodes(scope, itemRef, season.Id, [ep1]);

        Assert.True(cache.TryGetDetail(scope, itemRef, out var hit));
        Assert.True(CinemaPageCache.AreDetailEquivalent(detail, hit.Detail));
        Assert.True(hit.Seasons.TryGetValue(season.Id, out var cachedEpisodes));
        Assert.Single(cachedEpisodes);
        Assert.True(CinemaPageCache.AreCardsEquivalent([ep1], cachedEpisodes));
    }
}
