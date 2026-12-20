using Fileway.App.Controls.Playback;
using Fileway.Core.Contracts;

namespace Fileway.Infrastructure.Tests.Playback;

public sealed class PlaybackSeekEditBufferTests
{
    [Fact]
    public void BurstUsesOneDispatcherSlotAndRetainsOnlyTheLatestTarget()
    {
        var edits = new PlaybackSeekEditBuffer();
        var scheduled = 0;
        for (var i = 0; i < 10_000; i++)
            if (edits.Offer(i / 10d)) scheduled++;

        Assert.Equal(1, scheduled);
        Assert.Equal(999.9, edits.Target);
        Assert.Equal(999.9, edits.Drain());
        Assert.Null(edits.Target);
        Assert.Null(edits.Drain());
        Assert.True(edits.Offer(0));
        Assert.Equal(0d, edits.Drain());
    }

    [Fact]
    public void RoutedGestureClaimsAnEditBeforeTheDeferredCallback()
    {
        var edits = new PlaybackSeekEditBuffer();
        Assert.True(edits.Offer(12.5));
        edits.Cancel();
        Assert.Null(edits.Target);
        Assert.Null(edits.Drain());
        Assert.True(edits.Offer(17));
        edits.Cancel();
        Assert.False(edits.Offer(43));
        Assert.Equal(43d, edits.Drain());
    }

    [Fact]
    public void RejectedQueueSlotDoesNotPreventRetry()
    {
        var edits = new PlaybackSeekEditBuffer();
        Assert.True(edits.Offer(12));
        _ = edits.Drain();
        Assert.Null(edits.Target);
        Assert.True(edits.Offer(18));
        Assert.Equal(18d, edits.Drain());
    }

    [Theory]
    [InlineData(double.NaN)]
    [InlineData(double.PositiveInfinity)]
    [InlineData(double.NegativeInfinity)]
    [InlineData(-0.1)]
    public void InvalidEditsCannotReplaceTheLastUsableValue(double value)
    {
        var edits = new PlaybackSeekEditBuffer();
        Assert.True(edits.Offer(42));
        Assert.False(edits.Offer(value));
        Assert.Equal(42d, edits.Drain());
    }

    [Fact]
    public void LostCaptureCannotCancelACompletedOrReusedPointer()
    {
        var edits = new PlaybackSeekEditBuffer();
        Assert.True(edits.Offer(17));
        Assert.True(edits.BeginPointer(7));
        Assert.Null(edits.Drain());
        Assert.False(edits.BeginPointer(8));
        Assert.Null(edits.CaptureToken(8));
        var token = edits.CaptureToken(7);
        Assert.NotNull(token);
        Assert.False(edits.EndPointer(8));
        Assert.True(edits.EndPointer(7));
        Assert.False(edits.EndPointer(7, token));
        Assert.True(edits.BeginPointer(7));
        Assert.False(edits.EndPointer(7, token));
        Assert.True(edits.HasPointer);
        Assert.True(edits.EndPointer(7, edits.CaptureToken(7)));
        Assert.False(edits.HasPointer);
    }

    [Fact]
    public void UnloadOrSourceChangeReleasesAnInterruptedGesture()
    {
        var edits = new PlaybackSeekEditBuffer();
        Assert.True(edits.BeginPointer(1));
        var firstPress = edits.CaptureToken(1);
        edits.Reset();
        Assert.False(edits.HasPointer);
        Assert.False(edits.EndPointer(1, firstPress));
        Assert.True(edits.BeginPointer(2));
        Assert.True(edits.EndPointer(2));
        Assert.True(edits.Offer(0));
        Assert.Equal(0d, edits.Drain());
    }

    [Fact]
    public void SourceComparisonRejectsAnotherSessionGenerationFileOrEdition()
    {
        var account = new AccountKey(Guid.NewGuid(), Guid.NewGuid(), "fixture");
        var origin = new RemoteResourceRef(account, "/fixture", "fixture", "/fixture", "v1");
        var snapshot = new PlaybackSnapshot(Guid.NewGuid(), 3, "fixture", PlaybackStatus.Playing,
            TimeSpan.Zero, TimeSpan.Zero, TimeSpan.FromMinutes(1), true, [],
            new SubtitleCapabilities(true, true, true, true, true), new PlaybackDiagnostics(), Origin: origin);
        bool Current(PlaybackSnapshot value) => PlaybackSeekEditBuffer.SameSource(snapshot, null, value, null);
        Assert.True(Current(snapshot with { Position = TimeSpan.FromSeconds(1), Status = PlaybackStatus.Seeking }));
        Assert.False(Current(snapshot with { SessionId = Guid.NewGuid() }));
        Assert.False(Current(snapshot with { Generation = 4 }));
        Assert.False(Current(snapshot with { Origin = origin with { WirePath = "/other" } }));
        Assert.False(Current(snapshot with { Origin = origin with { SourceVersion = "v2" } }));
        var cinema = snapshot with { CinemaSource = CinemaSource.Fileway };
        Assert.False(Current(cinema));
        var scope = new CinemaScope(account, cinema.SessionId, CinemaSource.Fileway);
        var version = new CinemaVersion(new CinemaItemRef(scope, "library", "item", "movie"),
            "id", "name", null, null, null, null, true);
        Assert.True(PlaybackSeekEditBuffer.SameSource(cinema, version, cinema, version));
        Assert.False(PlaybackSeekEditBuffer.SameSource(cinema, version, cinema, version with { }));
        Assert.False(PlaybackSeekEditBuffer.SameSource(cinema, version, cinema, null));
    }
}
