using Fileway.Core.Contracts;
using Fileway.Core.Integration;
using Fileway.Playback;
using Fileway.Playback.Contracts;

namespace Fileway.Infrastructure.Tests.Playback;

public sealed class CinemaPlaybackLifetimeTests
{
    private static CancellationToken Token => TestContext.Current.CancellationToken;
    private static PlaybackSnapshot Playing => new(Guid.NewGuid(), 1, "Movie", PlaybackStatus.Playing,
        TimeSpan.FromSeconds(85), TimeSpan.FromSeconds(30), TimeSpan.FromMinutes(10), true, [],
        new SubtitleCapabilities(true, true, true, true, true), new PlaybackDiagnostics(), CinemaSource: CinemaSource.UGreen);

    [Theory]
    [InlineData("https://example.invalid/movie")]
    [InlineData("http://127.0.0.1/movie")]
    [InlineData("file:///movie")]
    public async Task RejectedInputReleasesExactlyOnceBeforeNativeSetup(string address)
    {
        var stream = new StreamFixture { StreamUri = new Uri(address) };
        await using var service = stream.Service();
        var error = await Assert.ThrowsAsync<FilewayException>(() => service.OpenAsync(stream.Request, Token));
        Assert.Equal(ErrorCode.InvalidRequest, error.Error.Code);
        Assert.Equal(1, stream.Disposed);
    }

    [Fact]
    public async Task CancelledOpenAndNativeLoadFailureEachReleaseTheirOwnStream()
    {
        var first = new StreamFixture();
        var second = new StreamFixture();
        await using var service = first.Service();
        await Assert.ThrowsAnyAsync<OperationCanceledException>(() =>
            service.OpenAsync(first.Request, new CancellationToken(canceled: true)));
        await Assert.ThrowsAsync<FilewayException>(() => service.OpenAsync(second.Request, Token));
        Assert.Equal(1, first.Disposed);
        Assert.Equal(1, second.Disposed);
    }

    [Theory]
    [InlineData(PlaybackStatus.Ended, true)]
    [InlineData(PlaybackStatus.Playing, false)]
    [InlineData(PlaybackStatus.Paused, false)]
    public async Task FinalFlushUsesConfirmedPositionBeforeReleasing(PlaybackStatus status, bool ended)
    {
        var stream = new StreamFixture();
        await using (var lifetime = new CinemaPlaybackLifetime(stream, _ => { }, () => { }))
        {
            lifetime.Start();
            lifetime.Observe(Playing with { Status = status, Duration = TimeSpan.FromSeconds(31) });
            lifetime.Observe(Playing with { Status = PlaybackStatus.Closing, ConfirmedPosition = TimeSpan.FromMinutes(3) });
        }
        Assert.Equal((TimeSpan.FromSeconds(30), TimeSpan.FromSeconds(31), ended), Assert.Single(stream.Writes));
        Assert.Equal(1, stream.Disposed);
        Assert.Equal(0, stream.Renewals);
    }

    [Theory]
    [InlineData(true)]
    [InlineData(false)]
    public async Task ReadOnlyOrMissingDurationCannotSubmitGreenProgress(bool allowed)
    {
        var stream = new StreamFixture { CanWriteProgress = allowed };
        await using (var lifetime = new CinemaPlaybackLifetime(stream, _ => { }, () => { }))
        {
            lifetime.Start();
            lifetime.Observe(Playing with { Duration = allowed ? null : Playing.Duration });
        }
        Assert.Empty(stream.Writes);
    }

    [Fact]
    public async Task EndWhilePauseReportIsPendingIsSavedOnceBeforeDisposal()
    {
        var first = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        var release = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        var stream = new StreamFixture { FirstWrite = first, ReleaseWrite = release };
        await using (var lifetime = new CinemaPlaybackLifetime(stream, _ => { }, () => { }))
        {
            lifetime.Start();
            lifetime.Observe(Playing with { Status = PlaybackStatus.Paused });
            try
            {
                await first.Task.WaitAsync(TimeSpan.FromSeconds(5), Token);
                lifetime.Observe(Playing with { Status = PlaybackStatus.Ended, ConfirmedPosition = Playing.Duration });
            }
            finally { release.TrySetResult(); }
        }
        Assert.Collection(stream.Writes, pause => Assert.False(pause.Item3), end => Assert.True(end.Item3));
        Assert.Equal(1, stream.Disposed);
    }

