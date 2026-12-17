using System.Diagnostics;
using System.Text.Json;
using Fileway.Core.Contracts;
using Fileway.Playback;

namespace Fileway.Infrastructure.Tests.Playback;

public sealed class PlaybackCacheTests
{
    [Fact]
    public void SeekBufferRetainsItsStartInsteadOfClaimingEarlierMedia()
    {
        using var document = JsonDocument.Parse("""{"reader-pts":625,"seekable-ranges":[{"start":600,"end":660}]}""");
        var ranges = PlaybackCacheState.ParseRanges(document.RootElement, TimeSpan.FromSeconds(900));
        Assert.Equal(new BufferedTimeRange(TimeSpan.FromSeconds(600), TimeSpan.FromSeconds(660)), Assert.Single(ranges!));
        Assert.Equal(TimeSpan.FromSeconds(660), PlaybackCacheState.ReaderEnd(document.RootElement, ranges));
    }

    [Fact]
    public void DisconnectedBuffersStaySeparateAndInvalidIntervalsDoNotExpandCoverage()
    {
        using var document = JsonDocument.Parse("""
            {"seekable-ranges":[{"start":600,"end":660},{"start":150,"end":220},
                {"start":100,"end":200},{"start":250,"end":240},{"start":"bad","end":500},
                {"start":700,"end":1e99}]}
            """);
        var ranges = PlaybackCacheState.ParseRanges(document.RootElement, TimeSpan.FromSeconds(620));
        Assert.Equal(new[]
        {
            new BufferedTimeRange(TimeSpan.FromSeconds(100), TimeSpan.FromSeconds(220)),
            new BufferedTimeRange(TimeSpan.FromSeconds(600), TimeSpan.FromSeconds(620)),
        }, ranges);
    }

    [Fact]
    public void ReaderMovementCanReuseGeometryWithoutReusingThePreviousEndpoint()
    {
        using var first = JsonDocument.Parse("""{"reader-pts":1,"seekable-ranges":[{"start":0,"end":2},{"start":4,"end":6}]}""");
        using var moved = JsonDocument.Parse("""{"reader-pts":5,"seekable-ranges":[{"start":0,"end":2},{"start":4,"end":6}]}""");
        var original = PlaybackCacheState.ParseRanges(first.RootElement, null);
        var reused = PlaybackCacheState.ParseRanges(moved.RootElement, null, original);
        Assert.Same(original, reused);
        Assert.Equal(TimeSpan.FromSeconds(6), PlaybackCacheState.ReaderEnd(moved.RootElement, reused));
        var clipped = PlaybackCacheState.ParseRanges(moved.RootElement, TimeSpan.FromSeconds(3), reused);
        Assert.Equal(TimeSpan.FromSeconds(2), Assert.Single(clipped!).End);
        Assert.Null(PlaybackCacheState.ReaderEnd(moved.RootElement, clipped));
        Assert.Equal(2, original!.Count);
    }

    [Fact]
    public void MatchedPrefixCanShrinkGrowOrMergeWithoutChangingOlderSnapshots()
    {
        using var initial = JsonDocument.Parse("""{"seekable-ranges":[{"start":1,"end":3},{"start":5,"end":7}]}""");
        using var shorter = JsonDocument.Parse("""{"seekable-ranges":[{"start":1,"end":3}]}""");
        using var longer = JsonDocument.Parse("""{"seekable-ranges":[{"start":1,"end":3},{"start":5,"end":7},{"start":9,"end":10}]}""");
        using var bridge = JsonDocument.Parse("""{"seekable-ranges":[{"start":1,"end":3},{"start":5,"end":7},{"start":3,"end":5}]}""");
        var prior = PlaybackCacheState.ParseRanges(initial.RootElement, null)!;
        Assert.Equal(prior[0], Assert.Single(PlaybackCacheState.ParseRanges(shorter.RootElement, null, prior)!));
        var extended = PlaybackCacheState.ParseRanges(longer.RootElement, null, prior)!;
        Assert.Equal(3, extended.Count);
        Assert.Equal(TimeSpan.FromSeconds(9), extended[2].Start);
        var merged = Assert.Single(PlaybackCacheState.ParseRanges(bridge.RootElement, null, prior)!);
        Assert.Equal(new BufferedTimeRange(TimeSpan.FromSeconds(1), TimeSpan.FromSeconds(7)), merged);
        Assert.Equal(2, prior.Count);
        Assert.Equal(TimeSpan.FromSeconds(3), prior[0].End);
        Assert.Equal(TimeSpan.FromSeconds(5), prior[1].Start);
    }

    [Fact]
    public void EquivalentOutOfOrderRangesReuseGeometryButMissingOrEmptyDataClearIt()
    {
        using var initial = JsonDocument.Parse("""{"seekable-ranges":[{"start":0,"end":2},{"start":5,"end":8}]}""");
        using var shuffled = JsonDocument.Parse("""{"seekable-ranges":[{"start":5,"end":7},null,{"start":-2,"end":2},{"start":6,"end":8}]}""");
        using var empty = JsonDocument.Parse("""{"seekable-ranges":[]}""");
        var prior = PlaybackCacheState.ParseRanges(initial.RootElement, null)!;
        Assert.Same(prior, PlaybackCacheState.ParseRanges(shuffled.RootElement, null, prior));
        Assert.Null(PlaybackCacheState.ParseRanges(null, null, prior));
        Assert.Empty(PlaybackCacheState.ParseRanges(empty.RootElement, null, prior)!);
        Assert.Equal(2, prior.Count);
    }

    [Fact]
    public void UnknownCacheStateDiffersFromAnObservedEmptyBuffer()
    {
        Assert.Null(PlaybackCacheState.ParseRanges(null, null));
        using var document = JsonDocument.Parse("""{"seekable-ranges":[]}""");
        Assert.Empty(PlaybackCacheState.ParseRanges(document.RootElement, null)!);
    }

    [Fact]
    public void RateUsesMonotonicByteDeltasAndStopsShowingOldSpeedWhenIdle()
    {
        var rate = new UpstreamRateWindow();
        long second = Stopwatch.Frequency;
        Assert.Null(rate.Observe(1_000_000, second));
        Assert.Equal(2_000_000d, rate.Observe(3_000_000, second * 2));
        Assert.Equal(0d, rate.Observe(3_000_000, second * 3));
    }

    [Fact]
    public void ChangedCountersAndNonmonotonicSamplesDiscardOldBaselines()
    {
        var rate = new UpstreamRateWindow();
        long second = Stopwatch.Frequency;
        rate.Observe(10_000, second);
        Assert.Null(rate.Observe(10, second * 2));
        Assert.Equal(10d, rate.Observe(20, second * 3));
        Assert.Null(rate.Observe(30, second * 3));
        Assert.Equal(10d, rate.Observe(40, second * 4));
        rate.Reset();
        Assert.Null(rate.Observe(50, second * 5));
    }
}
