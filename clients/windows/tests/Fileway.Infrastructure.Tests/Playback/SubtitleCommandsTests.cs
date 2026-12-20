using Fileway.Core.Contracts;
using Fileway.Playback;

namespace Fileway.Infrastructure.Tests.Playback;

public sealed class SubtitleCommandsTests
{
    private static MediaTrack Track(long id, string codec) =>
        new(id, MediaTrackKind.Subtitle, null, null, codec, true, false);

    [Fact]
    public async Task LayoutDoesNotReapplyStylesAndSameIdOnNewSourceStillGetsTheFullStyle()
    {
        var batches = new List<string[][]>();
        var commands = new MpvPlaybackSession.SubtitleCommands((batch, _) =>
        {
            batches.Add(batch);
            return Task.CompletedTask;
        });
        var preferences = new SubtitlePreferences(Scale: 1.5, Delay: TimeSpan.FromMilliseconds(250));
        await commands.ApplyAsync(preferences, 90, TestContext.Current.CancellationToken, style: true);
        Assert.Empty(batches);
        Assert.True(commands.Select(Track(1, "ass")));
        await commands.ApplyAsync(preferences, 90, TestContext.Current.CancellationToken);
        Assert.Equal(8, Assert.Single(batches).Length);
        Assert.Equal("1", batches[0].Single(row => row[1] == "sub-scale")[2]);
        Assert.Equal("0.25", batches[0].Single(row => row[1] == "sub-delay")[2]);

        Assert.False(commands.Select(Track(1, "ass") with { Title = "updated" }));
        await commands.ApplyAsync(preferences, 90, TestContext.Current.CancellationToken);
        Assert.Single(batches);
        await commands.ApplyAsync(preferences, 89.875, TestContext.Current.CancellationToken);
        Assert.Equal(["set", "sub-pos", "89.875"], Assert.Single(batches[1]));
        Assert.True(commands.Select(null));
        await commands.ApplyAsync(preferences, 88, TestContext.Current.CancellationToken);
        Assert.Equal(2, batches.Count);
        Assert.True(commands.Select(Track(1, "ass")));
        await commands.ApplyAsync(preferences, 89.875, TestContext.Current.CancellationToken);
        Assert.Equal(8, batches[2].Length);
        Assert.True(commands.Select(Track(1, "hdmv_pgs_subtitle")));
        Assert.True(commands.Bitmap);
        Assert.False(commands.Script);
        await commands.ApplyAsync(preferences, 89.875, TestContext.Current.CancellationToken);
        Assert.Equal("1.5", batches[3].Single(row => row[1] == "sub-scale")[2]);
        await commands.ApplyAsync(preferences, 89.9, TestContext.Current.CancellationToken, viewport: true);
        Assert.Equal(4, batches.Count);
        await commands.ApplyAsync(preferences, 89.9, TestContext.Current.CancellationToken);
        Assert.Equal("89.9", Assert.Single(batches[4])[2]);
    }

    [Fact]
    public async Task FailedOrCanceledWritesAreRetriedAndLateFailureCannotReplaceANewerPosition()
    {
        var writes = new List<(int Count, TaskCompletionSource Result)>();
        var commands = new MpvPlaybackSession.SubtitleCommands((batch, _) =>
        {
            var reply = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
            writes.Add((batch.Length, reply));
            return reply.Task;
        });
        commands.Select(Track(1, "subrip"));
        Task Apply(double position) => commands.ApplyAsync(new(), position, TestContext.Current.CancellationToken);
        var style = Apply(90);
        Assert.Same(style, Apply(90));
        writes[0].Result.SetException(new InvalidOperationException());
        await Assert.ThrowsAsync<InvalidOperationException>(() => style);
        Assert.True(commands.NeedsRetry);
        var retry = Apply(90);
        Assert.Equal(8, writes[1].Count);
        writes[1].Result.SetResult();
        await retry;
        Assert.False(commands.NeedsRetry);

        var canceled = Apply(80);
        writes[2].Result.SetCanceled(new CancellationToken(canceled: true));
        await Assert.ThrowsAnyAsync<OperationCanceledException>(() => canceled);
        Assert.True(commands.NeedsRetry);
        var older = Apply(80);
        var latest = Apply(70);
        Assert.Equal(1, writes[3].Count);
        writes[3].Result.SetException(new InvalidOperationException());
        writes[4].Result.SetResult();
        await Assert.ThrowsAsync<InvalidOperationException>(() => older);
        await latest;
        Assert.False(commands.NeedsRetry);
        Assert.Same(latest, Apply(70));
        Assert.Equal(5, writes.Count);
    }
}
