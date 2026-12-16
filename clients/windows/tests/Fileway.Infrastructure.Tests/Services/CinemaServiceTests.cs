using System.Text;
using System.Text.Json;
using Fileway.Core.Contracts;
using Fileway.Infrastructure.Ipc;
using Fileway.Infrastructure.Services;
using Fileway.Infrastructure.Tests.Ipc;

namespace Fileway.Infrastructure.Tests.Services;

public sealed class CinemaServiceTests
{
    private static CancellationToken Token => TestContext.Current.CancellationToken;
    private const string Root = "/api/media-library/v1";
    private const string Item = Root + "/libraries/library/items/film";
    private const string GreenItem = Root + "/ugreen/libraries/7/items/99";
    private static readonly string Revision = new('a', 43);
    private static FixtureResponse Json(object value) => new(200, JsonSerializer.SerializeToUtf8Bytes(value));

    [Fact]
    public async Task RealHostCarriesWatchOnlyArtworkRangeCheckpointRenewalAndClose()
    {
        var card = new
        {
            @ref = new { libraryId = "library", itemId = "film" }, structureKind = "movie", title = "影片",
            availability = "available", canActions = new { play = true, resume = true },
            artwork = new { assetId = "poster", endpoint = Item + "/artwork/poster" },
        };
        var variant = new
        {
            itemId = "film", variantId = "v", editionId = "edition", bindingId = "binding", sourceFileId = "source",
            fileRevision = 4, identityEpoch = 2, displayName = "fixture.mkv", weakIdentity = false,
        };
        long now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        string? admission = null, renewal = null, progress = null;
        bool closed = false;
        await using var fixture = new HttpFixture(request =>
        {
            string target = request.Target[4..];
            switch (target)
            {
                case "/api/login": return new(200, Encoding.UTF8.GetBytes(CoreReadHost.Jwt()), "text/plain");
                case "/api/users/7": return Json(new { id = 7, username = "fixture", perm = new { download = false, admin = false } });
                case "/api/client-capabilities": return Json(new { authMethod = "json", catalogWatchProgressV1 = true });
                case Root + "/home":
                    return Json(new
                    {
                        state = "ready", libraries = new[] { new { id = "library", name = "电影" } },
                        rows = new[] { new { id = "continue", state = "ready", endpoint = Root + "/home/rows/continue", items = new[] { card },
                            continuing = new[] { new { card, variant, revision = Revision, positionMs = 30000, durationMs = 180000 } } } },
                    });
                case Item + "/artwork/poster": return new(200, [1, 2, 3], "image/png");
                case Item + "/playback-resolutions":
                    admission = request.Body;
                    return Json(new
                    {
                        variant.itemId, variant.variantId, variant.editionId, variant.sourceFileId, variant.fileRevision,
                        variant.identityEpoch, variant.weakIdentity, sessionId = "session", leaseId = "lease", leaseGeneration = 1,
                        endpoint = Root + "/streams/lease/original", expiresAt = now + 300000, renewAfter = now + 200000,
                        watchProgress = new { sequence = 0, positionMs = 30000 },
                    });
                case Root + "/streams/lease/original":
                    return request.Headers.TryGetValue("Range", out string? range) && range == "bytes=1-2"
                        ? new(206, [2, 3], "video/mp4", new Dictionary<string, string> { ["Content-Range"] = "bytes 1-2/3" })
                        : new(400, []);
                case Root + "/playback-sessions/session/renew":
                    renewal = request.Body;
                    return Json(new { sessionId = "session", leaseId = "lease", leaseGeneration = 2,
                        expiresAt = now + 400000, renewAfter = now + 300000 });
                case Root + "/playback-sessions/session/progress":
                    progress = request.Body;
                    return Json(new { sequence = 1, positionMs = 90000 });
                case Root + "/playback-sessions/session":
                    closed = request.Method == "DELETE";
                    return new(204, []);
                default: return new(404, []);
            }
        });
        await using var host = await GoHostClient.StartAsync(HarnessFixture.RealOptions, Token);
        await using var service = new FilewayClientServices(host);
        var session = await service.ConnectAsync(CoreReadHost.Profile() with { BaseAddress = new Uri(fixture.BaseUrl + "/nas") }, CoreReadHost.Login, Token);
        var scope = new CinemaScope(session.Account, session.Id, CinemaSource.Fileway);
        var home = await service.GetHomeAsync(scope, Token);
        var movie = Assert.Single(Assert.Single(home.Rows).Page.Items);
        await using var image = await service.OpenArtworkAsync(movie.Poster!, Token);
        Assert.Equal(3, image.Length);
        Assert.False(session.Permissions.Download);
        await using (var play = await service.OpenPlaybackAsync(movie.ContinueVersion!, false, Token))
        {
            Assert.Equal(TimeSpan.FromSeconds(30), play.ResumePosition);
            Assert.Equal("127.0.0.1", play.StreamUri.Host);
            using var http = new HttpClient(new SocketsHttpHandler { UseProxy = false, AllowAutoRedirect = false });
            http.DefaultRequestHeaders.Range = new(1, 2);
            Assert.Equal(new byte[] { 2, 3 }, await http.GetByteArrayAsync(play.StreamUri, Token));
            await play.RenewAsync(Token);
            Assert.Equal(DateTimeOffset.FromUnixTimeMilliseconds(now + 400000), play.ExpiresAt);
            Assert.Equal(TimeSpan.FromSeconds(90), await play.ReportAsync(TimeSpan.FromSeconds(90), TimeSpan.FromMinutes(3), false, Token));
        }
        Assert.True(closed);
        using var sent = JsonDocument.Parse(admission!);
        Assert.Equal(Revision, sent.RootElement.GetProperty("continueRevision").GetString());
        Assert.True(sent.RootElement.GetProperty("watchProgress").GetBoolean());
        Assert.Contains("expectedLeaseGeneration", renewal, StringComparison.Ordinal);
        Assert.Contains("positionMs", progress, StringComparison.Ordinal);
        var denied = await Assert.ThrowsAsync<FilewayException>(() => service.GetHomeAsync(scope with { Source = CinemaSource.UGreen }, Token));
        Assert.Equal(ErrorCode.PermissionDenied, denied.Error.Code);
        await using var stale = await service.OpenPlaybackAsync(movie.ContinueVersion!, false, Token);
        await service.DisconnectAsync(session.Account, Token);
        using var loopback = new HttpClient(new SocketsHttpHandler { UseProxy = false, AllowAutoRedirect = false });
        using var rejected = await loopback.GetAsync(stale.StreamUri, Token);
        Assert.Equal(System.Net.HttpStatusCode.Gone, rejected.StatusCode);
        var retired = await Assert.ThrowsAsync<FilewayException>(() => stale.RenewAsync(Token));
        Assert.Equal(ErrorCode.SourceChanged, retired.Error.Code);
    }

