namespace Fileway.App.Controls.Playback;

/// <summary>Orders deferred submenu opens for one UI-thread-owned player settings host.</summary>
internal sealed class PlaybackSettingsHandoff
{
    private WeakReference<object>? _menu;
    private object? _ticket;
    private bool _accepted;

    internal void Begin(object menu)
    {
        Invalidate();
        _menu = new(menu);
    }

    // Closing the clicked menu normally does not invalidate its queued action:
    // the child opens after light-dismiss. A newer presentation does invalidate it.
    internal void Invalidate()
    {
        _menu = null;
        _ticket = null;
        _accepted = false;
    }

    internal bool TryQueue(object menu, Func<Action, bool> enqueue, Action action)
    {
        if (_menu is null || !_menu.TryGetTarget(out var current) || !ReferenceEquals(menu, current) || _accepted)
            return false;
        var ticket = new object();
        _ticket = ticket;
        _accepted = true; // First accepted child-opening click wins for this presentation.
        bool queued = false;
        try
        {
            queued = enqueue(() =>
            {
                if (!ReferenceEquals(ticket, _ticket)) return;
                _ticket = null;
                action();
            });
            return queued;
        }
        finally
        {
            if (!queued && ReferenceEquals(ticket, _ticket))
            {
                _ticket = null;
                _accepted = false;
            }
        }
    }
}
