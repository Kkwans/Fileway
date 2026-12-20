using System.Text.Json;
using Fileway.Core.Contracts;

namespace Fileway.Infrastructure.Services;

public sealed partial class FilewayClientServices : ICinemaHeroService
{
    // The server publishes the exact version only in continuing. Keep that
    // object (including its private checkpoint) within the active session.
    private sealed class CinemaHistory
    {
        internal Dictionary<CinemaItemRef, CinemaVersion> Versions { get; } = [];
        internal string? Next { get; set; }
    }

    private void RememberContinue(CinemaScope scope, CinemaPage<CinemaCard>? page, string? cursor)
    {
        var history = _cinemaHistory.GetValue(CinemaState(scope), static _ => new());
        lock (_gate)
        {
            if (cursor is null) history.Versions.Clear();
            else if (cursor != history.Next) return;
            history.Next = page?.NextCursor;
            if (page is null) return;
            foreach (var card in page.Items)
                if (card.ContinueVersion is { Availability: "available" } version) history.Versions.TryAdd(card.Ref, version);
        }
    }

    private void ForgetCheckpoint(CinemaItemRef item)
    {
        lock (_gate)
        {
            if (_sessions.TryGetValue(item.Scope.Account, out var state) && state.Session.Id == item.Scope.SessionId &&
                _cinemaHistory.TryGetValue(state, out var history)) history.Versions.Remove(item);
        }
    }

    // A resumable position at the end can come from a seek, not playback completion.
    private static double? CheckpointFraction(TimeSpan? position, TimeSpan? duration) =>
        position is { Ticks: > 0 } watched && duration is { } total && watched < total
            ? watched.TotalSeconds / total.TotalSeconds : null;

    private CinemaCard WithCheckpoint(CinemaCard card, CinemaVersion? expected = null)
    {
        var state = CinemaState(card.Ref.Scope);
        lock (_gate)
        {
            if (!_cinemaHistory.TryGetValue(state, out var history) ||
                !history.Versions.TryGetValue(expected?.Item ?? card.Ref, out var version) ||
                expected is not null && !ReferenceEquals(expected, version) ||
                expected is null && !card.CanPlay) return card;
            return card with
            {
                ContinueVersion = version, Position = version.Position, Duration = version.Duration,
                Progress = CheckpointFraction(version.Position, version.Duration),
            };
        }
    }

    private async Task<CinemaCard> SeriesCheckpointAsync(CinemaCard series, List<CinemaSeason> seasons, CancellationToken token)
    {
        var state = CinemaState(series.Ref.Scope);
        CinemaVersion[] candidates;
        lock (_gate)
        {
            if (!_cinemaHistory.TryGetValue(state, out var history)) return series;
            candidates = history.Versions.Values.Where(x => x.Item.Kind == "episode" &&
                x.Item.LibraryId == series.Ref.LibraryId).ToArray();
        }
        foreach (var version in candidates)
        {
            JsonElement detail;
            try { detail = await CinemaReadAsync(series.Ref.Scope, ItemPath(version.Item), token).ConfigureAwait(false); }
            catch (FilewayException error) when (error.Error.Code is ErrorCode.SourceChanged or ErrorCode.PermissionDenied or ErrorCode.Conflict)
            {
                EnsureActive(state);
                continue;
            }
            catch (FilewayException error) when (error.Error.Code is ErrorCode.Timeout or ErrorCode.NetworkUnavailable)
            {
                EnsureActive(state);
                return series;
            }
            var episode = Member(detail, "item");
            if (Member(episode, "kind") is not { ValueKind: JsonValueKind.String } kind || !kind.ValueEquals("episode") ||
                IdOf(episode, "id") != version.Item.ItemId || IdOf(episode, "libraryId") != series.Ref.LibraryId ||
                Member(episode, "parentId") is not { ValueKind: JsonValueKind.String } parent ||
                seasons.Find(s => s.Id == parent.GetString()) is not { } season ||
                Member(detail, "card") is not { ValueKind: JsonValueKind.Object } data) continue;
            var card = LocalCard(series.Ref.Scope, data);
            if (card.Ref != version.Item || !card.CanPlay) continue;
            var matched = WithCheckpoint(series, version);
            return matched.ContinueVersion is null ? series : matched with { SeasonNumber = season.Number };
        }
        return series;
    }

