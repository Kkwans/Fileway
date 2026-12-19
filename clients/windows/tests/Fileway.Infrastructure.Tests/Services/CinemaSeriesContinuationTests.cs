using System.Text.Json;
using Fileway.Core.Contracts;
using Fileway.Core.Integration;
using Fileway.Infrastructure.Services;

namespace Fileway.Infrastructure.Tests.Services;

public sealed class CinemaSeriesContinuationTests
{
    private const string Root = "/api/media-library/v1";
    private const string Library = Root + "/libraries/lib/items/";
    private const string Series = Library + "series";
    private const string E2 = Library + "ep2";
    private const string Post = E2 + "/playback-resolutions";
    private const string S2 = Series + "/episodes?seasonId=season2&limit=100&orderId=order";
    private const string S1 = Series + "/episodes?seasonId=season1&limit=100&orderId=order";
    private const string Seasons = Series + "/seasons?limit=100";
    private const string Revision = "N5YcYb3uQHkfnEDkNuLd2seDaK6UDyGr5b9VbFFEtQU";
    private const string OldRevision = "V4OqVnmdhW8SCCvl3BnmvSAqwXsqDTd-8-ioalWBH8Q";
    private static CancellationToken Token => TestContext.Current.CancellationToken;

    [Fact]
    public async Task ExactDisplayedEpisodeWinsOverUnorderedOldHistoryAndOnlyExplicitRequestPosts()
    {
        bool clicked = false;
        await using var host = Host(SeriesDetail(Checkpoint()), admit: (_, _) =>
        {
            Assert.True(clicked);
            return Receipt(72_000);
        });
        await using var service = new FilewayClientServices(host);
        var s = await service.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        var scope = new CinemaScope(s.Account, s.Id, CinemaSource.Fileway);
        var history = await service.GetHomeAsync(scope, Token);
        var old = Assert.Single(history.Rows).Page.Items;
        var detail = await service.GetDetailAsync(new(scope, "lib", "series", "series"), Token);
        Assert.True(detail.HasSeriesDetailCheckpointField);
        var season = Assert.IsType<CinemaSeason>(detail.SeriesDetailCheckpointSeason);
        Assert.Equal("season2", season.Id);
        Assert.Equal(2, season.Number);
        var v = Assert.IsType<CinemaVersion>(detail.Card.ContinueVersion);
        Assert.Equal("exact", v.Id);
        Assert.Equal(TimeSpan.FromSeconds(72), v.Position);
        var page = await service.GetEpisodesAsync(season, null, Token);
        Assert.Equal("ep-old", page.Items[0].Ref.ItemId);
        Assert.Same(old[0].ContinueVersion, page.Items[0].ContinueVersion);
        var exact = Assert.IsType<CinemaCard>(detail.MatchSeriesDetailCheckpoint(season, page.Items));
        Assert.Equal("ep2", exact.Ref.ItemId);
        Assert.NotSame(old[1].ContinueVersion, v);
        Assert.Equal(exact.Ref, v.Item);
        Assert.Empty(AdmissionCalls(host));
        Assert.DoesNotContain(host.Calls, x => x.Operation == "asset" || IsRequest(x, E2) || IsRequest(x, Library + "ep-old"));
        Assert.Equal(new[] { Series, Seasons, S2 }, RouteCalls(host));
        clicked = true;
        await using var playback = await service.OpenPlaybackAsync(v, false, Token);
        Assert.Equal(TimeSpan.FromSeconds(72), playback.ResumePosition);
        var body = Assert.Single(AdmissionCalls(host)).Parameters!.Value.GetProperty("body");
        AssertOrder(body);
        Assert.False(body.TryGetProperty("fromStart", out _));

        // Detail admission must not rewrite the independently paged home cache.
        var futureRows = await service.GetEpisodesAsync(season, null, Token);
        Assert.Same(old[1].ContinueVersion, futureRows.Items[1].ContinueVersion);
    }

