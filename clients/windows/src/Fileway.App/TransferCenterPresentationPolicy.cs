using Fileway.Core.Contracts;

namespace Fileway.App;

/// <summary>
/// UI-thread-owned state for one transfer direction. Rows retain their first-observed order;
/// neither the loaded count nor a page boundary describes the complete transfer history.
/// </summary>
internal sealed class TransferCenterPageState<T>
{
    private readonly Func<T, TransferTaskRef> _key;
    private readonly Func<T, T, T> _prefer;
    private readonly Func<T, bool>? _acceptItem;
    private readonly List<T> _items = [];
    private readonly Dictionary<TransferTaskRef, int> _indexes = [];
    private readonly HashSet<string> _seenCursors = new(StringComparer.Ordinal);

    internal TransferCenterPageState(Func<T, TransferTaskRef> key, Func<T, T, T> prefer,
        Func<T, bool>? acceptItem = null)
    {
        ArgumentNullException.ThrowIfNull(key);
        ArgumentNullException.ThrowIfNull(prefer);
        _key = key;
        _prefer = prefer;
        _acceptItem = acceptItem;
        Items = _items.AsReadOnly();
    }

    internal IReadOnlyList<T> Items { get; }
    internal T GetItem(TransferTaskRef task) => _items[_indexes[task]];
    internal long Generation { get; private set; }
    internal bool IsLoading { get; private set; }
    internal bool HasLoaded { get; private set; }
    internal string? NextCursor { get; private set; }
    internal string? Error { get; private set; }
    internal bool CanLoadMore => !IsLoading && (!HasLoaded || NextCursor is not null);

    /// <summary>Retires old requests and rows when their account or activation is no longer current.</summary>
    internal void Reset()
    {
        BeginRefresh();
        _items.Clear();
        _indexes.Clear();
    }

    /// <summary>Restarts paging without discarding newer live rows or their evidence.</summary>
    internal void BeginRefresh()
    {
        ++Generation;
        IsLoading = false;
        HasLoaded = false;
        NextCursor = null;
        Error = null;
        _seenCursors.Clear();
    }

    /// <summary>The generation fences this individual request, including retries after a failed page.</summary>
    internal bool TryBeginLoad(out long generation, out string? cursor)
    {
        generation = Generation;
        cursor = NextCursor;
        if (!CanLoadMore) return false;
        generation = ++Generation;
        IsLoading = true;
        Error = null;
        return true;
    }

    /// <summary>
    /// Filters through the caller's exact-context predicate and merges by task identity. A repeated
    /// opaque cursor is a protocol error before any rows or cursor are committed; FailLoad can then
    /// keep the same request cursor available for an explicit retry.
    /// </summary>
    internal bool CompleteLoad(long generation, IEnumerable<T> items, string? nextCursor)
    {
        if (!IsCurrentLoad(generation)) return false;
        ArgumentNullException.ThrowIfNull(items);
        if (nextCursor is not null && _seenCursors.Contains(nextCursor))
            throw new FilewayException(new(ErrorCode.ProtocolMismatch, "传输记录分页游标重复，请刷新后重试。"));

        // Stage the whole page so an invalid page or projection cannot partially alter the rows.
        var merged = new List<T>(_items);
        var indexes = new Dictionary<TransferTaskRef, int>(_indexes);
        foreach (var item in items) Merge(merged, indexes, item);

        _items.Clear();
        _items.AddRange(merged);
        _indexes.Clear();
        foreach (var entry in indexes) _indexes.Add(entry.Key, entry.Value);
        if (nextCursor is not null) _seenCursors.Add(nextCursor);
        NextCursor = nextCursor;
        IsLoading = false;
        HasLoaded = true;
        Error = null;
        return true;
    }

    internal bool FailLoad(long generation, string error)
    {
        if (!IsCurrentLoad(generation)) return false;
        ArgumentNullException.ThrowIfNull(error);
        IsLoading = false;
        Error = error;
        return true;
    }

    /// <summary>Accepts a current-context event or command result without changing paging state.</summary>
    internal bool Upsert(T item) => Merge(_items, _indexes, item);
    internal void Remove(TransferTaskRef task)
    {
        _items.RemoveAll(item => _key(item) == task); _indexes.Clear();
        for (var i = 0; i < _items.Count; i++) _indexes[_key(_items[i])] = i;
    }

    private bool IsCurrentLoad(long generation) => IsLoading && generation == Generation;

    private bool Merge(List<T> items, Dictionary<TransferTaskRef, int> indexes, T item)
    {
        if (_acceptItem is not null && !_acceptItem(item)) return false;
        var key = _key(item);
        if (indexes.TryGetValue(key, out var index)) items[index] = _prefer(items[index], item);
        else
        {
            indexes.Add(key, items.Count);
            items.Add(item);
        }
        return true;
    }
}

/// <summary>One download history request's presentation-only snapshot protection.</summary>
internal sealed class DownloadPageMerge(DownloadContext context, long loadToken)
{
    private readonly Dictionary<TransferTaskRef, DownloadItem> _observed = [];
    internal long LoadToken { get; } = loadToken;

