namespace Fileway.Core.Contracts;

/// <summary>Transfer bytes are independent of the viewer's watch position.</summary>
public sealed record CinemaDownloadProgress(long ReceivedBytes, long TotalBytes, bool Verifying);

/// <summary>Picker guidance only: the server still admits the exact selection at download time.</summary>
public enum CinemaOriginalChoice { CheckRequired, NotAllowed, CannotVerify, CanSelect }

/// <summary>One-shot original downloads for explicitly selected Fileway catalog versions.</summary>
public interface ICinemaDownloadService
{
    /// <summary>One available version per item, preferring the server default. Not a prerequisite for an explicit selection.</summary>
    Task<IReadOnlyList<CinemaVersion>> GetDownloadPlanAsync(CinemaItemRef item, CinemaSeason? season, CancellationToken ct);
    /// <summary>Reads the known admission prerequisites without opening a lease or fetching bytes.</summary>
    CinemaOriginalChoice OriginalChoice(CinemaVersion version) => CinemaOriginalChoice.CheckRequired;
    string GetDownloadName(CinemaVersion version);
    /// <summary>Use the original plan or version instance and an explicit local destination. Never replaces a file.</summary>
    Task DownloadOriginalAsync(CinemaVersion version, string destinationPath, IProgress<CinemaDownloadProgress>? progress, CancellationToken ct);
}
