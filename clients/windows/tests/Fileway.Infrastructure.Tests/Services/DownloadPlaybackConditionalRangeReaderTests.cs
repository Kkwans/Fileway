using System.Collections.Concurrent;
using System.Net;
using System.Net.Http.Headers;
using Fileway.Core.Contracts;
using Fileway.Core.Integration;
using Fileway.Infrastructure.Services;

namespace Fileway.Infrastructure.Tests.Services;

public sealed class DownloadPlaybackConditionalRangeReaderTests
{
    private static readonly DateTimeOffset Modified = new(2026, 10, 13, 1, 2, 3, TimeSpan.Zero);
    private const string Version = "v1-conditional-fixture";
    private static CancellationToken Token => TestContext.Current.CancellationToken;

    [Fact]
    public async Task ConditionalCapabilityPinsVersionOnMetadataLeaseAndRangeResponse()
    {
        var sources = new Sources(32);
        var handler = new Handler(32, includeVersion: true);
        await using var reader = new DownloadPlaybackRangeReader(sources, sources.Source, new(32, Modified), () => { },
            CancellationToken.None, handler);

        byte[] bytes = new byte[32];
        Assert.Equal(32, await reader.ReadAsync(0, bytes, Token));
        Assert.Equal(Pattern(0, 32), bytes);
        Assert.Equal(Version, sources.Acquired.Single().SourceVersion);
        Assert.Equal("bytes=0-31", Assert.Single(handler.Requests).Range);
        Assert.Equal(2, sources.Observations);
    }

    [Fact]
    public async Task ConditionalRangeWithoutMatchingResponseVersionDoesNotPublishBytes()
    {
        var sources = new Sources(32);
        var handler = new Handler(32, includeVersion: false);
        await using var reader = new DownloadPlaybackRangeReader(sources, sources.Source, new(32, Modified), () => { },
            CancellationToken.None, handler);

        byte[] bytes = Enumerable.Repeat((byte)0xa5, 32).ToArray();
        var error = await Assert.ThrowsAsync<FilewayException>(() => reader.ReadAsync(0, bytes, Token).AsTask());
        Assert.Equal(ErrorCode.ProtocolMismatch, error.Error.Code);
        Assert.All(bytes, value => Assert.Equal(0xa5, value));
    }

    [Fact]
    public async Task ExistingWriterPinAuthorizesAnExactConditionalReadAtAnExplicitOffset()
    {
        var sources = new Sources(32);
        var handler = new Handler(32, includeVersion: true);
        await using var reader = PinnedReader(sources, handler, Token);
        byte[] bytes = Sentinel();

        Assert.Equal(8, await reader.ReadAsync(24, bytes, Token));
        Assert.Equal(Pattern(24, 8), bytes);
        Assert.Equal("bytes=24-31", Assert.Single(handler.Requests).Range);
        var request = Assert.Single(sources.Acquired);
        Assert.Equal(Version, request.SourceVersion);
        Assert.Equal(Version, request.Source.SourceVersion);
        Assert.Equal(2, sources.Observations);
        Assert.Equal(1, Assert.Single(sources.Leases).Disposals);
        Assert.Equal(0, sources.LegacyCalls);
    }

