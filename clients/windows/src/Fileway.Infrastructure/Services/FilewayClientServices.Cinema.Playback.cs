using System.Globalization;
using System.Text.Json;
using Fileway.Core.Contracts;
using Fileway.Core.Integration;

namespace Fileway.Infrastructure.Services;

public sealed partial class FilewayClientServices
{
    private static void CinemaRejection(JsonElement response, bool exactCheckpointAdmission, bool exactSeriesAdmission)
    {
        if (Number(response, "status") != 409 || OptionalText(response, "body") is not string text) return;
        try
        {
            using var doc = JsonDocument.Parse(text);
            if (Member(doc.RootElement, "code") is not { ValueKind: JsonValueKind.String } code) return;
            if (code.ValueEquals("write_outcome_unknown"))
                throw Safe(ErrorCode.OutcomeUnknown, "进度尚未确认，请刷新影视详情核对。", 409);
            if (exactSeriesAdmission && code.ValueEquals("series_order_changed"))
                throw Safe(ErrorCode.Conflict, "剧集顺序已变化，未开始播放。请先点「刷新本页」，再重新选择。", 409);
            if (exactCheckpointAdmission && code.ValueEquals("watch_checkpoint_changed"))
                throw Safe(ErrorCode.Conflict, "续播进度已更新，未开始播放。请先点「刷新本页」，再继续观看或重新选择片源。", 409);
        }
        catch (JsonException) { /* Preserve the ordinary HTTP conflict. */ }
    }

    private async Task<JsonElement> CinemaPostAsync(CinemaScope scope, string endpoint, object body, CancellationToken token,
        bool exactCheckpointAdmission = false, bool exactSeriesAdmission = false)
    {
        bool sending = false;
        try
        {
            var result = await SessionRequestAsync(CinemaState(scope), new { method = "POST", endpoint, body },
                false, HostCallSafety.Mutation, token, authorizeSend: () => { _ = CinemaState(scope); sending = true; },
                checkKnownRejection: reply => CinemaRejection(reply, exactCheckpointAdmission, exactSeriesAdmission)).ConfigureAwait(false);
            RequireExactStatus(result, 200);
            using var doc = ParseBody(result);
            if (doc.RootElement.ValueKind != JsonValueKind.Object) throw InvalidResponse();
            _ = CinemaState(scope);
            return doc.RootElement.Clone();
        }
        catch (FilewayException error) when (error.Error.HttpStatus is 404 or 410) { throw CinemaChanged(); }
        catch (FilewayException error) when (sending && error.Error.HttpStatus is not (>= 400 and < 500 and not 408)
            && error.Error.Code is not (ErrorCode.PermissionDenied or ErrorCode.AuthenticationExpired or ErrorCode.SourceChanged))
        {
            throw new FilewayException(UnknownMutationError(error.Error.HttpStatus));
        }
    }