    [Theory]
    [InlineData(true)]
    [InlineData(false)]
    public async Task GreenEpisodesPinVersionAndNeverReplayUnknownWrites(bool verified)
    {
        int reports = 0;
        await using var host = new CoreReadHost
        {
            Download = false,
            Dispatch = (call, _) =>
            {
                if (call.Operation == "asset") return Task.FromResult<object>("http://127.0.0.1:12345/stream/local");
                if (call.Operation == "revoke") return Task.FromResult<object>(new { });
                switch (CoreReadHost.Endpoint(call))
                {
                    case GreenItem + "?type=2":
                        return Task.FromResult(CoreReadHost.Http(new
                        {
                            video = new { id = 99, libraryId = 7, type = 2, name = "剧集" }, revision = 3,
                            files = new[]
                            {
                                new { id = 1, season = 1, episode = 1, episodeId = 10, duration = 180, version = "one" },
                                new { id = 2, season = 2, episode = 1, episodeId = 20, duration = 180, version = "two" },
                                new { id = 3, season = 2, episode = 1, episodeId = 20, duration = 180, version = "three" },
                            }, progressReadVerified = verified, progressWrite = verified, progressFileId = 3, progressMs = 30000,
                        }));
                    case GreenItem + "/playback?type=2":
                        return Task.FromResult(CoreReadHost.Http(new { url = Root + "/ugreen/streams/stream", sessionId = "session",
                            expiresAt = DateTimeOffset.UtcNow.AddMinutes(10), progressWrite = verified,
                            leaseId = "stream", leaseGeneration = 1, renewAfter = DateTimeOffset.UtcNow.AddMinutes(8) }));
                    case Root + "/ugreen/streams/stream/renew":
                        return Task.FromResult(CoreReadHost.Http(new { leaseId = "stream", leaseGeneration = 2,
                            expiresAt = DateTimeOffset.UtcNow.AddMinutes(18), renewAfter = DateTimeOffset.UtcNow.AddMinutes(16) }));
                    case Root + "/ugreen/streams/stream":
                        return Task.FromResult(CoreReadHost.Http(null, 204));
                    case Root + "/ugreen/playback-sessions/session/progress":
                        reports++;
                        return Task.FromResult(CoreReadHost.Http(new { code = "write_outcome_unknown" }, 409));
                    default: throw new InvalidOperationException();
                }
            },
        };
        await using var service = new FilewayClientServices(host);
        var session = await service.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        var scope = new CinemaScope(session.Account, session.Id, CinemaSource.UGreen);
        var detail = await service.GetDetailAsync(new(scope, "7", "99", "series"), Token);
        Assert.Equal(verified ? 2 : null, detail.Card.SeasonNumber);
        Assert.Equal(verified ? 1 : null, detail.Card.EpisodeNumber);
        Assert.Equal(verified ? "3" : null, detail.Card.ContinueVersion?.Id);
        Assert.Equal(verified ? 20L : null, detail.Card.ContinueVersion?.Item.EpisodeId);
        var episode = Assert.Single((await service.GetEpisodesAsync(detail.Seasons[1], null, Token)).Items);
        Assert.Equal(verified ? "3" : null, episode.ContinueVersion?.Id);
        var direct = await service.GetDetailAsync(episode.Ref, Token);
        Assert.Equal(verified ? "3" : null, direct.Card.ContinueVersion?.Id);
        Assert.Equal(verified ? TimeSpan.FromSeconds(30) : null, direct.Card.Position);
        var versions = (await service.GetVersionsAsync(episode.Ref, null, Token)).Items;
        Assert.Equal(2, versions.Count);
        Assert.Null(versions[0].Position);
        var invalid = await Assert.ThrowsAsync<FilewayException>(() => service.OpenPlaybackAsync(versions[1] with { Id = "1" }, false, Token));
        Assert.Equal(ErrorCode.SourceChanged, invalid.Error.Code);
        await using var playback = await service.OpenPlaybackAsync(versions[1], false, Token);
        var request = Assert.Single(host.Calls, x => x.Operation == "request" && CoreReadHost.Endpoint(x) == GreenItem + "/playback?type=2");
        var body = request.Parameters!.Value.GetProperty("body");
        Assert.Equal(20, body.GetProperty("episodeId").GetInt32());
        Assert.Equal(3, body.GetProperty("expectedRevision").GetInt32());
        Assert.Equal("three", body.GetProperty("version").GetString());
        Assert.Equal(verified, playback.CanWriteProgress);
        DateTimeOffset firstExpiry = playback.ExpiresAt;
        await playback.RenewAsync(Token);
        Assert.True(playback.ExpiresAt > firstExpiry);
        Assert.Equal(verified ? TimeSpan.FromSeconds(30) : null, playback.ResumePosition);
        Task<TimeSpan> Report() => playback.ReportAsync(TimeSpan.FromSeconds(90), TimeSpan.FromSeconds(180), false, Token);
        if (verified) Assert.Equal(ErrorCode.OutcomeUnknown, (await Assert.ThrowsAsync<FilewayException>(Report)).Error.Code);
        Assert.Equal(ErrorCode.CapabilityMissing, (await Assert.ThrowsAsync<FilewayException>(Report)).Error.Code);
        Assert.Equal(verified ? 1 : 0, reports);
    }

