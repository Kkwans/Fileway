using System.Runtime.CompilerServices;
using System.Text;
using System.Text.Json;
using Fileway.Core.Contracts;
using Fileway.Core.Integration;

namespace Fileway.Infrastructure.Services;

public sealed partial class FilewayClientServices : ICinemaManagementService
{
    private readonly ConditionalWeakTable<RemoteResourceRef, SessionState> _sourceFolders = new();
    private readonly HashSet<(AccountKey Account, string Target)> _pendingManagement = [];

    private static string ManagementPath(string libraryId) => CinemaRoot + "/libraries/" + RouteId(libraryId);

    private async Task<SessionState> RequireManagementAsync(CinemaScope scope, CancellationToken token)
    {
        if (scope.Source != CinemaSource.Fileway) throw CinemaChanged();
        var state = CinemaState(scope);
        var home = await CinemaReadAsync(scope, CinemaRoot + "/home", token).ConfigureAwait(false);
        // This server flag also excludes device sessions. Administrator status is not a substitute.
        if (!CinemaFlag(Member(home, "canActions"), "createLibrary"))
            throw Safe(ErrorCode.PermissionDenied, "当前会话没有媒体库管理权限。");
        return state;
    }

    private static ManagedCinemaLibrary OwnedLibrary(CinemaScope scope, JsonElement row)
    {
        if (TextOf(row, "role") != "owner" || Member(row, "archived").ValueKind != JsonValueKind.False)
            throw Safe(ErrorCode.PermissionDenied, "仅库所有者可管理尚未归档的媒体库。");
        return new(scope, IdOf(row, "id"), TextOf(row, "name"), TextOf(row, "contentKind"), Positive(row, "revision"));
    }

    private async Task<ManagedCinemaLibrary> ReadOwnedLibraryAsync(CinemaScope scope, string id, CancellationToken token)
    {
        await RequireManagementAsync(scope, token).ConfigureAwait(false);
        var row = await CinemaReadAsync(scope, ManagementPath(id), token).ConfigureAwait(false);
        var current = OwnedLibrary(scope, row);
        if (current.Id != id) throw CinemaChanged();
        return current;
    }

    private async Task<List<JsonElement>> ReadManagementPagesAsync(CinemaScope scope, string endpoint, CancellationToken token)
    {
        List<JsonElement> entries = [];
        HashSet<string> cursors = new(StringComparer.Ordinal);
        string? cursor = null;
        do
        {
            var data = await CinemaReadAsync(scope, AppendCursor(endpoint + "?limit=100", cursor), token).ConfigureAwait(false);
            if (Member(data, "items") is not { ValueKind: JsonValueKind.Array } items || items.GetArrayLength() > 100)
                throw InvalidResponse();
            entries.AddRange(items.EnumerateArray());
            cursor = OptionalText(data, "nextCursor");
            if (cursor is not null && (cursor.Length is 0 or > 128 || !cursors.Add(cursor) || cursors.Count > 100))
                throw InvalidResponse();
        } while (cursor is not null);
        return entries;
    }

    public async Task<IReadOnlyList<ManagedCinemaLibrary>> ListManagedLibrariesAsync(CinemaScope scope, CancellationToken cancellationToken)
    {
        await RequireManagementAsync(scope, cancellationToken).ConfigureAwait(false);
        var entries = await ReadManagementPagesAsync(scope, CinemaRoot + "/libraries", cancellationToken).ConfigureAwait(false);
        return entries.Where(row => TextOf(row, "role") == "owner" && !CinemaFlag(row, "archived"))
            .Select(row => OwnedLibrary(scope, row)).ToArray();
    }

    private static CinemaSourceBinding ReadBinding(JsonElement row, string libraryId)
    {
        if (IdOf(row, "libraryId") != libraryId) throw CinemaChanged();
        string access = TextOf(row, "access");
        _ = IdOf(row, "sourceId");
        _ = Positive(row, "authorizationRevision");
        _ = Positive(row, "libraryRevision");
        string? root = null;
        if (access is "available" or "offline")
        {
            _ = FileOperationWireIdentity(TextOf(row, "wireRoot"), allowRoot: true);
            root = TextOf(row, "displayRoot");
        }
        return new(IdOf(row, "id"), libraryId, root, access, Positive(row, "revision"));
    }

