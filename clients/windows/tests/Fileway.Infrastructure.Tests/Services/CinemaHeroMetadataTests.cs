using Fileway.Core.Contracts;
using Fileway.Infrastructure.Services;

namespace Fileway.Infrastructure.Tests.Services;

public sealed class CinemaHeroMetadataTests
{
    private static readonly string[] Plot = ["越过极夜。"];
    private const string Root = "/api/media-library/v1";
    private static CancellationToken Token => TestContext.Current.CancellationToken;

    [Fact]
    public async Task HeroCaptionsReflectOnlyValidOptionalCatalogFields()
    {
        var cards = new object[]
        {
            new
            {
                @ref = new { libraryId = "lib", itemId = "series" }, structureKind = "series", title = "极夜航线",
                availability = "available", originalTitle = "  POLAR PASSAGE  ",
                contentCategories = new object?[] { "悬疑", null, 17, "  ", "悬疑 ", "冒险", "科幻", "奇幻" },
                episodes = new { available = 8 },
            },
            new
            {
                @ref = new { libraryId = "lib", itemId = "missing" }, structureKind = "movie", title = "无副标题",
                availability = "available",
            },
            new
            {
                @ref = new { libraryId = "lib", itemId = "invalid" }, structureKind = "movie", title = "保留原名",
                availability = "available", originalTitle = "A\nB", contentCategories = "not-an-array",
            },
        };
        await using var host = new CoreReadHost
        {
            Dispatch = (call, _) => Task.FromResult(CoreReadHost.Http(new
            {
                state = "ready",
                hero = new { id = "hero", state = "ready", endpoint = Root + "/home/rows/hero", items = cards },
            })),
        };
        await using var service = new FilewayClientServices(host);
        var session = await service.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        var home = await service.GetHomeAsync(new(session.Account, session.Id, CinemaSource.Fileway), Token);
        var items = Assert.Single(home.Rows).Page.Items;
        Assert.Equal(3, items.Count);
        Assert.Equal("POLAR PASSAGE", items[0].OriginalTitle);
        Assert.Equal("悬疑 / 冒险 / 科幻", items[0].GenreLabel);
        Assert.Equal(8, items[0].EpisodeCount);
        Assert.False(items[0].CanPlay);
        Assert.Null(items[0].ContinueVersion);
        Assert.All(items.Skip(1), item =>
        {
            Assert.Null(item.OriginalTitle);
            Assert.Null(item.GenreLabel);
            Assert.Null(item.Overview);
        });
    }

    [Theory]
    [InlineData(false, false, "越过极夜。")]
    [InlineData(true, false, null)]
    [InlineData(false, true, null)]
    public async Task SynopsisIsOneBoundedReadAndRespectsPartialAndExplicitClear(bool clear, bool partial, string? expected)
    {
        int reads = 0;
        await using var host = new CoreReadHost
        {
            Dispatch = (call, _) =>
            {
                Assert.Equal(Root + "/libraries/lib/items/series", CoreReadHost.Endpoint(call));
                reads++;
                return Task.FromResult(CoreReadHost.Http(new
                {
                    item = new { libraryId = "lib", id = "series" },
                    card = new { @ref = new { libraryId = "lib", itemId = "series" }, structureKind = "series" },
                    pageState = partial ? "partial" : "ready", nextCursor = "cursor",
                    fields = new { plot = new { explicitClear = clear, values = Plot } },
                }));
            },
        };
        await using var service = new FilewayClientServices(host);
        var session = await service.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        var scope = new CinemaScope(session.Account, session.Id, CinemaSource.Fileway);
        var item = new CinemaItemRef(scope, "lib", "series", "series");
        Assert.Equal(expected, await service.GetSynopsisAsync(item, Token));
        Assert.Null(await service.GetSynopsisAsync(item with { Scope = scope with { Source = CinemaSource.UGreen } }, Token));
        await Assert.ThrowsAsync<FilewayException>(() =>
            service.GetSynopsisAsync(item with { Scope = scope with { SessionId = Guid.NewGuid() } }, Token));
        Assert.Equal(1, reads);
    }

