using System.Text.Json;
using Fileway.Core.Contracts;
using Fileway.Core.Integration;
using Fileway.Infrastructure.Services;

namespace Fileway.Infrastructure.Tests.Services;

public sealed class CinemaMovieDetailContinueTests
{
    private const string Root = "/api/media-library/v1";
    private const string Item = Root + "/libraries/lib/items/movie";
    private const string Rail = Root + "/home/rows/continue";
    private const string Revision = "N5YcYb3uQHkfnEDkNuLd2seDaK6UDyGr5b9VbFFEtQU";
    private const string LegacyRevision = "V4OqVnmdhW8SCCvl3BnmvSAqwXsqDTd-8-ioalWBH8Q";
    private static CancellationToken Token => TestContext.Current.CancellationToken;

    [Theory]
    [InlineData("movie", 120_000, 72_000, .6)]
    [InlineData("video", null, 72_000, null)]
    [InlineData("movie", 120_000, 120_000, null)]
    public async Task UsesCurrentExactDetailOnlyAfterExplicitPlayback(string kind, int? duration, int position, double? percent)
    {
        bool seenExplicitClick = false;
        var latest = Projection(position, duration);
        await using var host = MakeHost(Detail(latest, kind: kind), position, kind, includeLegacy: true,
            whenAdmitted: () => Assert.True(seenExplicitClick));
        await using var service = new FilewayClientServices(host);
        var s = await service.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        var scope = new CinemaScope(s.Account, s.Id, CinemaSource.Fileway);
        var item = new CinemaItemRef(scope, "lib", "movie", kind);
        var home = await service.GetHomeAsync(scope, Token);
        var old = Assert.Single(Assert.Single(home.Rows).Page.Items).ContinueVersion!;
        Assert.Equal("rail-version", old.Id);

        int before = RequestCount(host, Item);
        var detail = await service.GetDetailAsync(item, Token);
        var exact = Assert.IsType<CinemaVersion>(detail.Card.ContinueVersion);
        Assert.Equal(item, exact.Item);
        Assert.Equal("current-projection", exact.Id);
        Assert.Equal(TimeSpan.FromMilliseconds(position), exact.Position);
        Assert.Equal(duration is int ms ? TimeSpan.FromMilliseconds(ms) : null, exact.Duration);
        Assert.Equal(percent, detail.Card.Progress);
        Assert.Equal(before + 1, RequestCount(host, Item));
        Assert.DoesNotContain(host.Calls, c => IsRequest(c, Item + "/variants"));
        Assert.DoesNotContain(host.Calls, c => IsRequest(c, Item + "/playback-resolutions") || c.Operation == "asset");
        // This exact detail does not overwrite the separately loaded rail;
        // the existing hero lookup still sees its own original instance.
        var hero = await service.GetHeroResumeAsync(detail.Card, Token);
        Assert.Same(old, hero?.Version);

        seenExplicitClick = true; // CinemaWindow's existing StartAsync calls OpenPlayback only from its command handler.
        await using var playback = await service.OpenPlaybackAsync(exact, fromStart: false, Token);
        Assert.Equal(TimeSpan.FromMilliseconds(position), playback.ResumePosition);
        var admission = Assert.Single(host.Calls, c => IsRequest(c, Item + "/playback-resolutions"));
        var body = admission.Parameters!.Value.GetProperty("body");
        Assert.Equal(Revision, body.GetProperty("continueRevision").GetString());
        Assert.Equal("current-projection", body.GetProperty("variantId").GetString());
        Assert.Equal("current-edition", body.GetProperty("editionId").GetString());
        Assert.Equal("current-binding", body.GetProperty("bindingId").GetString());
        Assert.True(body.GetProperty("watchProgress").GetBoolean());
        Assert.False(body.TryGetProperty("fromStart", out _));
        Assert.DoesNotContain(host.Calls, c => IsRequest(c, Item + "/variants"));
    }

    [Fact]
    public async Task MissingFieldOnOlderServerKeepsTheLegacyScopedRailCheckpoint()
    {
        await using var host = MakeHost(Detail(null, omit: true), includeLegacy: true);
        await using var service = new FilewayClientServices(host);
        var s = await service.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        var scope = new CinemaScope(s.Account, s.Id, CinemaSource.Fileway);
        var home = await service.GetHomeAsync(scope, Token);
        var old = Assert.Single(Assert.Single(home.Rows).Page.Items);
        var detail = await service.GetDetailAsync(old.Ref, Token);
        Assert.Same(old.ContinueVersion, detail.Card.ContinueVersion);
        Assert.Equal(TimeSpan.FromSeconds(5), detail.Card.Position);
        Assert.DoesNotContain(host.Calls, c => IsRequest(c, Item + "/playback-resolutions"));
    }

