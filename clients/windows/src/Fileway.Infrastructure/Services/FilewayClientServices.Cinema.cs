using System.Runtime.CompilerServices;
using System.Text.Json;
using Fileway.Core.Contracts;
using Fileway.Core.Integration;

namespace Fileway.Infrastructure.Services;

public sealed partial class FilewayClientServices : ICinemaService
{
    private const string CinemaRoot = "/api/media-library/v1";
    private const string GreenRoot = CinemaRoot + "/ugreen";
    private readonly ConditionalWeakTable<CinemaArtwork, string> _cinemaImages = new();
    private readonly ConditionalWeakTable<CinemaVersion, CinemaBinding> _cinemaVersions = new();
    private readonly ConditionalWeakTable<string, CinemaContinuation> _cinemaPages = new();
    private readonly ConditionalWeakTable<SessionState, CinemaHistory> _cinemaHistory = new();

    private sealed record CinemaContinuation(CinemaScope Scope, string Route, string Value, long? Revision);
    private abstract record CinemaBinding;
    private sealed record LocalBinding(string Edition, string Binding, string File, long Revision, long Epoch,
        bool Weak, string? Checkpoint, SeriesOrderBinding? SeriesOrder = null) : CinemaBinding;
    private sealed record SeriesOrderBinding(string seriesId, string seasonId, string episodeId, string orderId,
        long orderRevision, long seriesStructureRevision, int seasonNumber, int episodeNumber);
    private sealed record GreenBinding(long FileId, long Revision, string Version, bool ProgressWrite) : CinemaBinding;

    private SessionState CinemaState(CinemaScope scope)
    {
        var state = GetState(scope.Account);
        if (state.Session.Id != scope.SessionId || !Enum.IsDefined(scope.Source)) throw CinemaChanged();
        if (scope.Source == CinemaSource.UGreen && !state.Session.Permissions.Admin)
            throw Safe(ErrorCode.PermissionDenied, "当前账号无权访问绿联影视源。");
        return state;
    }

    private static FilewayException CinemaChanged() => Safe(ErrorCode.SourceChanged, "影视来源或观看会话已变化，请刷新后重新选择。");
    private static string RouteId(string value) => value.Length is > 0 and <= 256 &&
        value.All(c => char.IsAsciiLetterOrDigit(c) || c is '-' or '_') ? value : throw InvalidResponse();
    private static string IdOf(JsonElement row, string name) => RouteId(TextOf(row, name));
    private static string TextOf(JsonElement row, string name) => RequiredText(Member(row, name));
    private static JsonElement Member(JsonElement row, string key) =>
        row.ValueKind == JsonValueKind.Object && row.TryGetProperty(key, out var value) ? value : default;
    private static bool CinemaFlag(JsonElement row, string key) => Member(row, key).ValueKind == JsonValueKind.True;
    private static long? Number(JsonElement row, string key) =>
        Member(row, key) is { ValueKind: JsonValueKind.Number } value && value.TryGetInt64(out long n) ? n : null;
    private static int? IntegerOf(JsonElement row, string key) =>
        Number(row, key) is >= 0 and <= int.MaxValue and long n ? (int)n : null;
    private static long Positive(JsonElement row, string key) => Number(row, key) is > 0 and long n ? n : throw InvalidResponse();
    private static double? DecimalOf(JsonElement row, string key) =>
        Member(row, key) is { ValueKind: JsonValueKind.Number } value && value.TryGetDouble(out double n) && double.IsFinite(n) ? n : null;
    private static TimeSpan? SecondsOf(JsonElement row, string key) =>
        DecimalOf(row, key) is > 0 and <= 2592000 and double n ? TimeSpan.FromSeconds(n) : null;
    private static TimeSpan? MillisecondsOf(JsonElement row, string key) =>
        Number(row, key) is >= 0 and <= 2592000000 and long n ? TimeSpan.FromMilliseconds(n) : null;
    private static readonly JsonElement EmptyCinemaRows = JsonSerializer.SerializeToElement(Array.Empty<int>());
    private static JsonElement.ArrayEnumerator RowsOf(JsonElement row, string key) => Member(row, key) switch
    {
        { ValueKind: JsonValueKind.Array } array => array.EnumerateArray(),
        { ValueKind: JsonValueKind.Null or JsonValueKind.Undefined } => EmptyCinemaRows.EnumerateArray(),
        _ => throw InvalidResponse(),
    };

    private static string ItemPath(CinemaItemRef item) =>
        $"{(item.Scope.Source == CinemaSource.UGreen ? GreenRoot : CinemaRoot)}/libraries/{RouteId(item.LibraryId)}/items/{RouteId(item.ItemId)}";