    [Theory]
    [InlineData("other", "lib", "series", "lib", "series")]
    [InlineData("series", "other", "series", "lib", "series")]
    [InlineData("series", "lib", "other", "lib", "series")]
    [InlineData("series", "lib", "series", "other", "series")]
    [InlineData("series", "lib", "series", "lib", "episode")]
    public async Task SynopsisRejectsMismatchedIdentity(string id, string library, string cardId, string cardLibrary, string kind)
    {
        await using var host = new CoreReadHost
        {
            Dispatch = (call, _) => Task.FromResult(CoreReadHost.Http(new
            {
                item = new { libraryId = library, id },
                card = new { @ref = new { libraryId = cardLibrary, itemId = cardId }, structureKind = kind },
                fields = new { plot = new { values = Plot } },
            })),
        };
        await using var service = new FilewayClientServices(host);
        var session = await service.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        var scope = new CinemaScope(session.Account, session.Id, CinemaSource.Fileway);
        var error = await Assert.ThrowsAsync<FilewayException>(() => service.GetSynopsisAsync(new(scope, "lib", "series", "series"), Token));
        Assert.Equal(ErrorCode.SourceChanged, error.Error.Code);
    }

    private static readonly string Revision = new('a', 43);

    private static object Entry(string id, string kind, string display) => new
    {
        card = new { @ref = new { libraryId = "lib", itemId = id }, structureKind = kind, title = "原题",
            availability = "available", canActions = new { play = true, resume = true } },
        displayTitle = display, positionMs = 30000, durationMs = 180000, revision = Revision,
        variant = new { itemId = id, variantId = "cut", editionId = "edition", bindingId = "binding", sourceFileId = "file",
            fileRevision = 1, identityEpoch = 1, displayName = "影片.mkv", weakIdentity = false },
    };

    private static object ContinueHome(object entry) => new
    {
        state = "ready",
        rows = new[] { new { id = "continue", state = "ready", endpoint = Root + "/home/rows/continue", continuing = new[] { entry } } },
    };

    [Theory]
    [InlineData("同名 · 第 3 集 · 原题", "同名", 3)]
    [InlineData("同名 · 第 9 集 · 副题 · 第 3 集 · 原题", "同名 · 第 9 集 · 副题", 3)]
    [InlineData("同名 · 第 3 集 · 标题不一致", null, null)]
    [InlineData("同名 · 第 n 集 · 原题", null, null)]
    [InlineData("同名 · 第 0 集 · 原题", null, null)]
    [InlineData("原题", null, null)]
    public async Task ContinueDisplayStaysPresentational(string display, string? series, int? number)
    {
        await using var host = new CoreReadHost
        {
            Dispatch = (call, _) => Task.FromResult(CoreReadHost.Http(ContinueHome(Entry("ep", "episode", display)))),
        };
        await using var service = new FilewayClientServices(host);
        var session = await service.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        var home = await service.GetHomeAsync(new(session.Account, session.Id, CinemaSource.Fileway), Token);
        var card = Assert.Single(Assert.Single(home.Rows).Page.Items);
        Assert.Equal(display, card.Title);
        Assert.Equal(series, card.ContinueCaption?.SeriesTitle);
        Assert.Equal(number, card.ContinueCaption?.Number);
        Assert.Null(card.EpisodeNumber);
        Assert.Equal("ep", card.Ref.ItemId);
        Assert.Same(card.Ref, card.ContinueVersion?.Item);
    }

    [Fact]
    public async Task MovieResumeUsesScopeAndExactVersionWithoutExtraReads()
    {
        int reads = 0;
        await using var host = new CoreReadHost
        {
            Dispatch = (call, _) =>
            {
                reads++;
                return Task.FromResult(CoreReadHost.Http(ContinueHome(Entry("film", "movie", "同名"))));
            },
        };
        await using var service = new FilewayClientServices(host);
        var session = await service.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        var scope = new CinemaScope(session.Account, session.Id, CinemaSource.Fileway);
        var home = await service.GetHomeAsync(scope, Token);
        var original = Assert.Single(Assert.Single(home.Rows).Page.Items);
        var card = original with { ContinueVersion = null, Ref = original.Ref with { } };
        Assert.Same(original.ContinueVersion, (await service.GetHeroResumeAsync(card, Token))?.Version);
        Assert.Null(await service.GetHeroResumeAsync(card with { Ref = card.Ref with { LibraryId = "other" } }, Token));
        Assert.Null(await service.GetHeroResumeAsync(card with { Ref = card.Ref with { ItemId = "other" } }, Token));
        Assert.Null(await service.GetHeroResumeAsync(card with { CanPlay = false }, Token));
        Assert.Null(await service.GetHeroResumeAsync(card with { Availability = "offline" }, Token));
        Assert.Equal(1, reads);
    }

