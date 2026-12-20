using Fileway.App.Controls.Playback;

namespace Fileway.Infrastructure.Tests.Playback;

public sealed class PlaybackSettingsHandoffTests
{
    [Fact]
    public void ChildStillOpensOnceAfterNaturalClose()
    {
        var handoff = new PlaybackSettingsHandoff();
        var parent = new object();
        var dispatcher = new Queue<Action>();
        var child = new object();
        object? visible = parent;
        handoff.Begin(parent);
        Assert.True(handoff.TryQueue(parent, Enqueue, () => visible = child));

        // Light-dismiss clears the displayed parent; it does not start a presentation.
        visible = null;
        var queued = dispatcher.Dequeue();
        queued();
        Assert.Same(child, visible);

        visible = null;
        queued();
        Assert.Null(visible);

        bool Enqueue(Action callback) { dispatcher.Enqueue(callback); return true; }
    }

    [Fact]
    public void OlderChildCannotCloseAnAlreadyVisibleNewMenu()
    {
        var handoff = new PlaybackSettingsHandoff();
        var oldMenu = new object();
        var newer = new object();
        var dispatcher = new Queue<Action>();
        object? visible = oldMenu;
        handoff.Begin(oldMenu);
        Assert.True(handoff.TryQueue(oldMenu, Enqueue, () => visible = new object()));

        visible = null;
        handoff.Begin(newer);
        visible = newer;
        dispatcher.Dequeue()();
        Assert.Same(newer, visible);
        Assert.False(handoff.TryQueue(oldMenu, Enqueue, () => visible = null));
        Assert.Empty(dispatcher);
        Assert.True(handoff.TryQueue(newer, Enqueue, () => visible = null));
        dispatcher.Dequeue()();
        Assert.Null(visible);

        bool Enqueue(Action callback) { dispatcher.Enqueue(callback); return true; }
    }

    [Fact]
    public void FirstAcceptedChildClaimsOnePresentation()
    {
        var handoff = new PlaybackSettingsHandoff();
        var parent = new object();
        var actions = new List<int>();
        var dispatcher = new Queue<Action>();
        handoff.Begin(parent);
        Assert.True(handoff.TryQueue(parent, Enqueue, () => actions.Add(1)));
        Assert.False(handoff.TryQueue(parent, Enqueue, () => actions.Add(2)));
        Assert.False(handoff.TryQueue(parent, Enqueue, () => actions.Add(1)));
        dispatcher.Dequeue()();
        Assert.Equal([1], actions);
        Assert.False(handoff.TryQueue(parent, Enqueue, () => actions.Add(3)));
        Assert.Empty(dispatcher);

        bool Enqueue(Action callback) { dispatcher.Enqueue(callback); return true; }
    }

    [Fact]
    public void InvalidatingUnloadedHostSkipsPendingChildButDoesNotAffectAnotherHost()
    {
        var handoff = new PlaybackSettingsHandoff();
        var otherHost = new PlaybackSettingsHandoff();
        var parent = new object();
        var otherMenu = new object();
        var dispatcher = new Queue<Action>();
        var actions = new List<int>();
        handoff.Begin(parent);
        otherHost.Begin(otherMenu);
        Assert.True(handoff.TryQueue(parent, Enqueue, () => actions.Add(1)));
        Assert.True(otherHost.TryQueue(otherMenu, Enqueue, () => actions.Add(2)));
        handoff.Invalidate();
        dispatcher.Dequeue()();
        dispatcher.Dequeue()();
        Assert.False(handoff.TryQueue(parent, Enqueue, () => actions.Add(3)));
        Assert.Equal([2], actions);

        bool Enqueue(Action callback) { dispatcher.Enqueue(callback); return true; }
    }

    [Fact]
    public void RejectedDispatchLeavesNoGhostActionAndEarlierTicketCannotStealRetry()
    {
        var handoff = new PlaybackSettingsHandoff();
        var parent = new object();
        var actions = new List<int>();
        var rejected = new Queue<Action>();
        var accepted = new Queue<Action>();
        handoff.Begin(parent);
        Assert.False(handoff.TryQueue(parent, Reject, () => actions.Add(1)));
        Assert.True(handoff.TryQueue(parent, Enqueue, () => actions.Add(2)));
        rejected.Dequeue()();
        Assert.Empty(actions);
        accepted.Dequeue()();
        Assert.Equal([2], actions);

        bool Reject(Action callback) { rejected.Enqueue(callback); return false; }
        bool Enqueue(Action callback) { accepted.Enqueue(callback); return true; }
    }
}
