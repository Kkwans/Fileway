using Fileway.Core.Contracts;
using Fileway.Core.Integration;
using Fileway.Infrastructure.Services;

namespace Fileway.Infrastructure.Tests.Services;

public sealed class CinemaManagementTests
{
    private const string Root = "/api/media-library/v1";
    private const string Library = Root + "/libraries/lib_1";
    private const string Item = Library + "/items/video_1";
    private static CancellationToken Token => TestContext.Current.CancellationToken;

    [Fact]
    public async Task ManagementIsBoundToTheLiveScopeAndExplicitServerGrant()
    {
        await using var fixture = await Fixture.OpenAsync();
        fixture.Grant = false;
        var denied = await Assert.ThrowsAsync<FilewayException>(() =>
            fixture.Service.CreateLibraryAsync(fixture.Scope, "影片", "movie", Token));
        Assert.Equal(ErrorCode.PermissionDenied, denied.Error.Code);
        fixture.Grant = true;
        foreach (var scope in new[] { fixture.Scope with { Source = CinemaSource.UGreen }, fixture.Scope with { SessionId = Guid.NewGuid() } })
            await Assert.ThrowsAsync<FilewayException>(() => fixture.Service.CreateLibraryAsync(scope, "影片", "movie", Token));
        Assert.Empty(fixture.Writes);
    }

    [Fact]
    public async Task SourcePickerRejectsAnUnrelatedDirectoryReturnedAsAChild()
    {
        await using var fixture = await Fixture.OpenAsync();
        fixture.Change = "foreign-child";
        await Assert.ThrowsAsync<FilewayException>(() => fixture.Service.ListSourceDirectoriesAsync(fixture.Scope, null, Token));
        Assert.Empty(fixture.Writes);
    }

    [Fact]
    public async Task ASourceThatNoLongerRepresentsADirectoryCannotBeBound()
    {
        await using var fixture = await Fixture.OpenAsync();
        var library = Assert.Single(await fixture.Service.ListManagedLibrariesAsync(fixture.Scope, Token));
        var page = await fixture.Service.ListSourceDirectoriesAsync(fixture.Scope, null, Token);
        fixture.Change = "source-is-file";
        await Assert.ThrowsAsync<FilewayException>(() => fixture.Service.BindDirectoryAsync(library, page.Items[0].Resource, Token));
        Assert.Empty(fixture.Writes);
    }

    [Fact]
    public async Task CreateAndBindAreSeparateAndOnlyAPickedDirectoryCarriesAuthority()
    {
        await using var fixture = await Fixture.OpenAsync();
        var library = await fixture.Service.CreateLibraryAsync(fixture.Scope, "影片", "movie", Token);
        var page = await fixture.Service.ListSourceDirectoriesAsync(fixture.Scope, null, Token);
        var selected = Assert.Single(page.Items).Resource;
        await Assert.ThrowsAsync<FilewayException>(() => fixture.Service.BindDirectoryAsync(library, selected with { }, Token));
        var binding = await fixture.Service.BindDirectoryAsync(library, selected, Token);
        Assert.Equal("binding", binding.Id);
        Assert.Equal(2, fixture.Writes.Length);
        var body = fixture.Writes[1].Parameters!.Value.GetProperty("body");
        Assert.Equal("/%FF", body.GetProperty("wireRoot").GetString());
        Assert.Equal(4, body.GetProperty("expectedRevision").GetInt32());
        Assert.True(Guid.TryParseExact(body.GetProperty("operationId").GetString(), "N", out _));
        Assert.DoesNotContain(fixture.Writes, call => CoreReadHost.Endpoint(call).EndsWith("/scans", StringComparison.Ordinal));
    }

    [Theory]
    [InlineData("owner")]
    [InlineData("rules")]
    [InlineData("access")]
    [InlineData("busy")]
    [InlineData("revision")]
    public async Task SourceAndScanAuthorityAreCheckedAgainAtSubmission(string change)
    {
        await using var fixture = await Fixture.OpenAsync();
        var status = await fixture.StatusAsync();
        fixture.Change = change;
        await Assert.ThrowsAsync<FilewayException>(() => fixture.Service.StartIncrementalScanAsync(status, status.Bindings[0], Token));
        Assert.Empty(fixture.Writes);
    }