    [Theory]
    [InlineData(1, null, ErrorCode.CapabilityMissing)]
    [InlineData(1, "v2-same-length-and-time", ErrorCode.SourceChanged)]
    [InlineData(2, null, ErrorCode.CapabilityMissing)]
    [InlineData(2, "v2-same-length-and-time", ErrorCode.SourceChanged)]
    public async Task WriterPinCannotBeReplacedOrOmittedInEitherObservation(int occurrence, string? observed, ErrorCode expected)
    {
        var sources = new Sources(32) { ObserveVersion = count => count == occurrence ? observed : Version };
        var handler = new Handler(32, includeVersion: true);
        await using var reader = PinnedReader(sources, handler, Token);
        byte[] bytes = Sentinel();

        var error = await Assert.ThrowsAsync<FilewayException>(() => reader.ReadAsync(24, bytes, Token).AsTask());
        Assert.Equal(expected, error.Error.Code);
        Assert.All(bytes, value => Assert.Equal(0xa5, value));
        Assert.Equal(occurrence, sources.Observations);
        Assert.Equal(occurrence - 1, handler.Requests.Count);
        Assert.Equal(occurrence - 1, sources.Acquired.Count);
        Assert.All(sources.Leases, lease => Assert.Equal(1, lease.Disposals));
        var repeated = await Assert.ThrowsAsync<FilewayException>(() => reader.ReadAsync(24, bytes, Token).AsTask());
        Assert.Equal(expected, repeated.Error.Code);
        Assert.Equal(occurrence - 1, handler.Requests.Count);
        Assert.Equal(0, sources.LegacyCalls);
    }

    [Theory]
    [InlineData("lease-version", ErrorCode.SourceChanged)]
    [InlineData("lease-resource-version", ErrorCode.SourceChanged)]
    [InlineData("missing-header", ErrorCode.ProtocolMismatch)]
    [InlineData("different-header", ErrorCode.SourceChanged)]
    [InlineData("wrong-content-range", ErrorCode.ProtocolMismatch)]
    [InlineData("missing-last-modified", ErrorCode.ProtocolMismatch)]
    [InlineData("full-body-200", ErrorCode.SourceChanged)]
    [InlineData("precondition-412", ErrorCode.SourceChanged)]
    public async Task PinnedRangeRejectsMissingOrDriftingEvidenceWithoutPublishingBytes(string scenario, ErrorCode expected)
    {
        var sources = new Sources(32)
        {
            LeaseVersion = scenario == "lease-version" ? "v2-lease" : Version,
            LeaseResourceVersion = scenario == "lease-resource-version" ? "v2-resource" : Version,
        };
        var handler = new Handler(32, includeVersion: scenario != "missing-header")
        {
            ResponseVersion = scenario == "different-header" ? "v2-response" : Version,
            WrongRange = scenario == "wrong-content-range",
            OmitLastModified = scenario == "missing-last-modified",
            Status = scenario switch
            {
                "full-body-200" => HttpStatusCode.OK,
                "precondition-412" => HttpStatusCode.PreconditionFailed,
                _ => HttpStatusCode.PartialContent,
            },
        };
        await using var reader = PinnedReader(sources, handler, Token);
        byte[] bytes = Sentinel();

        var error = await Assert.ThrowsAsync<FilewayException>(() => reader.ReadAsync(24, bytes, Token).AsTask());
        Assert.Equal(expected, error.Error.Code);
        Assert.All(bytes, value => Assert.Equal(0xa5, value));
        Assert.Equal(1, sources.Observations);
        Assert.Equal(scenario.StartsWith("lease", StringComparison.Ordinal) ? 0 : 1, handler.Requests.Count);
        Assert.Equal(1, Assert.Single(sources.Leases).Disposals);
        Assert.Equal(0, sources.LegacyCalls);
    }

    [Fact]
    public void AWriterPinCannotFallBackWhenConditionalCapabilityIsUnavailable()
    {
        var sources = new Sources(32) { Conditional = false };
        using var handler = new Handler(32, includeVersion: false);

        var error = Assert.Throws<FilewayException>(() => PinnedReader(sources, handler, Token));
        Assert.Equal(ErrorCode.CapabilityMissing, error.Error.Code);
        Assert.Equal(0, sources.LegacyCalls);
        Assert.Equal(0, sources.Observations);
        Assert.Empty(sources.Acquired);
        Assert.Empty(handler.Requests);
    }