    [Fact]
    public async Task SearchContinuationIsBoundToQuerySessionAndGreenRevision()
    {
        int pages = 0;
        await using var host = new CoreReadHost
        {
            Dispatch = (call, _) =>
            {
                pages++;
                return Task.FromResult(CoreReadHost.Http(new
                {
                    revision = pages, hasMore = true,
                    movies = new[] { new { id = 5, libraryId = 7, type = 1, name = "同名" },
                        new { id = 6, libraryId = 8, type = 1, name = "同名" } },
                }));
            },
        };
        await using var service = new FilewayClientServices(host);
        var connection = await service.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        var scope = new CinemaScope(connection.Account, connection.Id, CinemaSource.UGreen);
        var first = await service.SearchAsync(scope, "同名", null, Token);
        Assert.NotNull(first.NextCursor);
        Assert.Equal(2, first.Items.Count);
        Assert.NotEqual(first.Items[0].Ref.LibraryId, first.Items[1].Ref.LibraryId);
        await Assert.ThrowsAsync<FilewayException>(() => service.SearchAsync(scope, "其他", first.NextCursor, Token));
        await Assert.ThrowsAsync<FilewayException>(() => service.SearchAsync(scope with { SessionId = Guid.NewGuid() }, "同名", null, Token));
        Assert.Equal(1, pages);
        var stale = await Assert.ThrowsAsync<FilewayException>(() => service.SearchAsync(scope, "同名", first.NextCursor, Token));
        Assert.Equal(ErrorCode.SourceChanged, stale.Error.Code);
        Assert.Equal(2, pages);
    }