    // Cursors are process-local handles. A search continuation cannot silently
    // be submitted for a different query, account, library or source.
    private string? NextPage(CinemaScope scope, string route, string? value, string? previous = null, long? revision = null)
    {
        if (value is null) return null;
        if (value.Length is 0 or > 4096 || value == previous) throw InvalidResponse();
        string key = Guid.NewGuid().ToString("N");
        _cinemaPages.Add(key, new(scope, route, value, revision));
        return key;
    }

    private string? PageValue(CinemaScope scope, string route, string? key)
    {
        if (key is null) return null;
        if (!_cinemaPages.TryGetValue(key, out var page) || page.Scope != scope || page.Route != route) throw CinemaChanged();
        return page.Value;
    }

    private static string AppendCursor(string route, string? value) => value is null ? route :
        route + (route.Contains('?') ? "&" : "?") + "cursor=" + Uri.EscapeDataString(value);

    private async Task<JsonElement> CinemaReadAsync(CinemaScope scope, string endpoint, CancellationToken token)
    {
        var state = CinemaState(scope);
        try
        {
            var response = await RequestAsync(state, endpoint, token).ConfigureAwait(false);
            RequireExactStatus(response, 200);
            using var doc = ParseBody(response);
            if (doc.RootElement.ValueKind != JsonValueKind.Object) throw InvalidResponse();
            _ = CinemaState(scope);
            return doc.RootElement.Clone();
        }
        catch (FilewayException error) when (error.Error.HttpStatus == 404)
        {
            if (endpoint == GreenRoot + "/libraries")
                throw Safe(ErrorCode.CapabilityMissing, "服务器未配置绿联影视源或不支持此来源。", 404);
            if (endpoint == CinemaRoot + "/home")
                throw Safe(ErrorCode.CapabilityMissing, "当前服务器不支持影视中心。", 404);
            throw CinemaChanged();
        }
    }

    public async Task<CinemaHome> GetHomeAsync(CinemaScope scope, CancellationToken cancellationToken)
    {
        if (scope.Source == CinemaSource.UGreen) return await GreenHomeAsync(scope, cancellationToken).ConfigureAwait(false);
        var home = await CinemaReadAsync(scope, CinemaRoot + "/home", cancellationToken).ConfigureAwait(false);
        var libraries = RowsOf(home, "libraries").Where(x => !CinemaFlag(x, "archived"))
            .Select(x => new CinemaLibrary(scope, IdOf(x, "id"), TextOf(x, "name"), OptionalText(x, "role"))).ToArray();
        List<CinemaRow> rows = [];
        if (Member(home, "hero") is { ValueKind: JsonValueKind.Object } hero) rows.Add(LocalRow(scope, hero));
        rows.AddRange(RowsOf(home, "rows").Select(x => LocalRow(scope, x)));
        RememberContinue(scope, rows.Find(x => x.Id == "continue")?.Page, null);
        RememberDiscovery(scope, home);
        return new(scope, TextOf(home, "state"), libraries, rows, CinemaFlag(Member(home, "capabilities"), "search"),
            CinemaFlag(Member(home, "canActions"), "createLibrary"));
    }

    public async Task<CinemaPage<CinemaCard>> GetRowAsync(CinemaScope scope, string rowId, string? cursor,
        CancellationToken cancellationToken)
    {
        if (scope.Source != CinemaSource.Fileway) throw Safe(ErrorCode.CapabilityMissing, Message(ErrorCode.CapabilityMissing));
        string route = CinemaRoot + "/home/rows/" + RouteId(rowId);
        string? previous = PageValue(scope, route, cursor);
        var row = await CinemaReadAsync(scope, AppendCursor(route, previous), cancellationToken).ConfigureAwait(false);
        if (IdOf(row, "id") != rowId) throw InvalidResponse();
        var page = LocalRow(scope, row, previous).Page;
        if (rowId == "continue") RememberContinue(scope, page, cursor);
        return page;
    }

    public Task<CinemaPage<CinemaCard>> BrowseAsync(CinemaLibrary library, string? cursor, CancellationToken cancellationToken)
        => CatalogAsync(library.Scope, RouteId(library.Id), null, cursor, library.ConnectionRevision, cancellationToken);

    public Task<CinemaPage<CinemaCard>> SearchAsync(CinemaScope scope, string query, string? cursor, CancellationToken cancellationToken)
    {
        query = query.Trim();
        if (query.Length is 0 or > 200) throw Safe(ErrorCode.InvalidRequest, "请输入有效的影视关键词。");
        return CatalogAsync(scope, null, Uri.EscapeDataString(query), cursor, null, cancellationToken);
    }