    [Theory]
    [InlineData("")]
    [InlineData(" ")]
    [InlineData("pinned\nv1")]
    public void MalformedWriterPinCannotBeLearnedFromRemoteMetadata(string pinned)
    {
        var sources = new Sources(32);
        using var handler = new Handler(32, includeVersion: true);

        var error = Assert.Throws<FilewayException>(() => new DownloadPlaybackRangeReader(sources, sources.Source,
            new(32, Modified, pinned), () => { }, CancellationToken.None, handler));
        Assert.Equal(ErrorCode.InvalidRequest, error.Error.Code);
        Assert.Equal(0, sources.Observations);
        Assert.Empty(sources.Acquired);
        Assert.Empty(handler.Requests);
    }

    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public async Task CancellationStillOwnsAndReleasesTheLatePinnedLeaseWithoutFallback(bool authority)
    {
        using var caller = CancellationTokenSource.CreateLinkedTokenSource(Token);
        using var owner = CancellationTokenSource.CreateLinkedTokenSource(Token);
        var entered = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        var release = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        var sources = new Sources(32)
        {
            BeforeLease = () => { entered.TrySetResult(); return release.Task; },
        };
        var handler = new Handler(32, includeVersion: true);
        await using var reader = PinnedReader(sources, handler, owner.Token);
        byte[] bytes = Sentinel();
        var reading = reader.ReadAsync(24, bytes, caller.Token).AsTask();
        try
        {
            await entered.Task.WaitAsync(TimeSpan.FromSeconds(5), Token);
            await (authority ? owner : caller).CancelAsync();
            Assert.False(reading.IsCompleted);
        }
        finally { release.TrySetResult(); }

        var error = await Assert.ThrowsAsync<FilewayException>(() => reading.WaitAsync(TimeSpan.FromSeconds(5), Token));
        Assert.Equal(ErrorCode.Canceled, error.Error.Code);
        Assert.All(bytes, value => Assert.Equal(0xa5, value));
        Assert.Equal(Version, Assert.Single(sources.Acquired).SourceVersion);
        Assert.Equal(1, Assert.Single(sources.Leases).Disposals);
        Assert.Empty(handler.Requests);
        Assert.Equal(0, sources.LegacyCalls);
        reader.RequireReleased();
        if (!authority)
        {
            Assert.Equal(8, await reader.ReadAsync(24, bytes, Token));
            Assert.Equal(Pattern(24, 8), bytes);
            Assert.All(sources.Acquired, request => Assert.Equal(Version, request.SourceVersion));
        }
        else
        {
            var lateRead = await Assert.ThrowsAsync<FilewayException>(() =>
                reader.ReadAsync(24, bytes, Token).AsTask());
            Assert.Equal(ErrorCode.Canceled, lateRead.Error.Code);
            Assert.All(bytes, value => Assert.Equal(0xa5, value));
            Assert.Empty(handler.Requests);
            Assert.Single(sources.Acquired);
        }
    }

    private static DownloadPlaybackRangeReader PinnedReader(Sources sources, Handler handler,
        CancellationToken authority) =>
        new(sources, sources.Source, new(32, Modified, Version), () => { }, authority, handler);

    private static byte[] Sentinel() => Enumerable.Repeat((byte)0xa5, 8).ToArray();

    private static byte[] Pattern(long offset, int count) =>
        Enumerable.Range(0, count).Select(index => (byte)((offset + index) % 251)).ToArray();

    private sealed class Sources(long length) : IDownloadSourceProvider, IConditionalDownloadSourceProvider
    {
        internal RemoteResourceRef Source { get; } = new(new(Guid.NewGuid(), Guid.NewGuid(), "fixture-user"),
            "/private/conditional.bin", "conditional.bin", "/conditional.bin");
        internal ConcurrentQueue<ConditionalDownloadLeaseRequest> Acquired { get; } = new();
        internal ConcurrentQueue<Lease> Leases { get; } = new();
        internal bool Conditional { get; init; } = true;
        internal Func<int, string?> ObserveVersion { get; init; } = _ => Version;
        internal string LeaseVersion { get; init; } = Version;
        internal string LeaseResourceVersion { get; init; } = Version;
        internal Func<Task>? BeforeLease { get; init; }
        private int _observations, _legacyCalls;
        internal int Observations => Volatile.Read(ref _observations);
        internal int LegacyCalls => Volatile.Read(ref _legacyCalls);

