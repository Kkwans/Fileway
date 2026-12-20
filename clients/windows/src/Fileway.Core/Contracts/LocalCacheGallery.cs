namespace Fileway.Core.Contracts;

public sealed record LocalCacheImage(string Id, long Bytes, DateTimeOffset LastUsed)
{
    public override string ToString() => "LocalCacheImage (cache identifier redacted)";
}

public sealed record LocalCacheGallery(IReadOnlyList<LocalCacheImage> Images, bool Truncated);

public interface ILocalCacheGalleryService
{
    Task<LocalCacheGallery> ListCacheImagesAsync(AccountKey account, CancellationToken cancellationToken);
    Task<byte[]> ReadCacheImageAsync(AccountKey account, LocalCacheImage image, CancellationToken cancellationToken);
}

public enum CacheImageRemoval { Removed, Protected, Changed, Canceled, Unknown }

/// <summary>Only an image actually read in this session can be removed. No path or root is accepted.</summary>
public interface ILocalCacheGalleryCleanupService : ILocalCacheGalleryService
{
    Task<CacheImageRemoval> RemoveCacheImageAsync(AccountKey account, LocalCacheImage image, CancellationToken cancellationToken);
}