    private async Task<CinemaPage<CinemaCard>> CatalogAsync(CinemaScope scope, string? library, string? query,
        string? cursor, long? revision, CancellationToken token)
    {
        if (scope.Source == CinemaSource.UGreen)
            return await GreenCatalogAsync(scope, library, query, cursor, revision, token).ConfigureAwait(false);
        string route = CinemaRoot + "/catalog/items?limit=48&sort=id" + (library is null ? "&q=" + query : "&libraryId=" + library);
        string? previous = PageValue(scope, route, cursor);
        var data = await CinemaReadAsync(scope, AppendCursor(route, previous), token).ConfigureAwait(false);
        var cards = RowsOf(data, "items").Select(x => LocalCard(scope, x)).ToArray();
        if (library is not null && cards.Any(c => c.Ref.LibraryId != library)) throw InvalidResponse();
        return new(cards, NextPage(scope, route, OptionalText(data, "nextCursor"), previous));
    }

    private CinemaArtwork? Artwork(CinemaScope scope, JsonElement image, string? library = null)
    {
        if (image.ValueKind != JsonValueKind.Object) return null;
        bool green = scope.Source == CinemaSource.UGreen;
        string id = IdOf(image, green ? "id" : "assetId");
        string path = TextOf(image, green ? "url" : "endpoint");
        if (green)
        {
            if (path != GreenRoot + "/artwork/" + id) throw InvalidResponse();
        }
        else
        {
            // A series may use an authorized child item's poster in the same library.
            string[] parts = path.Split('/');
            if (parts.Length != 10 || path != $"{CinemaRoot}/libraries/{library}/items/{RouteId(parts[7])}/artwork/{id}")
                throw InvalidResponse();
        }
        var reference = new CinemaArtwork(scope, id);
        _cinemaImages.Add(reference, path);
        return reference;
    }

    private async Task<Uri> CinemaLeaseAsync(CinemaScope scope, string endpoint, CancellationToken token)
    {
        // The generic file lease requires Download. Catalog streams and artwork
        // authorize the viewer independently on the server via the Host asset operation.
        var result = await SessionRequestAsync(CinemaState(scope), new { endpoint }, false,
            HostCallSafety.ReadOnly, token, operation: "asset", authorizeSend: () => _ = CinemaState(scope)).ConfigureAwait(false);
        if (!Uri.TryCreate(RequiredText(result), UriKind.Absolute, out var uri) || uri.Scheme != Uri.UriSchemeHttp ||
            uri.Host != "127.0.0.1" || uri.Port <= 0 || uri.IsDefaultPort || uri.UserInfo.Length != 0 ||
            uri.Query.Length != 0 || uri.Fragment.Length != 0 || !uri.AbsolutePath.StartsWith("/stream/", StringComparison.Ordinal))
            throw InvalidResponse();
        _ = RouteId(uri.AbsolutePath[8..]);
        return uri;
    }

    private async Task RevokeCinemaLeaseAsync(Uri uri)
    {
        try { _ = await CallAsync("revoke", new { url = uri.AbsoluteUri }, null, CancellationToken.None).ConfigureAwait(false); }
        catch (FilewayException error) when (error.Error.Code is ErrorCode.HostExited or ErrorCode.SourceChanged) { }
    }

    public async Task<Stream> OpenArtworkAsync(CinemaArtwork artwork, CancellationToken cancellationToken)
    {
        if (!_cinemaImages.TryGetValue(artwork, out string? path)) throw CinemaChanged();
        var state = CinemaState(artwork.Scope);
        using var linked = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken, state.LifetimeToken);
        var address = await CinemaLeaseAsync(artwork.Scope, path, linked.Token).ConfigureAwait(false);
        try
        {
            using var response = await _images.GetAsync(address, HttpCompletionOption.ResponseHeadersRead, linked.Token).ConfigureAwait(false);
            if ((int)response.StatusCode is 404 or 410) throw CinemaChanged();
            CheckStatus((int)response.StatusCode);
            if (response.Content.Headers.ContentType?.MediaType is not ("image/jpeg" or "image/png" or "image/webp"))
                throw InvalidResponse();
            await response.Content.LoadIntoBufferAsync(10 * 1024 * 1024, linked.Token).ConfigureAwait(false);
            byte[] bytes = await response.Content.ReadAsByteArrayAsync(linked.Token).ConfigureAwait(false);
            await RefreshSessionAsync(state, linked.Token).ConfigureAwait(false);
            _ = CinemaState(artwork.Scope);
            return new MemoryStream(bytes, writable: false);
        }
        catch (OperationCanceledException) { throw SessionCanceled(state, cancellationToken); }
        catch (HttpRequestException) { throw Safe(ErrorCode.NetworkUnavailable, "无法载入影视图片。"); }
        finally { await RevokeCinemaLeaseAsync(address).ConfigureAwait(false); }
    }
}