    private static CinemaScanRecord ReadScan(JsonElement row, string libraryId)
    {
        if (IdOf(row, "libraryId") != libraryId || Number(row, "processed") is not long processed || processed < 0)
            throw InvalidResponse();
        _ = Positive(row, "generation");
        string? code = OptionalText(row, "errorCode");
        if (code is not null && (code.Length > 80 || code.Any(c => !char.IsAsciiLetterOrDigit(c) && c != '_')))
            throw InvalidResponse();
        return new(IdOf(row, "id"), OptionalText(row, "bindingId") ?? "", OptionalText(row, "sourceLabel"),
            TextOf(row, "status"), TextOf(row, "phase"), processed, code,
            DateTimeOffset.FromUnixTimeMilliseconds(Positive(row, "updatedAt")));
    }

    public async Task<CinemaLibraryStatus> GetLibraryStatusAsync(ManagedCinemaLibrary library, CancellationToken cancellationToken)
    {
        var scope = library.Scope;
        var owner = await ReadOwnedLibraryAsync(scope, library.Id, cancellationToken).ConfigureAwait(false);
        var path = ManagementPath(owner.Id);
        var sources = await ReadManagementPagesAsync(scope, path + "/sources", cancellationToken).ConfigureAwait(false);
        var scans = await CinemaReadAsync(scope, path + "/scans?limit=20", cancellationToken).ConfigureAwait(false);
        if (Member(scans, "items").ValueKind != JsonValueKind.Array) throw InvalidResponse();
        var support = await CinemaReadAsync(scope, CinemaRoot + "/scan-support", cancellationToken).ConfigureAwait(false);
        return new(owner, sources.Select(row => ReadBinding(row, owner.Id)).ToArray(),
            RowsOf(scans, "items").Select(row => ReadScan(row, owner.Id)).ToArray(),
            !string.IsNullOrEmpty(OptionalText(scans, "nextCursor")),
            CinemaFlag(support, "available") ? Positive(support, "localRulesRevision") : null);
    }

    public async Task<DirectoryPage> ListSourceDirectoriesAsync(CinemaScope scope, RemoteResourceRef? directory, CancellationToken cancellationToken)
    {
        var state = await RequireManagementAsync(scope, cancellationToken).ConfigureAwait(false);
        if (directory is null) directory = await GetRootAsync(state.Session, cancellationToken).ConfigureAwait(false);
        else RequireSelectedFolder(directory, state);
        var page = await ListAsync(directory, new DirectoryQuery(), cancellationToken).ConfigureAwait(false);
        var folders = page.Items.Where(item => item.IsDirectory).ToArray();
        var parentIdentity = FileOperationWireIdentity(page.Directory.WirePath, true);
        foreach (var child in folders)
        {
            string wire = child.Resource.WirePath;
            _ = FileOperationWireIdentity(wire, false);
            int cut = wire.LastIndexOf('/');
            if (child.Resource.Account != scope.Account ||
                FileOperationWireIdentity(cut == 0 ? "/" : wire[..cut], true) != parentIdentity)
                throw InvalidResponse();
        }
        EnsureActive(state);
        _sourceFolders.AddOrUpdate(page.Directory, state);
        foreach (var item in folders) _sourceFolders.AddOrUpdate(item.Resource, state);
        return page with { Items = folders };
    }

    private void RequireSelectedFolder(RemoteResourceRef directory, SessionState state)
    {
        if (directory.Account != state.Session.Account || directory.SourceVersion is not null ||
            !_sourceFolders.TryGetValue(directory, out var owner) || !ReferenceEquals(owner, state))
            throw Safe(ErrorCode.InvalidRequest, "请从当前账号的目录列表重新选择来源。");
    }

    public async Task<ManagedCinemaLibrary> CreateLibraryAsync(CinemaScope scope, string name, string kind, CancellationToken cancellationToken)
    {
        name = name.Trim();
        if (name.Length == 0 || name.EnumerateRunes().Count() > 200 || name.Any(char.IsControl) ||
            kind is not ("mixed" or "movie" or "series")) throw Safe(ErrorCode.InvalidRequest, "请检查媒体库名称和类型。");
        await RequireManagementAsync(scope, cancellationToken).ConfigureAwait(false);
        return await ManagementPostAsync(scope, CinemaRoot + "/libraries", "create:" + name,
            new { operationId = Guid.NewGuid().ToString("N"), name, contentKind = kind }, 201, row =>
            {
                var result = OwnedLibrary(scope, row);
                if (result.Name != name || result.Kind != kind) throw InvalidResponse();
                return result;
            }, cancellationToken).ConfigureAwait(false);
    }