    [Fact]
    public async Task ScanUsesBindingRevisionAndAdvertisedRulesRatherThanTheLibraryRevision()
    {
        await using var fixture = await Fixture.OpenAsync();
        var status = await fixture.StatusAsync();
        var scan = await fixture.Service.StartIncrementalScanAsync(status, status.Bindings[0], Token);
        Assert.Equal("queued", scan.Status);
        var request = Assert.Single(fixture.Writes).Parameters!.Value.GetProperty("body");
        Assert.Equal(2, request.GetProperty("expectedRevision").GetInt64());
        Assert.Equal(7, request.GetProperty("rulesRevision").GetInt64());
        Assert.Equal("incremental", request.GetProperty("mode").GetString());
        Assert.False(request.TryGetProperty("wireRoot", out _));
    }

    [Theory]
    [InlineData("unknown")]
    [InlineData("malformed")]
    public async Task LostOrInconsistentAcknowledgementFencesTheSameActionAcrossRefresh(string fault)
    {
        await using var fixture = await Fixture.OpenAsync();
        fixture.Change = fault;
        var error = await Assert.ThrowsAsync<FilewayException>(() =>
            fixture.Service.CreateLibraryAsync(fixture.Scope, "影片", "movie", Token));
        Assert.Equal(ErrorCode.OutcomeUnknown, error.Error.Code);
        fixture.Change = "";
        await fixture.Service.ListManagedLibrariesAsync(fixture.Scope, Token);
        await Assert.ThrowsAsync<FilewayException>(() => fixture.Service.CreateLibraryAsync(fixture.Scope, "影片", "movie", Token));
        Assert.Single(fixture.Writes);
    }

    [Theory]
    [InlineData(true)]
    [InlineData(false)]
    public async Task ConfirmUsesOnlyTheIssuedPreviewOnceAndSeparatesReceiptFromReadBack(bool matches)
    {
        await using var fixture = await Fixture.OpenAsync();
        fixture.Change = matches ? "" : "another-mapping";
        var item = new CinemaItemRef(fixture.Scope, "lib_1", "video_1", "video");
        var preview = await fixture.Service.PreviewSeriesAsync(item, "示例剧", 2, 3, Token);
        Assert.Equal("title", preview.PreservedFields);
        await Assert.ThrowsAsync<FilewayException>(() => fixture.Service.ConfirmSeriesAsync(preview with { Episode = 9 }, Token));
        Assert.Equal(matches, await fixture.Service.ConfirmSeriesAsync(preview, Token));
        await Assert.ThrowsAsync<FilewayException>(() => fixture.Service.ConfirmSeriesAsync(preview, Token));
        Assert.Equal(2, fixture.Writes.Length);
        Assert.Equal("preview", fixture.Writes[1].Parameters!.Value.GetProperty("body").GetProperty("previewId").GetString());
    }