    [Theory]
    [InlineData("null")]
    [InlineData("array")]
    [InlineData("scalar")]
    [InlineData("unrecognized")]
    [InlineData("wrong-item")]
    [InlineData("lost-availability")]
    [InlineData("weak-source")]
    [InlineData("zero-file-revision")]
    [InlineData("bad-epoch")]
    [InlineData("bad-mapping")]
    [InlineData("bad-binding")]
    [InlineData("invalid-revision")]
    [InlineData("negative-position")]
    [InlineData("large-position")]
    [InlineData("string-duration")]
    [InlineData("position-after-end")]
    [InlineData("missing-duration")]
    [InlineData("mismatched-name")]
    [InlineData("wrong-watch-state")]
    public async Task InvalidSuppliedFieldPreservesNormalPlayWithoutReusingLegacyRail(string malformed)
    {
        object? checkpoint = Projection();
        var fields = (Dictionary<string, object?>)checkpoint;
        var variant = (Dictionary<string, object?>)fields["variant"]!;
        string watch = "in_progress";
        switch (malformed)
        {
            case "null": checkpoint = null; break;
            case "array": checkpoint = new[] { fields }; break;
            case "scalar": checkpoint = 42; break;
            case "unrecognized": checkpoint = new { hint = 72 }; break;
            case "wrong-item": variant["itemId"] = "not-this-movie"; break;
            case "lost-availability": variant["availability"] = "offline"; break;
            case "weak-source": variant["weakIdentity"] = true; break;
            case "zero-file-revision": variant["fileRevision"] = 0; break;
            case "bad-epoch": variant["identityEpoch"] = "4"; break;
            case "bad-mapping": variant["mappingRevision"] = -1; break;
            case "bad-binding": variant["bindingId"] = "wrong/binding"; break;
            case "invalid-revision": fields["revision"] = new string('?', 43); break;
            case "negative-position": fields["positionMs"] = -1; break;
            case "large-position": fields["positionMs"] = 2_592_000_001L; break;
            case "string-duration": fields["durationMs"] = "120000"; break;
            case "position-after-end": fields["positionMs"] = 120_001; break;
            case "missing-duration": fields.Remove("durationMs"); break;
            case "mismatched-name": variant["displayName"] = "other-movie.mp4"; break;
            case "wrong-watch-state": watch = "watched"; break;
        }
        await using var host = MakeHost(Detail(checkpoint, watch: watch), includeLegacy: true);
        await using var service = new FilewayClientServices(host);
        var s = await service.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        var scope = new CinemaScope(s.Account, s.Id, CinemaSource.Fileway);
        var home = await service.GetHomeAsync(scope, Token);
        var old = Assert.Single(Assert.Single(home.Rows).Page.Items);
        var card = (await service.GetDetailAsync(old.Ref, Token)).Card;
        Assert.True(card.CanPlay);
        Assert.Null(card.ContinueVersion);
        Assert.Null(card.Position);
        Assert.Null(card.Progress);
        Assert.DoesNotContain(host.Calls, c => IsRequest(c, Item + "/playback-resolutions") || c.Operation == "asset");
    }

    [Fact]
    public async Task CanceledReplyAndRetiredScopeDoNotOfferOrAdmitCurrentDetailCheckpoint()
    {
        await using var host = MakeHost(Detail(Projection()));
        await using var service = new FilewayClientServices(host);
        var profile = CoreReadHost.Profile();
        var s = await service.ConnectAsync(profile, CoreReadHost.Login, Token);
        var scope = new CinemaScope(s.Account, s.Id, CinemaSource.Fileway);
        var item = new CinemaItemRef(scope, "lib", "movie", "movie");
        var old = (await service.GetDetailAsync(item, Token)).Card.ContinueVersion!;
        var dispatch = host.Dispatch!;
        using var cancel = CancellationTokenSource.CreateLinkedTokenSource(Token);
        var entered = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        var release = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        host.Dispatch = async (call, token) =>
        {
            if (!IsRequest(call, Item)) return await dispatch(call, token);
            entered.TrySetResult();
            // Deliberately non-cooperative fixture simulates a late reply,
            // never a real transport or credential rotation.
            await release.Task.WaitAsync(TestContext.Current.CancellationToken);
            return CoreReadHost.Http(Detail(Projection()));
        };
        var request = service.GetDetailAsync(item, cancel.Token);
        await entered.Task.WaitAsync(Token);
        await cancel.CancelAsync();
        release.TrySetResult();
        var canceled = await Record.ExceptionAsync(() => request);
        Assert.True(canceled is OperationCanceledException ||
            canceled is FilewayException { Error.Code: ErrorCode.Canceled });
        host.Dispatch = dispatch;
        await service.DisconnectAsync(scope.Account, Token);
        var next = await service.ConnectAsync(profile, CoreReadHost.Login, Token);
        Assert.NotEqual(scope.SessionId, next.Id);
        var refused = await Assert.ThrowsAsync<FilewayException>(() => service.OpenPlaybackAsync(old, false, Token));
        Assert.Equal(ErrorCode.SourceChanged, refused.Error.Code);
        await Assert.ThrowsAsync<FilewayException>(() => service.GetDetailAsync(item, Token));
        Assert.DoesNotContain(host.Calls, c => IsRequest(c, Item + "/playback-resolutions") || c.Operation == "asset");
    }

