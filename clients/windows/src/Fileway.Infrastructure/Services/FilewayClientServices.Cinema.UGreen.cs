using System.Globalization;
using System.Text.Json;
using Fileway.Core.Contracts;

namespace Fileway.Infrastructure.Services;

public sealed partial class FilewayClientServices
{
    private static string GreenId(JsonElement row, string key) => Positive(row, key).ToString(CultureInfo.InvariantCulture);
    private static string GreenType(CinemaItemRef item) => item.Kind switch
    {
        "movie" => "?type=1",
        "series" or "episode" => "?type=2",
        _ => throw Safe(ErrorCode.CapabilityMissing, "此绿联作品类型暂不支持播放。"),
    };

    private async Task<CinemaHome> GreenHomeAsync(CinemaScope scope, CancellationToken token)
    {
        var libraries = await CinemaReadAsync(scope, GreenRoot + "/libraries", token).ConfigureAwait(false);
        long? revision = Number(libraries, "revision");
        var visible = RowsOf(libraries, "items").Where(x => CinemaFlag(x, "could_view"))
            .Select(x => new CinemaLibrary(scope, GreenId(x, "media_lib_set_id"), TextOf(x, "media_name"), ConnectionRevision: revision)).ToList();
        if (visible.Count != 0)
        {
            try
            {
                var previews = await CinemaReadAsync(scope, GreenRoot + "/home", token).ConfigureAwait(false);
                if (Number(previews, "revision") != revision) throw CinemaChanged();
                foreach (var item in RowsOf(previews, "items"))
                {
                    string id = GreenId(item, "id");
                    int index = visible.FindIndex(x => x.Id == id);
                    if (index >= 0)
                        visible[index] = visible[index] with { Cover = Artwork(scope, RowsOf(item, "posters").FirstOrDefault()) };
                }
            }
            catch (FilewayException error) when (error.Error.Code is ErrorCode.NetworkUnavailable or ErrorCode.Timeout or ErrorCode.ProtocolMismatch)
            {
                _ = CinemaState(scope); // Optional cover previews cannot invalidate an authorized library list.
            }
        }
        return new(scope, visible.Count != 0 ? "ready" : RowsOf(libraries, "items").Any() ? "restricted" : "no_libraries",
            visible, [], visible.Count != 0, false);
    }

    private async Task<CinemaPage<CinemaCard>> GreenCatalogAsync(CinemaScope scope, string? library, string? query,
        string? cursor, long? revision, CancellationToken token)
    {
        string route = library is null ? GreenRoot + "/search?preserveLibraries=true&q=" + query + "&" : GreenRoot + "/libraries/" + library + "/items?";
        string page = PageValue(scope, route, cursor) ?? "1";
        var data = await CinemaReadAsync(scope, route + "page=" + page + "&limit=48", token).ConfigureAwait(false);
        long? current = Number(data, "revision");
        if (revision is not null && revision != current ||
            cursor is not null && (!_cinemaPages.TryGetValue(cursor, out var previous) || previous.Revision != current)) throw CinemaChanged();
        var rows = library is null ? RowsOf(data, "movies").Concat(RowsOf(data, "tv")) : RowsOf(data, "items");
        var cards = rows.Where(x => Number(x, "libraryId") > 0 && Number(x, "id") > 0 && Number(x, "type") is 1 or 2)
            .Select(x => GreenCard(scope, x, current)).ToArray();
        if (library is not null && cards.Any(c => c.Ref.LibraryId != library)) throw InvalidResponse();
        string? next = CinemaFlag(data, "hasMore") ?
            (int.Parse(page, CultureInfo.InvariantCulture) + 1).ToString(CultureInfo.InvariantCulture) : null;
        return new(cards, NextPage(scope, route, next, revision: current));
    }

    private CinemaCard GreenCard(CinemaScope scope, JsonElement row, long? revision)
    {
        string kind = Number(row, "type") switch { 1 => "movie", 2 => "series", _ => throw InvalidResponse() };
        var item = new CinemaItemRef(scope, GreenId(row, "libraryId"), GreenId(row, "id"), kind, ConnectionRevision: revision);
        return new(item, TextOf(row, "name"), IntegerOf(row, "year") is > 0 and int year ? year : null,
            OptionalText(row, "introduction"), Artwork(scope, Member(row, "poster")), Artwork(scope, Member(row, "backdrop")),
            DecimalOf(row, "score") is > 0 and double score ? score : null, SecondsOf(row, "duration"), false, "checking");
    }

    private async Task<JsonElement> GreenDataAsync(CinemaItemRef item, CancellationToken token)
    {
        var data = await CinemaReadAsync(item.Scope, ItemPath(item) + GreenType(item), token).ConfigureAwait(false);
        var video = Member(data, "video");
        if (GreenId(video, "id") != item.ItemId || GreenId(video, "libraryId") != item.LibraryId ||
            Number(video, "type") != (item.Kind == "movie" ? 1 : 2) ||
            item.ConnectionRevision is long revision && Number(data, "revision") != revision) throw CinemaChanged();
        if (CinemaFlag(data, "progressReadVerified") && Number(data, "progressFileId") is > 0 and long played &&
            RowsOf(data, "files").Count(file => Number(file, "id") == played) != 1) throw CinemaChanged();
        return data;
    }