    private CinemaRow LocalRow(CinemaScope scope, JsonElement row, string? previous = null)
    {
        string id = IdOf(row, "id");
        string route = CinemaRoot + "/home/rows/" + id;
        if (TextOf(row, "endpoint") != route) throw InvalidResponse();
        // Continue also carries a compatibility copy in items. Only continuing
        // contains the checked version and continuation revision.
        List<CinemaCard> cards = id == "continue" && Member(row, "continuing").ValueKind == JsonValueKind.Array
            ? [] : RowsOf(row, "items").Select(x => LocalCard(scope, x)).ToList();
        foreach (var entry in RowsOf(row, "continuing"))
        {
            var data = Member(entry, "card");
            var card = LocalCard(scope, data);
            if (id != "continue" || !CinemaFlag(Member(data, "canActions"), "resume")) continue;
            var position = MillisecondsOf(entry, "positionMs");
            var duration = MillisecondsOf(entry, "durationMs");
            if (position is null || position <= TimeSpan.Zero || position > duration) throw InvalidResponse();
            var version = LocalVersion(card.Ref, Member(entry, "variant"), IdOf(entry, "revision"), position, duration);
            var display = OptionalText(entry, "displayTitle") ?? card.Title;
            cards.Add(card with
            {
                Title = display, ContinueVersion = version, ContinueCaption = ContinueCaption(card, display),
                Position = position, Duration = duration, Progress = CheckpointFraction(position, duration),
            });
        }
        return new(id, TextOf(row, "state"), new(cards, NextPage(scope, route, OptionalText(row, "nextCursor"), previous)));
    }

    private static CinemaEpisodeCaption? ContinueCaption(CinemaCard card, string display)
    {
        // The continue API localizes its single display field as "series · 第 N 集 · title".
        // Only split this exact format, and retain the complete label on the card for UIA.
        // No identity, playback or navigation decision may depend on these strings.
        if (card.Ref.Kind != "episode" || display == card.Title) return null;
        string suffix = " 集 · " + card.Title.Trim();
        if (!display.EndsWith(suffix, StringComparison.Ordinal)) return null;
        var prefix = display[..^suffix.Length];
        const string delimiter = " · 第 ";
        int index = prefix.LastIndexOf(delimiter, StringComparison.Ordinal);
        if (index <= 0 || !int.TryParse(prefix.AsSpan(index + delimiter.Length), System.Globalization.NumberStyles.None,
            System.Globalization.CultureInfo.InvariantCulture, out int n) || n <= 0) return null;
        string series = prefix[..index].Trim();
        return series.Length > 0 ? new(series, n) : null;
    }

    private CinemaCard LocalCard(CinemaScope scope, JsonElement row)
    {
        var reference = Member(row, "ref");
        var item = new CinemaItemRef(scope, IdOf(reference, "libraryId"), IdOf(reference, "itemId"), TextOf(row, "structureKind"));
        RememberActions(item, row);
        var rating = Member(row, "primaryRating");
        var episodes = Member(row, "episodes");
        var availability = TextOf(row, "availability");
        return new(item, TextOf(row, "title"), IntegerOf(row, "year"), null,
            Artwork(scope, Member(row, "artwork"), item.LibraryId), Artwork(scope, Member(row, "backdrop"), item.LibraryId),
            DecimalOf(rating, "value"), SecondsOf(Member(row, "duration"), "seconds"),
            availability == "available" && CinemaFlag(Member(row, "canActions"), "play"), availability,
            IntegerOf(episodes, "available") ?? IntegerOf(episodes, "collected"))
        {
            OriginalTitle = Caption(Member(row, "originalTitle")),
            GenreLabel = GenreLabel(Member(row, "contentCategories")),
        };
    }

