using System.Text.Json.Serialization;

namespace Fileway.Core.Contracts;

public enum CinemaSource { Fileway, UGreen }

/// <summary>Never transfer references across a sign-out, even for the same account.</summary>
public sealed record CinemaScope(AccountKey Account, Guid SessionId, CinemaSource Source);
public sealed record CinemaLibrary(CinemaScope Scope, string Id, string Name, string? Role = null, CinemaArtwork? Cover = null,
    long? ConnectionRevision = null);
public sealed record CinemaItemRef(CinemaScope Scope, string LibraryId, string ItemId, string Kind,
    long? EpisodeId = null, long? ConnectionRevision = null);
public sealed record CinemaArtwork(CinemaScope Scope, string Id)
{
    public override string ToString() => "CinemaArtwork (private reference)";
}

public sealed record CinemaCard(CinemaItemRef Ref, string Title, int? Year, string? Overview,
    CinemaArtwork? Poster, CinemaArtwork? Backdrop, double? Rating, TimeSpan? Duration,
    bool CanPlay, string Availability, int? EpisodeCount = null, CinemaVersion? ContinueVersion = null,
    TimeSpan? Position = null, double? Progress = null, int? SeasonNumber = null, int? EpisodeNumber = null)
{
    public string? OriginalTitle { get; init; }
    public string? GenreLabel { get; init; }
    // Presentation only; never use a localized display label as an episode identifier.
    public CinemaEpisodeCaption? ContinueCaption { get; init; }
    // Presentation provenance only; not a title heuristic or a persisted field.
    [JsonIgnore]
    public bool UsesEpisodeOrdinalTitle { get; init; }
    [JsonIgnore]
    public bool HasIndependentEpisodePlayback { get; init; }

    // Display provenance only: the optional observation distinguishes a
    // server's explicit unknown values from a card without such a read.
    [JsonIgnore]
    public (double? Progress, TimeSpan? Duration)? EpisodeDisplayObservation { get; init; }

    public CinemaCard WithoutCachedEpisodeResume()
    {
        if (ContinueVersion is null) return this;
        return this with
        {
            ContinueVersion = null, Position = null,
            Progress = EpisodeDisplayObservation?.Progress,
            Duration = EpisodeDisplayObservation?.Duration,
        };
    }
}

public sealed record CinemaEpisodeCaption(string SeriesTitle, int Number);
public sealed record CinemaHeroResume(CinemaVersion Version, int? EpisodeNumber = null, CinemaEpisodeSequence? Queue = null);

/// <summary>Optional, bounded read for the visible Fileway recommendation. Never resolves playback.</summary>
public interface ICinemaHeroService
{
    Task<string?> GetSynopsisAsync(CinemaItemRef item, CancellationToken cancellationToken);
    Task<CinemaHeroResume?> GetHeroResumeAsync(CinemaCard card, CancellationToken cancellationToken);
}

public sealed record CinemaPage<T>(IReadOnlyList<T> Items, string? NextCursor = null);
public sealed record CinemaRow(string Id, string State, CinemaPage<CinemaCard> Page);
public sealed record CinemaHome(CinemaScope Scope, string State, IReadOnlyList<CinemaLibrary> Libraries,
    IReadOnlyList<CinemaRow> Rows, bool CanSearch, bool CanManageLibraries);
public sealed record CinemaSeason(CinemaItemRef Series, string Id, int Number, string Label, string? OrderId = null);
public sealed record CinemaCredit(string Name, string? Role, CinemaArtwork? Portrait = null);
public sealed record CinemaDetail(CinemaCard Card, IReadOnlyList<CinemaCredit> Credits,
    IReadOnlyList<CinemaSeason> Seasons, bool CanDownload, bool CanFavorite, bool CanManage)
{
    public bool HasOfflineMetadata { get; init; }

    [JsonIgnore]
    public bool HasSeriesDetailCheckpointField { get; init; }
    [JsonIgnore]
    public CinemaSeason? SeriesDetailCheckpointSeason { get; init; }

    public CinemaCard? MatchSeriesDetailCheckpoint(CinemaSeason season, IReadOnlyList<CinemaCard> episodes)
    {
        if (!HasSeriesDetailCheckpointField || Card.Ref is not { Kind: "series", Scope.Source: CinemaSource.Fileway } ||
            SeriesDetailCheckpointSeason != season || season.Series != Card.Ref ||
            Card.ContinueVersion is not { Availability: "available", Position.Ticks: > 0 } version ||
            version.Item is not { Kind: "episode" } || version.Item.Scope != Card.Ref.Scope || version.Item.LibraryId != Card.Ref.LibraryId ||
            version.Item.ConnectionRevision != Card.Ref.ConnectionRevision)
            return null;
        CinemaCard? match = null;
        foreach (var episode in episodes)
        {
            if (episode.Ref != version.Item) continue;
            if (match is not null || !episode.CanPlay || episode.Availability != "available" ||
                episode.SeasonNumber != season.Number || episode.EpisodeNumber is not (> 0 and int number) ||
                number != Card.EpisodeNumber || !episode.HasIndependentEpisodePlayback)
                return null;
            match = episode;
        }
        return match;
    }
}

/// <summary>Keep the returned instance. The service retains the exact edition and file binding.</summary>
public sealed record CinemaVersion(CinemaItemRef Item, string Id, string DisplayName, string? SourceLabel,
    string? Resolution, long? Size, TimeSpan? Duration, bool IsDefault, TimeSpan? Position = null,
    string Availability = "available", string? EditionName = null);

public interface ICinemaPlayback : IAsyncDisposable
{
    CinemaVersion Version { get; }
    [JsonIgnore] Uri StreamUri { get; }
    TimeSpan? ResumePosition { get; }
    bool CanWriteProgress { get; }
    DateTimeOffset ExpiresAt { get; }
    DateTimeOffset? RenewAfter { get; }
    Task RenewAsync(CancellationToken cancellationToken);
    Task<TimeSpan> ReportAsync(TimeSpan position, TimeSpan? duration, bool ended, CancellationToken cancellationToken);
}

public sealed record CinemaPlaybackInput(ICinemaPlayback Playback, [property: JsonIgnore] CinemaEpisodeSequence? Queue = null) : PlaybackInput
{
    public override string ToString() => "CinemaPlaybackInput (private stream)";
}

public interface ICinemaService
{
    Task<CinemaHome> GetHomeAsync(CinemaScope scope, CancellationToken cancellationToken);
    Task<CinemaPage<CinemaCard>> GetRowAsync(CinemaScope scope, string rowId, string? cursor, CancellationToken cancellationToken);
    Task<CinemaPage<CinemaCard>> BrowseAsync(CinemaLibrary library, string? cursor, CancellationToken cancellationToken);
    Task<CinemaPage<CinemaCard>> SearchAsync(CinemaScope scope, string query, string? cursor, CancellationToken cancellationToken);
    Task<CinemaDetail> GetDetailAsync(CinemaItemRef item, CancellationToken cancellationToken);
    Task<CinemaPage<CinemaCard>> GetEpisodesAsync(CinemaSeason season, string? cursor, CancellationToken cancellationToken);
    Task<CinemaPage<CinemaVersion>> GetVersionsAsync(CinemaItemRef item, string? cursor, CancellationToken cancellationToken);
    Task<Stream> OpenArtworkAsync(CinemaArtwork artwork, CancellationToken cancellationToken);
    Task<ICinemaPlayback> OpenPlaybackAsync(CinemaVersion version, bool fromStart, CancellationToken cancellationToken);
}
