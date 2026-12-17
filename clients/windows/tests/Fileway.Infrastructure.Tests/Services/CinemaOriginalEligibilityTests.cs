using Fileway.Core.Contracts;
using Fileway.Infrastructure.Services;

namespace Fileway.Infrastructure.Tests.Services;

public sealed class CinemaOriginalEligibilityTests
{
    private const string Episode = "/api/media-library/v1/libraries/lib/items/chapter";
    private const string Series = "/api/media-library/v1/libraries/lib/items/show";
    private static CancellationToken Token => TestContext.Current.CancellationToken;

    private static Dictionary<string, object> Entry(string id, string fileName, bool? weak, int size = 500,
        string availability = "available")
    {
        var entry = new Dictionary<string, object>(StringComparer.Ordinal)
        {
            ["itemId"] = "chapter", ["editionId"] = "edition", ["variantId"] = id,
            ["bindingId"] = "bind", ["sourceFileId"] = "file", ["displayName"] = fileName,
            ["fileRevision"] = 7, ["identityEpoch"] = 4, ["size"] = size, ["availability"] = availability,
            ["seasonId"] = "season", ["identity"] = "v1:fixture",
        };
        if (weak is bool reported) entry["weakIdentity"] = reported;
        return entry;
    }

    [Fact]
    public async Task PlaybackAvailabilityDoesNotGrantPreselectionForWeakOrUnreportedOriginals()
    {
        await using var host = new CoreReadHost
        {
            Dispatch = (call, _) => Task.FromResult<object>(CoreReadHost.Endpoint(call) == Episode + "/variants?limit=100&includeUnavailable=true"
                ? CoreReadHost.Http(new
                {
                    items = new[] { Entry("strong", "正片.mp4", false), Entry("weak", "旧加长版.mp4", true),
                        Entry("missing", "未报告版.mp4", null), Entry("zero", "体积未知.mp4", false, size: 0),
                        Entry("denied", "无权限版.mp4", false, availability: "denied"),
                        Entry("offline", "离线版.mp4", false, availability: "offline") },
                })
                : throw new InvalidOperationException("Eligibility must not add a request.")),
        };
        await using var sut = new FilewayClientServices(host);
        var session = await sut.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        var item = new CinemaItemRef(new CinemaScope(session.Account, session.Id, CinemaSource.Fileway), "lib", "chapter", "episode");
        var page = await sut.GetVersionsAsync(item, null, Token);
        Assert.All(page.Items.Take(4), v => Assert.Equal("available", v.Availability));
        Assert.Equal("denied", page.Items[4].Availability);
        Assert.Equal("offline", page.Items[5].Availability);
        int before = host.Calls.Count;

        Assert.Equal(new[] { CinemaOriginalChoice.CanSelect, CinemaOriginalChoice.CannotVerify, CinemaOriginalChoice.CannotVerify,
            CinemaOriginalChoice.CannotVerify, CinemaOriginalChoice.NotAllowed, CinemaOriginalChoice.CannotVerify },
            page.Items.Select(sut.OriginalChoice));
        Assert.Equal(CinemaOriginalChoice.CheckRequired, sut.OriginalChoice(page.Items[0] with { DisplayName = "duplicate.mp4" }));
        Assert.Equal("正片.mp4", sut.GetDownloadName(page.Items[0]));
        Assert.Equal(ErrorCode.CapabilityMissing,
            Assert.Throws<FilewayException>(() => sut.GetDownloadName(page.Items[1])).Error.Code);
        Assert.Equal(ErrorCode.CapabilityMissing,
            Assert.Throws<FilewayException>(() => sut.GetDownloadName(page.Items[2])).Error.Code);
        Assert.Equal(before, host.Calls.Count);
    }

    [Fact]
    public async Task LegacyServerWithOnlyExistingPlanRemainsEligibleWithoutAnExtraRequest()
    {
        await using var host = new CoreReadHost
        {
            Dispatch = (call, _) => Task.FromResult<object>(CoreReadHost.Endpoint(call) == Series + "/download-plan"
                ? CoreReadHost.Http(new { workId = "show", items = new[] { Entry("strong", "正片.mp4", false) } })
                : throw new InvalidOperationException("Unexpected extra operation.")),
        };
        await using var sut = new FilewayClientServices(host);
        var session = await sut.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        var show = new CinemaItemRef(new CinemaScope(session.Account, session.Id, CinemaSource.Fileway), "lib", "show", "series");
        var only = Assert.Single(await sut.GetDownloadPlanAsync(show, new CinemaSeason(show, "season", 1, "第一季"), Token));
        int before = host.Calls.Count;

        Assert.Equal(CinemaOriginalChoice.CanSelect, sut.OriginalChoice(only));
        Assert.Equal("正片.mp4", sut.GetDownloadName(only));
        Assert.Equal(before, host.Calls.Count);
        Assert.Single(host.Calls, call => call.Operation == "request" && CoreReadHost.Endpoint(call) == Series + "/download-plan");
        Assert.DoesNotContain(host.Calls, call => call.Operation is "asset" or "revoke" ||
            call.Operation == "request" && CoreReadHost.Endpoint(call).EndsWith("/download-resolutions", StringComparison.Ordinal));
    }

    [Fact]
    public async Task ReadOnlyEligibilityDoesNotAssumeAccountPermission()
    {
        await using var host = new CoreReadHost
        {
            Download = false,
            Dispatch = (call, _) => Task.FromResult<object>(CoreReadHost.Endpoint(call) == Episode + "/variants?limit=100&includeUnavailable=true"
                ? CoreReadHost.Http(new { items = new[] { Entry("strong", "正片.mp4", false) } })
                : throw new InvalidOperationException("Unexpected extra operation.")),
        };
        await using var sut = new FilewayClientServices(host);
        var session = await sut.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        var item = new CinemaItemRef(new CinemaScope(session.Account, session.Id, CinemaSource.Fileway), "lib", "chapter", "episode");
        var only = Assert.Single((await sut.GetVersionsAsync(item, null, Token)).Items);
        int before = host.Calls.Count;
        Assert.Equal(CinemaOriginalChoice.NotAllowed, sut.OriginalChoice(only));
        Assert.Equal(before, host.Calls.Count);
    }
}