    private sealed class Fixture : IAsyncDisposable
    {
        private readonly CoreReadHost _host = new();
        internal bool Grant { get; set; } = true;
        internal string Change { get; set; } = "";
        internal FilewayClientServices Service { get; }
        internal CinemaScope Scope { get; private set; } = null!;
        internal HostCall[] Writes => _host.Calls.Where(call => call.Safety == HostCallSafety.Mutation).ToArray();
        private Fixture()
        {
            Service = new FilewayClientServices(_host);
            _host.Dispatch = (call, _) => Task.FromResult(Dispatch(call));
            _host.ErrorForCall = call => Change == "unknown" && call.Safety == HostCallSafety.Mutation
                ? new HostError("OutcomeUnknown", "fixture", false) : null;
        }
        internal static async Task<Fixture> OpenAsync()
        {
            var fixture = new Fixture();
            var session = await fixture.Service.ConnectAsync(CoreReadHost.Profile(), CoreReadHost.Login, Token);
            fixture.Scope = new(session.Account, session.Id, CinemaSource.Fileway);
            return fixture;
        }
        internal async Task<CinemaLibraryStatus> StatusAsync() => await Service.GetLibraryStatusAsync(
            Assert.Single(await Service.ListManagedLibrariesAsync(Scope, Token)), Token);
        public async ValueTask DisposeAsync()
        {
            await Service.DisposeAsync();
            await _host.DisposeAsync();
        }
        private object Dispatch(HostCall call)
        {
            var library = new { id = "lib_1", name = "影片", contentKind = "movie", revision = Change == "revision" ? 5 : 4,
                role = Change == "owner" ? "viewer" : "owner", archived = false };
            var source = new { id = "binding", sourceId = "src", libraryId = "lib_1", access = Change == "access" ? "offline" : "available",
                revision = 2, libraryRevision = 5, authorizationRevision = 1, wireRoot = "/%FF", displayRoot = "/目录" };
            var scan = new { id = "job", libraryId = "lib_1", bindingId = "binding", generation = 1, mode = "incremental",
                status = "queued", rulesRevision = 7, phase = "enumerate", processed = 0, updatedAt = 1_800_000_000_000L };
            var reference = new { libraryId = "lib_1", itemId = "video_1" };
            object value = CoreReadHost.Endpoint(call) switch
            {
                Root + "/home" => new { canActions = new { createLibrary = Grant } },
                Root + "/libraries?limit=100" => new { items = new[] { library } },
                Root + "/libraries" => Change == "malformed" ? new { } : library,
                Library => library,
                Library + "/sources?limit=100" => new { items = new[] { source } },
                Library + "/sources/local" => source,
                Library + "/scans?limit=20" => new { items = Change == "busy" ? new[] { scan } : [] },
                Root + "/scan-support" => new { available = true, localRulesRevision = Change == "rules" ? 8 : 7 },
                Library + "/scans" => scan,
                "/api/resources/" => new { wirePath = "/", name = "", path = "/", isDir = true, size = 0,
                    items = new[] { CoreReadHost.Metadata(Change == "foreign-child" ? "/other/%FF" : "/%FF", directory: true), CoreReadHost.Metadata("/text.txt") } },
                "/api/resources/%FF?metadata=1" => CoreReadHost.Metadata("/%FF", directory: Change != "source-is-file"),
                Item => new { item = new { id = "video_1", libraryId = "lib_1" }, card = new { @ref = reference, title = "视频",
                    structureKind = "video", availability = "available", canActions = new { editMetadata = true } } },
                Item + "/identification" => new { @ref = reference, title = "视频", itemRevision = Writes.Length > 1 ? 3 : 2,
                    structureRevision = Writes.Length > 1 ? 5 : 4, structureKind = Writes.Length > 1 ? "episode" : "video",
                    undoMappingRevision = Change == "another-mapping" ? "different" : "mapping" },
                Item + "/mapping-previews" => new { previewId = "preview", expiresAt = DateTimeOffset.UtcNow.AddMinutes(5).ToUnixTimeMilliseconds(),
                    mapping = new { libraryId = "lib_1", itemId = "video_1", itemRevision = 2, structureRevision = 4,
                        newSeriesTitle = "示例剧", seasonNumber = 2, episodeNumbers = new[] { 3 } },
                    preservedManualFields = new[] { "title" }, playMode = "single", independentStart = true,
                    userStateEffect = "preserve_original_item_state_without_copying_to_other_episodes" },
                Item + "/mapping-commands" => new { libraryId = "lib_1", itemId = "video_1", itemRevision = 3, structureRevision = 5,
                    seriesId = "series", seasonId = "season", episodeIds = new[] { "video_1" }, playMode = "single",
                    independentStart = true, mappingRevision = "mapping" },
                _ => throw new InvalidOperationException(),
            };
            return CoreReadHost.Http(value, CoreReadHost.Endpoint(call) switch
            {
                Root + "/libraries" or Library + "/sources/local" => 201,
                Library + "/scans" => 202, _ => 200,
            });
        }
    }
}