        public bool CanUseConditionalDownload(RemoteResourceRef resource) => Conditional;

        public Task<RemoteFile> PrepareConditionalDownloadAsync(RemoteResourceRef resource,
            CancellationToken cancellationToken)
        {
            Assert.Equal(Source, resource);
            int count = Interlocked.Increment(ref _observations);
            return Task.FromResult(new RemoteFile(Source with { SourceVersion = ObserveVersion(count) }, false, length, Modified));
        }

        public async Task<IDownloadLease> AcquireConditionalDownloadAsync(ConditionalDownloadLeaseRequest request,
            CancellationToken cancellationToken)
        {
            Assert.Equal(length, request.Length);
            Assert.Equal(Source.WirePath, request.Source.WirePath);
            Assert.Equal(Version, request.SourceVersion);
            Acquired.Enqueue(request);
            if (BeforeLease is { } before) await before();
            var lease = new Lease(request, LeaseVersion, LeaseResourceVersion);
            Leases.Enqueue(lease);
            return lease;
        }

        public Task<RemoteFile> PrepareDownloadAsync(RemoteResourceRef resource, CancellationToken cancellationToken)
        {
            Interlocked.Increment(ref _legacyCalls);
            throw new InvalidOperationException("Conditional fixture must not use fresh metadata.");
        }

        public Task<IDownloadLease> AcquireDownloadAsync(DownloadLeaseRequest request, CancellationToken cancellationToken)
        {
            Interlocked.Increment(ref _legacyCalls);
            throw new InvalidOperationException("Conditional fixture must not use fresh lease acquisition.");
        }

        public Task<FileChecksumResult> CalculateDownloadChecksumAsync(DownloadLeaseRequest request,
            CancellationToken cancellationToken) => throw new InvalidOperationException("Not used by playback.");
    }

    private sealed class Lease(ConditionalDownloadLeaseRequest request, string version, string resourceVersion) : IDownloadLease
    {
        private int _disposals;
        internal int Disposals => Volatile.Read(ref _disposals);
        public RemoteResourceRef Resource { get; } = request.Source with { SourceVersion = resourceVersion };
        public Uri Address { get; } = new("http://127.0.0.1:41234/stream/conditional");
        public long Length { get; } = request.Length;
        public string? SourceVersion { get; } = version;
        public bool SupportsResume => false;
        public ValueTask DisposeAsync()
        {
            Assert.Equal(1, Interlocked.Increment(ref _disposals));
            return ValueTask.CompletedTask;
        }
    }

    private sealed record Request(string? Range);

    private sealed class Handler(long length, bool includeVersion) : HttpMessageHandler
    {
        internal ConcurrentQueue<Request> Requests { get; } = new();
        internal string ResponseVersion { get; init; } = Version;
        internal bool WrongRange { get; init; }
        internal bool OmitLastModified { get; init; }
        internal HttpStatusCode Status { get; init; } = HttpStatusCode.PartialContent;

        protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request,
            CancellationToken cancellationToken)
        {
            Requests.Enqueue(new(request.Headers.Range?.ToString()));
            var range = Assert.Single(request.Headers.Range!.Ranges);
            long start = range.From!.Value;
            long end = range.To!.Value;
            int count = checked((int)(end - start + 1));
            var content = new ByteArrayContent(Pattern(start, count));
            content.Headers.ContentRange = new ContentRangeHeaderValue(WrongRange ? start - 1 : start, end, length);
            content.Headers.ContentLength = count;
            if (!OmitLastModified) content.Headers.LastModified = Modified;
            content.Headers.ContentType = new MediaTypeHeaderValue("application/octet-stream");
            var response = new HttpResponseMessage(Status) { Content = content };
            if (includeVersion) response.Headers.TryAddWithoutValidation("X-Fileway-Source-Version", ResponseVersion);
            return Task.FromResult(response);
        }
    }
}
