using System.Buffers;
using System.Diagnostics;
using System.Net;
using System.Runtime.CompilerServices;
using System.Security.Cryptography;
using System.Text.Json;
using Fileway.Core.Contracts;
using Fileway.Core.Integration;
using Fileway.Infrastructure.Persistence;
using Fileway.Infrastructure.Transfers;

namespace Fileway.Infrastructure.Services;

public sealed partial class FilewayClientServices : ICinemaDownloadService
{
    private readonly ConditionalWeakTable<CinemaVersion, string> _plannedIdentities = new();
    private readonly SemaphoreSlim _cinemaDownloadSlots = new(2, 2);
    private static readonly TimeSpan CinemaDownloadIdle = TimeSpan.FromSeconds(30);

    private SessionState DownloadCinemaState(CinemaScope scope)
    {
        if (scope.Source != CinemaSource.Fileway)
            throw Safe(ErrorCode.CapabilityMissing, "当前影视来源没有提供原画下载授权。");
        var state = CinemaState(scope);
        RequireDownload(state);
        return state;
    }

    public CinemaOriginalChoice OriginalChoice(CinemaVersion version)
    {
        try { _ = DownloadCinemaState(version.Item.Scope); }
        catch (FilewayException error) when (error.Error.Code == ErrorCode.PermissionDenied) { return CinemaOriginalChoice.NotAllowed; }
        catch (FilewayException) { return CinemaOriginalChoice.CheckRequired; }

        if (!_cinemaVersions.TryGetValue(version, out var binding) || binding is not LocalBinding local)
            return CinemaOriginalChoice.CheckRequired;
        if (version.Availability == "denied") return CinemaOriginalChoice.NotAllowed;
        if (version.Availability != "available" || version.Size is not > 0 || local.Weak)
            return CinemaOriginalChoice.CannotVerify;
        return CinemaOriginalChoice.CanSelect;
    }

    private LocalBinding RequireDownloadVersion(CinemaVersion version)
    {
        _ = DownloadCinemaState(version.Item.Scope);
        if (!_cinemaVersions.TryGetValue(version, out var selected) || selected is not LocalBinding local ||
            version.Availability != "available" || version.Size is not > 0) throw CinemaChanged();
        if (local.Weak) throw Safe(ErrorCode.CapabilityMissing, "此片源无法核验文件身份，暂不支持原画下载。");
        return local;
    }

    public async Task<IReadOnlyList<CinemaVersion>> GetDownloadPlanAsync(CinemaItemRef item, CinemaSeason? season, CancellationToken ct)
    {
        _ = DownloadCinemaState(item.Scope);
        if (season is not null && (item.Kind != "series" || season.Series != item)) throw CinemaChanged();
        object request = season is null ? new { } : new { seasonId = RouteId(season.Id) };
        var result = await CinemaPostAsync(item.Scope, ItemPath(item) + "/download-plan", request, ct).ConfigureAwait(false);
        _ = DownloadCinemaState(item.Scope);
        if (IdOf(result, "workId") != item.ItemId || Member(result, "items").ValueKind != JsonValueKind.Array)
            throw CinemaChanged();
        List<CinemaVersion> versions = [];
        HashSet<string> items = new(StringComparer.Ordinal);
        foreach (var entry in RowsOf(result, "items"))
        {
            string id = IdOf(entry, "itemId");
            if (items.Count >= 1000 || !items.Add(id) || season is not null && IdOf(entry, "seasonId") != season.Id ||
                item.Kind != "series" && id != item.ItemId) throw CinemaChanged();
            var target = item.Kind == "series" ? new CinemaItemRef(item.Scope, item.LibraryId, id, "episode") : item;
            var version = LocalVersion(target, entry);
            _plannedIdentities.Add(version, TextOf(entry, "identity"));
            versions.Add(version);
        }
        return versions;
    }

