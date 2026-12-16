using System.Buffers;
using Fileway.Core.Contracts;

namespace Fileway.Infrastructure.Services;

/// <summary>Reads one folder without acquiring media leases. The player only switches between videos.</summary>
public sealed class RemoteSubtitleCatalog(IFileRepository files) : IRemoteSubtitleSource, IRemoteEpisodeSource, IRemoteVideoSequence
{
    // Same standalone formats as LocalSubtitlePolicy and the server subtitle endpoint.
    private static readonly HashSet<string> SubtitleExtensions = new(StringComparer.OrdinalIgnoreCase)
        { ".srt", ".ass", ".ssa", ".vtt", ".sup", ".ttml", ".dfxp", ".smi", ".sami" };
    private static readonly HashSet<string> VideoExtensions = new(StringComparer.OrdinalIgnoreCase)
        { ".mp4", ".mkv", ".mov", ".webm", ".avi", ".m4v", ".ts", ".m2ts", ".wmv", ".mpg", ".mpeg", ".flv" };
    private static readonly SearchValues<char> Separators = SearchValues.Create(".-_ []()");
    private static readonly SearchValues<char> Letters = SearchValues.Create("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ");

    public async Task<IReadOnlyList<RemoteSubtitleOption>> ListAsync(RemoteResourceRef media,
        CancellationToken cancellationToken)
    {
        var options = await ListMediaAsync(media, static item =>
            SubtitleExtensions.Contains(Path.GetExtension(item.Resource.DisplayName)), cancellationToken).ConfigureAwait(false);
        var stem = Path.GetFileNameWithoutExtension(media.DisplayName);
        return options.OrderBy(item => MatchRank(stem, Path.GetFileNameWithoutExtension(item.Resource.DisplayName)))
            .ThenBy(item => item.Resource.DisplayName, NaturalNameComparer.Instance)
            .ThenBy(item => item.Resource.WirePath, StringComparer.Ordinal)
            .Select(item => new RemoteSubtitleOption(item.Resource, item.Size)).ToArray();
    }

    private static int MatchRank(string stem, string candidate)
    {
        if (candidate.Equals(stem, StringComparison.OrdinalIgnoreCase)) return 0;
        if (stem.Length == 0 || candidate.Length <= stem.Length + 1 ||
            !candidate.StartsWith(stem, StringComparison.OrdinalIgnoreCase) ||
            candidate[stem.Length] is not ('.' or '-' or '_' or ' ' or '[' or '(')) return 2;
        // Give language tags and subtitle descriptors priority without treating a trailer,
        // another cut or a decimal episode number as a matching subtitle.
        var suffix = candidate.AsSpan(stem.Length + 1).TrimStart(" [(");
        int end = suffix.IndexOfAny(Separators);
        var tag = end < 0 ? suffix : suffix[..end];
        if (tag.Length is 2 or 3 && !tag.ContainsAnyExcept(Letters))
            return 1;
        return tag.ToString().ToLowerInvariant() is "中文" or "简中" or "繁中" or "简体" or "繁体" or "双语" or
            "简体中文" or "繁体中文" or "中英双语" or "english" or "chinese" or "forced" or "default" ? 1 : 2;
    }

    public async Task<IReadOnlyList<RemoteMediaOption>> ListEpisodesAsync(RemoteResourceRef media,
        CancellationToken cancellationToken)
    {
        var options = await ListMediaAsync(media, static item => item.MediaType is "video" ||
            item.MediaType?.StartsWith("video/", StringComparison.OrdinalIgnoreCase) == true ||
            VideoExtensions.Contains(Path.GetExtension(item.Resource.DisplayName)), cancellationToken).ConfigureAwait(false);
        return options.OrderBy(item => item.Resource.DisplayName, NaturalNameComparer.Instance)
            .ThenBy(item => item.Resource.WirePath, StringComparer.Ordinal)
            .Select(item => new RemoteMediaOption(item.Resource, item.Size, item.Resource.WirePath == media.WirePath)).ToArray();
    }

    public async Task<RemoteResourceRef?> FindNextVideoAsync(RemoteResourceRef current, CancellationToken cancellationToken)
    {
        var options = await ListEpisodesAsync(current, cancellationToken).ConfigureAwait(false);
        for (int i = 0; i + 1 < options.Count; i++)
            if (options[i].IsCurrent) return options[i + 1].Resource;
        return null;
    }

    private async Task<List<RemoteFile>> ListMediaAsync(RemoteResourceRef media, Func<RemoteFile, bool> include,
        CancellationToken cancellationToken)
    {
        ArgumentNullException.ThrowIfNull(media);
        cancellationToken.ThrowIfCancellationRequested();
        int slash = media.WirePath.LastIndexOf('/');
        if (slash < 0 || slash == media.WirePath.Length - 1) return [];
        string wire = slash == 0 ? "/" : media.WirePath[..slash];
        int displaySlash = media.DisplayPath.LastIndexOf('/');
        string display = displaySlash <= 0 ? "/" : media.DisplayPath[..displaySlash];
        string name = display == "/" ? "/" : display[(display.LastIndexOf('/') + 1)..];
        var parent = new RemoteResourceRef(media.Account, wire, name, display);
        var options = new List<RemoteFile>();
        var paths = new HashSet<string>(StringComparer.Ordinal);
        var cursors = new HashSet<string>(StringComparer.Ordinal);
        string? cursor = null;
        do
        {
            var page = await files.ListAsync(parent, new DirectoryQuery(Cursor: cursor), cancellationToken).ConfigureAwait(false);
            cancellationToken.ThrowIfCancellationRequested();
            if (page.Directory.Account != media.Account || page.Directory.WirePath != wire)
                throw new FilewayException(new ErrorInfo(ErrorCode.SourceChanged, "播放目录已更改，请重新打开。"));
            foreach (var item in page.Items)
            {
                cancellationToken.ThrowIfCancellationRequested();
                if (item.IsDirectory || item.Resource.Account != media.Account || !include(item)) continue;
                if (paths.Add(item.Resource.WirePath)) options.Add(item);
            }
            cursor = page.NextCursor;
            if (string.IsNullOrEmpty(cursor)) break;
            if (!cursors.Add(cursor))
                throw new FilewayException(new ErrorInfo(ErrorCode.ProtocolMismatch, "服务器重复返回同一页，请刷新目录。"));
        } while (true);
        return options;
    }
}