    private static string? Caption(JsonElement value)
    {
        if (value.ValueKind != JsonValueKind.String) return null;
        var text = value.GetString()?.Trim();
        return text is { Length: > 0 and <= 256 } && !text.Any(char.IsControl) ? text : null;
    }

    private static string? GenreLabel(JsonElement categories)
    {
        if (categories.ValueKind != JsonValueKind.Array) return null;
        var labels = categories.EnumerateArray().Select(Caption).OfType<string>()
            .Distinct(StringComparer.OrdinalIgnoreCase).Take(3);
        var text = string.Join(" / ", labels);
        return text.Length > 0 ? text : null;
    }

    private static string? Synopsis(JsonElement detail)
    {
        var plot = Member(Member(detail, "fields"), "plot");
        if (CinemaFlag(plot, "explicitClear")) return null;
        var value = RowsOf(plot, "values").FirstOrDefault();
        return value.ValueKind == JsonValueKind.String ? value.GetString() : null;
    }

    public async Task<string?> GetSynopsisAsync(CinemaItemRef item, CancellationToken cancellationToken)
    {
        // Unlike GetDetailAsync this never walks seasons, episodes, or metadata pages.
        if (item.Scope.Source != CinemaSource.Fileway) return null;
        var detail = await CinemaReadAsync(item.Scope, ItemPath(item), cancellationToken).ConfigureAwait(false);
        cancellationToken.ThrowIfCancellationRequested();
        if (OptionalText(detail, "pageState") == "partial") return null;
        var entity = Member(detail, "item");
        var card = Member(detail, "card");
        var reference = Member(card, "ref");
        if (IdOf(entity, "id") != item.ItemId || IdOf(entity, "libraryId") != item.LibraryId ||
            IdOf(reference, "itemId") != item.ItemId || IdOf(reference, "libraryId") != item.LibraryId ||
            TextOf(card, "structureKind") != item.Kind) throw CinemaChanged();
        return Synopsis(detail);
    }

    public async Task<CinemaHeroResume?> GetHeroResumeAsync(CinemaCard card, CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();
        var item = card.Ref;
        if (item.Scope.Source != CinemaSource.Fileway || card.Availability != "available") return null;
        if (item.Kind != "series")
            return card.CanPlay && WithCheckpoint(card with { ContinueVersion = null }).ContinueVersion is { } exact && exact.Item == item ? new(exact) : null;

        // No N+1 probe of episode details. Only try a small, single-season show with a
        // confirmed continuation in this library. At most two reads; otherwise open details.
        if (card.EpisodeCount is not (> 0 and <= 32)) return null;
        var state = CinemaState(item.Scope);
        CinemaVersion[] candidates;
        lock (_gate)
        {
            if (!_cinemaHistory.TryGetValue(state, out var history)) return null;
            candidates = history.Versions.Values.Where(v => v.Item.Kind == "episode" &&
                v.Item.Scope == item.Scope && v.Item.LibraryId == item.LibraryId).ToArray();
        }
        if (candidates.Length == 0) return null;
        var page = await CinemaReadAsync(item.Scope, ItemPath(item) + "/seasons?limit=2", cancellationToken).ConfigureAwait(false);
        if (OptionalText(page, "pageState") != "ready" || CinemaFlag(page, "hasMore") || OptionalText(page, "nextCursor") != null ||
            Member(page, "items") is not { ValueKind: JsonValueKind.Array } rows || rows.GetArrayLength() != 1) return null;
        var value = rows[0];
        string id = IdOf(value, "seasonId");
        var seasonCard = Member(value, "card");
        var reference = Member(seasonCard, "ref");
        if (IdOf(reference, "itemId") != id || IdOf(reference, "libraryId") != item.LibraryId ||
            TextOf(seasonCard, "structureKind") != "season" || IntegerOf(value, "number") is not int number) return null;
        var season = new CinemaSeason(item, id, number, TextOf(value, "label"), IdOf(value, "orderId"));
        var episodes = await LocalEpisodesAsync(season, null, hero: true, cancellationToken).ConfigureAwait(false);
        cancellationToken.ThrowIfCancellationRequested();
        if (episodes.NextCursor != null || episodes.Items.Count != card.EpisodeCount ||
            episodes.Items.Any(e => e.SeasonNumber != number)) return null;
        var queue = new CinemaEpisodeSequence(this, episodes.Items, card.Title);
        foreach (var candidate in candidates)
        {
            if (queue.Find(candidate.Item) is { CanPlay: true, EpisodeNumber: > 0 } episode &&
                ReferenceEquals(episode.ContinueVersion, candidate) &&
                ReferenceEquals(WithCheckpoint(card with { ContinueVersion = null }, candidate).ContinueVersion, candidate))
                return new(candidate, episode.EpisodeNumber, queue);
        }
        return null;
    }

