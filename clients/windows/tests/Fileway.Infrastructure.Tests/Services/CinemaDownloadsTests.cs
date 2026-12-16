using Fileway.Core.Contracts;
using Fileway.Core.Integration;
using Fileway.Infrastructure.Services;
using Fileway.Infrastructure.Tests.Ipc;

namespace Fileway.Infrastructure.Tests.Services;

public sealed class CinemaDownloadsTests
{
    private const string Root = "/api/media-library/v1";
    private const string Item = Root + "/libraries/lib/items/episode";
    private static CancellationToken Token => TestContext.Current.CancellationToken;
    private static readonly byte[] Content = "local fixture media"u8.ToArray();
    private sealed class Observer(Action<CinemaDownloadProgress> report) : IProgress<CinemaDownloadProgress>
    {
        public void Report(CinemaDownloadProgress value) => report(value);
    }

    private static object Entry(string variant = "cut", string identity = "v1:fixture") => new
    {
        itemId = "episode", editionId = "edition", variantId = variant, bindingId = "binding",
        sourceFileId = "file", displayName = "NUL.mp4", size = Content.Length, identity,
        fileRevision = 7, identityEpoch = 4, weakIdentity = false, seasonId = "season",
    };

    private static object Admission(bool wrongVersion) => new
    {
        itemId = "episode", editionId = "edition", variantId = wrongVersion ? "other" : "cut",
        bindingId = "binding", sourceFileId = "file", size = Content.Length,
        fileRevision = 7, identityEpoch = 4, weakIdentity = false, identity = "v1:fixture",
        sessionId = "sid", leaseId = "bound", leaseGeneration = 1, endpoint = Root + "/streams/bound/original",
        expiresAt = DateTimeOffset.UtcNow.AddMinutes(5).ToUnixTimeMilliseconds(),
        renewAfter = DateTimeOffset.UtcNow.AddMinutes(3).ToUnixTimeMilliseconds(),
    };

    private static CoreReadHost Host(HttpFixture fixture, string mode) => new()
    {
        Download = mode != "denied",
        Dispatch = (call, _) =>
        {
            if (call.Operation == "asset") return Task.FromResult<object>(fixture.BaseUrl + "/stream/local");
            if (call.Operation == "revoke") return Task.FromResult<object>(new { });
            string endpoint = CoreReadHost.Endpoint(call);
            return Task.FromResult(endpoint switch
            {
                Root + "/libraries/lib/items/show/download-plan" => CoreReadHost.Http(new { workId = "show", items = new[] { Entry() } }),
                Item + "/variants?limit=100&includeUnavailable=true" => CoreReadHost.Http(new { items = new[] { Entry("other"), Entry() } }),
                Item + "/download-resolutions" => mode == "no-admission" ? CoreReadHost.Http(null, 403) : CoreReadHost.Http(Admission(mode == "mismatch")),
                Item + "/download-progress?editionId=edition&variantId=cut&bindingId=binding" =>
                    mode == "revoked" ? CoreReadHost.Http(null, 403) : CoreReadHost.Http(new { identity = mode == "changed" ? "replacement" : "v1:fixture" }),
                Root + "/playback-sessions/sid" => CoreReadHost.Http(null, 204),
                _ => throw new InvalidOperationException(),
            });
        },
    };

