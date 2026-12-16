using System.Diagnostics;
using System.Net;
using System.Text.Json;
using Fileway.Core.Contracts;
using Fileway.Core.Integration;

namespace Fileway.Infrastructure.Services;

public sealed partial class FilewayClientServices : ICompatibilityPlaybackSource
{
    // Serialize admission with the last release, never with playlist polling or playback.
    private readonly SemaphoreSlim _compatibilityAdmissions = new(1, 1);
    private readonly CompatibilityTaskReferences _compatibilityTasks = new();
    private static readonly string[] CompatibilityQualities = ["2160p", "1080p", "720p", "480p"];
    private static readonly TimeSpan CompatibilityOpenTimeout = TimeSpan.FromMinutes(3);
    private static readonly TimeSpan CompatibilityPollInterval = TimeSpan.FromMilliseconds(700);

    internal static IReadOnlyList<string> CompatibilityQualityChoices => CompatibilityQualities;

    /// <summary>
    /// Starts (or reuses) the server compatibility task for this media and quality, waits until the
    /// playlist is streamable, and returns its loopback lease URI. The lease stays bound to the
    /// session and is revoked with it; explicit switches cancel their own superseded task.
    /// </summary>
    async Task<CompatibilityPlaybackSource> ICompatibilityPlaybackSource.OpenAsync(RemoteResourceRef media,
        string quality, CancellationToken cancellationToken) => await OpenCompatibilityPlaybackAsync(media, quality, cancellationToken).ConfigureAwait(false);