    internal void Observe(DownloadItem item)
    {
        if (Matches(item)) _observed[item.Snapshot.Task] = item;
    }

    internal Dictionary<TransferTaskRef, DownloadItem> Stage(IEnumerable<DownloadItem> page,
        IReadOnlyDictionary<TransferTaskRef, DownloadItem> current, IReadOnlySet<TransferTaskRef> removed)
    {
        Dictionary<TransferTaskRef, DownloadItem> staged = [];
        foreach (var item in page)
        {
            var task = item.Snapshot.Task;
            if (!Matches(item) || removed.Contains(task)) continue;
            if (!staged.TryGetValue(task, out var baseline) && current.TryGetValue(task, out var cached) && Matches(cached))
                baseline = cached;

            // A live item accepted during this particular load wins only ties
            // in durable version. Progress and local control can change within
            // that version. A genuinely newer checkpoint still takes precedence.
            bool preserveLive = baseline is not null && _observed.TryGetValue(task, out var live) &&
                ReferenceEquals(live, baseline) && live.Snapshot.Generation == item.Snapshot.Generation &&
                live.Snapshot.Revision == item.Snapshot.Revision;
            staged[task] = baseline is null ? item : preserveLive ? baseline : DownloadPresentationPolicy.Prefer(baseline, item);
        }
        return staged;
    }

    private bool Matches(DownloadItem item) => item.Context == context && item.Snapshot.Task.Account == context.Account;
}

internal enum TransferErrorSurface { History, Upload, Download }

/// <summary>Ordinary transfer text is actionable, and diagnostic copies use only bounded structured fields.</summary>
internal static class TransferErrorPresentation
{
    internal static string Describe(ErrorInfo error, TransferErrorSurface surface) => error.Code switch
    {
        ErrorCode.OutcomeUnknown => surface == TransferErrorSurface.History
            ? "未能确认读取结果。可以刷新记录，不会重新提交传输。"
            : "传输结果尚未确认。请先核实，不要重复提交。",
        ErrorCode.AuthenticationExpired or ErrorCode.CredentialsUnavailable => "登录已失效，请重新连接后再操作。",
        ErrorCode.PermissionDenied => "当前没有所需权限，请检查账号与目录权限。",
        ErrorCode.Canceled => surface == TransferErrorSurface.History ? "记录读取已停止，可以重试。" : "操作已取消，请查看任务的最新状态。",
        ErrorCode.Conflict => surface == TransferErrorSurface.Upload
            ? "上传计划或目标存在冲突。请核实现有任务和目标目录，不要重复提交。"
            : surface == TransferErrorSurface.Download
                ? "下载任务、来源或保存位置存在冲突。请先核实，再决定是否重新下载。"
                : "记录暂时存在冲突。请刷新后核实。",
        ErrorCode.SourceChanged => surface == TransferErrorSurface.Upload
            ? "文件来源或连接已变化。请核实后再操作。"
            : surface == TransferErrorSurface.Download
                ? "文件来源或保存位置已变化。请核实后再操作。"
                : "连接已变化。请刷新后核实记录。",
        ErrorCode.NetworkUnavailable or ErrorCode.Timeout => surface == TransferErrorSurface.History
            ? "暂时无法读取记录。请检查连接后重试。"
            : "暂时无法确认请求。请检查连接，再查看当前任务状态。",
        ErrorCode.LocalStorageUnavailable => surface == TransferErrorSurface.Upload
            ? "无法读取本机文件或记录。请检查存储位置和访问权限。"
            : surface == TransferErrorSurface.Download
                ? "无法访问本机存储。请检查剩余空间、保存位置和访问权限。"
                : "记录所在的本机存储暂不可用。请检查存储位置后重试。",
        ErrorCode.HostExited => "本地连接服务已退出。请重新连接后再操作。",
        ErrorCode.CapabilityMissing => "当前连接不支持此操作。请查看服务器能力或应用版本。",
        ErrorCode.ResponseTooLarge => "数据超出本次处理上限。请减少所选范围或分批操作。",
        ErrorCode.InvalidRequest => "无法使用当前选项执行操作。请检查所选文件、位置或筛选条件。",
        ErrorCode.ProtocolMismatch => "返回的记录与请求不一致。请刷新后核实，不要重复提交。",
        ErrorCode.Busy => "任务正在处理。请等待结果后再操作。",
        _ => surface == TransferErrorSurface.History
            ? "记录暂时无法读取。请重试读取，已提交的传输不受影响。"
            : "操作未能完成。请从传输中心查看当前状态后再决定下一步。",
    };

    internal static string DiagnosticText(ErrorInfo error)
    {
        var code = Enum.IsDefined(error.Code) ? error.Code : ErrorCode.Unknown;
        // A diagnostic copy never reads Message, even if a provider claimed it was safe.
        var status = error.HttpStatus is >= 100 and <= 599 ? " · HTTP " + error.HttpStatus : string.Empty;
        return $"错误代码：{code}{status}";
    }
}
