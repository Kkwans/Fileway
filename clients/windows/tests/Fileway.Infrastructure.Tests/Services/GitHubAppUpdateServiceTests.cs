using System.Net;
using System.Text;
using System.Text.Json;
using Fileway.Core.Contracts;
using Fileway.Infrastructure.Services;

namespace Fileway.Infrastructure.Tests.Services;

public sealed class GitHubAppUpdateServiceTests
{
    private const string Project = "https://github.com/Kkwans/Fileway";
    private static CancellationToken Token => TestContext.Current.CancellationToken;

    [Fact]
    public async Task LaterPageCanContainTheOnlyWindowsInstaller()
    {
        using var handler = new Catalog(page => page == 1
            ? Page(Enumerable.Repeat(new { tag_name = "android-0.9.0", draft = false, assets = Array.Empty<object>() }, 100))
            : Page([Release("0.9.0")]));
        using var client = new HttpClient(handler);
        var latest = await new GitHubAppUpdateService(client).GetLatestWindowsReleaseAsync(Token);
        Assert.Equal(new WindowsRelease(new Version(0, 9, 0), false, new Uri(Project + "/releases/tag/windows-0.9.0")), latest);
        Assert.Equal(2, handler.Pages);
    }

    [Fact]
    public async Task PaginationOnlyUsesTheFixedRepositoryEvenWhenALinkSuggestsAnotherOrigin()
    {
        using var handler = new Catalog(page =>
        {
            if (page == 2) return Page([Release("1.2.3")]);
            var response = Page([Release("1.2.3", preview: true)]);
            response.Headers.TryAddWithoutValidation("Link", "<https://other.invalid/path>; rel=\"next\"");
            return response;
        });
        using var client = new HttpClient(handler);
        var latest = await new GitHubAppUpdateService(client).GetLatestWindowsReleaseAsync(Token);
        Assert.False(Assert.IsType<WindowsRelease>(latest).Preview);
        Assert.Equal(2, handler.Pages);
    }

    [Theory]
    [InlineData(true)]
    [InlineData(false)]
    public async Task StableInstallerWinsOnATieRegardlessOfAssetOrder(bool previewFirst)
    {
        const string tag = "windows-1.2.3";
        var preview = Asset(tag, "Fileway-1.2.3-preview.12-win-x64-unsigned-preview-setup.exe");
        var stable = Asset(tag, "Fileway-1.2.3-win-x64-unsigned-setup.exe");
        var row = new { tag_name = tag, draft = false, prerelease = false,
            assets = previewFirst ? new[] { preview, stable } : new[] { stable, preview } };
        using var client = new HttpClient(new Catalog(_ => Page([row, Release("1.2.3", true)])));
        var latest = await new GitHubAppUpdateService(client).GetLatestWindowsReleaseAsync(Token);
        Assert.False(Assert.IsType<WindowsRelease>(latest).Preview);
    }

    [Theory]
    [InlineData("windows-preview-1.2.3-abcdef0", false, "Fileway-1.2.3-win-x64-unsigned-setup.exe")]
    [InlineData("windows-1.2.3", true, "Fileway-1.2.3-win-x64-setup.exe")]
    [InlineData("windows-1.2.3", false, "Fileway-1.2.3-preview.5-win-x64-unsigned-preview-setup.exe")]
    public async Task PreviewSignalsArePreservedAndOnlyProjectReleasePagesAreReturned(string tag, bool prerelease, string name)
    {
        var row = new { tag_name = tag, draft = false, prerelease, assets = new[] { Asset(tag, name) }, html_url = "https://other.invalid/" };
        using var client = new HttpClient(new Catalog(_ => Page([row, Release("1.2.2")])));
        var latest = await new GitHubAppUpdateService(client).GetLatestWindowsReleaseAsync(Token);
        Assert.True(Assert.IsType<WindowsRelease>(latest).Preview);
        Assert.Equal(Project + "/releases/tag/" + tag, latest.ReleasePage.AbsoluteUri);
    }

    [Fact]
    public async Task NonMatchingAssetsAndMalformedMetadataDoNotBecomeUpdates()
    {
        const string tag = "windows-1.2.3";
        const string name = "Fileway-1.2.3-win-x64-unsigned-setup.exe";
        var invalid = new { tag_name = tag, draft = false, prerelease = false, assets = new[]
        {
            Asset(tag, name, "https://other.invalid/" + name),
            Asset(tag, name, $"{Project}/releases/download/{tag}/{name}?other=1"),
            Asset(tag, name, $"{Project}/releases/download/windows-1.0.0/{name}"),
            Asset(tag, name, size: 0), Asset(tag, name, state: "starter"),
            Asset(tag, "Fileway-1.2.4-win-x64-unsigned-setup.exe"),
            Asset(tag, "Fileway-1.2.3-win-arm64-setup.exe"),
            Asset(tag, "Fileway-1.2.3-win-x64-unsigned.zip"),
        } };
        object[] rows = [invalid, Release("0.9.0", draft: true), Release("01.2.3"),
            new { tag_name = tag, draft = false, prerelease = "false", assets = new[] { Asset(tag, name) } }];
        using var client = new HttpClient(new Catalog(_ => Page(rows)));
        Assert.Null(await new GitHubAppUpdateService(client).GetLatestWindowsReleaseAsync(Token));
    }

