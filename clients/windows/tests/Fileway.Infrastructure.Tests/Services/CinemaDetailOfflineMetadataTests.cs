using System.Text.Json;
using Fileway.Core.Contracts;
using Fileway.Core.Integration;
using Fileway.Infrastructure.Services;

namespace Fileway.Infrastructure.Tests.Services;

public sealed class CinemaDetailOfflineMetadataTests
{
    private static CancellationToken Token => TestContext.Current.CancellationToken;
    private const string Item = "/api/media-library/v1/libraries/lib/items/film";

    [Theory]
    [InlineData("partial_metadata", "offline", true)]
    [InlineData("partial_metadata", "restricted", false)]
    [InlineData("partial_metadata", "unmatched", false)]
    [InlineData("partial_metadata", "partial", false)]
    [InlineData("partial_metadata", null, false)]
    [InlineData("ready", "offline", false)]
    [InlineData("offline", "offline", false)]
    [InlineData(null, null, false)]
    public async Task OnlyExplicitOfflineMetadataMarksDetailAndPlayableActionsAreRetained(
        string? pageState, string? metadataState, bool expected)
    {
        await using var host = ReadDetail(new
        {
            pageState,
            item = new { libraryId = "lib", id = "film" },
            card = new
            {
                @ref = new { libraryId = "lib", itemId = "film" },
                structureKind = "movie", title = "可播放的合成影片", availability = "available", metadataState,
                canActions = new { play = true, downloadOriginal = true, favorite = true, editMetadata = false },
            },
        });
        await using var service = new FilewayClientServices(host);
        var item = await ConnectAsync(service);
        var detail = await service.GetDetailAsync(item, Token);

        Assert.Equal(expected, detail.HasOfflineMetadata);
        Assert.Equal(item, detail.Card.Ref);
        Assert.True(detail.Card.CanPlay);
        Assert.True(detail.CanDownload);
        Assert.True(detail.CanFavorite);
        Assert.False(detail.CanManage);
        Assert.Single(host.Calls.Where(IsMediaRead));
    }

    [Fact]
    public async Task PartialDetailWithoutCardStillFailsInsteadOfInventingPlayableMetadata()
    {
        await using var host = ReadDetail(new
        {
            pageState = "partial_metadata", item = new { libraryId = "lib", id = "film" },
        });
        await using var service = new FilewayClientServices(host);
        var item = await ConnectAsync(service);

        await Assert.ThrowsAsync<FilewayException>(() => service.GetDetailAsync(item, Token));
        Assert.Single(host.Calls.Where(IsMediaRead));
    }

    private static CoreReadHost ReadDetail(object body) => new()
    {
        Dispatch = (call, _) => Task.FromResult(IsMediaRead(call)
            ? CoreReadHost.Http(body)
            : throw new InvalidOperationException("Unexpected fixture request.")),
    };

    private static bool IsMediaRead(HostCall call) => call.Operation == "request" &&
        CoreReadHost.Endpoint(call) == Item && call.Parameters?.GetProperty("method").GetString() == "GET";

    private static async Task<CinemaItemRef> ConnectAsync(FilewayClientServices service)
    {
        var session = await service.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
        return new(new(session.Account, session.Id, CinemaSource.Fileway), "lib", "film", "movie");
    }
}
