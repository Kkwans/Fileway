using Fileway.Core.Contracts;

namespace Fileway.App.Controls.Playback;

/// <summary>One pending UIA seek per UI queue turn. Pointer/key gestures claim their own final edit.</summary>
internal sealed class PlaybackSeekEditBuffer
{
    private bool _scheduled;
    private uint? _pointerId;
    private long _press;

    internal bool HasPointer => _pointerId is not null;

    internal bool BeginPointer(uint pointerId)
    {
        if (_pointerId is { } owner && owner != pointerId) return false;
        _pointerId = pointerId;
        _press++;
        Cancel();
        return true;
    }

    internal long? CaptureToken(uint pointerId) => _pointerId == pointerId ? _press : null;

    internal bool EndPointer(uint pointerId, long? token = null)
    {
        if (_pointerId != pointerId || (token.HasValue && token != _press)) return false;
        _pointerId = null;
        Cancel();
        return true;
    }

    internal void Reset()
    {
        _pointerId = null;
        Cancel();
    }

    internal double? Target { get; private set; }

    internal bool Offer(double seconds)
    {
        if (!double.IsFinite(seconds) || seconds < 0) return false;
        Target = seconds;
        if (_scheduled) return false;
        _scheduled = true;
        return true;
    }

    // The callback is already in the dispatcher. Keep that slot reserved
    // across cancellation so a subsequent edit does not enqueue a second one.
    internal void Cancel() => Target = null;

    internal double? Drain()
    {
        _scheduled = false;
        var target = Target;
        Target = null;
        return target;
    }

    internal static bool SameSource(PlaybackSnapshot shown, CinemaVersion? shownVersion,
        PlaybackSnapshot current, CinemaVersion? currentVersion) =>
        shown.SessionId == current.SessionId && shown.Generation == current.Generation &&
        shown.Origin == current.Origin && shown.CinemaSource == current.CinemaSource &&
        ReferenceEquals(shownVersion, currentVersion);
}
