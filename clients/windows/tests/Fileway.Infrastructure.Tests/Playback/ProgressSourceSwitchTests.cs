using System.Runtime.CompilerServices;
using Fileway.Core.Contracts;
using Fileway.Playback;

namespace Fileway.Infrastructure.Tests.Playback;

public sealed class ProgressSourceSwitchTests
{
    private static readonly AccountKey Account = new(Guid.NewGuid(), Guid.NewGuid(), "test");
    private static readonly RemoteResourceRef First = new(Account, "/first", "first", "/first");
    private static readonly RemoteResourceRef Second = new(Account, "/second", "second", "/second");

    [Fact]
    public void ReloadUsesOnlyConfirmedPositionAndNeverCarriesItToAnotherEpisode()
    {
        var snapshot = new Engine().Snapshot with { Position = TimeSpan.FromMinutes(5) };
        Assert.Equal(TimeSpan.FromSeconds(30), MpvPlaybackSession.ReplacementStart(snapshot, First));
        Assert.Equal(TimeSpan.Zero, MpvPlaybackSession.ReplacementStart(snapshot, Second));
        Assert.Equal(TimeSpan.Zero, MpvPlaybackSession.ReplacementStart(snapshot with { ConfirmedPosition = null }, First));
        Assert.Equal(TimeSpan.Zero, MpvPlaybackSession.ReplacementStart(snapshot with { Status = PlaybackStatus.Ended }, First));
        Assert.Equal(TimeSpan.Zero, MpvPlaybackSession.ReplacementStart(snapshot, First with { SourceVersion = "new" }));
    }

    [Fact]
    public async Task SwitchingFlushesOldBookmarkAndSavesNewPositionAgainstNewIdentity()
    {
        var store = new Bookmarks();
        var engine = new Engine();
        await using var session = new ProgressPlaybackSession(engine, First, store,
            new PlaybackResumePrompt(TimeSpan.FromMinutes(2), PlaybackResumeMode.Ask), null);
        await session.PlayAsync(new RemotePlaybackInput(Second), TestContext.Current.CancellationToken);
        Assert.Null(session.Snapshot.ResumePrompt);
        Assert.Equal(Second, session.Snapshot.Origin);
        await session.StopAsync(TestContext.Current.CancellationToken);
        Assert.Collection(store.Writes,
            first => Assert.Equal((First, TimeSpan.FromSeconds(30)), first),
            second => Assert.Equal((Second, TimeSpan.FromSeconds(42)), second));
    }

    [Fact]
    public async Task FailedReplacementDoesNotChangeProgressOwner()
    {
        var store = new Bookmarks();
        var engine = new Engine { Reject = true };
        await using var session = new ProgressPlaybackSession(engine, First, store, null, null);
        await Assert.ThrowsAsync<InvalidOperationException>(() =>
            session.PlayAsync(new RemotePlaybackInput(Second), TestContext.Current.CancellationToken));
        engine.Snapshot = engine.Snapshot with { ConfirmedPosition = TimeSpan.FromMinutes(3) };
        await session.StopAsync(TestContext.Current.CancellationToken);
        Assert.Equal(2, store.Writes.Count);
        Assert.All(store.Writes, item => Assert.Equal(First, item.Resource));
    }

    [Fact]
    public async Task SameResourceHlsKeepsBookmarkAndAHistoryClearUsesTheNewEpisode()
    {
        var store = new Bookmarks();
        var engine = new Engine();
        await using var session = new ProgressPlaybackSession(engine, First, store, null, null);
        var token = TestContext.Current.CancellationToken;
        await session.PlayAsync(new RemotePlaybackInput(Second), token);
        await session.PlayAsync(new HlsPlaybackInput(new Uri("http://127.0.0.1:1/test"), Second), token);
        await session.RestartFromBeginningAsync(token);
        Assert.Equal(Second, store.Cleared);
        await session.StopAsync(token);
        Assert.Equal(First, Assert.Single(store.Writes).Resource);
    }

