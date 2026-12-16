using Fileway.Core.Contracts;

namespace Fileway.Playback;

/// <summary>Only a fresh, unambiguous server version may become the next source.</summary>
internal static class CinemaEpisodeAuthorization
{
    internal static async Task<ICinemaPlayback> OpenAsync(CinemaEpisodeSequence queue, CinemaVersion expected,
        CinemaItemRef target, bool automatic, Func<bool> current, CancellationToken cancellationToken)
    {
        void Check()
        {
            cancellationToken.ThrowIfCancellationRequested();
            if (!current()) throw new OperationCanceledException(cancellationToken);
        }
        Check();
        if (queue.Find(expected.Item) is null || target == expected.Item ||
            queue.Find(target) is not { CanPlay: true, Availability: "available" } ||
            automatic && queue.Neighbor(expected.Item, 1)?.Ref != target)
            throw new FilewayException(new ErrorInfo(ErrorCode.SourceChanged, "目标剧集不可用，请在影视中心重新选择。"));

        CinemaVersion? version = null;
        string? cursor = null;
        var seen = new HashSet<string>(StringComparer.Ordinal);
        do
        {
            var page = await queue.Service.GetVersionsAsync(target, cursor, cancellationToken).ConfigureAwait(false);
            Check();
            foreach (var item in page.Items)
            {
                if (item.Item != target || string.IsNullOrWhiteSpace(item.Id))
                    throw new FilewayException(new ErrorInfo(ErrorCode.SourceChanged, "剧集与片源不一致，请刷新影视中心。"));
                // Neither names, resolution nor a default flag prove edition continuity across episodes.
                if (version is not null)
                    throw new FilewayException(new ErrorInfo(ErrorCode.CapabilityMissing, "该集有多个片源，请在影视中心选择要播放的版本。"));
                version = item;
            }
            cursor = page.NextCursor;
            if (cursor is not null && (!seen.Add(cursor) || seen.Count > 128))
                throw new FilewayException(new ErrorInfo(ErrorCode.ProtocolMismatch, "片源列表未能完整读取。"));
        } while (cursor is not null);

        if (version is not { Availability: "available" })
            throw new FilewayException(new ErrorInfo(ErrorCode.CapabilityMissing, "该集暂无可播放的片源。"));
        Check();
        var opened = await queue.Service.OpenPlaybackAsync(version, false, cancellationToken).ConfigureAwait(false);
        try
        {
            Check();
            if (!ReferenceEquals(opened.Version, version))
                throw new FilewayException(new ErrorInfo(ErrorCode.SourceChanged, "播放授权与选定片源不一致。"));
            _ = CinemaPlaybackLifetime.Address(opened);
            return opened;
        }
        catch
        {
            await opened.DisposeAsync().ConfigureAwait(false);
            throw;
        }
    }
}