    [Fact]
    public async Task TruncatedStreamDoesNotMarkTheEpisodeWatched()
    {
        var stream = new StreamFixture();
        await using (var lifetime = new CinemaPlaybackLifetime(stream, _ => { }, () => { }))
        {
            lifetime.Start();
            lifetime.Observe(Playing with { Status = PlaybackStatus.Ended });
        }
        Assert.False(Assert.Single(stream.Writes).Item3);
    }

    [Fact]
    public async Task UnknownMutationOutcomeStopsFurtherWritesEvenAtClose()
    {
        var stream = new StreamFixture { ReportError = ErrorCode.OutcomeUnknown };
        var seen = new TaskCompletionSource<ErrorInfo?>(TaskCreationOptions.RunContinuationsAsynchronously);
        await using (var lifetime = new CinemaPlaybackLifetime(stream, error => seen.TrySetResult(error), () => { }))
        {
            lifetime.Start();
            lifetime.Observe(Playing with { Status = PlaybackStatus.Paused });
            var error = await seen.Task.WaitAsync(TimeSpan.FromSeconds(5), Token);
            Assert.Equal(ErrorCode.OutcomeUnknown, error?.Code);
            lifetime.Observe(Playing with { Status = PlaybackStatus.Ended, ConfirmedPosition = TimeSpan.FromMinutes(5) });
        }
        Assert.Single(stream.Writes);
    }

    [Fact]
    public async Task ExplicitRenewalDenialRevokesOnlyTheBoundStream()
    {
        var stream = new StreamFixture { RenewAfter = DateTimeOffset.UtcNow.AddMinutes(-1) };
        var denied = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        await using (var lifetime = new CinemaPlaybackLifetime(stream, _ => { }, () => denied.TrySetResult()))
        {
            lifetime.Start();
            await denied.Task.WaitAsync(TimeSpan.FromSeconds(5), Token);
            lifetime.Observe(Playing);
        }
        Assert.Equal(1, stream.Renewals);
        Assert.Empty(stream.Writes);
    }

    private sealed class StreamFixture : ICinemaPlayback, IResourceLeaseProvider, IPlaybackSurfaceFactory
    {
        public CinemaVersion Version { get; } = new(new CinemaItemRef(
            new CinemaScope(new AccountKey(Guid.NewGuid(), Guid.NewGuid(), "test"), Guid.NewGuid(), CinemaSource.UGreen),
            "lib", "movie", "movie"), "edition", "Movie", null, null, null, null, true);
        public Uri StreamUri { get; init; } = new("http://127.0.0.1:1234/stream/fixture");
        public TimeSpan? ResumePosition => TimeSpan.FromSeconds(8);
        public bool CanWriteProgress { get; set; } = true;
        internal TaskCompletionSource? FirstWrite { get; init; }
        internal TaskCompletionSource? ReleaseWrite { get; init; }
        public DateTimeOffset ExpiresAt => DateTimeOffset.UtcNow.AddHours(1);
        public DateTimeOffset? RenewAfter { get; init; }
        internal int Renewals { get; private set; }
        internal int Disposed { get; private set; }
        internal ErrorCode? ReportError { get; init; }
        internal List<(TimeSpan, TimeSpan?, bool)> Writes { get; } = [];
        internal PlaybackOpenRequest Request => new(new CinemaPlaybackInput(this));
        internal MpvPlaybackService Service() => new(this, this, Path.Combine(Path.GetTempPath(), Guid.NewGuid().ToString("N")));
        public Task RenewAsync(CancellationToken cancellationToken)
        {
            Renewals++;
            throw new FilewayException(new ErrorInfo(ErrorCode.PermissionDenied, "denied"));
        }
        public async Task<TimeSpan> ReportAsync(TimeSpan position, TimeSpan? duration, bool ended, CancellationToken cancellationToken)
        {
            ObjectDisposedException.ThrowIf(Disposed != 0, this);
            Writes.Add((position, duration, ended));
            if (ReportError is { } code) throw new FilewayException(new ErrorInfo(code, "failed"));
            if (Writes.Count == 1 && FirstWrite is not null && ReleaseWrite is not null)
            {
                CanWriteProgress = false;
                FirstWrite.TrySetResult();
                await ReleaseWrite.Task.WaitAsync(cancellationToken);
                CanWriteProgress = true;
            }
            return position;
        }
        public ValueTask DisposeAsync() { Disposed++; return ValueTask.CompletedTask; }
        public Task<IResourceLease> AcquireAsync(RemoteResourceRef resource, CancellationToken cancellationToken) => throw new NotSupportedException();
        public Task<IPlaybackSurface> CreateAsync(IPlaybackSession session, CancellationToken cancellationToken) => throw new NotSupportedException();
    }
}
