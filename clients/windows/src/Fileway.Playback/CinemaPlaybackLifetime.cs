using System.Threading.Channels;
using Fileway.Core.Contracts;

namespace Fileway.Playback;

/// <summary>Owns one edition-specific cinema stream. No file path or generic bookmark is inferred.</summary>
internal sealed class CinemaPlaybackLifetime(ICinemaPlayback playback, Action<ErrorInfo?> report, Action revoked)
    : IAsyncDisposable
{
    private static readonly TimeSpan Interval = TimeSpan.FromSeconds(5);
    private readonly bool _progressSupported = playback.CanWriteProgress;
    private readonly CancellationTokenSource _stop = new();
    private readonly Channel<bool> _flush = Channel.CreateBounded<bool>(new BoundedChannelOptions(1)
        { SingleReader = true, FullMode = BoundedChannelFullMode.DropOldest });
    private PlaybackSnapshot? _latest;
    private (TimeSpan Position, TimeSpan? Duration, bool Ended)? _attempted;
    private Task? _timer, _writer, _renewal;
    private int _revoked;
    private bool _writesStopped;
    private int _started;
    internal ICinemaPlayback Playback => playback;

    internal static string Address(ICinemaPlayback playback)
    {
        if (playback.StreamUri is not { IsAbsoluteUri: true } uri || uri.Scheme != Uri.UriSchemeHttp ||
            uri.Host != "127.0.0.1" || uri.IsDefaultPort || uri.Port <= 0 ||
            uri.UserInfo.Length != 0 || uri.Fragment.Length != 0)
            throw new FilewayException(new ErrorInfo(ErrorCode.InvalidRequest, "影视播放地址无效。"));
        if (playback.ExpiresAt <= DateTimeOffset.UtcNow)
            throw new FilewayException(new ErrorInfo(ErrorCode.SourceChanged, "影视播放授权已过期，请重新打开。"));
        return uri.AbsoluteUri;
    }

    internal void Start()
    {
        if (Interlocked.Exchange(ref _started, 1) != 0) return;
        if (_progressSupported)
        {
            _timer = Task.Run(TickAsync);
            _writer = Task.Run(WriteLoopAsync);
        }
        if (playback.RenewAfter is not null) _renewal = Task.Run(RenewLoopAsync);
    }

    internal void Observe(PlaybackSnapshot snapshot)
    {
        // The provider temporarily closes the write gate while a report is in flight.
        // Still retain a later pause or natural end for the single writer to consider.
        if (!_progressSupported || snapshot.Error is not null || snapshot.ConfirmedPosition is null ||
            snapshot.Status is not (PlaybackStatus.Playing or PlaybackStatus.Buffering or PlaybackStatus.Paused or PlaybackStatus.Ended))
            return;
        var previous = Interlocked.Exchange(ref _latest, snapshot);
        if (snapshot.Status is PlaybackStatus.Paused or PlaybackStatus.Ended && previous?.Status != snapshot.Status)
            _flush.Writer.TryWrite(true);
    }

    private async Task TickAsync()
    {
        using var timer = new PeriodicTimer(Interval);
        try
        {
            while (await timer.WaitForNextTickAsync(_stop.Token).ConfigureAwait(false))
                _flush.Writer.TryWrite(true);
        }
        catch (OperationCanceledException) when (_stop.IsCancellationRequested) { }
    }

    private async Task WriteLoopAsync()
    {
        await foreach (bool _ in _flush.Reader.ReadAllAsync().ConfigureAwait(false))
        {
            var snapshot = Volatile.Read(ref _latest);
            if (snapshot?.ConfirmedPosition is not { } position || position <= TimeSpan.Zero ||
                _writesStopped || Volatile.Read(ref _revoked) != 0 || !playback.CanWriteProgress) continue;
            var duration = snapshot.Duration is { TotalSeconds: > 0 } ? snapshot.Duration : playback.Version.Duration;
            if (duration <= TimeSpan.Zero || position > duration) duration = null;
            if (playback.Version.Item.Scope.Source == CinemaSource.UGreen && duration is not { TotalSeconds: > 0 }) continue;
            // The native EOF event also occurs for truncated streams. Only a confirmed
            // position within the server's end tolerance may mark an edition watched.
            bool ended = snapshot.Status == PlaybackStatus.Ended && duration - position <= TimeSpan.FromSeconds(2);
            if (_attempted == (position, duration, ended)) continue;
            _attempted = (position, duration, ended);
            using var deadline = new CancellationTokenSource(Interval);
            try
            {
                // Some backends confirm whole seconds. Never seek the player to a rounded reply.
                await playback.ReportAsync(position, duration, ended, deadline.Token).ConfigureAwait(false);
                report(null);
            }
            catch (Exception error)
            {
                if (RevokeIfDenied(error)) return;
                var code = error is FilewayException known ? known.Error.Code : ErrorCode.OutcomeUnknown;
                _writesStopped = !playback.CanWriteProgress || code is ErrorCode.OutcomeUnknown or ErrorCode.Canceled or ErrorCode.Timeout or
                    ErrorCode.Unknown or ErrorCode.CapabilityMissing;
                report(new ErrorInfo(code, _writesStopped
                    ? "影视进度未能确认，本次播放已停止同步。"
                    : "影视进度暂未同步，播放可继续。"));
            }
        }
    }

    private async Task RenewLoopAsync()
    {
        try
        {
            while (playback.RenewAfter is { } due && !_stop.IsCancellationRequested)
            {
                var delay = due - DateTimeOffset.UtcNow;
                if (delay > TimeSpan.Zero)
                {
                    await Task.Delay(delay > TimeSpan.FromHours(1) ? TimeSpan.FromHours(1) : delay, _stop.Token).ConfigureAwait(false);
                    continue;
                }
                try { await playback.RenewAsync(_stop.Token).ConfigureAwait(false); }
                catch (Exception error)
                {
                    if (_stop.IsCancellationRequested || RevokeIfDenied(error)) return;
                    // An already authorized stream may continue through a temporary outage.
                }
                if (playback.RenewAfter <= DateTimeOffset.UtcNow)
                    await Task.Delay(Interval, _stop.Token).ConfigureAwait(false);
            }
        }
        catch (OperationCanceledException) when (_stop.IsCancellationRequested) { }
    }

    private bool RevokeIfDenied(Exception error)
    {
        if (error is not FilewayException { Error.Code: ErrorCode.SourceChanged or ErrorCode.AuthenticationExpired or
            ErrorCode.PermissionDenied or ErrorCode.CredentialsUnavailable }) return false;
        if (Interlocked.Exchange(ref _revoked, 1) == 0) revoked();
        return true;
    }

    public async ValueTask DisposeAsync()
    {
        try
        {
            await _stop.CancelAsync().ConfigureAwait(false);
            _flush.Writer.TryWrite(true);
            _flush.Writer.TryComplete();
            await Task.WhenAll(_timer ?? Task.CompletedTask, _writer ?? Task.CompletedTask,
                _renewal ?? Task.CompletedTask).ConfigureAwait(false);
        }
        finally
        {
            _stop.Dispose();
            await playback.DisposeAsync().ConfigureAwait(false);
        }
    }
}