    [Theory]
    [InlineData("old-shape")]
    [InlineData("null")]
    [InlineData("scalar")]
    [InlineData("wrong-series")]
    [InlineData("wrong-family")]
    [InlineData("wrong-order")]
    [InlineData("two-same-season-ids")]
    [InlineData("wrong-variant-episode")]
    [InlineData("weak")]
    [InlineData("no-mapping")]
    [InlineData("outside-duration")]
    public async Task InvalidAuthoritativeDetailNeverLooksUpOrReusesOldCheckpoint(string malformed)
    {
        Dictionary<string, object?> checkpoint = Checkpoint();
        var track = (Dictionary<string, object?>)checkpoint["variant"]!;
        object? field = checkpoint;
        bool duplicate = false;
        switch (malformed)
        {
            case "old-shape": checkpoint.Remove("seriesStructureRevision"); break;
            case "null": field = null; break;
            case "scalar": field = 1; break;
            case "wrong-series": checkpoint["seriesId"] = "different"; break;
            case "wrong-family": checkpoint["seasonNumber"] = 1; break;
            case "wrong-order": checkpoint["orderId"] = "different"; break;
            case "two-same-season-ids": duplicate = true; break;
            case "wrong-variant-episode": track["itemId"] = "elsewhere"; break;
            case "weak": track["weakIdentity"] = true; break;
            case "no-mapping": track.Remove("mappingRevision"); break;
            case "outside-duration": checkpoint["positionMs"] = 120_000; break;
        }
        await using var host = Host(SeriesDetail(field), duplicateSeasons: duplicate);
        await using var service = new FilewayClientServices(host);
        var s = await service.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        var scope = new CinemaScope(s.Account, s.Id, CinemaSource.Fileway);
        _ = await service.GetHomeAsync(scope, Token);
        var detail = await service.GetDetailAsync(new(scope, "lib", "series", "series"), Token);
        Assert.True(detail.HasSeriesDetailCheckpointField);
        Assert.Null(detail.SeriesDetailCheckpointSeason);
        Assert.Null(detail.Card.ContinueVersion);
        Assert.Equal(new[] { Series, Seasons }, RouteCalls(host));
        var season = detail.Seasons[1];
        var page = await service.GetEpisodesAsync(season, null, Token);
        Assert.Contains(page.Items, card => card.CanPlay);
        Assert.Null(detail.MatchSeriesDetailCheckpoint(season, page.Items));
        Assert.Empty(AdmissionCalls(host));
    }

    [Theory]
    [InlineData("missing")]
    [InlineData("duplicate")]
    [InlineData("wrong-number")]
    [InlineData("shared-file")]
    [InlineData("unknown-coverage")]
    [InlineData("switch-season")]
    public async Task CurrentSelectedSeasonMustContainUniqueIndependentlyPlayableExactRow(string lease)
    {
        await using var host = Host(SeriesDetail(Checkpoint()), episodeSet: lease);
        await using var service = new FilewayClientServices(host);
        var s = await service.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        var scope = new CinemaScope(s.Account, s.Id, CinemaSource.Fileway);
        _ = await service.GetHomeAsync(scope, Token);
        var detail = await service.GetDetailAsync(new(scope, "lib", "series", "series"), Token);
        Assert.NotNull(detail.Card.ContinueVersion);
        var chosen = lease == "switch-season" ? detail.Seasons[0] : detail.Seasons[1];
        var page = await service.GetEpisodesAsync(chosen, null, Token);
        Assert.Null(detail.MatchSeriesDetailCheckpoint(chosen, page.Items));
        Assert.Equal(new[] { Series, Seasons, lease == "switch-season" ? S1 : S2 }, RouteCalls(host));
        Assert.Empty(AdmissionCalls(host));
    }

