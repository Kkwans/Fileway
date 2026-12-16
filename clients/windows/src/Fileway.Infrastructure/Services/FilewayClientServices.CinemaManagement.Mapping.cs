using System.Runtime.CompilerServices;
using System.Text.Json;
using Fileway.Core.Contracts;

namespace Fileway.Infrastructure.Services;

public sealed partial class FilewayClientServices
{
    private sealed record MappingEvidence(string PreviewId, long ItemRevision, long StructureRevision);
    private readonly ConditionalWeakTable<CinemaSeriesPreview, MappingEvidence> _mappingPreviews = new();

    private async Task<JsonElement> ReadMappingIdentityAsync(CinemaItemRef item, CancellationToken token)
    {
        var identity = await CinemaReadAsync(item.Scope, ItemPath(item) + "/identification", token).ConfigureAwait(false);
        var reference = Member(identity, "ref");
        if (IdOf(reference, "libraryId") != item.LibraryId || IdOf(reference, "itemId") != item.ItemId)
            throw CinemaChanged();
        return identity;
    }

    public async Task<CinemaSeriesPreview> PreviewSeriesAsync(CinemaItemRef item, string series, int season, int episode,
        CancellationToken cancellationToken)
    {
        series = series.Trim();
        if (item.Scope.Source != CinemaSource.Fileway || item.Kind != "video" || season is < 0 or > 999 ||
            episode is < 0 or > 9999 || series.Length == 0 || series.Any(char.IsControl) || StrictUtf8.GetByteCount(series) > 4096)
            throw Safe(ErrorCode.InvalidRequest, "请选择独立视频并填写有效的剧名、季号和集号。");
        await ReadOwnedLibraryAsync(item.Scope, item.LibraryId, cancellationToken).ConfigureAwait(false);
        var detail = await GetDetailAsync(item, cancellationToken).ConfigureAwait(false);
        if (!detail.CanManage || detail.Card.Ref != item) throw Safe(ErrorCode.PermissionDenied, "当前条目不允许更改元数据。");
        var identity = await ReadMappingIdentityAsync(item, cancellationToken).ConfigureAwait(false);
        if (TextOf(identity, "structureKind") != "video") throw CinemaChanged();
        long itemRevision = Positive(identity, "itemRevision"), structureRevision = Positive(identity, "structureRevision");
        var body = new
        {
            operationId = Guid.NewGuid().ToString("N"), action = "assign_series", itemRevision, structureRevision,
            newSeriesTitle = series, seasonNumber = season, episodeNumbers = new[] { episode },
        };
        string path = ItemPath(item) + "/mapping-previews";
        return await ManagementPostAsync(item.Scope, path, path, body, 200, row =>
        {
            var mapping = Member(row, "mapping");
            if (IdOf(mapping, "libraryId") != item.LibraryId || IdOf(mapping, "itemId") != item.ItemId ||
                Positive(mapping, "itemRevision") != itemRevision || Positive(mapping, "structureRevision") != structureRevision ||
                TextOf(mapping, "newSeriesTitle") != series || IntegerOf(mapping, "seasonNumber") != season ||
                Member(mapping, "episodeNumbers") is not { ValueKind: JsonValueKind.Array } numbers ||
                numbers.GetArrayLength() != 1 || numbers[0].GetInt32() != episode ||
                Member(mapping, "seriesId").ValueKind != JsonValueKind.Undefined || Member(mapping, "externalId").ValueKind != JsonValueKind.Undefined ||
                TextOf(row, "playMode") != "single" || !CinemaFlag(row, "independentStart") ||
                TextOf(row, "userStateEffect") != "preserve_original_item_state_without_copying_to_other_episodes" ||
                Member(row, "preservedManualFields") is not { ValueKind: JsonValueKind.Array } fields || fields.GetArrayLength() > 100)
                throw InvalidResponse();
            var preserved = fields.EnumerateArray().Select(RequiredText).ToArray();
            if (preserved.Any(field => field.Length > 128 || field.Any(char.IsControl))) throw InvalidResponse();
            var result = new CinemaSeriesPreview(item, TextOf(identity, "title"), series, season, episode,
                string.Join("、", preserved), DateTimeOffset.FromUnixTimeMilliseconds(Positive(row, "expiresAt")));
            _mappingPreviews.Add(result, new(IdOf(row, "previewId"), itemRevision, structureRevision));
            return result;
        }, cancellationToken).ConfigureAwait(false);
    }

    public async Task<bool> ConfirmSeriesAsync(CinemaSeriesPreview preview, CancellationToken cancellationToken)
    {
        var item = preview.Item;
        if (!_mappingPreviews.TryGetValue(preview, out var evidence) || preview.Expires <= DateTimeOffset.UtcNow ||
            !_mappingPreviews.Remove(preview)) throw Safe(ErrorCode.SourceChanged, "预览已提交或过期，请核对当前条目。");
        await ReadOwnedLibraryAsync(item.Scope, item.LibraryId, cancellationToken).ConfigureAwait(false);
        string path = ItemPath(item) + "/mapping-commands";
        var body = new { operationId = Guid.NewGuid().ToString("N"), action = "assign_series", previewId = evidence.PreviewId };
        string revision = await ManagementPostAsync(item.Scope, path, path, body, 200, row =>
        {
            if (IdOf(row, "libraryId") != item.LibraryId || IdOf(row, "itemId") != item.ItemId ||
                Positive(row, "itemRevision") <= evidence.ItemRevision || Positive(row, "structureRevision") <= evidence.StructureRevision ||
                TextOf(row, "playMode") != "single" || !CinemaFlag(row, "independentStart") ||
                Member(row, "episodeIds") is not { ValueKind: JsonValueKind.Array } ids || ids.GetArrayLength() != 1)
                throw InvalidResponse();
            if (RouteId(RequiredText(ids[0])) != item.ItemId) throw InvalidResponse();
            _ = IdOf(row, "seriesId"); _ = IdOf(row, "seasonId");
            return IdOf(row, "mappingRevision");
        }, cancellationToken).ConfigureAwait(false);
        try
        {
            var observed = await ReadMappingIdentityAsync(item, cancellationToken).ConfigureAwait(false);
            return OptionalText(observed, "structureKind") == "episode" && OptionalText(observed, "undoMappingRevision") == revision &&
                Number(observed, "itemRevision") > evidence.ItemRevision && Number(observed, "structureRevision") > evidence.StructureRevision;
        }
        catch (Exception error) when (error is FilewayException or OperationCanceledException) { return false; }
    }
}