    [Theory]
    [InlineData("explicit")]
    [InlineData("plan")]
    [InlineData("exists")]
    [InlineData("revoked")]
    [InlineData("changed")]
    [InlineData("mismatch")]
    [InlineData("cancel")]
    [InlineData("no-admission")]
    [InlineData("wrong-etag")]
    [InlineData("short")]
    public async Task BoundOriginalVerifiesAndNeverReplacesExistingTargets(string mode)
    {
        await using var fixture = new HttpFixture(_ => new FixtureResponse(200, mode == "short" ? [1] : Content,
            "video/mp4", new Dictionary<string, string> { ["ETag"] = mode == "wrong-etag" ? "\"different\"" : "\"bound\"" }));
        await using var host = Host(fixture, mode);
        await using var service = new FilewayClientServices(host);
        var session = await service.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        var scope = new CinemaScope(session.Account, session.Id, CinemaSource.Fileway);
        var series = new CinemaItemRef(scope, "lib", "show", "series");
        var episode = new CinemaItemRef(scope, "lib", "episode", "episode");
        var version = mode == "plan"
            ? Assert.Single(await service.GetDownloadPlanAsync(series, new CinemaSeason(series, "season", 2, "第二季"), Token))
            : (await service.GetVersionsAsync(episode, null, Token)).Items[1];
        Assert.Equal(episode, version.Item);
        Assert.Equal("_NUL.mp4", service.GetDownloadName(version));
        var root = Directory.CreateTempSubdirectory("fileway-cinema-");
        try
        {
            string path = Path.Combine(root.FullName, "selected.mp4");
            if (mode == "exists") await File.WriteAllTextAsync(path, "keep", Token);
            using var stop = CancellationTokenSource.CreateLinkedTokenSource(Token);
            List<CinemaDownloadProgress> events = [];
            var observer = new Observer(update =>
            {
                events.Add(update);
                if (mode == "cancel" && update.ReceivedBytes > 0) stop.Cancel();
            });
            Task Run() => service.DownloadOriginalAsync(version, path, observer, stop.Token);
            if (mode is "plan" or "explicit")
            {
                await Run();
                Assert.Equal(Content, await File.ReadAllBytesAsync(path, Token));
                Assert.Equal(new CinemaDownloadProgress(Content.Length, Content.Length, true), events[^1]);
                var check = Assert.Single(host.Calls, c => c.Operation == "request" &&
                    CoreReadHost.Endpoint(c).Contains("/download-progress?", StringComparison.Ordinal));
                Assert.Equal("GET", check.Parameters!.Value.GetProperty("method").GetString());
            }
            else
            {
                var error = await Assert.ThrowsAsync<FilewayException>(Run);
                Assert.Equal(mode switch
                {
                    "exists" => ErrorCode.Conflict,
                    "revoked" or "no-admission" => ErrorCode.PermissionDenied,
                    "changed" or "mismatch" => ErrorCode.SourceChanged,
                    "cancel" => ErrorCode.Canceled,
                    _ => ErrorCode.ProtocolMismatch,
                }, error.Error.Code);
                if (mode == "exists") Assert.Equal("keep", await File.ReadAllTextAsync(path, Token));
                else Assert.Empty(root.EnumerateFileSystemInfos());
            }
            var resolution = Assert.Single(host.Calls, c => c.Operation == "request" && CoreReadHost.Endpoint(c) == Item + "/download-resolutions");
            Assert.Equal("cut", resolution.Parameters!.Value.GetProperty("body").GetProperty("variantId").GetString());
            Assert.DoesNotContain(host.Calls, c => c.Operation == "request" && CoreReadHost.Endpoint(c).EndsWith("/playback-resolutions", StringComparison.Ordinal));
            if (mode is "no-admission" or "mismatch" or "exists") Assert.Equal(0, fixture.Count);
            if (mode != "no-admission") Assert.Contains(host.Calls, c => c.Operation == "request" && CoreReadHost.Endpoint(c) == Root + "/playback-sessions/sid");
        }
        finally { root.Delete(recursive: true); }
    }

    [Fact]
    public async Task NoDownloadPermissionOrGreenSourceCannotIssueAnAdmission()
    {
        await using var fixture = new HttpFixture();
        await using var host = Host(fixture, "denied");
        await using var service = new FilewayClientServices(host);
        var session = await service.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        var scope = new CinemaScope(session.Account, session.Id, CinemaSource.Fileway);
        var item = new CinemaItemRef(scope, "lib", "show", "series");
        int before = host.Calls.Count;
        var denied = await Assert.ThrowsAsync<FilewayException>(() => service.GetDownloadPlanAsync(item, null, Token));
        Assert.Equal(ErrorCode.PermissionDenied, denied.Error.Code);
        var unavailable = await Assert.ThrowsAsync<FilewayException>(() =>
            service.GetDownloadPlanAsync(item with { Scope = scope with { Source = CinemaSource.UGreen } }, null, Token));
        Assert.Equal(ErrorCode.CapabilityMissing, unavailable.Error.Code);
        Assert.Equal(before, host.Calls.Count);
    }
}