    [Fact]
    public async Task OlderAbsentFieldRetainsExistingLegacyReceiptAndNeverSendsSeriesOrder()
    {
        await using var host = Host(SeriesDetail(null, absent: true), admit: (_, _) => CoreReadHost.Http(new { code = "series_order_changed" }, 409));
        await using var service = new FilewayClientServices(host);
        var s = await service.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        var scope = new CinemaScope(s.Account, s.Id, CinemaSource.Fileway);
        _ = await service.GetHomeAsync(scope, Token);
        var detail = await service.GetDetailAsync(new(scope, "lib", "series", "series"), Token);
        Assert.False(detail.HasSeriesDetailCheckpointField);
        Assert.Null(detail.SeriesDetailCheckpointSeason);
        Assert.Equal("ep-old", detail.Card.ContinueVersion?.Item.ItemId);
        var v = Assert.IsType<CinemaVersion>((await service.GetEpisodesAsync(detail.Seasons[1], null, Token)).Items[1].ContinueVersion);
        var ex = await Assert.ThrowsAsync<FilewayException>(() => service.OpenPlaybackAsync(v, false, Token));
        Assert.Equal(ErrorCode.Conflict, ex.Error.Code);
        Assert.DoesNotContain("剧集顺序已变化", ex.Error.Message);
        var req = Assert.Single(AdmissionCalls(host)).Parameters!.Value.GetProperty("body");
        Assert.False(req.TryGetProperty("seriesOrder", out _));
        Assert.Equal(OldRevision, req.GetProperty("continueRevision").GetString());
    }

    [Theory]
    [InlineData(409, "series_order_changed", ErrorCode.Conflict, "剧集顺序已变化")]
    [InlineData(409, "watch_checkpoint_changed", ErrorCode.Conflict, "续播进度已更新")]
    [InlineData(409, "write_outcome_unknown", ErrorCode.OutcomeUnknown, "进度尚未确认")]
    [InlineData(503, null, ErrorCode.OutcomeUnknown, null)]
    [InlineData(401, null, ErrorCode.AuthenticationExpired, null)]
    public async Task ExplicitAttemptClassifiesKnownRefusalAndNeverRetries(int status, string? code, ErrorCode expected, string? words)
    {
        await using var host = Host(SeriesDetail(Checkpoint()), admit: (_, _) => CoreReadHost.Http(code is null ? null : new { code }, status));
        await using var service = new FilewayClientServices(host);
        var s = await service.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        var scope = new CinemaScope(s.Account, s.Id, CinemaSource.Fileway);
        var detail = await service.GetDetailAsync(new(scope, "lib", "series", "series"), Token);
        var season = Assert.IsType<CinemaSeason>(detail.SeriesDetailCheckpointSeason);
        var rows = await service.GetEpisodesAsync(season, null, Token);
        Assert.NotNull(detail.MatchSeriesDetailCheckpoint(season, rows.Items));
        var exact = Assert.IsType<CinemaVersion>(detail.Card.ContinueVersion);
        var ex = await Assert.ThrowsAsync<FilewayException>(() => service.OpenPlaybackAsync(exact, true, Token));
        Assert.Equal(expected, ex.Error.Code);
        if (words is not null) Assert.Contains(words, ex.Error.Message);
        var body = Assert.Single(AdmissionCalls(host)).Parameters!.Value.GetProperty("body");
        AssertOrder(body);
        Assert.True(body.GetProperty("fromStart").GetBoolean());
        Assert.Equal(new[] { Series, Seasons, S2 }, RouteCalls(host));
        Assert.DoesNotContain(host.Calls, x => x.Operation == "asset");
    }

