namespace Fileway.Core.Contracts;

/// <summary>Transfer bytes are independent of the viewer's watch position.</summary>
public sealed record CinemaDownloadProgress(long ReceivedBytes, long TotalBytes, bool Verifying);

/// <summary>One-shot original downloads for explicitly selected Fileway catalog versions.</summary>
public interface ICinemaDownloadService
{
    /// <summary>One available version per item, preferring the server default. Not a prerequisite for an explicit selection.</summary>
    Task<IReadOnlyList<CinemaVersion>> GetDownloadPlanAsync(CinemaItemRef item, CinemaSeason? season, CancellationToken ct);
    string GetDownloadName(CinemaVersion version);
    /// <summary>Use the original plan or version instance and an explicit local destination. Never replaces a file.</summary>
    Task DownloadOriginalAsync(CinemaVersion version, string destinationPath, IProgress<CinemaDownloadProgress>? progress, CancellationToken ct);
}