    public async Task<CinemaDetail> GetDetailAsync(CinemaItemRef item, CancellationToken cancellationToken)
    {
        if (item.Scope.Source == CinemaSource.UGreen) return await GreenDetailAsync(item, cancellationToken).ConfigureAwait(false);
        string path = ItemPath(item);
        string? cursor = null;
        HashSet<string> visited = new(StringComparer.Ordinal);
        JsonElement detail;
        do
        {
            detail = await CinemaReadAsync(item.Scope, AppendCursor(path, cursor), cancellationToken).ConfigureAwait(false);
            if (OptionalText(detail, "pageState") != "partial") break;
            cursor = TextOf(detail, "nextCursor");
            if (cursor.Length > 4096 || !visited.Add(cursor) || visited.Count > 128) throw InvalidResponse();
        } while (true);

        var entity = Member(detail, "item");
        if (IdOf(entity, "id") != item.ItemId || IdOf(entity, "libraryId") != item.LibraryId) throw CinemaChanged();
        var data = Member(detail, "card");
        var card = LocalCard(item.Scope, data);
        if (card.Ref != item) throw CinemaChanged();
        card = card with { Overview = Synopsis(detail) };
        var credits = RowsOf(detail, "credits").Select(c => LocalCredit(item, c)).ToArray();
        var actions = Member(data, "canActions");
        var seasons = item.Kind == "series" ? await LocalSeasonsAsync(item, cancellationToken).ConfigureAwait(false) : [];
        cancellationToken.ThrowIfCancellationRequested();
        _ = CinemaState(item.Scope);
        var seriesCheckpoint = item.Kind == "series" ? Member(detail, "seriesContinue") : default;
        bool hasSeriesCheckpointField = seriesCheckpoint.ValueKind != JsonValueKind.Undefined;
        CinemaSeason? checkpointSeason = null;
        if (hasSeriesCheckpointField)
            (card, checkpointSeason) = WithSeriesDetailCheckpoint(card, data, seasons, seriesCheckpoint);
        else
            card = seasons.Count != 0 ? await SeriesCheckpointAsync(card, seasons, cancellationToken).ConfigureAwait(false) :
                item.Kind is "movie" or "video" ? WithMovieDetailCheckpoint(card, data, Member(detail, "continue")) : WithCheckpoint(card);
        cancellationToken.ThrowIfCancellationRequested();
        _ = CinemaState(item.Scope);
        return new(card, credits, seasons, CinemaFlag(actions, "downloadOriginal"), CinemaFlag(actions, "favorite"), CinemaFlag(actions, "editMetadata"))
        {
            // Partial metadata also includes restricted or unmatched records. Only
            // the explicit offline state means previously available data may return.
            HasOfflineMetadata = OptionalText(detail, "pageState") == "partial_metadata" &&
                OptionalText(data, "metadataState") == "offline",
            HasSeriesDetailCheckpointField = hasSeriesCheckpointField,
            SeriesDetailCheckpointSeason = checkpointSeason,
        };
    }

