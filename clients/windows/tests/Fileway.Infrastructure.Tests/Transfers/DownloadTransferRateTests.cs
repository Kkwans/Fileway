using Fileway.App;
using Fileway.Core.Contracts;
using Fileway.Core.Integration;

namespace Fileway.Infrastructure.Tests.Transfers;

public sealed class DownloadTransferRateTests
{
    private const long MiB = 1024 * 1024;
    private const long Total = 1000 * MiB;
    private readonly AccountKey _account = new(Guid.NewGuid(), Guid.NewGuid(), "fixture");
    private readonly FixtureTime _clock = new();

    private (DownloadItem Item, TransferRunToken Run) Fixture(long generation = 1)
    {
        var task = new TransferTaskRef(_account, Guid.NewGuid());
        var snapshot = new DownloadTaskSnapshot(task, TransferIntent.Run, TransferPhase.Running, 0, Total,
            false, TransferUncertainty.None, null, 1, generation);
        var context = new DownloadContext(_account, Guid.NewGuid(), Guid.NewGuid());
        var source = new RemoteResourceRef(_account, "/inert.mp4", "inert.mp4", "/inert.mp4");
        return (new(context, source, "inert.mp4", "C:\\inert.mp4", DownloadStatus.Downloading, snapshot),
            new(task, Guid.NewGuid(), generation));
    }

    private void Observe(DownloadTransferRate rate, DownloadItem item, DownloadTaskProgress progress)
    {
        _clock.Advance(TimeSpan.FromMilliseconds(100));
        rate.Observe(item with { Progress = progress });
    }
    private static DownloadTaskProgress Sample(TransferRunToken run, long bytes, long? confirmed, int seconds) =>
        new(run, bytes, confirmed, Total, TimeSpan.FromSeconds(seconds));

    [Fact]
    public void FreshZeroNeedsConfirmationAndASecondObservation()
    {
        var (item, run) = Fixture();
        var noZeroEvidence = new DownloadTransferRate(_clock);
        Observe(noZeroEvidence, item, Sample(run, 0, null, 1));
        Observe(noZeroEvidence, item, Sample(run, MiB, 0, 2));
        Assert.Equal((0d, (long?)null), noZeroEvidence.Current);
        var rate = new DownloadTransferRate(_clock);
        Observe(rate, item, Sample(run, 0, 0, 1));
        Assert.Equal((0d, (long?)null), rate.Current);
        Observe(rate, item, Sample(run, MiB, 0, 2));
        Assert.Equal(((double)MiB, (long?)(Total - MiB)), rate.Current);
    }

    [Theory]
    [InlineData(true)]
    [InlineData(false)]
    public void ResumeNeverChargesTheInheritedPrefix(bool startPlaceholderWasObserved)
    {
        var (item, run) = Fixture(4);
        item = item with { Snapshot = item.Snapshot with { ConfirmedOffset = 900 * MiB } };
        var rate = new DownloadTransferRate(_clock);
        if (startPlaceholderWasObserved) Observe(rate, item, Sample(run, 0, 900 * MiB, 1));
        Observe(rate, item, Sample(run, 901 * MiB, 900 * MiB, 2));
        Assert.Equal((0d, (long?)null), rate.Current);
        Observe(rate, item, Sample(run, 902 * MiB, 901 * MiB, 3));
        Assert.Equal(((double)MiB, (long?)(98 * MiB)), rate.Current);
    }

    [Fact]
    public void InheritedCumulativeBaselineDoesNotReportSpeedUntilNewBytesArrive()
    {
        var (item, run) = Fixture(4);
        var inherited = 900 * MiB;
        item = item with { Snapshot = item.Snapshot with { ConfirmedOffset = inherited } };
        var rate = new DownloadTransferRate(_clock);
        Observe(rate, item, Sample(run, inherited, inherited, 1));
        Assert.Equal((0d, (long?)null), rate.Current);
        Observe(rate, item, Sample(run, inherited, inherited, 2));
        Assert.Equal((0d, (long?)null), rate.Current);
        Observe(rate, item, Sample(run, inherited + MiB, inherited, 3));
        Assert.Equal(((double)MiB, (long?)(Total - inherited - MiB)), rate.Current);
    }

    [Fact]
    public void RetiredCheckpointDoesNotEstablishAZeroCursor()
    {
        var (item, run) = Fixture(4);
        var rate = new DownloadTransferRate(_clock);
        item = item with { Snapshot = item.Snapshot with { ConfirmedOffset = 900 * MiB } };
        Observe(rate, item, Sample(run, 0, 0, 1));
        Observe(rate, item, Sample(run, 901 * MiB, 900 * MiB, 2));
        Assert.Equal((0d, (long?)null), rate.Current);
    }