    [Fact]
    public async Task CanceledSeasonOrRetiredAccountDoesNotPublishAnAdmission()
    {
        TaskCompletionSource saw = new(TaskCreationOptions.RunContinuationsAsynchronously);
        TaskCompletionSource release = new(TaskCreationOptions.RunContinuationsAsynchronously);
        await using var host = Host(SeriesDetail(Checkpoint()));
        await using var service = new FilewayClientServices(host);
        var profile = CoreReadHost.Profile();
        var s = await service.ConnectAsync(profile, CoreReadHost.Login, Token);
        var scope = new CinemaScope(s.Account, s.Id, CinemaSource.Fileway);
        var detail = await service.GetDetailAsync(new(scope, "lib", "series", "series"), Token);
        var exact = Assert.IsType<CinemaVersion>(detail.Card.ContinueVersion);
        var season = Assert.IsType<CinemaSeason>(detail.SeriesDetailCheckpointSeason);
        var dispatch = Assert.IsType<Func<HostCall, CancellationToken, Task<object>>>(host.Dispatch);
        host.Dispatch = async (call, token) =>
        {
            if (!IsRequest(call, S2)) return await dispatch(call, token);
            saw.TrySetResult();
            await release.Task.WaitAsync(Token); // non-cooperative synthetic late result
            return await dispatch(call, token);
        };
        using var cancellation = new CancellationTokenSource();
        var request = service.GetEpisodesAsync(season, null, cancellation.Token);
        await saw.Task.WaitAsync(Token);
        await cancellation.CancelAsync();
        release.TrySetResult();
        var canceled = await Record.ExceptionAsync(() => request);
        Assert.True(canceled is OperationCanceledException or FilewayException { Error.Code: ErrorCode.Canceled });
        host.Dispatch = dispatch;
        await service.DisconnectAsync(scope.Account, Token);
        var replacement = await service.ConnectAsync(profile, CoreReadHost.Login, Token);
        Assert.NotEqual(scope.SessionId, replacement.Id);
        var refused = await Assert.ThrowsAsync<FilewayException>(() => service.OpenPlaybackAsync(exact, false, Token));
        Assert.Equal(ErrorCode.SourceChanged, refused.Error.Code);
        Assert.Empty(AdmissionCalls(host));
    }

    [Theory]
    [InlineData("completed-display", 1.0, 180)]
    [InlineData("unknown-display", null, null)]
    public async Task RemovingOldEpisodeActionKeepsTheServerDisplayObservation(string mode, double? serverProgress, int? serverSeconds)
    {
        await using var host = Host(SeriesDetail(Checkpoint()), episodeSet: mode);
        await using var service = new FilewayClientServices(host);
        var connected = await service.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        var scope = new CinemaScope(connected.Account, connected.Id, CinemaSource.Fileway);
        _ = await service.GetHomeAsync(scope, Token);
        var detail = await service.GetDetailAsync(new(scope, "lib", "series", "series"), Token);
        var season = Assert.IsType<CinemaSeason>(detail.SeriesDetailCheckpointSeason);
        var rows = await service.GetEpisodesAsync(season, null, Token);
        var old = rows.Items[0];
        Assert.Equal("ep-old", old.Ref.ItemId);
        Assert.NotNull(old.ContinueVersion);
        Assert.Equal(5.0 / 120.0, old.Progress);
        Assert.Equal(TimeSpan.FromSeconds(120), old.Duration);
        var match = Assert.IsType<CinemaCard>(detail.MatchSeriesDetailCheckpoint(season, rows.Items));
        Assert.Equal("ep2", match.Ref.ItemId);

        // The same transformation used by the series details on unmatched
        // rows must retire old playback authority, not its server display.
        var unbound = old.WithoutCachedEpisodeResume();
        Assert.Equal(old.Ref, unbound.Ref);
        Assert.True(unbound.CanPlay);
        Assert.Null(unbound.ContinueVersion);
        Assert.Null(unbound.Position);
        Assert.Equal(serverProgress, unbound.Progress);
        Assert.Equal(serverSeconds is int seconds ? TimeSpan.FromSeconds(seconds) : null, unbound.Duration);
        Assert.NotNull(old.EpisodeDisplayObservation);
        Assert.False(JsonSerializer.SerializeToElement(unbound).TryGetProperty(nameof(CinemaCard.EpisodeDisplayObservation), out _));
        Assert.Same(old.ContinueVersion, rows.Items[0].ContinueVersion); // Old/sibling consumers stay untouched.
        var withoutObservation = (old with { EpisodeDisplayObservation = null }).WithoutCachedEpisodeResume();
        Assert.Null(withoutObservation.Progress);
        Assert.Null(withoutObservation.Duration);
        Assert.Equal(TimeSpan.FromSeconds(72), detail.Card.ContinueVersion?.Position);
        Assert.Equal(new[] { Series, Seasons, S2 }, RouteCalls(host));
        Assert.Empty(AdmissionCalls(host));
    }

