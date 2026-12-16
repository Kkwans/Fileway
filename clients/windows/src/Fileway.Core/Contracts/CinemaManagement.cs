namespace Fileway.Core.Contracts;

/// <summary>Management observations are scoped to one live Fileway session and original server revisions.</summary>
public sealed record ManagedCinemaLibrary(CinemaScope Scope, string Id, string Name, string Kind, long Revision)
{
    public override string ToString() => "ManagedCinemaLibrary (private name redacted)";
}

public sealed record CinemaSourceBinding(string Id, string LibraryId, string? DisplayRoot, string Access, long Revision)
{
    public override string ToString() => "CinemaSourceBinding (private root redacted)";
}

public sealed record CinemaScanRecord(string Id, string BindingId, string? SourceLabel, string Status, string Phase,
    long Processed, string? ErrorCode, DateTimeOffset Updated)
{
    public override string ToString() => "CinemaScanRecord (private label redacted)";
}

public sealed record CinemaLibraryStatus(ManagedCinemaLibrary Library, IReadOnlyList<CinemaSourceBinding> Bindings,
    IReadOnlyList<CinemaScanRecord> Scans, bool HasOlderScans, long? ScanRulesRevision);

public sealed record CinemaSeriesPreview(CinemaItemRef Item, string OriginalTitle, string SeriesTitle, int Season,
    int Episode, string PreservedFields, DateTimeOffset Expires)
{
    public override string ToString() => "CinemaSeriesPreview (private metadata redacted)";
}

public interface ICinemaManagementService
{
    Task<IReadOnlyList<ManagedCinemaLibrary>> ListManagedLibrariesAsync(CinemaScope scope, CancellationToken cancellationToken);
    Task<CinemaLibraryStatus> GetLibraryStatusAsync(ManagedCinemaLibrary library, CancellationToken cancellationToken);
    Task<DirectoryPage> ListSourceDirectoriesAsync(CinemaScope scope, RemoteResourceRef? directory, CancellationToken cancellationToken);
    Task<ManagedCinemaLibrary> CreateLibraryAsync(CinemaScope scope, string name, string kind, CancellationToken cancellationToken);
    Task<CinemaSourceBinding> BindDirectoryAsync(ManagedCinemaLibrary library, RemoteResourceRef directory, CancellationToken cancellationToken);
    Task<CinemaScanRecord> StartIncrementalScanAsync(CinemaLibraryStatus status, CinemaSourceBinding binding, CancellationToken cancellationToken);
    Task<CinemaSeriesPreview> PreviewSeriesAsync(CinemaItemRef item, string series, int season, int episode, CancellationToken cancellationToken);
    Task<bool> ConfirmSeriesAsync(CinemaSeriesPreview preview, CancellationToken cancellationToken);
}