    private static bool IsRequest(HostCall call, string endpoint) => call.Operation == "request" && CoreReadHost.Endpoint(call) == endpoint;
    private static int RequestCount(CoreReadHost host, string endpoint) => host.Calls.Count(c => IsRequest(c, endpoint));

    private static object Card(string kind, string watch, bool resume = false) => new
    {
        @ref = new { libraryId = "lib", itemId = "movie" }, structureKind = kind, title = "Movie detail",
        availability = "available", effectiveWatchState = watch, canActions = new { play = true, resume },
    };

    private static Dictionary<string, object?> Detail(object? value, string kind = "movie", bool omit = false, string watch = "in_progress")
    {
        var fields = new Dictionary<string, object?>
        {
            ["item"] = new { id = "movie", libraryId = "lib", kind },
            ["card"] = Card(kind, watch),
            ["pageState"] = "ready",
        };
        if (!omit) fields["continue"] = value;
        return fields;
    }

    // Exact 5fc1 wire shape; an extra optional member is deliberately ignored.
    private static Dictionary<string, object?> Projection(int position = 72_000, int? duration = 120_000) => new()
    {
        ["variant"] = new Dictionary<string, object?>
        {
            ["itemId"] = "movie", ["editionId"] = "current-edition", ["variantId"] = "current-projection",
            ["bindingId"] = "current-binding", ["sourceFileId"] = "current-source", ["displayName"] = "Movie detail",
            ["fileRevision"] = 3, ["identityEpoch"] = 2, ["mappingRevision"] = 4,
            ["weakIdentity"] = false, ["availability"] = "available", ["futureVariantField"] = new { },
        },
        ["positionMs"] = position, ["durationMs"] = duration, ["revision"] = Revision, ["futureField"] = true,
    };

    private static CoreReadHost MakeHost(object detail, int position = 72_000, string kind = "movie",
        bool includeLegacy = false, Action? whenAdmitted = null) => new()
    {
        Dispatch = (call, _) =>
        {
            if (call.Operation == "asset")
            {
                Assert.Equal(Root + "/streams/fixture-lease/original", CoreReadHost.Endpoint(call));
                return Task.FromResult<object>("http://127.0.0.1:8172/stream/dot-fixture-token");
            }
            if (call.Operation == "revoke") return Task.FromResult<object>(new { });
            Assert.Equal("request", call.Operation);
            var endpoint = CoreReadHost.Endpoint(call);
            if (endpoint == Item + "/playback-resolutions")
            {
                Assert.NotNull(whenAdmitted);
                whenAdmitted();
                long now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
                return Task.FromResult(CoreReadHost.Http(new
                {
                    itemId = "movie", editionId = "current-edition", variantId = "current-projection",
                    sourceFileId = "current-source", fileRevision = 3, identityEpoch = 2, weakIdentity = false,
                    sessionId = "fixture-watch", leaseId = "fixture-lease", endpoint = Root + "/streams/fixture-lease/original",
                    leaseGeneration = 1, expiresAt = now + 60_000, renewAfter = now + 30_000,
                    watchProgress = new { sequence = 0, positionMs = position },
                }));
            }
            object response = endpoint switch
            {
                Item => CoreReadHost.Http(detail),
                Root + "/playback-sessions/fixture-watch" => CoreReadHost.Http(null, 204),
                Root + "/home" when includeLegacy => CoreReadHost.Http(new
                {
                    state = "ready",
                    rows = new[] { new
                    {
                        id = "continue", state = "ready", endpoint = Rail, continuing = new[]
                        {
                            new
                            {
                                card = Card(kind, "in_progress", resume: true), revision = LegacyRevision,
                                variant = new
                                {
                                    itemId = "movie", editionId = "rail-edition", variantId = "rail-version",
                                    bindingId = "rail-binding", sourceFileId = "rail-source", displayName = "legacy cut",
                                    fileRevision = 1, identityEpoch = 1, weakIdentity = false,
                                },
                                positionMs = 5000, durationMs = 120_000,
                            },
                        },
                    } },
                }),
                _ => throw new InvalidOperationException("Unexpected in-memory endpoint."),
            };
            return Task.FromResult(response);
        },
    };
}
