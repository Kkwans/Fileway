using System.Text.Json.Serialization;

namespace Fileway.Core.Contracts;

/// <summary>Immutable server-ordered episode references, independent of the browsing window.</summary>
public sealed class CinemaEpisodeSequence
{
    private readonly Dictionary<CinemaItemRef, int> _positions = [];

    public CinemaEpisodeSequence(ICinemaService service, IReadOnlyList<CinemaCard> episodes, string? seriesTitle = null)
    {
        ArgumentNullException.ThrowIfNull(service);
        ArgumentNullException.ThrowIfNull(episodes);
        Service = service;
        SeriesTitle = string.IsNullOrWhiteSpace(seriesTitle) ? null : seriesTitle.Trim();
        Episodes = Array.AsReadOnly(episodes.ToArray());
        for (int i = 0; i < Episodes.Count; i++)
        {
            var item = Episodes[i].Ref;
            var first = Episodes[0].Ref;
            if (item.Kind != "episode" || item.Scope != first.Scope || item.LibraryId != first.LibraryId ||
                item.ConnectionRevision != first.ConnectionRevision ||
                item.Scope.Source == CinemaSource.UGreen && (item.EpisodeId is not > 0 || item.ItemId != first.ItemId) ||
                !_positions.TryAdd(item, i))
            {
                // A partial or mixed list must not prevent the explicitly selected edition playing.
                _positions.Clear();
                break;
            }
        }
    }

    [JsonIgnore] public ICinemaService Service { get; }
    public string? SeriesTitle { get; }
    public IReadOnlyList<CinemaCard> Episodes { get; }

    public CinemaCard? Find(CinemaItemRef item) => _positions.TryGetValue(item, out var index) ? Episodes[index] : null;

    public CinemaCard? Neighbor(CinemaItemRef current, int offset)
    {
        if (offset is not (1 or -1) || !_positions.TryGetValue(current, out var index)) return null;
        int next = index + offset;
        if (next < 0 || next >= Episodes.Count) return null;
        var from = Episodes[index];
        var target = Episodes[next];
        if (!target.CanPlay || target.Availability != "available") return null;
        if (from.SeasonNumber == target.SeasonNumber && from.EpisodeNumber is int a &&
            target.EpisodeNumber is int b && (long)b - a != offset) return null;
        return target;
    }
}

/// <summary>Source switches are fenced by the exact active version instance, even when revisiting the same episode.</summary>
public interface ICinemaEpisodeSession
{
    CinemaEpisodeSequence? EpisodeQueue { get; }
    CinemaVersion? ActiveVersion { get; }
    Task SwitchEpisodeAsync(CinemaVersion expected, CinemaItemRef target, bool automatic, CancellationToken cancellationToken);
}