    [Fact]
    public async Task LastFullPageWithOnlyPreviousLinkDoesNotRequireAnExtraRequest()
    {
        using var handler = new Catalog(page =>
        {
            var response = Page(Enumerable.Repeat(Release("1.0.0"), 100));
            if (page == GitHubAppUpdateService.MaximumPages)
                response.Headers.TryAddWithoutValidation("Link", "<https://api.github.com/>; rel=\"prev\"");
            return response;
        });
        using var client = new HttpClient(handler);
        var latest = await new GitHubAppUpdateService(client).GetLatestWindowsReleaseAsync(Token);
        Assert.Equal(new Version(1, 0, 0), latest?.Version);
        Assert.Equal(GitHubAppUpdateService.MaximumPages, handler.Pages);
    }

    [Fact]
    public async Task CancellationStopsPaginationWithoutReportingNoUpdate()
    {
        using var stop = CancellationTokenSource.CreateLinkedTokenSource(Token);
        using var handler = new Catalog(_ =>
        {
            stop.Cancel();
            return Page(Enumerable.Repeat(Release("1.0.0"), 100));
        });
        using var client = new HttpClient(handler);
        await Assert.ThrowsAnyAsync<OperationCanceledException>(() =>
            new GitHubAppUpdateService(client).GetLatestWindowsReleaseAsync(stop.Token));
        Assert.Equal(1, handler.Pages);
    }

    [Fact]
    public async Task NeverReportsCurrentOrEmptyWhenTheCatalogIsTruncated()
    {
        using var handler = new Catalog(_ => Page(Enumerable.Repeat(Release("1.0.0"), 100)));
        using var client = new HttpClient(handler);
        var failure = await Assert.ThrowsAsync<FilewayException>(() => new GitHubAppUpdateService(client).GetLatestWindowsReleaseAsync(Token));
        Assert.Equal(ErrorCode.ResponseTooLarge, failure.Error.Code);
        Assert.Equal(GitHubAppUpdateService.MaximumPages, handler.Pages);
    }

    [Theory]
    [InlineData(HttpStatusCode.BadGateway, ErrorCode.NetworkUnavailable)]
    [InlineData(HttpStatusCode.Redirect, ErrorCode.NetworkUnavailable)]
    [InlineData(HttpStatusCode.OK, ErrorCode.ProtocolMismatch)]
    [InlineData(HttpStatusCode.PartialContent, ErrorCode.ProtocolMismatch)]
    public async Task InvalidLaterResponsesDoNotReturnEarlierCandidates(HttpStatusCode status, ErrorCode expected)
    {
        using var client = new HttpClient(new Catalog(page => page == 1 ? Page(Enumerable.Repeat(Release("1.0.0"), 100))
            : new HttpResponseMessage(status) { Content = new StringContent("{}", Encoding.UTF8, "application/json") }));
        var failure = await Assert.ThrowsAsync<FilewayException>(() => new GitHubAppUpdateService(client).GetLatestWindowsReleaseAsync(Token));
        Assert.Equal(expected, failure.Error.Code);
    }

    private static object Release(string version, bool preview = false, bool draft = false)
    {
        string tag = (preview ? "windows-preview-" : "windows-") + version;
        return new { tag_name = tag, draft, prerelease = preview, assets = new[] { Asset(tag, $"Fileway-{version}-win-x64-unsigned-setup.exe") } };
    }

    private static object Asset(string tag, string name, string? url = null, int size = 20, string state = "uploaded") =>
        new { name, state, size, browser_download_url = url ?? $"{Project}/releases/download/{tag}/{name}" };

    private static HttpResponseMessage Page(IEnumerable<object> rows) => new(HttpStatusCode.OK)
    {
        Content = new StringContent(JsonSerializer.Serialize(rows), Encoding.UTF8, "application/json"),
    };

    private sealed class Catalog(Func<int, HttpResponseMessage> respond) : HttpMessageHandler
    {
        internal int Pages { get; private set; }
        protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken cancellationToken)
        {
            cancellationToken.ThrowIfCancellationRequested();
            Assert.Equal(HttpMethod.Get, request.Method);
            Assert.Equal($"https://api.github.com/repos/Kkwans/Fileway/releases?per_page=100&page={++Pages}", request.RequestUri?.AbsoluteUri);
            Assert.Null(request.Headers.Authorization);
            Assert.False(request.Headers.Contains("Cookie"));
            return Task.FromResult(respond(Pages));
        }
    }
}