    public async Task<ICinemaPlayback> OpenPlaybackAsync(CinemaVersion version, bool fromStart, CancellationToken cancellationToken)
    {
        if (version.Availability != "available" || !_cinemaVersions.TryGetValue(version, out var binding)) throw CinemaChanged();
        var item = version.Item;
        string route = ItemPath(item);
        if (binding is GreenBinding green)
        {
            object request = green.Revision > 0 && green.Version.Length > 0
                ? new { fileId = green.FileId, episodeId = item.EpisodeId ?? 0, expectedRevision = green.Revision, version = green.Version }
                : new { fileId = green.FileId };
            var data = await CinemaPostAsync(item.Scope, route + "/playback" + GreenType(item), request, cancellationToken).ConfigureAwait(false);
            string endpoint = TextOf(data, "url");
            const string prefix = GreenRoot + "/streams/";
            if (!endpoint.StartsWith(prefix, StringComparison.Ordinal) ||
                !DateTimeOffset.TryParse(TextOf(data, "expiresAt"), CultureInfo.InvariantCulture, DateTimeStyles.RoundtripKind, out var expiry))
                throw InvalidResponse();
            string stream = RouteId(endpoint[prefix.Length..]);
            bool writable = green.ProgressWrite && green.Revision > 0 && green.Version.Length != 0 && CinemaFlag(data, "progressWrite");
            string? session = writable ? IdOf(data, "sessionId") : null;
            if (session == stream) throw InvalidResponse();
            var admission = Member(data, "renewAfter").ValueKind == JsonValueKind.String
                ? GreenAdmission(data, stream) : (Generation: 0L, Expiry: expiry, Renew: (DateTimeOffset?)null);
            try
            {
                if (expiry <= DateTimeOffset.UtcNow) throw CinemaChanged();
                var uri = await CinemaLeaseAsync(item.Scope, endpoint, cancellationToken).ConfigureAwait(false);
                return new CinemaPlayback(this, version, uri, session, stream, admission.Generation, admission.Expiry, admission.Renew,
                    fromStart ? null : version.Position, writable);
            }
            catch
            {
                if (admission.Renew is not null) await CloseCinemaSessionAsync(item.Scope, stream).ConfigureAwait(false);
                throw;
            }
        }

        var local = (LocalBinding)binding;
        Dictionary<string, object> body = new()
        {
            ["editionId"] = local.Edition, ["variantId"] = version.Id, ["bindingId"] = local.Binding,
        };
        bool progress = local.Checkpoint is not null || !local.Weak &&
            CinemaFlag(await CinemaReadAsync(item.Scope, "/api/client-capabilities", cancellationToken).ConfigureAwait(false), "catalogWatchProgressV1");
        if (progress)
        {
            body["watchProgress"] = true;
            if (fromStart) body["fromStart"] = true;
            if (local.Checkpoint is not null) body["continueRevision"] = local.Checkpoint;
            if (local.SeriesOrder is { } seriesOrder) body["seriesOrder"] = seriesOrder;
        }
        // BeginWatchProgress transfers ownership and changes the checkpoint
        // revision even when the admission response is lost.
        if (progress && local.SeriesOrder is null) ForgetCheckpoint(item);
        var receipt = await CinemaPostAsync(item.Scope, route + "/playback-resolutions", body, cancellationToken,
            exactCheckpointAdmission: local.Checkpoint is not null, exactSeriesAdmission: local.SeriesOrder is not null).ConfigureAwait(false);
        string sessionId = IdOf(receipt, "sessionId");
        try
        {
            if (IdOf(receipt, "itemId") != item.ItemId || IdOf(receipt, "editionId") != local.Edition ||
                IdOf(receipt, "variantId") != version.Id || IdOf(receipt, "sourceFileId") != local.File ||
                Number(receipt, "fileRevision") != local.Revision || Number(receipt, "identityEpoch") != local.Epoch ||
                Member(receipt, "weakIdentity").ValueKind != (local.Weak ? JsonValueKind.True : JsonValueKind.False)) throw CinemaChanged();
            string lease = IdOf(receipt, "leaseId");
            string endpoint = $"{CinemaRoot}/streams/{lease}/original";
            if (TextOf(receipt, "endpoint") != endpoint) throw InvalidResponse();
            var (generation, expires, renew) = Admission(receipt);
            if (expires <= DateTimeOffset.UtcNow) throw CinemaChanged();
            var watch = Member(receipt, "watchProgress");
            bool writable = progress && !local.Weak && watch.ValueKind == JsonValueKind.Object;
            if (local.Checkpoint is not null && !writable || writable && Number(watch, "sequence") != 0) throw CinemaChanged();
            var position = writable && !fromStart ? MillisecondsOf(watch, "positionMs") : null;
            if (!fromStart && local.Checkpoint is not null && position != version.Position) throw CinemaChanged();
            var uri = await CinemaLeaseAsync(item.Scope, endpoint, cancellationToken).ConfigureAwait(false);
            return new CinemaPlayback(this, version, uri, sessionId, lease, generation, expires, renew, position, writable);
        }
        catch
        {
            await CloseCinemaSessionAsync(item.Scope, sessionId).ConfigureAwait(false);
            throw;
        }
    }

    private static (long Generation, DateTimeOffset Expiry, DateTimeOffset Renew) Admission(JsonElement row)
    {
        long expires = Positive(row, "expiresAt"), renew = Positive(row, "renewAfter");
        if (renew > expires || expires > DateTimeOffset.MaxValue.ToUnixTimeMilliseconds()) throw InvalidResponse();
        return (Positive(row, "leaseGeneration"), DateTimeOffset.FromUnixTimeMilliseconds(expires), DateTimeOffset.FromUnixTimeMilliseconds(renew));
    }

    private static (long Generation, DateTimeOffset Expiry, DateTimeOffset? Renew) GreenAdmission(JsonElement row, string lease)
    {
        if (IdOf(row, "leaseId") != lease ||
            !DateTimeOffset.TryParse(TextOf(row, "expiresAt"), CultureInfo.InvariantCulture, DateTimeStyles.RoundtripKind, out var expiry) ||
            !DateTimeOffset.TryParse(TextOf(row, "renewAfter"), CultureInfo.InvariantCulture, DateTimeStyles.RoundtripKind, out var renew) ||
            renew >= expiry) throw InvalidResponse();
        return (Positive(row, "leaseGeneration"), expiry, renew);
    }

    private async Task CloseCinemaSessionAsync(CinemaScope scope, string session)
    {
        try
        {
            string endpoint = scope.Source == CinemaSource.UGreen ? $"{GreenRoot}/streams/{session}" : $"{CinemaRoot}/playback-sessions/{session}";
            var result = await SessionRequestAsync(CinemaState(scope), new { method = "DELETE", endpoint },
                false, HostCallSafety.Control, CancellationToken.None).ConfigureAwait(false);
            RequireExactStatus(result, 204);
        }
        catch (FilewayException) { /* Best effort on the original account only. Server reaps idle leases. */ }
    }