    private CinemaCard WithMovieDetailCheckpoint(CinemaCard card, JsonElement data, JsonElement checkpoint)
    {
        // Older servers (and some checked-but-unsupported cases on newer ones)
        // omit the field. Keep legacy behavior only when it was not supplied.
        if (checkpoint.ValueKind == JsonValueKind.Undefined) return WithCheckpoint(card);
        if (!card.CanPlay || card.Availability != "available" ||
            Member(data, "effectiveWatchState") is not { ValueKind: JsonValueKind.String } watch || !watch.ValueEquals("in_progress") ||
            checkpoint.ValueKind != JsonValueKind.Object ||
            Member(checkpoint, "revision") is not { ValueKind: JsonValueKind.String } opaque ||
            opaque.GetString() is not { Length: 43 } revision ||
            revision.Any(c => !char.IsAsciiLetterOrDigit(c) && c is not ('-' or '_')) ||
            MillisecondsOf(checkpoint, "positionMs") is not { Ticks: > 0 } position)
            return card;

        var duration = MillisecondsOf(checkpoint, "durationMs");
        if (Member(checkpoint, "durationMs").ValueKind != JsonValueKind.Null &&
            (duration is not { Ticks: > 0 } || position > duration)) return card;

        var variant = Member(checkpoint, "variant");
        if (Member(variant, "weakIdentity").ValueKind != JsonValueKind.False ||
            Member(variant, "itemId") is not { ValueKind: JsonValueKind.String } identity ||
            !identity.ValueEquals(card.Ref.ItemId) ||
            Member(variant, "availability") is not { ValueKind: JsonValueKind.String } availability ||
            !availability.ValueEquals("available") || Number(variant, "mappingRevision") is not > 0)
            return card;

        try
        {
            // Bind this response to the already-checked item's scope. Do not
            // publish it into the separately paged home history cache.
            if (TextOf(variant, "displayName") != card.Title) return card;
            var version = new CinemaVersion(card.Ref, IdOf(variant, "variantId"), card.Title,
                null, null, null, duration, false, position);
            _cinemaVersions.Add(version, new LocalBinding(IdOf(variant, "editionId"), IdOf(variant, "bindingId"),
                IdOf(variant, "sourceFileId"), Positive(variant, "fileRevision"), Positive(variant, "identityEpoch"), false, revision));
            return card with
            {
                ContinueVersion = version, Position = position, Duration = duration,
                Progress = CheckpointFraction(position, duration),
            };
        }
        catch (FilewayException error) when (error.Error.Code == ErrorCode.ProtocolMismatch)
        {
            // A malformed optional hint cannot prevent normal playback and
            // cannot authorize another version from the old rail cache.
            return card;
        }
    }