    private async Task<CinemaDetail> GreenDetailAsync(CinemaItemRef item, CancellationToken token)
    {
        var data = await GreenDataAsync(item, token).ConfigureAwait(false);
        var card = GreenCard(item.Scope, Member(data, "video"), Number(data, "revision"));
        var files = RowsOf(data, "files").Where(f => Number(f, "id") > 0).ToArray();
        var credits = RowsOf(data, "actors").Select(x => new CinemaCredit(TextOf(x, "name"), OptionalText(x, "role"),
            Artwork(item.Scope, Member(x, "avatar")))).ToArray();
        var seasons = files.Where(x => Number(x, "episodeId") > 0).Select(x => IntegerOf(x, "season") ?? throw InvalidResponse())
            .Distinct().Order().Select(n => new CinemaSeason(card.Ref, n.ToString(CultureInfo.InvariantCulture), n,
                n == 0 ? "特别篇" : $"第 {n} 季")).ToArray();
        bool isEpisode = item.Kind == "episode";
        if (isEpisode)
        {
            if (item.EpisodeId is not > 0) throw CinemaChanged();
            files = files.Where(f => Number(f, "episodeId") == item.EpisodeId).ToArray();
            if (files.Length == 0) throw CinemaChanged();
            card = GreenEpisode(card, files[0], data);
        }
        else
        {
            card = card with { CanPlay = item.Kind == "movie" && files.Length != 0, Availability = files.Length == 0 ? "missing" : "available" };
        }
        var played = files.Where(f => Number(f, "id") == Number(data, "progressFileId")).ToArray();
        if (played.Length == 1 && GreenPosition(played[0], data) is TimeSpan position &&
            (item.Kind == "movie" || Number(played[0], "episodeId") > 0))
        {
            var target = item.Kind == "movie" ? card : GreenEpisode(card, played[0], data);
            var version = target.ContinueVersion ?? GreenVersion(target.Ref, played[0], data);
            card = card with
            {
                ContinueVersion = version, Position = position, Duration = version.Duration,
                Progress = position.TotalSeconds / version.Duration?.TotalSeconds,
                SeasonNumber = target.SeasonNumber, EpisodeNumber = target.EpisodeNumber,
            };
        }
        return new(card, credits, seasons, false, false, false);
    }

    private CinemaCard GreenEpisode(CinemaCard series, JsonElement file, JsonElement data)
    {
        long episode = Positive(file, "episodeId");
        int? number = IntegerOf(file, "episode");
        var episodeName = OptionalText(file, "episodeName");
        bool hasEpisodeName = episodeName is { Length: > 0 };
        string title = hasEpisodeName ? episodeName! : $"第 {number} 集";
        var duration = SecondsOf(file, "duration");
        var position = GreenPosition(file, data);
        var item = series.Ref with { Kind = "episode", EpisodeId = episode };
        return series with
        {
            Ref = item, Title = title, CanPlay = true,
            ContinueVersion = position is null ? null : GreenVersion(item, file, data),
            Availability = "available", SeasonNumber = IntegerOf(file, "season"), EpisodeNumber = number,
            UsesEpisodeOrdinalTitle = !hasEpisodeName && number is > 0,
            Duration = duration, Position = position, Progress = position?.TotalSeconds / duration?.TotalSeconds,
        };
    }

    private async Task<CinemaPage<CinemaCard>> GreenEpisodesAsync(CinemaSeason season, string? cursor, CancellationToken token)
    {
        if (cursor is not null || season.Series.Kind != "series" || season.Id != season.Number.ToString(CultureInfo.InvariantCulture))
            throw CinemaChanged();
        var data = await GreenDataAsync(season.Series, token).ConfigureAwait(false);
        var series = GreenCard(season.Series.Scope, Member(data, "video"), Number(data, "revision"));
        var episodes = RowsOf(data, "files").Where(f => IntegerOf(f, "season") == season.Number &&
            Number(f, "episodeId") > 0 && Number(f, "id") > 0).GroupBy(f => Positive(f, "episodeId"))
            .Select(group => GreenEpisode(series, group.OrderByDescending(f => GreenPosition(f, data).HasValue).First(), data))
            .OrderBy(c => c.EpisodeNumber).ToArray();
        return new(episodes);
    }

    private async Task<CinemaPage<CinemaVersion>> GreenVersionsAsync(CinemaItemRef item, string? cursor, CancellationToken token)
    {
        if (cursor is not null || item.Kind == "series" || item.Kind == "episode" && item.EpisodeId is not > 0) throw CinemaChanged();
        var data = await GreenDataAsync(item, token).ConfigureAwait(false);
        var versions = RowsOf(data, "files").Where(f => Number(f, "id") > 0 &&
            (item.Kind == "movie" || Number(f, "episodeId") == item.EpisodeId))
            .Select(file => GreenVersion(item, file, data)).ToArray();
        if (versions.DistinctBy(v => v.Id).Count() != versions.Length) throw CinemaChanged();
        return new(versions);
    }

    private static TimeSpan? GreenPosition(JsonElement file, JsonElement data)
    {
        if (!CinemaFlag(data, "progressReadVerified") || Positive(file, "id") != Number(data, "progressFileId") ||
            MillisecondsOf(data, "progressMs") is not TimeSpan position || position <= TimeSpan.Zero ||
            SecondsOf(file, "duration") is not TimeSpan duration || position >= duration) return null;
        return position;
    }

    private CinemaVersion GreenVersion(CinemaItemRef item, JsonElement file, JsonElement data)
    {
        string id = GreenId(file, "id");
        var version = new CinemaVersion(item, id, OptionalText(file, "name") is { Length: > 0 } name ? name : "版本 " + id,
            "绿联影视", OptionalText(file, "clarityShow"), Number(file, "size"), SecondsOf(file, "duration"), false,
            GreenPosition(file, data));
        long revision = Number(data, "revision") ?? 0;
        _cinemaVersions.Add(version, new GreenBinding(Positive(file, "id"), revision,
            revision > 0 ? IdOf(file, "version") : "", CinemaFlag(data, "progressWrite") && CinemaFlag(data, "progressReadVerified")));
        return version;
    }
}
