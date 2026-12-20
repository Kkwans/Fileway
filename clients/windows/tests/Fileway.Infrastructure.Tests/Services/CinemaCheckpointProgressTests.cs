using System.Text;
using System.Text.Json;
using Fileway.Core.Contracts;
using Fileway.Infrastructure.Ipc;
using Fileway.Infrastructure.Services;
using Fileway.Infrastructure.Tests.Ipc;

namespace Fileway.Infrastructure.Tests.Services;

public sealed class CinemaCheckpointProgressTests
{
    private static CancellationToken Token => TestContext.Current.CancellationToken;
    private const string Root = "/api/media-library/v1";
    private const string SeriesRoute = Root + "/libraries/library/items/series";
    private const string Partial = "earlier-episode";
    private const string AtEnd = "seek-to-end-episode";
    private const string Completed = "completed-episode";
    private const int DurationMs = 180_000;
    private static readonly string Revision = new('c', 43);

    [Fact]
    public async Task RealHostKeepsAnUnfinishedEndpointResumableWithoutDerivingFullRailProgress()
    {
        await using var fixture = new HttpFixture(Dispatch);
        await using var host = await GoHostClient.StartAsync(HarnessFixture.RealOptions, Token);
        await using var service = new FilewayClientServices(host);
        var session = await service.ConnectAsync(CoreReadHost.Profile() with { BaseAddress = new Uri(fixture.BaseUrl + "/nas") }, CoreReadHost.Login, Token);
        var home = await service.GetHomeAsync(new(session.Account, session.Id, CinemaSource.Fileway), Token);
        var items = Assert.Single(home.Rows).Page.Items;
        var partial = Assert.Single(items, card => card.Ref.ItemId == Partial);
        Assert.Equal(.37, partial.Progress);
        var atEnd = Assert.Single(items, card => card.Ref.ItemId == AtEnd);
        Assert.Equal(TimeSpan.FromMilliseconds(DurationMs), atEnd.Position);
        Assert.Equal(atEnd.Position, atEnd.Duration);
        Assert.NotNull(atEnd.ContinueVersion);
        Assert.Equal(atEnd.Ref, atEnd.ContinueVersion.Item);
        Assert.Equal(atEnd.Position, atEnd.ContinueVersion.Position);
        Assert.Equal(atEnd.Duration, atEnd.ContinueVersion.Duration);
        Assert.Equal("variant-" + AtEnd, atEnd.ContinueVersion.Id);
        Assert.Null(atEnd.Progress);
    }

    [Fact]
    public async Task RealHostDistinguishesAnUnfinishedEndpointFromCompletedEvidenceInTheSameSeason()
    {
        await using var fixture = new HttpFixture(Dispatch);
        await using var host = await GoHostClient.StartAsync(HarnessFixture.RealOptions, Token);
        await using var service = new FilewayClientServices(host);
        var session = await service.ConnectAsync(CoreReadHost.Profile() with { BaseAddress = new Uri(fixture.BaseUrl + "/nas") }, CoreReadHost.Login, Token);
        var scope = new CinemaScope(session.Account, session.Id, CinemaSource.Fileway);
        var home = await service.GetHomeAsync(scope, Token);
        var continuing = Assert.Single(home.Rows).Page.Items;
        var detail = await service.GetDetailAsync(new(scope, "library", "series", "series"), Token);
        var episodes = (await service.GetEpisodesAsync(Assert.Single(detail.Seasons), null, Token)).Items;
        Assert.Equal(new[] { Partial, AtEnd, Completed }, episodes.Select(episode => episode.Ref.ItemId));
        var partial = episodes[0];
        Assert.Same(continuing[0].ContinueVersion, partial.ContinueVersion);
        Assert.Same(partial, episodes.First(c => c.ContinueVersion is not null && c.CanPlay));
        Assert.Equal(.37, partial.Progress);
        var completed = episodes[2];
        Assert.Null(completed.ContinueVersion);
        Assert.Equal(1d, completed.Progress);
        var atEnd = episodes[1];
        Assert.True(atEnd.CanPlay);
        Assert.Same(continuing[1].ContinueVersion, atEnd.ContinueVersion);
        Assert.Equal(TimeSpan.FromMilliseconds(DurationMs), atEnd.Position);
        Assert.Equal(atEnd.Position, atEnd.Duration);
        Assert.Null(atEnd.Progress);
    }

    private static object Card(string id, string kind, bool playable = false, bool resume = false) => new
    {
        @ref = new { libraryId = "library", itemId = id },
        title = id,
        structureKind = kind,
        availability = "available",
        canActions = new { play = playable, resume },
        duration = playable ? new { seconds = DurationMs / 1000 } : null,
    };

    private static object Continue(string id, int positionMs) => new
    {
        card = Card(id, "episode", playable: true, resume: true),
        variant = new { itemId = id, variantId = "variant-" + id, editionId = "edition-" + id, bindingId = "binding-" + id,
            sourceFileId = "source-" + id, fileRevision = 4, identityEpoch = 2, displayName = id + ".mkv", weakIdentity = false },
        revision = Revision, positionMs, durationMs = DurationMs,
    };

    private static object Episode(string id, int number, double? progress) => new
    {
        episodeId = id, seasonId = "season", seasonNumber = 1, episodeNumber = number,
        orderId = "order", card = Card(id, "episode", playable: true), progress,
    };

    private static object EpisodeDetail(string id) => new
    {
        item = new { id, libraryId = "library", kind = "episode", parentId = "season" },
        card = Card(id, "episode", playable: true),
    };

    private static FixtureResponse Dispatch(FixtureRequest request)
    {
        string target = request.Target[4..];
        if (target == "/api/login")
            return new(200, Encoding.UTF8.GetBytes(CoreReadHost.Jwt()), "text/plain");
        object? response = target switch
        {
            "/api/users/7" => new { id = 7, username = "fixture", perm = new { download = false, admin = false } },
            "/api/client-capabilities" => new { authMethod = "json", catalogWatchProgressV1 = true },
            Root + "/home" => new
            {
                state = "ready", libraries = new[] { new { id = "library", name = "剧集" } },
                rows = new[] { new { id = "continue", state = "ready", endpoint = Root + "/home/rows/continue",
                    items = Array.Empty<object>(), continuing = new[] { Continue(Partial, 66_600), Continue(AtEnd, DurationMs) } } },
            },
            SeriesRoute => new { item = new { id = "series", libraryId = "library", kind = "series" },
                card = Card("series", "series") },
            SeriesRoute + "/seasons?limit=100" => new { items = new[] {
                new { seasonId = "season", number = 1, label = "第一季", orderId = "order", card = Card("season", "season") } } },
            SeriesRoute + "/episodes?seasonId=season&limit=100&orderId=order" => new
            {
                // Server exposes 1 only for explicit completion. Reaching the last
                // millisecond by seeking does not imply completion (progress is null).
                items = new[] { Episode(Partial, 1, .37), Episode(AtEnd, 2, null), Episode(Completed, 3, 1) },
            },
            Root + "/libraries/library/items/" + Partial => EpisodeDetail(Partial),
            Root + "/libraries/library/items/" + AtEnd => EpisodeDetail(AtEnd),
            _ => null,
        };
        return response is null ? new(404, []) : new(200, JsonSerializer.SerializeToUtf8Bytes(response));
    }
}