    private async Task<CompatibilityPlaybackSource> OpenCompatibilityPlaybackAsync(RemoteResourceRef media,
        string quality, CancellationToken cancellationToken)
    {
        ArgumentNullException.ThrowIfNull(media);
        ValidateConditionalDownloadSource(media);
        string normalized = quality?.Trim().ToLowerInvariant() ?? "";
        if (normalized != "source" && !CompatibilityQualities.Contains(normalized))
            throw Safe(ErrorCode.InvalidRequest, Message(ErrorCode.InvalidRequest));
        var state = GetResourceState(media);
        using var linked = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken, state.LifetimeToken);
        string? id = null;
        bool handedOff = false;
        try
        {
            RequireDownload(state);
            string reported;
            string? playlist;
            await _compatibilityAdmissions.WaitAsync(linked.Token).ConfigureAwait(false);
            try
            {
                // Once dispatched, read the acknowledgement even if the user selects another
                // quality. Losing the task ID would leave us unable to release this reservation.
                var response = await SessionRequestAsync(state, new
                {
                    method = "POST",
                    endpoint = "/api/media/hls",
                    body = new { path = media.DisplayPath, wirePath = media.WirePath, quality = normalized },
                }, requireDownload: true, HostCallSafety.Control, state.LifetimeToken,
                    authorizeSend: () =>
                    {
                        if (linked.IsCancellationRequested) throw SessionCanceled(state, cancellationToken);
                    }).ConfigureAwait(false);
                int statusCode = response.GetProperty("status").GetInt32();
                if (statusCode is not (200 or 202)) throw InvalidResponse();
                using var started = ParseBody(response);
                id = RequiredText(started.RootElement.GetProperty("id"));
                _compatibilityTasks.Acquire(media.Account, id, created: statusCode == 202);
                reported = OptionalText(started.RootElement, "state") ?? "queued";
                playlist = OptionalText(started.RootElement, "playlistUrl");
            }
            finally { _compatibilityAdmissions.Release(); }

            // Streamable is the honest play gate: the server says its playlist and initial
            // segments are ready. Transcoding continues in the background afterwards.
            var deadline = Stopwatch.GetTimestamp() + (long)(CompatibilityOpenTimeout.TotalSeconds * Stopwatch.Frequency);
            while (playlist is null && reported is not ("streamable" or "completed" or "failed" or "canceled"))
            {
                linked.Token.ThrowIfCancellationRequested();
                if (Stopwatch.GetTimestamp() >= deadline) throw Safe(ErrorCode.Timeout, Message(ErrorCode.Timeout));
                await Task.Delay(CompatibilityPollInterval, linked.Token).ConfigureAwait(false);
                RequireDownload(state);
                var poll = await SessionRequestAsync(state, new
                {
                    method = "GET",
                    endpoint = "/api/media/hls/" + Uri.EscapeDataString(id),
                }, requireDownload: true, HostCallSafety.Control, linked.Token, operation: "request").ConfigureAwait(false);
                RequireExactStatus(poll, 200);
                using var status = ParseBody(poll);
                reported = OptionalText(status.RootElement, "state") ?? "queued";
                playlist = OptionalText(status.RootElement, "playlistUrl");
            }
            if (playlist is null || reported is "failed" or "canceled")
                throw Safe(ErrorCode.SourceChanged, "兼容播放任务未能就绪，请重试或直接播放原文件。");
            var lease = await SessionRequestAsync(state, new { path = id }, requireDownload: true,
                HostCallSafety.ReadOnly, linked.Token, operation: "hls_lease").ConfigureAwait(false);
            string address = RequiredText(lease);
            if (!Uri.TryCreate(address, UriKind.Absolute, out var uri) || uri.Scheme != Uri.UriSchemeHttp ||
                uri.Host != "127.0.0.1" || uri.Port <= 0 || uri.IsDefaultPort || uri.UserInfo.Length != 0 ||
                uri.Fragment.Length != 0)
                throw InvalidResponse();
            lock (_gate)
            {
                linked.Token.ThrowIfCancellationRequested();
                RequireDownload(state);
            }
            handedOff = true;
            return new(uri, id, normalized);
        }
        catch (OperationCanceledException) { throw SessionCanceled(state, cancellationToken); }
        finally
        {
            if (!handedOff && id is not null)
            {
                try { await CancelCompatibilityPlaybackAsync(media, id, CancellationToken.None).ConfigureAwait(false); }
                catch (Exception) { /* Retain the original preparation failure. */ }
            }
        }
    }

    async Task ICompatibilityPlaybackSource.CancelAsync(RemoteResourceRef media, string taskId,
        CancellationToken cancellationToken) => await CancelCompatibilityPlaybackAsync(media, taskId, cancellationToken).ConfigureAwait(false);

    private async Task CancelCompatibilityPlaybackAsync(RemoteResourceRef media, string taskId, CancellationToken cancellationToken)
    {
        ArgumentNullException.ThrowIfNull(media);
        if (string.IsNullOrEmpty(taskId)) return;
        await _compatibilityAdmissions.WaitAsync(cancellationToken).ConfigureAwait(false);
        try
        {
            if (!_compatibilityTasks.Release(media.Account, taskId)) return;
            var state = GetResourceState(media);
            _ = await SessionRequestAsync(state, new
            {
                method = "POST",
                endpoint = "/api/media/hls/" + Uri.EscapeDataString(taskId) + "/cancel",
            }, requireDownload: true, HostCallSafety.Control, cancellationToken, operation: "request").ConfigureAwait(false);
        }
        catch (Exception error) when (error is FilewayException { Error.Code: ErrorCode.ProtocolMismatch or
            ErrorCode.SourceChanged or ErrorCode.InvalidRequest } or OperationCanceledException)
        { /* A finished or already-canceled task is the expected race; nothing to report. */ }
        finally { _compatibilityAdmissions.Release(); }
    }
}

/// <summary>One reference per successful reservation, including requests waiting for the same profile.</summary>
internal sealed class CompatibilityTaskReferences
{
    private readonly Dictionary<(AccountKey Account, string Id), (int Count, bool Owned)> _references = [];

    internal void Acquire(AccountKey account, string id, bool created)
    {
        var key = (account, id);
        var previous = _references.GetValueOrDefault(key);
        _references[key] = (previous.Count + 1, previous.Owned || created);
    }

    internal bool Release(AccountKey account, string id)
    {
        var key = (account, id);
        if (!_references.Remove(key, out var previous)) return false;
        if (previous.Count == 1) return previous.Owned;
        _references.Add(key, (previous.Count - 1, previous.Owned));
        return false;
    }
}