    public string GetDownloadName(CinemaVersion version)
    {
        _ = RequireDownloadVersion(version);
        string name = version.DisplayName;
        string extension = Path.GetExtension(name);
        // Match the catalog scanner. Never allow a server label to choose a
        // directory, executable extension or Windows device name.
        if (extension.ToLowerInvariant() is not (".mkv" or ".mp4" or ".m4v" or ".avi" or ".mov" or ".webm" or
            ".ts" or ".m2ts" or ".mpg" or ".mpeg" or ".wmv" or ".flv" or ".vob"))
            throw Safe(ErrorCode.InvalidRequest, "服务器未提供可用的原画文件名。");
        var stem = name[..^extension.Length];
        if (ReservedWindowsLeafName(stem.Split('.')[0].TrimEnd())) stem = "_" + stem;
        stem = MapWindowsLeafName(stem);
        int length = Math.Min(stem.Length, 255 - extension.Length);
        if (length > 0 && char.IsHighSurrogate(stem[length - 1])) length--;
        return stem[..length] + extension;
    }

    public async Task DownloadOriginalAsync(CinemaVersion version, string destinationPath, IProgress<CinemaDownloadProgress>? progress, CancellationToken ct)
    {
        var state = DownloadCinemaState(version.Item.Scope);
        var selected = RequireDownloadVersion(version);
        string final = TransferTaskValidation.LocalFilePath(destinationPath);
        if (final.StartsWith(@"\\", StringComparison.Ordinal) ||
            !Path.GetExtension(final).Equals(Path.GetExtension(GetDownloadName(version)), StringComparison.OrdinalIgnoreCase))
            throw Safe(ErrorCode.InvalidRequest, "请选择本机文件夹并保留原画文件扩展名。");
        using var lifetime = CancellationTokenSource.CreateLinkedTokenSource(ct, state.LifetimeToken);
        var stop = lifetime.Token;
        try
        {
            await _cinemaDownloadSlots.WaitAsync(stop).ConfigureAwait(false);
            try
            {
                _ = DownloadCinemaState(version.Item.Scope);
                await SaveOriginalAsync(version, selected, final, progress, stop).ConfigureAwait(false);
            }
            finally { _cinemaDownloadSlots.Release(); }
        }
        catch (OperationCanceledException) { throw SessionCanceled(state, ct); }
        catch (FilewayException error) when (state.LifetimeToken.IsCancellationRequested && error.Error.Code == ErrorCode.Canceled)
        {
            throw CinemaChanged();
        }
        catch (HttpRequestException) { throw Safe(ErrorCode.NetworkUnavailable, "原画传输中断，请检查连接。"); }
        catch (IOException) { throw Safe(ErrorCode.LocalStorageUnavailable, "原画保存未完成，请核对连接和本地存储。"); }
    }

    private async Task SaveOriginalAsync(CinemaVersion version, LocalBinding selected, string final,
        IProgress<CinemaDownloadProgress>? progress, CancellationToken stop)
    {
        var item = version.Item;
        string path = ItemPath(item);
        var receipt = await CinemaPostAsync(item.Scope, path + "/download-resolutions", new
        {
            editionId = selected.Edition, variantId = version.Id, bindingId = selected.Binding,
        }, stop).ConfigureAwait(false);
        string session = IdOf(receipt, "sessionId");
        Uri? address = null;
        try
        {
            _ = DownloadCinemaState(item.Scope);
            string identity = TextOf(receipt, "identity");
            long length = Positive(receipt, "size");
            string lease = IdOf(receipt, "leaseId");
            string endpoint = $"{CinemaRoot}/streams/{lease}/original";
            if (IdOf(receipt, "itemId") != item.ItemId || IdOf(receipt, "editionId") != selected.Edition ||
                IdOf(receipt, "variantId") != version.Id || IdOf(receipt, "bindingId") != selected.Binding ||
                IdOf(receipt, "sourceFileId") != selected.File || Number(receipt, "fileRevision") != selected.Revision ||
                Number(receipt, "identityEpoch") != selected.Epoch || Member(receipt, "weakIdentity").ValueKind != JsonValueKind.False ||
                length != version.Size || TextOf(receipt, "endpoint") != endpoint || Admission(receipt).Expiry <= DateTimeOffset.UtcNow ||
                _plannedIdentities.TryGetValue(version, out var planned) && identity != planned) throw CinemaChanged();
            address = await CinemaLeaseAsync(item.Scope, endpoint, stop).ConfigureAwait(false);
            _ = DownloadCinemaState(item.Scope);
            await using var target = await new WindowsDownloadFileAccess().CreateFreshAsync(final, stop).ConfigureAwait(false);
            try
            {
                string received = await CopyOriginalAsync(address, lease, target, length, progress, stop).ConfigureAwait(false);
                if (await target.FlushToDiskAsync(stop).ConfigureAwait(false) != length) throw InvalidResponse();
                progress?.Report(new(length, length, true));
                var local = await target.CalculateSha256Async(stop).ConfigureAwait(false);
                if (local.Length != length || !string.Equals(local.Sha256, received, StringComparison.OrdinalIgnoreCase))
                    throw Safe(ErrorCode.LocalStorageUnavailable, "保存内容未通过完整性校验。");

                // The stream checks playback authority. This separate, read-only
                // download endpoint checks download permission and file identity
                // again before publication. It never records playback progress.
                string verify = $"{path}/download-progress?editionId={selected.Edition}&variantId={version.Id}&bindingId={selected.Binding}";
                var current = await CinemaReadAsync(item.Scope, verify, stop).ConfigureAwait(false);
                if (TextOf(current, "identity") != identity) throw CinemaChanged();
                _ = DownloadCinemaState(item.Scope);
                stop.ThrowIfCancellationRequested();
                _ = await target.PublishNoReplaceAsync(stop).ConfigureAwait(false);
            }
            catch
            {
                if (!target.IsPublished)
                {
                    try { await target.DeleteOwnedPartialAsync(CancellationToken.None).ConfigureAwait(false); }
                    catch (Exception) { throw Safe(ErrorCode.OutcomeUnknown, "未能确认临时文件已清理，请核对所选目录。"); }
                }
                throw;
            }
        }
        finally
        {
            try
            {
                if (address is not null) await RevokeCinemaLeaseAsync(address).ConfigureAwait(false);
            }
            catch (FilewayException) { /* Server close invalidates the same admission. */ }
            finally { await CloseCinemaSessionAsync(item.Scope, session).ConfigureAwait(false); }
        }
    }

