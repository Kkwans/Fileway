using System.Runtime.CompilerServices;
using System.Security.Cryptography;
using System.Text.Json;
using Fileway.Core.Contracts;
using Fileway.Core.Integration;

namespace Fileway.Infrastructure.Services;

public sealed partial class FilewayClientServices : ILocalCacheGalleryCleanupService
{
    private const int MaximumGalleryBytes = 2 * 1024 * 1024;
    private readonly ConditionalWeakTable<LocalCacheImage, GalleryRead> _galleryReads = new();
    private sealed class GalleryRead(SessionState session)
    {
        internal SessionState Session { get; } = session;
        internal string? Ticket;
        internal byte[]? Digest;
        internal bool Changed;
        internal bool Submitted;
    }

    public async Task<LocalCacheGallery> ListCacheImagesAsync(AccountKey account, CancellationToken cancellationToken)
    {
        var state = GetState(account);
        RequireDownload(state);
        var data = await CallAsync("cache_gallery_list", new { cacheOwner = CacheOwnership.Owner(account) },
            null, cancellationToken, timeout: TimeSpan.FromSeconds(8)).ConfigureAwait(false);
        RequireDownload(state);
        if (data.ValueKind != JsonValueKind.Object || !data.TryGetProperty("items", out var items) ||
            items.ValueKind != JsonValueKind.Array || items.GetArrayLength() > 120 ||
            !data.TryGetProperty("truncated", out var truncated) ||
            truncated.ValueKind is not (JsonValueKind.True or JsonValueKind.False))
            throw InvalidResponse();
        var images = new List<LocalCacheImage>(items.GetArrayLength());
        var ids = new HashSet<string>(StringComparer.Ordinal);
        foreach (var item in items.EnumerateArray())
        {
            if (item.ValueKind != JsonValueKind.Object || OptionalText(item, "id") is not { Length: > 0 and <= 180 } id ||
                !ids.Add(id) || !item.TryGetProperty("bytes", out var length) || length.ValueKind != JsonValueKind.Number ||
                !length.TryGetInt64(out var bytes) || bytes is <= 0 or > MaximumGalleryBytes ||
                !item.TryGetProperty("used", out var timestamp) || timestamp.ValueKind != JsonValueKind.String ||
                !timestamp.TryGetDateTimeOffset(out var used))
                throw InvalidResponse();
            var image = new LocalCacheImage(id, bytes, used);
            _galleryReads.Add(image, new(state));
            images.Add(image);
        }
        return new(images, truncated.GetBoolean());
    }

    public async Task<byte[]> ReadCacheImageAsync(AccountKey account, LocalCacheImage image, CancellationToken cancellationToken)
    {
        ArgumentNullException.ThrowIfNull(image);
        var state = GetState(account);
        RequireDownload(state);
        var read = RequireGalleryRead(state, image);
        var data = await CallAsync("cache_gallery_inspect", new { cacheOwner = CacheOwnership.Owner(account), cacheItem = image.Id },
            null, cancellationToken, timeout: TimeSpan.FromSeconds(5)).ConfigureAwait(false);
        RequireDownload(state);
        if (data.ValueKind != JsonValueKind.Object || !data.TryGetProperty("data", out var payload) ||
            payload.ValueKind != JsonValueKind.String || !payload.TryGetBytesFromBase64(out var bytes) ||
            bytes.Length != image.Bytes || bytes.Length > MaximumGalleryBytes ||
            OptionalText(data, "ticket") is not { Length: >= 20 and <= 128 } ticket || !ticket.All(char.IsAsciiLetterOrDigit))
            throw InvalidResponse();
        // A revisit may observe a different same-sized thumbnail at the old
        // location. Neither show new bytes under an old selection nor retarget it.
        var digest = SHA256.HashData(bytes);
        lock (read)
        {
            if (read.Digest is not null && !read.Digest.AsSpan().SequenceEqual(digest)) read.Changed = true;
            if (read.Changed || read.Submitted)
                throw Safe(ErrorCode.SourceChanged, "缩略图已变化，请刷新后重新选择。");
            read.Digest ??= digest;
            read.Ticket ??= ticket;
        }
        return bytes;
    }

    private GalleryRead RequireGalleryRead(SessionState state, LocalCacheImage image)
    {
        if (!_galleryReads.TryGetValue(image, out var read) || !ReferenceEquals(read.Session, state))
            throw Safe(ErrorCode.SourceChanged, "图库已变化，请刷新后重新选择。");
        return read;
    }

    public async Task<CacheImageRemoval> RemoveCacheImageAsync(AccountKey account, LocalCacheImage image,
        CancellationToken cancellationToken)
    {
        ArgumentNullException.ThrowIfNull(image);
        var state = GetState(account);
        RequireDownload(state);
        var read = RequireGalleryRead(state, image);
        using var linked = CancellationTokenSource.CreateLinkedTokenSource(state.LifetimeToken, cancellationToken);
        linked.Token.ThrowIfCancellationRequested();
        string ticket;
        bool submit;
        lock (read)
        {
            if (read.Changed && !read.Submitted) return CacheImageRemoval.Changed;
            ticket = read.Ticket ?? throw Safe(ErrorCode.InvalidRequest, "请先读取要清理的缩略图。");
            submit = !read.Submitted;
            read.Submitted = true;
        }
        var parameters = new { cacheOwner = CacheOwnership.Owner(account), cacheItem = ticket };
        if (submit)
        {
            try
            {
                RequireDownload(state);
                var response = await CallAsync("cache_gallery_remove", parameters, null, linked.Token,
                    HostCallSafety.Mutation, TimeSpan.FromSeconds(5)).ConfigureAwait(false);
                RequireDownload(state);
                var result = RemovalResult(response);
                if (result != CacheImageRemoval.Unknown) return result;
                // A malformed or inconclusive reply is not authorization to retry.
            }
            catch (FilewayException) { /* A timeout or cancellation can follow deletion. Only ask for the receipt. */ }
        }
        RequireDownload(state);
        try
        {
            var observed = await CallAsync("cache_gallery_result", parameters, null, state.LifetimeToken,
                HostCallSafety.ReadOnly, TimeSpan.FromSeconds(3)).ConfigureAwait(false);
            RequireDownload(state);
            return RemovalResult(observed);
        }
        catch (FilewayException)
        {
            RequireDownload(state);
            return CacheImageRemoval.Unknown;
        }
    }

    private static CacheImageRemoval RemovalResult(JsonElement response) =>
        response.ValueKind != JsonValueKind.String ? CacheImageRemoval.Unknown : response.GetString() switch
        {
            "removed" => CacheImageRemoval.Removed,
            "protected" => CacheImageRemoval.Protected,
            "changed" => CacheImageRemoval.Changed,
            "canceled" => CacheImageRemoval.Canceled,
            _ => CacheImageRemoval.Unknown,
        };
}
