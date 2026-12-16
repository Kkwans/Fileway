using Fileway.Core.Contracts;
using Fileway.Playback;

namespace Fileway.Infrastructure.Tests.Playback;

public sealed class CinemaEpisodeSequenceTests
{
    private static readonly CinemaScope Scope = new(new AccountKey(Guid.NewGuid(), Guid.NewGuid(), "test"),
        Guid.NewGuid(), CinemaSource.Fileway);
    private static CancellationToken Token => TestContext.Current.CancellationToken;
    private static CinemaCard Episode(string id, int number) =>
        new(new CinemaItemRef(Scope, "library", id, "episode"), "同名分集", null, null, null, null, null,
            TimeSpan.FromMinutes(15), true, "available", SeasonNumber: 1, EpisodeNumber: number);
    private static CinemaVersion Version(CinemaCard episode, string id = "edition") =>
        new(episode.Ref, id, "同名片源", null, "1080p", 123, episode.Duration, true);
    private static readonly CinemaCard First = Episode("last-by-name", 1);
    private static readonly CinemaCard Second = Episode("first-by-name", 2);
    private static readonly CinemaCard Third = Episode("middle", 3);

    [Fact]
    public void BrowserListChangesCannotResortOrDropPlayingEpisodes()
    {
        List<CinemaCard> input = [First, Second, Third];
        var sequence = new CinemaEpisodeSequence(new Source(), input);
        input.Clear();
        Assert.Same(First, sequence.Neighbor(Second.Ref, -1));
        Assert.Same(Second, sequence.Neighbor(First.Ref, 1));
        Assert.Same(Third, sequence.Neighbor(Second.Ref, 1));
        Assert.Null(sequence.Neighbor(First.Ref, -1));
        Assert.Null(sequence.Neighbor(Third.Ref, 1));
    }

    [Fact]
    public void MixedScopeDuplicateIdentityOrMissingEpisodeDoesNotCreateAnImplicitJump()
    {
        CinemaCard[] targets =
        [
            Second with { Ref = Second.Ref with { Scope = Scope with { SessionId = Guid.NewGuid() } } },
            Second with { Ref = Second.Ref with { LibraryId = "elsewhere" } },
            Second with { Ref = Second.Ref with { ConnectionRevision = 3 } },
            Second with { Ref = First.Ref },
            Second with { CanPlay = false },
            Second with { Availability = "missing" },
            Third,
        ];
        foreach (var target in targets)
        {
            var sequence = new CinemaEpisodeSequence(new Source(), [First, target, Third with { Ref = Third.Ref with { ItemId = "end" } }]);
            Assert.Null(sequence.Neighbor(First.Ref, 1));
        }
    }

    [Fact]
    public void GreenSequencePreservesEpisodeIdsAndRejectsUnrelatedSeries()
    {
        var scope = Scope with { Source = CinemaSource.UGreen };
        var one = First with { Ref = new(scope, "lib", "show", "episode", 32, 7) };
        var two = Second with { Ref = new(scope, "lib", "show", "episode", 62, 7) };
        Assert.Same(two, new CinemaEpisodeSequence(new Source(), [one, two]).Neighbor(one.Ref, 1));
        var other = two with { Ref = two.Ref with { ItemId = "other" } };
        Assert.Null(new CinemaEpisodeSequence(new Source(), [one, other]).Neighbor(one.Ref, 1));
    }

    [Theory]
    [InlineData(true)]
    [InlineData(false)]
    public async Task OnlyFreshExactVersionIsAdmitted(bool automatic)
    {
        var source = new Source();
        var sequence = new CinemaEpisodeSequence(source, [First, Second]);
        var version = Version(Second) with { Position = TimeSpan.FromSeconds(16) };
        source.Pages.Enqueue(new([], "next"));
        source.Pages.Enqueue(new([version]));
        await using var playback = await CinemaEpisodeAuthorization.OpenAsync(sequence, Version(First), Second.Ref,
            automatic, () => true, Token);
        Assert.Same(version, source.Opened);
        Assert.Same(version, playback.Version);
        Assert.Equal(version.Position, playback.ResumePosition);
        Assert.Equal(0, source.Releases);
    }

    [Theory]
    [InlineData("missing")]
    [InlineData("otherItem")]
    [InlineData("unavailable")]
    [InlineData("multiplePages")]
    [InlineData("repeatedCursor")]
    public async Task MissingOrAmbiguousVersionDoesNotStartPlayback(string reason)
    {
        var source = new Source();
        var sequence = new CinemaEpisodeSequence(source, [First, Second]);
        switch (reason)
        {
            case "missing": source.Pages.Enqueue(new([])); break;
            case "otherItem": source.Pages.Enqueue(new([Version(Third)])); break;
            case "unavailable": source.Pages.Enqueue(new([Version(Second) with { Availability = "missing" }])); break;
            case "multiplePages":
                source.Pages.Enqueue(new([Version(Second)], "next"));
                source.Pages.Enqueue(new([Version(Second, "other")]));
                break;
            case "repeatedCursor":
                source.Pages.Enqueue(new([Version(Second)], "next"));
                source.Pages.Enqueue(new([], "next"));
                break;
        }
        await Assert.ThrowsAsync<FilewayException>(() => CinemaEpisodeAuthorization.OpenAsync(
            sequence, Version(First), Second.Ref, true, () => true, Token));
        Assert.Null(source.Opened);
    }