    private (CinemaCard Card, CinemaSeason? Season) WithSeriesDetailCheckpoint(CinemaCard card, JsonElement data,
        List<CinemaSeason> seasons, JsonElement checkpoint)
    {
        if (card.Availability != "available" || OptionalText(data, "effectiveWatchState") != "in_progress" ||
            checkpoint.ValueKind != JsonValueKind.Object || OptionalText(checkpoint, "seriesId") != card.Ref.ItemId ||
            OptionalText(checkpoint, "revision") is not { Length: 43 } revision ||
            revision.Any(c => !char.IsAsciiLetterOrDigit(c) && c is not ('-' or '_')) ||
            IntegerOf(checkpoint, "seasonNumber") is not (>= 0 and <= 999 and int seasonNumber) ||
            IntegerOf(checkpoint, "episodeNumber") is not (>= 1 and <= 9999 and int episodeNumber) ||
            Number(checkpoint, "orderRevision") is not (> 0 and long orderRevision) ||
            Number(checkpoint, "seriesStructureRevision") is not (> 0 and long structureRevision) ||
            MillisecondsOf(checkpoint, "positionMs") is not { Ticks: > 0 } position ||
            MillisecondsOf(checkpoint, "durationMs") is not { Ticks: > 0 } duration || position >= duration)
            return (card, null);

        var track = Member(checkpoint, "variant");
        if (track.ValueKind != JsonValueKind.Object || Member(track, "weakIdentity").ValueKind != JsonValueKind.False ||
            OptionalText(track, "availability") != "available" || Number(track, "mappingRevision") is not > 0)
            return (card, null);

        try
        {
            var seriesId = IdOf(checkpoint, "seriesId");
            var seasonId = IdOf(checkpoint, "seasonId");
            var episodeId = IdOf(checkpoint, "episodeId");
            var orderId = IdOf(checkpoint, "orderId");
            if (new[] { seriesId, seasonId, episodeId, orderId }.Any(id => id.Length > 128) ||
                IdOf(track, "itemId") != episodeId || Caption(Member(track, "displayName")) is not { } display)
                return (card, null);
            var matches = seasons.Where(s => s.Id == seasonId).Take(2).ToArray();
            if (matches is not [var season] || season.Series != card.Ref || season.Number != seasonNumber || season.OrderId != orderId)
                return (card, null);
            var ep = card.Ref with { ItemId = episodeId, Kind = "episode" };
            var version = new CinemaVersion(ep, IdOf(track, "variantId"), display, null, null, null, duration, false, position);
            var order = new SeriesOrderBinding(seriesId, seasonId, episodeId, orderId, orderRevision, structureRevision, seasonNumber, episodeNumber);
            _cinemaVersions.Add(version, new LocalBinding(IdOf(track, "editionId"), IdOf(track, "bindingId"),
                IdOf(track, "sourceFileId"), Positive(track, "fileRevision"), Positive(track, "identityEpoch"), false, revision, order));
            return (card with
            {
                ContinueVersion = version, Position = position, Duration = duration, Progress = CheckpointFraction(position, duration),
                SeasonNumber = seasonNumber, EpisodeNumber = episodeNumber,
            }, season);
        }
        catch (FilewayException error) when (error.Error.Code == ErrorCode.ProtocolMismatch)
        {
            return (card, null);
        }
    }

    private async Task<List<CinemaSeason>> LocalSeasonsAsync(CinemaItemRef item, CancellationToken token)
    {
        string path = ItemPath(item) + "/seasons?limit=100";
        List<CinemaSeason> seasons = [];
        string? cursor = null;
        HashSet<string> visited = new(StringComparer.Ordinal);
        do
        {
            var page = await CinemaReadAsync(item.Scope, AppendCursor(path, cursor), token).ConfigureAwait(false);
            foreach (var value in RowsOf(page, "items"))
            {
                string id = IdOf(value, "seasonId");
                var reference = Member(Member(value, "card"), "ref");
                if (IdOf(reference, "itemId") != id || IdOf(reference, "libraryId") != item.LibraryId) throw CinemaChanged();
                seasons.Add(new(item, id, IntegerOf(value, "number") ?? throw InvalidResponse(), TextOf(value, "label"), IdOf(value, "orderId")));
            }
            cursor = OptionalText(page, "nextCursor");
            if (cursor is not null && (cursor.Length > 4096 || !visited.Add(cursor) || visited.Count > 128)) throw InvalidResponse();
        } while (cursor is not null);
        return seasons;
    }

    public async Task<CinemaPage<CinemaCard>> GetEpisodesAsync(CinemaSeason season, string? cursor, CancellationToken cancellationToken)
    {
        var item = season.Series;
        if (item.Scope.Source == CinemaSource.UGreen)
            return await GreenEpisodesAsync(season, cursor, cancellationToken).ConfigureAwait(false);
        return await LocalEpisodesAsync(season, cursor, hero: false, cancellationToken).ConfigureAwait(false);
    }