    [Fact]
    public async Task DoesNotLeaseUntrustedCatalogAddressesOrCopiedArtwork()
    {
        await using var host = new CoreReadHost
        {
            Dispatch = (_, _) => Task.FromResult(CoreReadHost.Http(new
            {
                items = new[] { new { @ref = new { libraryId = "lib", itemId = "id" }, structureKind = "movie",
                    title = "电影", availability = "available",
                    artwork = new { assetId = "asset", endpoint = "https://fixture.invalid/asset" } } },
            })),
        };
        await using var service = new FilewayClientServices(host);
        var session = await service.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        var scope = new CinemaScope(session.Account, session.Id, CinemaSource.Fileway);
        var invalid = await Assert.ThrowsAsync<FilewayException>(() => service.SearchAsync(scope, "电影", null, Token));
        Assert.Equal(ErrorCode.ProtocolMismatch, invalid.Error.Code);
        await Assert.ThrowsAsync<FilewayException>(() => service.OpenArtworkAsync(new(scope, "asset"), Token));
        Assert.DoesNotContain(host.Calls, x => x.Operation == "asset");
    }

    [Fact]
    public async Task LocalResumeRequiresConfirmedEpisodeParentAndClearsWhenHomeDropsCheckpoint()
    {
        const string series = Root + "/libraries/library/items/series";
        const string episode = Root + "/libraries/library/items/second";
        static object Card(string item, string kind) => new
        {
            @ref = new { libraryId = "library", itemId = item }, structureKind = kind, title = "同名",
            canActions = new { play = kind == "episode", resume = true }, availability = "available",
        };
        var row = new
        {
            id = "continue", state = "ready", endpoint = Root + "/home/rows/continue",
            continuing = new[] { new
            {
                card = Card("second", "episode"), positionMs = 30000, durationMs = 180000, revision = Revision,
                variant = new { itemId = "second", variantId = "versionB", editionId = "editionB",
                    bindingId = "binding", sourceFileId = "fileB", fileRevision = 4, identityEpoch = 2,
                    displayName = "同名", weakIdentity = false },
            } },
        };
        string parent = "season2";
        bool include = true;
        await using var host = new CoreReadHost
        {
            Dispatch = (call, _) => Task.FromResult(CoreReadHost.Http(CoreReadHost.Endpoint(call) switch
            {
                Root + "/home" => new { state = "ready", rows = include ? new[] { row } : [] },
                series => new { item = new { id = "series", libraryId = "library" }, card = Card("series", "series") },
                series + "/seasons?limit=100" => new { items = new[]
                {
                    new { seasonId = "season1", number = 1, label = "第一季", orderId = "order", card = Card("season1", "season") },
                    new { seasonId = "season2", number = 2, label = "第二季", orderId = "order", card = Card("season2", "season") },
                } },
                episode => new { item = new { id = "second", libraryId = "library", kind = "episode", parentId = parent },
                    card = Card("second", "episode") },
                series + "/episodes?seasonId=season2&limit=100&orderId=order" => new { items = new[] { new
                {
                    seasonId = "season2", episodeId = "second", seasonNumber = 2, episodeNumber = 1,
                    orderId = "order", progress = 1d/6, card = Card("second", "episode"),
                } } },
                _ => throw new InvalidOperationException(),
            })),
        };
        await using var service = new FilewayClientServices(host);
        var session = await service.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        var scope = new CinemaScope(session.Account, session.Id, CinemaSource.Fileway);
        var item = new CinemaItemRef(scope, "library", "series", "series");
        var home = await service.GetHomeAsync(scope, Token);
        var original = Assert.Single(Assert.Single(home.Rows).Page.Items).ContinueVersion;
        Assert.NotNull(original);
        var detail = await service.GetDetailAsync(item, Token);
        Assert.Equal(2, detail.Card.SeasonNumber);
        Assert.Same(original, detail.Card.ContinueVersion);
        var season = detail.Seasons[1];
        var target = Assert.Single((await service.GetEpisodesAsync(season, null, Token)).Items);
        Assert.Same(original, target.ContinueVersion);
        Assert.Equal(1, target.EpisodeNumber);
        Assert.Equal(TimeSpan.FromSeconds(30), target.Position);
        parent = "otherSeason";
        Assert.Null((await service.GetDetailAsync(item, Token)).Card.ContinueVersion);
        include = false;
        _ = await service.GetHomeAsync(scope, Token);
        var noProof = Assert.Single((await service.GetEpisodesAsync(season, null, Token)).Items);
        Assert.Null(noProof.ContinueVersion);
        Assert.Null(noProof.Position);
    }