    [Theory]
    [InlineData("ready", true, 2)]
    [InlineData("no-candidates", false, 0)]
    [InlineData("different-library", false, 0)]
    [InlineData("large", false, 0)]
    [InlineData("more-seasons", false, 1)]
    [InlineData("partial", false, 1)]
    [InlineData("other-parent", false, 2)]
    [InlineData("different-season-number", false, 2)]
    [InlineData("partial-episodes", false, 2)]
    [InlineData("no-play", false, 2)]

    public async Task SeriesResumeRequiresCompleteMembershipProof(string mode, bool allowed, int reads)
    {
        int probes = 0;
        const string path = Root + "/libraries/lib/items/series";
        await using var host = new CoreReadHost();
        await using var service = new FilewayClientServices(host);
        var session = await service.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        var scope = new CinemaScope(session.Account, session.Id, CinemaSource.Fileway);
        bool resetting = false;
        host.Dispatch = (call, _) => Task.FromResult(Response(CoreReadHost.Endpoint(call)));
        object Response(string endpoint)
        {

            if (endpoint == Root + "/home")
                return CoreReadHost.Http(resetting ? new { state = "ready" } : ContinueHome(Entry("episode", "episode", "同名 · 第 99 集 · 原题")));
            probes++;
            if (endpoint == path + "/seasons?limit=2")
                return CoreReadHost.Http(new
                {
                    pageState = mode == "partial" ? "partial" : "ready", hasMore = mode == "more-seasons",
                    items = new[] { new
                    {
                        seasonId = "s1", number = 1, label = "第一季", orderId = "order",
                        card = new { @ref = new { libraryId = "lib", itemId = "s1" }, structureKind = "season" },
                    } },
                });
            Assert.Equal(path + "/episodes?seasonId=s1&limit=32&orderId=order", endpoint);
            string id = mode == "other-parent" ? "different-episode" : "episode";
            return CoreReadHost.Http(new
            {
                pageState = mode == "partial-episodes" ? "partial" : "ready", hasMore = false,
                items = new[] { new
                {
                    seasonId = "s1", seasonNumber = mode == "different-season-number" ? 2 : 1,
                    episodeId = id, episodeNumber = 3, orderId = "order",
                    card = new { @ref = new { libraryId = "lib", itemId = id }, structureKind = "episode", title = "原题",
                        availability = "available", canActions = new { play = mode != "no-play" } },
                } },
            });
        }
        var card = new CinemaCard(new(scope, mode == "different-library" ? "other" : "lib", "series", "series"),
            "同名", null, null, null, null, null, null, false, "available", mode == "large" ? 33 : 1);
        var home = mode == "no-candidates" ? null : await service.GetHomeAsync(scope, Token);
        var resume = await service.GetHeroResumeAsync(card, Token);
        Assert.Equal(reads, probes);
        if (allowed)
        {
            var original = Assert.Single(Assert.Single(home!.Rows).Page.Items);
            Assert.NotNull(resume);
            Assert.Same(original.ContinueVersion, resume.Version);
            Assert.Equal(3, resume.EpisodeNumber); // never trust the localized "第 99 集" caption
            Assert.Same(resume.Version, resume.Queue?.Find(resume.Version.Item)?.ContinueVersion);
            resetting = true;
            await service.GetHomeAsync(scope, Token);
            Assert.Null(await service.GetHeroResumeAsync(card, Token));
        }
        else Assert.Null(resume);
    }
}