    private static void AssertOrder(JsonElement body)
    {
        Assert.Equal(Revision, body.GetProperty("continueRevision").GetString());
        Assert.Equal("edition", body.GetProperty("editionId").GetString());
        Assert.Equal("exact", body.GetProperty("variantId").GetString());
        Assert.Equal("binding", body.GetProperty("bindingId").GetString());
        Assert.True(body.GetProperty("watchProgress").GetBoolean());
        var order = body.GetProperty("seriesOrder");
        Assert.Equal("series", order.GetProperty("seriesId").GetString());
        Assert.Equal("season2", order.GetProperty("seasonId").GetString());
        Assert.Equal("ep2", order.GetProperty("episodeId").GetString());
        Assert.Equal("order", order.GetProperty("orderId").GetString());
        Assert.Equal(7, order.GetProperty("orderRevision").GetInt64());
        Assert.Equal(8, order.GetProperty("seriesStructureRevision").GetInt64());
        Assert.Equal(2, order.GetProperty("seasonNumber").GetInt32());
        Assert.Equal(1, order.GetProperty("episodeNumber").GetInt32());
        Assert.Equal(8, order.EnumerateObject().Count());
    }

    private static IEnumerable<HostCall> AdmissionCalls(CoreReadHost host) => host.Calls.Where(x => IsRequest(x, Post));
    private static bool IsRequest(HostCall x, string endpoint) => x.Operation == "request" && CoreReadHost.Endpoint(x) == endpoint;
    private static IEnumerable<string> RouteCalls(CoreReadHost host) => host.Calls.Where(x => x.Operation == "request")
        .Select(CoreReadHost.Endpoint).Where(x => x.StartsWith(Series, StringComparison.Ordinal));
    private static object Card(string id, string kind, bool resume = false) => new
    {
        @ref = new { libraryId = "lib", itemId = id }, title = id, structureKind = kind,
        availability = "available", effectiveWatchState = "in_progress", canActions = new { play = kind == "episode", resume },
    };
    private static Dictionary<string, object?> SeriesDetail(object? checkpoint, bool absent = false)
    {
        var d = new Dictionary<string, object?> { ["item"] = new { id = "series", libraryId = "lib", kind = "series" },
            ["card"] = Card("series", "series"), ["pageState"] = "ready" };
        if (!absent) d["seriesContinue"] = checkpoint;
        return d;
    }
    private static Dictionary<string, object?> Checkpoint() => new()
    {
        ["seriesId"] = "series", ["seasonId"] = "season2", ["episodeId"] = "ep2", ["orderId"] = "order",
        ["orderRevision"] = 7, ["seriesStructureRevision"] = 8, ["seasonNumber"] = 2, ["episodeNumber"] = 1,
        ["variant"] = Track("ep2", "exact"), ["revision"] = Revision, ["positionMs"] = 72_000, ["durationMs"] = 120_000,
    };
    private static Dictionary<string, object?> Track(string item, string variant) => new()
    {
        ["itemId"] = item, ["editionId"] = "edition", ["variantId"] = variant, ["bindingId"] = "binding",
        ["sourceFileId"] = "source", ["displayName"] = "Episode one", ["fileRevision"] = 3, ["identityEpoch"] = 2,
        ["mappingRevision"] = 4, ["weakIdentity"] = false, ["availability"] = "available",
    };
    private static object Receipt(int position)
    {
        var now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        return CoreReadHost.Http(new
        {
            itemId = "ep2", editionId = "edition", variantId = "exact", sourceFileId = "source", fileRevision = 3, identityEpoch = 2,
            weakIdentity = false, sessionId = "watch", leaseId = "lease", endpoint = Root + "/streams/lease/original",
            leaseGeneration = 1, expiresAt = now + 60_000, renewAfter = now + 30_000, watchProgress = new { sequence = 0, positionMs = position },
        });
    }
    private static CoreReadHost Host(object detail, string episodeSet = "", bool duplicateSeasons = false,
        Func<HostCall, CancellationToken, object>? admit = null) => new()
    {
        Dispatch = (call, token) =>
        {
            if (call.Operation == "asset") return Task.FromResult<object>("http://127.0.0.1:8172/stream/fixture-only");
            if (call.Operation == "revoke") return Task.FromResult<object>(new { });
            var path = CoreReadHost.Endpoint(call);
            if (path == Post) return Task.FromResult(admit?.Invoke(call, token) ?? throw new InvalidOperationException("No playback click expected"));
            if (path == Root + "/playback-sessions/watch") return Task.FromResult(CoreReadHost.Http(null, 204));
            if (path == Series) return Task.FromResult(CoreReadHost.Http(detail));
            if (path == Seasons)
            {
                object Row(int n) => new { seasonId = "season" + n, number = n, label = "Season " + n, orderId = "order", card = Card("season" + n, "season") };
                return Task.FromResult(CoreReadHost.Http(new { items = duplicateSeasons ? new[] { Row(1), Row(2), Row(2) } : new[] { Row(1), Row(2) } }));
            }
            if (path == S2 || path == S1)
            {
                bool second = path == S2;
                object Row(string id, int number, bool independent = true, string coverageState = "ready") => new
                {
                    seasonId = second ? "season2" : "season1", orderId = "order", episodeId = id, seasonNumber = second ? 2 : 1,
                    episodeNumber = number, card = Card(id, "episode"), progress = .25,
                    playback = new { playMode = independent ? "single" : "combined_file", independentStart = independent, coverageState,
                        coveredEpisodeIds = independent ? new[] { id } : new[] { id, "ep-other" } },
                };
                object ServerDisplayRow(double? progress, int? duration) => new
                {
                    seasonId = "season2", orderId = "order", episodeId = "ep-old", seasonNumber = 2, episodeNumber = 2,
                    card = new { @ref = new { libraryId = "lib", itemId = "ep-old" }, title = "Current server episode",
                        structureKind = "episode", availability = "available", canActions = new { play = true }, duration = new { seconds = duration } },
                    progress,
                };
                var items = !second ? new[] { Row("ep1", 1) } : episodeSet switch
                {
                    "completed-display" => new[] { ServerDisplayRow(1.0, 180), Row("ep2", 1) },
                    "unknown-display" => new[] { ServerDisplayRow(null, null), Row("ep2", 1) },
                    "missing" => new[] { Row("ep-old", 2) },
                    "duplicate" => new[] { Row("ep2", 1), Row("ep2", 1) },
                    "wrong-number" => new[] { Row("ep2", 3) },
                    "shared-file" => new[] { Row("ep2", 1, false) },
                    "unknown-coverage" => new[] { Row("ep2", 1, coverageState: "deferred") },
                    _ => new[] { Row("ep-old", 2), Row("ep2", 1) },
                };
                return Task.FromResult(CoreReadHost.Http(new { items }));
            }
            if (path == Library + "ep-old" || path == E2)
            {
                string id = path == E2 ? "ep2" : "ep-old";
                return Task.FromResult(CoreReadHost.Http(new { item = new { id, libraryId = "lib", kind = "episode", parentId = "season2" },
                    card = Card(id, "episode") }));
            }
            if (path == Root + "/home")
            {
                object Entry(string id) => new { card = Card(id, "episode", true), variant = Track(id, "rail-version"),
                    revision = OldRevision, positionMs = 5000, durationMs = 120_000 };
                return Task.FromResult(CoreReadHost.Http(new { state = "ready", rows = new[] {
                    new { id = "continue", state = "ready", endpoint = Root + "/home/rows/continue",
                        continuing = new[] { Entry("ep-old"), Entry("ep2") } },
                } }));
            }
            throw new InvalidOperationException("Unexpected in-memory endpoint " + path);
        },
    };
}