    private async Task<CinemaPage<CinemaCard>> LocalEpisodesAsync(CinemaSeason season, string? cursor,
        bool hero, CancellationToken cancellationToken)
    {
        var item = season.Series;
        int limit = hero ? 32 : 100;
        string route = $"{ItemPath(item)}/episodes?seasonId={RouteId(season.Id)}&limit={limit}&orderId={RouteId(season.OrderId ?? throw InvalidResponse())}";
        string? previous = PageValue(item.Scope, route, cursor);
        var data = await CinemaReadAsync(item.Scope, AppendCursor(route, previous), cancellationToken).ConfigureAwait(false);
        if (hero && (OptionalText(data, "pageState") != "ready" || CinemaFlag(data, "hasMore") ||
            OptionalText(data, "nextCursor") is not null)) return new([]);
        List<CinemaCard> cards = [];
        foreach (var episode in RowsOf(data, "items"))
        {
            var card = LocalCard(item.Scope, Member(episode, "card"));
            if (card.Ref.LibraryId != item.LibraryId || card.Ref.ItemId != IdOf(episode, "episodeId") || card.Ref.Kind != "episode" ||
                IdOf(episode, "seasonId") != season.Id || IdOf(episode, "orderId") != season.OrderId) throw CinemaChanged();
            var progress = DecimalOf(episode, "progress");
            cards.Add(WithCheckpoint(card with
            {
                SeasonNumber = IntegerOf(episode, "seasonNumber"), EpisodeNumber = IntegerOf(episode, "episodeNumber"),
                Overview = OptionalText(episode, "overview"), Progress = progress,
                HasIndependentEpisodePlayback = HasIndependentEpisodeProjection(episode, card.Ref.ItemId),
                EpisodeDisplayObservation = (progress, card.Duration),
            }));
        }
        return new(cards, NextPage(item.Scope, route, OptionalText(data, "nextCursor"), previous));
    }

    private static bool HasIndependentEpisodeProjection(JsonElement row, string episodeId)
    {
        var playback = Member(row, "playback");
        return playback.ValueKind == JsonValueKind.Object && OptionalText(playback, "playMode") == "single" && CinemaFlag(playback, "independentStart") &&
            OptionalText(playback, "coverageState") == "ready" &&
            Member(playback, "coveredEpisodeIds") is { ValueKind: JsonValueKind.Array } coverage &&
            coverage.GetArrayLength() == 1 && coverage[0] is { ValueKind: JsonValueKind.String } covered && covered.ValueEquals(episodeId);
    }

    public async Task<CinemaPage<CinemaVersion>> GetVersionsAsync(CinemaItemRef item, string? cursor, CancellationToken cancellationToken)
    {
        if (item.Scope.Source == CinemaSource.UGreen) return await GreenVersionsAsync(item, cursor, cancellationToken).ConfigureAwait(false);
        string route = ItemPath(item) + "/variants?limit=100&includeUnavailable=true";
        string? previous = PageValue(item.Scope, route, cursor);
        var page = await CinemaReadAsync(item.Scope, AppendCursor(route, previous), cancellationToken).ConfigureAwait(false);
        var versions = RowsOf(page, "items").Select(x => LocalVersion(item, x)).ToArray();
        return new(versions, NextPage(item.Scope, route, OptionalText(page, "nextCursor"), previous));
    }

    private CinemaVersion LocalVersion(CinemaItemRef item, JsonElement value, string? checkpoint = null, TimeSpan? position = null, TimeSpan? duration = null)
    {
        if (IdOf(value, "itemId") != item.ItemId) throw CinemaChanged();
        bool weak = Member(value, "weakIdentity").ValueKind != JsonValueKind.False;
        if (checkpoint is not null && (weak || checkpoint.Length != 43)) throw InvalidResponse();
        var version = new CinemaVersion(item, IdOf(value, "variantId"), TextOf(value, "displayName"), OptionalText(value, "sourceLabel"),
            OptionalText(value, "resolution"), Number(value, "size"), duration ?? SecondsOf(value, "durationSeconds"), CinemaFlag(value, "isDefault"),
            position, OptionalText(value, "availability") ?? "available", OptionalText(value, "editionName"));
        _cinemaVersions.Add(version, new LocalBinding(IdOf(value, "editionId"), IdOf(value, "bindingId"), IdOf(value, "sourceFileId"),
            Positive(value, "fileRevision"), Positive(value, "identityEpoch"), weak, checkpoint));
        return version;
    }
}
