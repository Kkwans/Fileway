using Fileway.Core.Contracts;
using Fileway.Core.Integration;
using Fileway.Infrastructure.Services;

namespace Fileway.Infrastructure.Tests.Services;

public sealed class CinemaCheckpointConflictTests
{
    private const string Root = "/api/media-library/v1";
    private const string Item = Root + "/libraries/lib/items/movie";
    private static CancellationToken Token => TestContext.Current.CancellationToken;

    [Theory]
    [InlineData("watch_checkpoint_changed", true, ErrorCode.Conflict, "续播进度已更新，未开始播放。请先点「刷新本页」，再继续观看或重新选择片源。")]
    [InlineData("watch_checkpoint_changed", false, ErrorCode.Conflict, "服务器内容已变化，请刷新后重试。")]
    [InlineData("unrelated_conflict", true, ErrorCode.Conflict, "服务器内容已变化，请刷新后重试。")]
    [InlineData("write_outcome_unknown", true, ErrorCode.OutcomeUnknown, "进度尚未确认，请刷新影视详情核对。")]
    [InlineData(null, true, ErrorCode.Conflict, "服务器内容已变化，请刷新后重试。")]
    public async Task GuidesRefreshOnlyForAnExplicitExactCheckpointConflict(string? code, bool withCheckpoint,
        ErrorCode expectedCode, string expectedCopy)
    {
        const string OldRevision = "N5YcYb3uQHkfnEDkNuLd2seDaK6UDyGr5b9VbFFEtQU";
        int admissionCount = 0;
        await using var host = new CoreReadHost
        {
            Dispatch = (call, _) =>
            {
                var endpoint = CoreReadHost.Endpoint(call);
                if (endpoint == Item + "/playback-resolutions")
                {
                    admissionCount++;
                    var fields = call.Parameters!.Value.GetProperty("body");
                    Assert.Equal("exact", fields.GetProperty("variantId").GetString());
                    Assert.Equal("edition", fields.GetProperty("editionId").GetString());
                    Assert.Equal(withCheckpoint, fields.TryGetProperty("continueRevision", out var revision));
                    if (withCheckpoint) Assert.Equal(OldRevision, revision.GetString());
                    Assert.Equal(withCheckpoint && admissionCount == 2, fields.TryGetProperty("fromStart", out var start) && start.GetBoolean());
                    return Task.FromResult(code is null ? CoreReadHost.Http(null, 409, raw: "not JSON") :
                        CoreReadHost.Http(new { code, message = "untrusted server wording", retryable = true }, 409));
                }
                if (endpoint == Item + "/variants?limit=100&includeUnavailable=true")
                    return Task.FromResult(CoreReadHost.Http(new
                    {
                        items = new[] { new { itemId = "movie", editionId = "edition", variantId = "exact", bindingId = "binding",
                            sourceFileId = "source", displayName = "Movie", availability = "available", weakIdentity = false,
                            fileRevision = 1, identityEpoch = 1, mappingRevision = 1 } },
                    }));
                Assert.Equal(Item, endpoint);
                return Task.FromResult(CoreReadHost.Http(new
                {
                    item = new { id = "movie", libraryId = "lib" },
                    card = new { @ref = new { libraryId = "lib", itemId = "movie" }, title = "Movie", structureKind = "movie",
                        effectiveWatchState = "in_progress", availability = "available", canActions = new { play = true } },
                    @continue = new
                    {
                        variant = new { itemId = "movie", editionId = "edition", variantId = "exact", bindingId = "binding",
                            sourceFileId = "source", displayName = "Movie", availability = "available", weakIdentity = false,
                            fileRevision = 1, identityEpoch = 1, mappingRevision = 1 },
                        revision = OldRevision, positionMs = 72_000, durationMs = 120_000,
                    },
                }));
            },
        };
        await using var service = new FilewayClientServices(host);
        var s = await service.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        var reference = new CinemaItemRef(new(s.Account,s.Id,CinemaSource.Fileway), "lib","movie","movie");
        var detail = await service.GetDetailAsync(reference, Token);
        var bound = withCheckpoint ? Assert.IsType<CinemaVersion>(detail.Card.ContinueVersion) :
            Assert.Single((await service.GetVersionsAsync(reference, null, Token)).Items);
        foreach (bool fromStart in new[] { false, true })
        {
            var ex = await Assert.ThrowsAsync<FilewayException>(() => service.OpenPlaybackAsync(bound, fromStart, Token));
            Assert.Equal(expectedCode, ex.Error.Code);
            Assert.Equal(409, ex.Error.HttpStatus);
            Assert.Equal(expectedCopy, ex.Error.Message);
        }
        Assert.Equal(2, admissionCount);
        Assert.Single(host.Calls, c => c.Operation == "request" && CoreReadHost.Endpoint(c) == Item);
        Assert.DoesNotContain(host.Calls, c => c.Operation == "asset" ||
            c.Operation == "request" && CoreReadHost.Endpoint(c).Contains("/playback-sessions/", StringComparison.Ordinal));
    }
}