    private async Task<string> CopyOriginalAsync(Uri address, string lease, IDownloadDestination target, long length,
        IProgress<CinemaDownloadProgress>? progress, CancellationToken stop)
    {
        using var idle = CancellationTokenSource.CreateLinkedTokenSource(stop);
        idle.CancelAfter(CinemaDownloadIdle);
        try
        {
            using var response = await _images.GetAsync(address, HttpCompletionOption.ResponseHeadersRead, idle.Token).ConfigureAwait(false);
            idle.CancelAfter(Timeout.InfiniteTimeSpan);
            if ((int)response.StatusCode is 404 or 409 or 410) throw CinemaChanged();
            CheckStatus((int)response.StatusCode);
            var headers = response.Content.Headers;
            if (response.StatusCode != HttpStatusCode.OK || headers.ContentLength != length || headers.ContentRange is not null ||
                headers.ContentEncoding.Any(x => !x.Equals("identity", StringComparison.OrdinalIgnoreCase)) ||
                response.Headers.ETag is not { IsWeak: false } etag || etag.Tag != $"\"{lease}\"") throw InvalidResponse();
            await using var input = await response.Content.ReadAsStreamAsync(stop).ConfigureAwait(false);
            using var hash = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
            byte[] buffer = ArrayPool<byte>.Shared.Rent(512 * 1024);
            try
            {
                long received = 0;
                long last = Stopwatch.GetTimestamp();
                progress?.Report(new(0, length, false));
                while (true)
                {
                    idle.CancelAfter(CinemaDownloadIdle);
                    int count = await input.ReadAsync(buffer.AsMemory(), idle.Token).ConfigureAwait(false);
                    idle.CancelAfter(Timeout.InfiniteTimeSpan);
                    if (count == 0) break;
                    if (count > length - received) throw InvalidResponse();
                    hash.AppendData(buffer, 0, count);
                    await target.WriteAsync(buffer.AsMemory(0, count), stop).ConfigureAwait(false);
                    received += count;
                    if (received == length || Stopwatch.GetElapsedTime(last).TotalMilliseconds >= 150)
                    {
                        progress?.Report(new(received, length, false));
                        last = Stopwatch.GetTimestamp();
                    }
                }
                if (received != length || target.Length != length) throw InvalidResponse();
                return Convert.ToHexStringLower(hash.GetHashAndReset());
            }
            finally { ArrayPool<byte>.Shared.Return(buffer, clearArray: true); }
        }
        catch (OperationCanceledException) when (!stop.IsCancellationRequested) { throw Safe(ErrorCode.Timeout, "等待原画数据超时。"); }
    }
}