    private sealed class CinemaPlayback(FilewayClientServices owner, CinemaVersion version, Uri uri, string? session,
        string lease, long generation, DateTimeOffset expires, DateTimeOffset? renew, TimeSpan? resume, bool writable) : ICinemaPlayback
    {
        private readonly SemaphoreSlim _operation = new(1, 1);
        private long _sequence;
        private string? _renewal;
        private bool _closed;
        private CinemaScope Scope => Version.Item.Scope;
        private bool Green => Scope.Source == CinemaSource.UGreen;
        private string SessionPath => $"{(Green ? GreenRoot : CinemaRoot)}/playback-sessions/{session}";
        public CinemaVersion Version { get; } = version;
        public Uri StreamUri { get; } = uri;
        public TimeSpan? ResumePosition { get; } = resume;
        public bool CanWriteProgress { get; private set; } = writable;
        public DateTimeOffset ExpiresAt { get; private set; } = expires;
        public DateTimeOffset? RenewAfter { get; private set; } = renew;

        public async Task RenewAsync(CancellationToken cancellationToken)
        {
            await _operation.WaitAsync(cancellationToken).ConfigureAwait(false);
            try
            {
                ObjectDisposedException.ThrowIf(_closed, this);
                if (RenewAfter is null) throw Safe(ErrorCode.CapabilityMissing, "本来源未提供独立的播放续期接口。");
                _renewal ??= Guid.NewGuid().ToString("N");
                string endpoint = Green ? $"{GreenRoot}/streams/{lease}/renew" : SessionPath + "/renew";
                var receipt = await owner.CinemaPostAsync(Scope, endpoint,
                    new { operationId = _renewal, expectedLeaseGeneration = generation }, cancellationToken).ConfigureAwait(false);
                (long Generation, DateTimeOffset Expiry, DateTimeOffset? Renew) admission =
                    Green ? GreenAdmission(receipt, lease) : Admission(receipt);
                if (!Green && IdOf(receipt, "sessionId") != session || IdOf(receipt, "leaseId") != lease || admission.Generation != generation + 1)
                    throw CinemaChanged();
                generation = admission.Generation;
                ExpiresAt = admission.Expiry;
                RenewAfter = admission.Renew;
                _renewal = null;
            }
            catch (FilewayException error) when (error.Error.HttpStatus is 404 or 409 or 410 ||
                error.Error.Code is ErrorCode.SourceChanged or ErrorCode.PermissionDenied or ErrorCode.AuthenticationExpired)
            {
                CanWriteProgress = false;
                if (error.Error.HttpStatus is 404 or 409 or 410) throw CinemaChanged();
                throw;
            }
            finally { _operation.Release(); }
        }

        public async Task<TimeSpan> ReportAsync(TimeSpan position, TimeSpan? duration, bool ended, CancellationToken cancellationToken)
        {
            if (position < TimeSpan.Zero || position > TimeSpan.FromDays(30) || duration <= TimeSpan.Zero || position > duration ||
                duration > TimeSpan.FromDays(30) || (Green || ended) && duration is null || ended && duration - position > TimeSpan.FromSeconds(2))
                throw Safe(ErrorCode.InvalidRequest, "无法确认当前位置或影片时长。");
            await _operation.WaitAsync(cancellationToken).ConfigureAwait(false);
            try
            {
                ObjectDisposedException.ThrowIf(_closed, this);
                if (!CanWriteProgress) throw Safe(ErrorCode.CapabilityMissing, "此播放会话不支持继续提交进度。");
                CanWriteProgress = false;
                long sequence = ++_sequence;
                if (!Green) owner.ForgetCheckpoint(Version.Item);
                var receipt = await owner.CinemaPostAsync(Scope, SessionPath + "/progress", new
                {
                    sequence, positionMs = position.Ticks / TimeSpan.TicksPerMillisecond,
                    durationMs = duration?.Ticks / TimeSpan.TicksPerMillisecond, ended,
                }, cancellationToken).ConfigureAwait(false);
                if (Number(receipt, "sequence") != sequence || Green && !CinemaFlag(receipt, "synced") ||
                    MillisecondsOf(receipt, "positionMs") is not TimeSpan confirmed) throw new FilewayException(UnknownMutationError());
                long expected = Green ? (ended ? duration!.Value : position).Ticks / TimeSpan.TicksPerSecond * 1000
                    : position.Ticks / TimeSpan.TicksPerMillisecond;
                if (confirmed != TimeSpan.FromMilliseconds(expected)) throw new FilewayException(UnknownMutationError());
                CanWriteProgress = !ended;
                return confirmed;
            }
            finally { _operation.Release(); }
        }

        public async ValueTask DisposeAsync()
        {
            await _operation.WaitAsync().ConfigureAwait(false);
            try
            {
                if (_closed) return;
                _closed = true;
                CanWriteProgress = false;
                try { await owner.RevokeCinemaLeaseAsync(StreamUri).ConfigureAwait(false); }
                finally
                {
                    if (Green && RenewAfter is not null) await owner.CloseCinemaSessionAsync(Scope, lease).ConfigureAwait(false);
                    else if (!Green && session is not null) await owner.CloseCinemaSessionAsync(Scope, session).ConfigureAwait(false);
                }
            }
            finally { _operation.Release(); }
        }
    }
}
