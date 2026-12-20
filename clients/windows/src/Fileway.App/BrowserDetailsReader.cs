using Fileway.Core.Contracts;

namespace Fileway.App;

// A null entry means the displayed directory itself, never the first visible row.
internal sealed record BrowserDetailsTarget(IFileRepository Files, Guid Session, PermissionSet Permissions,
    long Navigation, long Generation, RemoteResourceRef Resource, RemoteFile? Entry)
{
    internal bool IsDirectory => Entry?.IsDirectory ?? true;
    internal bool Matches(RemoteFile file) => file.Resource.Account == Resource.Account &&
        file.Resource.WirePath == Resource.WirePath && file.IsDirectory == IsDirectory;
}

/// <summary>One UI-thread reader shared by the preview and the detached details window.</summary>
internal sealed class BrowserDetailsReader : IDisposable
{
    private CancellationTokenSource? _metadata;
    private CancellationTokenSource? _calculation;
    private readonly SemaphoreSlim _metadataSlot = new(1, 1);
    private readonly SemaphoreSlim _calculationSlot = new(1, 1);
    private bool _disposed;
    private RemoteFile? _file;
    internal BrowserDetailsTarget? Target { get; private set; }
    internal bool Loading => _metadata is not null;
    internal bool Calculating => _calculation is not null;
    internal bool CanCalculate => Target is { IsDirectory: true, Files: IDirectoryStatisticsService } && !Unavailable;
    internal bool Unavailable { get; private set; }
    internal DirectoryStatistics? Statistics { get; private set; }
    internal ErrorCode? StatisticsError { get; private set; }
    internal DateTimeOffset? Created => _file?.Created;
    // Directory rows may carry a subtree sorting timestamp, not the directory's mtime.
    internal DateTimeOffset? Modified => _file?.Modified;
    internal long? FileSize => _file is { IsDirectory: false } file ? file.Size : null;

    internal async Task BindAsync(BrowserDetailsTarget? target, CancellationToken lifetime)
    {
        if (_disposed || Target == target) return;
        Reset();
        if (target is null || lifetime.IsCancellationRequested) return;
        Target = target;
        _file = target.IsDirectory ? null : target.Entry;
        if (_file is { Created: not null, Modified: not null }) return;
        using var request = CancellationTokenSource.CreateLinkedTokenSource(lifetime);
        _metadata = request;
        try
        {
            // Coalesce keyboard navigation. GetAsync is metadata=1 with no listing or content.
            await Task.Delay(140, request.Token);
            await _metadataSlot.WaitAsync(request.Token);
            RemoteFile file;
            try
            {
                request.Token.ThrowIfCancellationRequested();
                file = await target.Files.GetAsync(target.Resource, request.Token);
            }
            finally { _metadataSlot.Release(); }
            if (request.IsCancellationRequested || _metadata != request) return;
            if (target.Matches(file)) _file = file;
            else InvalidateResource();
        }
        catch (Exception error)
        {
            if (_metadata == request && !request.IsCancellationRequested &&
                error is FilewayException { Error.Code: ErrorCode.PermissionDenied or ErrorCode.AuthenticationExpired or ErrorCode.SourceChanged })
                InvalidateResource();
            // The listing is still usable when a server cannot supply optional metadata.
        }
        finally { if (_metadata == request) _metadata = null; }
    }

    // The detached window also publishes a manual refresh into the file list.
    // Adopt that exact row before the list rebinds so it needs no second read.
    internal bool ApplyRefresh(BrowserDetailsTarget target, RemoteFile file)
    {
        if (Loading || !ReferenceEquals(Target, target) || target.Entry is null || !target.Matches(file)) return false;
        Reset();
        Target = target with { Resource = file.Resource, Entry = file };
        _file = file;
        return true;
    }

    internal async Task CalculateAsync(CancellationToken lifetime)
    {
        if (!CanCalculate || Calculating || lifetime.IsCancellationRequested ||
            Target is not { Files: IDirectoryStatisticsService service } target) return;
        Statistics = null;
        StatisticsError = null;
        using var request = CancellationTokenSource.CreateLinkedTokenSource(lifetime);
        _calculation = request;
        try
        {
            // Even a transport that ignores cancellation must not overlap a replacement walk.
            await _calculationSlot.WaitAsync(request.Token);
            DirectoryStatistics result;
            try
            {
                request.Token.ThrowIfCancellationRequested();
                result = await service.ReadDirectoryStatisticsAsync(target.Resource, request.Token);
            }
            finally { _calculationSlot.Release(); }
            if (!request.IsCancellationRequested && _calculation == request) Statistics = result;
        }
        catch (Exception error)
        {
            if (_calculation == request && !request.IsCancellationRequested)
                StatisticsError = error is FilewayException known ? known.Error.Code : ErrorCode.Unknown;
        }
        finally { if (_calculation == request) _calculation = null; }
    }

    internal void CancelCalculation()
    {
        if (_calculation is not { } request) return;
        _calculation = null;
        StatisticsError = ErrorCode.Canceled;
        request.Cancel();
    }

    private void InvalidateResource()
    {
        Unavailable = true;
        _file = null;
        CancelCalculation();
        Statistics = null;
        StatisticsError = null;
    }

    private void Reset()
    {
        Target = null;
        var metadata = _metadata;
        _metadata = null;
        metadata?.Cancel();
        InvalidateResource();
        Unavailable = false;
    }

    public void Dispose()
    {
        if (_disposed) return;
        _disposed = true;
        Reset();
        // Outstanding requests release their slots on return. No wait handles are allocated.
    }
}
