using System.Text.Json;
using Fileway.Core.Contracts;

namespace Fileway.Infrastructure.Services;

public sealed partial class FilewayClientServices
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
                Progress = version.Position?.TotalSeconds / version.Duration?.TotalSeconds,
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
            cards.Add(card with
            {
                Title = OptionalText(entry, "displayTitle") ?? card.Title, ContinueVersion = version,
                Position = position, Duration = duration, Progress = position?.TotalSeconds / duration?.TotalSeconds,
            });
        }
        return new(id, TextOf(row, "state"), new(cards, NextPage(scope, route, OptionalText(row, "nextCursor"), previous)));
    }

    private CinemaCard LocalCard(CinemaScope scope, JsonElement row)
    {
        var reference = Member(row, "ref");
        var item = new CinemaItemRef(scope, IdOf(reference, "libraryId"), IdOf(reference, "itemId"), TextOf(row, "structureKind"));
        var rating = Member(row, "primaryRating");
        var episodes = Member(row, "episodes");
        var availability = TextOf(row, "availability");
        return new(item, TextOf(row, "title"), IntegerOf(row, "year"), null,
            Artwork(scope, Member(row, "artwork"), item.LibraryId), Artwork(scope, Member(row, "backdrop"), item.LibraryId),
            DecimalOf(rating, "value"), SecondsOf(Member(row, "duration"), "seconds"),
            availability == "available" && CinemaFlag(Member(row, "canActions"), "play"), availability,
            IntegerOf(episodes, "available") ?? IntegerOf(episodes, "collected"));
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
        var plot = Member(Member(detail, "fields"), "plot");
        if (!CinemaFlag(plot, "explicitClear"))
        {
            var overview = RowsOf(plot, "values").FirstOrDefault();
            if (overview.ValueKind == JsonValueKind.String) card = card with { Overview = overview.GetString() };
        }
        var credits = RowsOf(detail, "credits").Select(c => new CinemaCredit(TextOf(c, "name"), OptionalText(c, "role"),
            Artwork(item.Scope, Member(c, "portrait"), item.LibraryId))).ToArray();
        var actions = Member(data, "canActions");
        var seasons = item.Kind == "series" ? await LocalSeasonsAsync(item, cancellationToken).ConfigureAwait(false) : [];
        card = seasons.Count == 0 ? WithCheckpoint(card) : await SeriesCheckpointAsync(card, seasons, cancellationToken).ConfigureAwait(false);
        return new(card, credits, seasons, CinemaFlag(actions, "downloadOriginal"), CinemaFlag(actions, "favorite"), CinemaFlag(actions, "editMetadata"));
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
        string route = $"{ItemPath(item)}/episodes?seasonId={RouteId(season.Id)}&limit=100&orderId={RouteId(season.OrderId ?? throw InvalidResponse())}";
        string? previous = PageValue(item.Scope, route, cursor);
        var data = await CinemaReadAsync(item.Scope, AppendCursor(route, previous), cancellationToken).ConfigureAwait(false);
        List<CinemaCard> cards = [];
        foreach (var episode in RowsOf(data, "items"))
        {
            var card = LocalCard(item.Scope, Member(episode, "card"));
            if (card.Ref.LibraryId != item.LibraryId || card.Ref.ItemId != IdOf(episode, "episodeId") || card.Ref.Kind != "episode" ||
                IdOf(episode, "seasonId") != season.Id || IdOf(episode, "orderId") != season.OrderId) throw CinemaChanged();
            cards.Add(WithCheckpoint(card with
            {
                SeasonNumber = IntegerOf(episode, "seasonNumber"), EpisodeNumber = IntegerOf(episode, "episodeNumber"),
                Overview = OptionalText(episode, "overview"), Progress = DecimalOf(episode, "progress"),
            }));
        }
        return new(cards, NextPage(item.Scope, route, OptionalText(data, "nextCursor"), previous));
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