    public async Task<CinemaSourceBinding> BindDirectoryAsync(ManagedCinemaLibrary library, RemoteResourceRef directory,
        CancellationToken cancellationToken)
    {
        var state = CinemaState(library.Scope);
        RequireSelectedFolder(directory, state);
        var current = await ReadOwnedLibraryAsync(library.Scope, library.Id, cancellationToken).ConfigureAwait(false);
        if (current != library) throw CinemaChanged();
        var file = await GetAsync(directory, cancellationToken).ConfigureAwait(false);
        var identity = FileOperationWireIdentity(directory.WirePath, allowRoot: true);
        if (!file.IsDirectory || file.Resource.Account != directory.Account ||
            FileOperationWireIdentity(file.Resource.WirePath, allowRoot: true) != identity) throw CinemaChanged();
        string path = ManagementPath(library.Id) + "/sources/local";
        return await ManagementPostAsync(library.Scope, path, path + ":" + identity,
            new { operationId = Guid.NewGuid().ToString("N"), expectedRevision = library.Revision, wireRoot = directory.WirePath },
            201, row =>
            {
                var source = ReadBinding(row, library.Id);
                if (source.Access != "available" || FileOperationWireIdentity(TextOf(row, "wireRoot"), true) != identity ||
                    Positive(row, "libraryRevision") <= library.Revision) throw InvalidResponse();
                return source;
            }, cancellationToken).ConfigureAwait(false);
    }

    public async Task<CinemaScanRecord> StartIncrementalScanAsync(CinemaLibraryStatus status, CinemaSourceBinding binding,
        CancellationToken cancellationToken)
    {
        var library = status.Library;
        if (binding.LibraryId != library.Id || binding.Access != "available" || status.ScanRulesRevision is not long rules ||
            !status.Bindings.Contains(binding)) throw CinemaChanged();
        var current = await GetLibraryStatusAsync(library, cancellationToken).ConfigureAwait(false);
        if (current.Library != library || current.ScanRulesRevision != rules || !current.Bindings.Contains(binding))
            throw CinemaChanged();
        if (current.Scans.Any(scan => scan.BindingId == binding.Id && scan.Status is "queued" or "running"))
            throw Safe(ErrorCode.Busy, "此目录已有扫描任务，请刷新查看进度。");
        var path = ManagementPath(library.Id) + "/scans";
        return await ManagementPostAsync(library.Scope, path, path + ":" + binding.Id, new
        {
            operationId = Guid.NewGuid().ToString("N"), bindingId = binding.Id, expectedRevision = binding.Revision,
            rulesRevision = rules, mode = "incremental",
        }, 202, row =>
        {
            var result = ReadScan(row, library.Id);
            if (result.BindingId != binding.Id || TextOf(row, "mode") != "incremental" ||
                Positive(row, "rulesRevision") != rules) throw InvalidResponse();
            return result;
        }, cancellationToken).ConfigureAwait(false);
    }

    private async Task<T> ManagementPostAsync<T>(CinemaScope scope, string endpoint, string target, object body,
        int status, Func<JsonElement, T> parse, CancellationToken token)
    {
        bool dispatched = false, unknown = false;
        var key = (scope.Account, target);
        lock (_gate)
        {
            if (!_pendingManagement.Add(key)) throw Safe(ErrorCode.OutcomeUnknown, "此操作仍待核实，请先查看服务器记录，勿重复提交。");
        }
        try
        {
            var response = await SessionRequestAsync(CinemaState(scope), new { method = "POST", endpoint, body },
                false, HostCallSafety.Mutation, token, authorizeSend: () => dispatched = true).ConfigureAwait(false);
            RequireExactStatus(response, status);
            using var data = ParseBody(response);
            _ = CinemaState(scope);
            return parse(data.RootElement);
        }
        catch (FilewayException error) when (error.Error.HttpStatus is 400 or 422)
        {
            throw Safe(ErrorCode.InvalidRequest, error.Error.HttpStatus == 422
                ? "此条目不支持该项变更。请选择单视频和未占用的季集位置。"
                : "请核对名称、扫描条件和目录。来源必须是服务器允许关联的具体目录。", error.Error.HttpStatus);
        }
        catch (Exception error) when (dispatched && error is not FilewayException { Error.HttpStatus: >= 400 and < 500 and not 408 })
        {
            unknown = true;
            throw new FilewayException(UnknownMutationError((error as FilewayException)?.Error.HttpStatus));
        }
        finally { if (!unknown) lock (_gate) _pendingManagement.Remove(key); }
    }
}