    [Fact]
    public async Task UnconfirmedSourceCannotOverwritePreviousBookmark()
    {
        var store = new Bookmarks();
        var engine = new Engine();
        await using var session = new ProgressPlaybackSession(engine, First, store, null, null);
        engine.Snapshot = engine.Snapshot with { Origin = Second };
        await session.StopAsync(TestContext.Current.CancellationToken);
        Assert.Empty(store.Writes);
    }

    private sealed class Bookmarks : IPlaybackProgressStore
    {
        internal List<(RemoteResourceRef Resource, TimeSpan Position)> Writes { get; } = [];
        internal RemoteResourceRef? Cleared { get; private set; }
        public Task<PlaybackBookmark?> ReadAsync(RemoteResourceRef resource, CancellationToken cancellationToken) =>
            Task.FromResult<PlaybackBookmark?>(null);
        public Task WriteAsync(RemoteResourceRef resource, TimeSpan confirmedPosition, TimeSpan? duration, CancellationToken cancellationToken)
        {
            Writes.Add((resource, confirmedPosition));
            return Task.CompletedTask;
        }
        public Task ClearAsync(RemoteResourceRef resource, CancellationToken cancellationToken)
        {
            Cleared = resource;
            return Task.CompletedTask;
        }
    }

    private sealed class Engine : IPlaybackSession
    {
        internal bool Reject { get; init; }
        public Guid Id => Snapshot.SessionId;
        public PlaybackSnapshot Snapshot { get; set; } = new(Guid.NewGuid(), 1, First.DisplayName, PlaybackStatus.Playing,
            TimeSpan.FromSeconds(30), TimeSpan.FromSeconds(30), TimeSpan.FromMinutes(10), true, [],
            new SubtitleCapabilities(true, true, true, true, true), new PlaybackDiagnostics(), Origin: First);
        public async IAsyncEnumerable<PlaybackSnapshot> WatchAsync([EnumeratorCancellation] CancellationToken cancellationToken)
        {
            yield return Snapshot;
            await Task.Delay(Timeout.Infinite, cancellationToken);
        }
        public Task PlayAsync(PlaybackInput input, CancellationToken cancellationToken)
        {
            if (Reject) throw new InvalidOperationException();
            var resource = input is HlsPlaybackInput stream ? stream.Resource : ((RemotePlaybackInput)input).Resource;
            Snapshot = Snapshot with { Origin = resource, ConfirmedPosition = TimeSpan.FromSeconds(42) };
            return Task.CompletedTask;
        }
        public Task SeekAsync(TimeSpan position, CancellationToken cancellationToken)
        {
            Snapshot = Snapshot with { ConfirmedPosition = position };
            return Task.CompletedTask;
        }
        public Task SetPausedAsync(bool paused, CancellationToken cancellationToken) => throw new NotSupportedException();
        public Task SetVolumeAsync(double volume, CancellationToken cancellationToken) => throw new NotSupportedException();
        public Task SetMutedAsync(bool muted, CancellationToken cancellationToken) => throw new NotSupportedException();
        public Task SetRateAsync(double rate, CancellationToken cancellationToken) => throw new NotSupportedException();
        public Task SelectTrackAsync(MediaTrackKind kind, long? trackId, CancellationToken cancellationToken) => throw new NotSupportedException();
        public Task SetSubtitlesAsync(SubtitlePreferences preferences, CancellationToken cancellationToken) => throw new NotSupportedException();
        public Task SetSubtitleSafeAreaAsync(double bottomInsetFraction, CancellationToken cancellationToken) => throw new NotSupportedException();
        public Task AddSubtitleAsync(PlaybackInput subtitle, CancellationToken cancellationToken) => throw new NotSupportedException();
        public Task StopAsync(CancellationToken cancellationToken) => Task.CompletedTask;
        public ValueTask DisposeAsync() => ValueTask.CompletedTask;
    }
}