    [Fact]
    public async Task AutoAdvanceCannotSelectAnArbitraryLaterEpisode()
    {
        var source = new Source();
        var sequence = new CinemaEpisodeSequence(source, [First, Second, Third]);
        await Assert.ThrowsAsync<FilewayException>(() => CinemaEpisodeAuthorization.OpenAsync(
            sequence, Version(First), Third.Ref, true, () => true, Token));
        Assert.Null(source.Opened);
    }

    [Theory]
    [InlineData(true)]
    [InlineData(false)]
    public async Task LateOpenIsReleasedAfterCancellationOrSourceChange(bool close)
    {
        using var stop = CancellationTokenSource.CreateLinkedTokenSource(Token);
        bool current = true;
        var source = new Source { AfterOpening = () => { if (close) stop.Cancel(); else current = false; } };
        source.Pages.Enqueue(new([Version(Second)]));
        var sequence = new CinemaEpisodeSequence(source, [First, Second]);
        await Assert.ThrowsAnyAsync<OperationCanceledException>(() => CinemaEpisodeAuthorization.OpenAsync(
            sequence, Version(First), Second.Ref, true, () => current, stop.Token));
        Assert.Equal(1, source.Releases);
    }

    [Fact]
    public async Task CopiedVersionWithoutTheOriginalBindingCannotBeUsed()
    {
        var source = new Source { ReturnCopy = true };
        source.Pages.Enqueue(new([Version(Second)]));
        var sequence = new CinemaEpisodeSequence(source, [First, Second]);
        await Assert.ThrowsAsync<FilewayException>(() => CinemaEpisodeAuthorization.OpenAsync(
            sequence, Version(First), Second.Ref, false, () => true, Token));
        Assert.Equal(1, source.Releases);
    }

    private sealed class Source : ICinemaService
    {
        internal Queue<CinemaPage<CinemaVersion>> Pages { get; } = new();
        internal Action? AfterOpening { get; init; }
        internal bool ReturnCopy { get; init; }
        internal CinemaVersion? Opened { get; private set; }
        internal int Releases { get; private set; }
        public Task<CinemaPage<CinemaVersion>> GetVersionsAsync(CinemaItemRef item, string? cursor, CancellationToken cancellationToken)
        {
            Assert.Equal(Second.Ref, item);
            return Task.FromResult(Pages.Dequeue());
        }
        public Task<ICinemaPlayback> OpenPlaybackAsync(CinemaVersion version, bool fromStart, CancellationToken cancellationToken)
        {
            Assert.False(fromStart);
            Assert.Null(Opened);
            Opened = version;
            AfterOpening?.Invoke();
            return Task.FromResult<ICinemaPlayback>(new Lease(ReturnCopy ? version with { } : version, this));
        }
        public Task<CinemaHome> GetHomeAsync(CinemaScope scope, CancellationToken cancellationToken) => throw new NotSupportedException();
        public Task<CinemaPage<CinemaCard>> GetRowAsync(CinemaScope scope, string rowId, string? cursor, CancellationToken cancellationToken) => throw new NotSupportedException();
        public Task<CinemaPage<CinemaCard>> BrowseAsync(CinemaLibrary library, string? cursor, CancellationToken cancellationToken) => throw new NotSupportedException();
        public Task<CinemaPage<CinemaCard>> SearchAsync(CinemaScope scope, string query, string? cursor, CancellationToken cancellationToken) => throw new NotSupportedException();
        public Task<CinemaDetail> GetDetailAsync(CinemaItemRef item, CancellationToken cancellationToken) => throw new NotSupportedException();
        public Task<CinemaPage<CinemaCard>> GetEpisodesAsync(CinemaSeason season, string? cursor, CancellationToken cancellationToken) => throw new NotSupportedException();
        public Task<Stream> OpenArtworkAsync(CinemaArtwork artwork, CancellationToken cancellationToken) => throw new NotSupportedException();

        private sealed class Lease(CinemaVersion version, Source owner) : ICinemaPlayback
        {
            public CinemaVersion Version => version;
            public Uri StreamUri { get; } = new("http://127.0.0.1:1/stream/fixture");
            public TimeSpan? ResumePosition => version.Position;
            public bool CanWriteProgress => false;
            public DateTimeOffset ExpiresAt => DateTimeOffset.UtcNow.AddHours(1);
            public DateTimeOffset? RenewAfter => null;
            public Task RenewAsync(CancellationToken cancellationToken) => throw new NotSupportedException();
            public Task<TimeSpan> ReportAsync(TimeSpan position, TimeSpan? duration, bool ended, CancellationToken cancellationToken) => throw new NotSupportedException();
            public ValueTask DisposeAsync() { owner.Releases++; return ValueTask.CompletedTask; }
        }
    }
}