    [Fact]
    public void RunIdentityGenerationAndBackwardMovementNeverCarryRate()
    {
        var (item, run) = Fixture();
        var rate = new DownloadTransferRate(_clock);
        Observe(rate, item, Sample(run, MiB, 0, 1));
        Observe(rate, item, Sample(run, 2 * MiB, 0, 2));
        Assert.Equal(MiB, rate.Current.Speed);
        var otherId = run with { Id = Guid.NewGuid() };
        Observe(rate, item, Sample(otherId, 7 * MiB, 0, 3));
        Assert.Equal((0d, (long?)null), rate.Current);
        Observe(rate, item, Sample(otherId, 8 * MiB, 0, 4));
        Assert.Equal(MiB, rate.Current.Speed);
        Observe(rate, item, Sample(otherId, 1 * MiB, 0, 5)); // byte counter restarted
        Assert.Equal((0d, (long?)null), rate.Current);
        Observe(rate, item, Sample(otherId, 2 * MiB, 0, 6)); // old owner watermark remains above it
        Assert.Equal((0d, (long?)null), rate.Current);
        Observe(rate, item, Sample(otherId, 9 * MiB, 0, 7));
        Assert.Equal((0d, (long?)null), rate.Current);
        Observe(rate, item, Sample(otherId, 10 * MiB, 0, 8));
        Assert.Equal(MiB, rate.Current.Speed);
        Observe(rate, item, Sample(otherId, 11 * MiB, 0, 1)); // time restarted
        Assert.Equal((0d, (long?)null), rate.Current);
        var next = otherId with { Id = Guid.NewGuid(), Generation = 2 };
        Observe(rate, item, Sample(next, 4 * MiB, 0, 2)); // mismatched snapshot
        Assert.Equal((0d, (long?)null), rate.Current);
        Observe(rate, item with { Snapshot = item.Snapshot with { Generation = 2 } }, Sample(next, 4 * MiB, 0, 2));
        Assert.Equal((0d, (long?)null), rate.Current);
    }

    [Theory]
    [InlineData(DownloadStatus.Paused, TransferPhase.Running, TransferIntent.Pause)]
    [InlineData(DownloadStatus.Verifying, TransferPhase.Verifying, TransferIntent.Run)]
    [InlineData(DownloadStatus.Publishing, TransferPhase.Publishing, TransferIntent.Run)]
    [InlineData(DownloadStatus.Downloading, TransferPhase.Running, TransferIntent.Pause)]
    public void NonReceivingStatusOrIntentCannotCarryAWindowOnReturn(DownloadStatus status, TransferPhase phase, TransferIntent intent)
    {
        var (item, run) = Fixture();
        var rate = new DownloadTransferRate(_clock);
        Observe(rate, item, Sample(run, 0, 0, 1));
        var last = Sample(run, MiB, 0, 2);
        Observe(rate, item, last);
        Assert.Equal(MiB, rate.Current.Speed);
        Observe(rate, item with { Status = status, Snapshot = item.Snapshot with { Phase = phase, Intent = intent } }, last);
        Assert.Equal((0d, (long?)null), rate.Current);
        Observe(rate, item, last with { });
        Observe(rate, item, Sample(run, 2 * MiB, 0, 3));
        Assert.Equal((0d, (long?)null), rate.Current);
        Observe(rate, item, Sample(run, 3 * MiB, 0, 4));
        Assert.Equal(MiB, rate.Current.Speed);
    }

    [Fact]
    public void ExactDuplicateAndCheckpointOnlyDoNotKeepSpeedFresh()
    {
        var (item, run) = Fixture();
        var rate = new DownloadTransferRate(_clock);
        Observe(rate, item, Sample(run, 0, 0, 1));
        var last = Sample(run, MiB, 0, 2);
        Observe(rate, item, last);
        _clock.Advance(TimeSpan.FromSeconds(2));
        rate.Observe(item with { Progress = last with { } });
        rate.Observe(item with { Progress = Sample(run, MiB, MiB, 4) });
        Assert.Equal(MiB, rate.Current.Speed);
        _clock.Advance(TimeSpan.FromSeconds(1));
        Assert.Equal((0d, (long?)null), rate.Current);
        rate.Observe(item with { Progress = Sample(run, MiB, MiB, 4) });
        Assert.Equal((0d, (long?)null), rate.Current);
        Observe(rate, item, Sample(run, 2 * MiB, MiB, 5));
        Assert.Equal((0d, (long?)null), rate.Current);
        Observe(rate, item, Sample(run, 3 * MiB, MiB, 6));
        Assert.Equal(MiB, rate.Current.Speed);
    }

    [Fact]
    public void IncreasedBytesWithSameElapsedCannotReuseOldSpeedOrRemaining()
    {
        var (item, run) = Fixture();
        var rate = new DownloadTransferRate(_clock);
        Observe(rate, item, Sample(run, 0, 0, 1));
        Observe(rate, item, Sample(run, MiB, 0, 2));
        Assert.Equal(((double)MiB, (long?)(Total - MiB)), rate.Current);
        Observe(rate, item, Sample(run, 3 * MiB, 0, 2));
        Assert.Equal((0d, (long?)null), rate.Current);
        Observe(rate, item, Sample(run, 4 * MiB, 0, 3));
        Assert.Equal(((double)MiB, (long?)(Total - 4 * MiB)), rate.Current);
    }

    [Fact]
    public void ScopeAndRemainingComeFromTheSameAcceptedObservation()
    {
        var (item, run) = Fixture();
        var rate = new DownloadTransferRate(_clock);
        Observe(rate, item, Sample(run, Total - MiB, Total - 2 * MiB, 1));
        Observe(rate, item, Sample(run, Total, Total - MiB, 2));
        Assert.Equal(((double)MiB, (long?)0), rate.Current);
        var otherTask = run with { Task = new(_account, Guid.NewGuid()) };
        Observe(rate, item, Sample(otherTask, Total, Total - MiB, 3));
        Assert.Equal((0d, (long?)null), rate.Current);
    }

    private sealed class FixtureTime : TimeProvider
    {
        private long _ticks;
        public override long TimestampFrequency => TimeSpan.TicksPerSecond;
        public override long GetTimestamp() => _ticks;
        internal void Advance(TimeSpan duration) => _ticks += duration.Ticks;
    }
}