    [Fact]
    public async Task ExpiredOrWrongVersionDoesNotAcquireAStreamAndUnconfirmedProgressStops()
    {
        bool expired = true;
        int writes = 0;
        await using var host = new CoreReadHost
        {
            Dispatch = (call, _) =>
            {
                if (call.Operation == "asset") return Task.FromResult<object>("http://127.0.0.1:12345/stream/local");
                if (call.Operation == "revoke") return Task.FromResult<object>(new { });
                return Task.FromResult(CoreReadHost.Endpoint(call) switch
                {
                    GreenItem + "?type=1" => CoreReadHost.Http(new
                    {
                        video = new { id = 99, libraryId = 7, type = 1, name = "影片" }, revision = 3,
                        files = new[] { new { id = 1, duration = 180, version = "version" } },
                        progressReadVerified = true, progressWrite = true, progressFileId = 1, progressMs = 180000,
                    }),
                    GreenItem + "/playback?type=1" => CoreReadHost.Http(new
                    {
                        url = Root + "/ugreen/streams/stream", sessionId = "session", progressWrite = true,
                        expiresAt = DateTimeOffset.UtcNow.AddMinutes(expired ? -1 : 10),
                    }),
                    Root + "/ugreen/playback-sessions/session/progress" => CoreReadHost.Http(new
                    {
                        sequence = ++writes, synced = true, positionMs = 1000,
                    }),
                    _ => throw new InvalidOperationException(),
                });
            },
        };
        await using var service = new FilewayClientServices(host);
        var session = await service.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        var scope = new CinemaScope(session.Account, session.Id, CinemaSource.UGreen);
        var movie = new CinemaItemRef(scope, "7", "99", "movie", ConnectionRevision: 3);
        var changed = await Assert.ThrowsAsync<FilewayException>(() =>
            service.GetVersionsAsync(movie with { ConnectionRevision = 2 }, null, Token));
        Assert.Equal(ErrorCode.SourceChanged, changed.Error.Code);
        var version = Assert.Single((await service.GetVersionsAsync(movie, null, Token)).Items);
        Assert.Null(version.Position);
        var stale = await Assert.ThrowsAsync<FilewayException>(() => service.OpenPlaybackAsync(version, false, Token));
        Assert.Equal(ErrorCode.SourceChanged, stale.Error.Code);
        Assert.DoesNotContain(host.Calls, x => x.Operation == "asset");
        expired = false;
        await using var playback = await service.OpenPlaybackAsync(version, false, Token);
        var unknown = await Assert.ThrowsAsync<FilewayException>(() =>
            playback.ReportAsync(TimeSpan.FromSeconds(60), TimeSpan.FromSeconds(180), false, Token));
        Assert.Equal(ErrorCode.OutcomeUnknown, unknown.Error.Code);
        Assert.False(playback.CanWriteProgress);
        Assert.Equal(1, writes);
    }
}
