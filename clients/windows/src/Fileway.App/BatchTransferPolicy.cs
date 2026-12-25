using Fileway.Core.Contracts;

namespace Fileway.App;

internal static class BatchTransferPolicy
{
    internal const int MaximumUploads = 1000;
    internal const int MaximumDownloads = 100;
    internal const int MaximumTreeEntries = 10000;

    internal static bool BlocksBatch(int count, int maximum, bool truncated = false) =>
        truncated || count > maximum;

    internal static bool IsDefiniteRejection(Exception error) =>
        error is FilewayException { Error.Code: ErrorCode.InvalidRequest or ErrorCode.Conflict
            or ErrorCode.CapabilityMissing or ErrorCode.Busy };

    // This is a bounded check for a *new* submission, not a history import.
    // Stop on a malformed cursor, a retired activation or a stalled store. A
    // missing receipt never authorizes a replay of the original request.
    internal const int ReceiptPageSize = 30;
    internal const int MaximumReceiptPages = 100;

    internal static async Task<T?> FindSubmittedAsync<T>(
        Func<string?, CancellationToken, Task<(IReadOnlyList<T> Items, string? NextCursor)>> read,
        Func<bool> isCurrent, Func<T, bool> matches, CancellationToken token) where T : class
    {
        var seen = new HashSet<string>(StringComparer.Ordinal);
        string? cursor = null;
        using var budget = CancellationTokenSource.CreateLinkedTokenSource(token);
        budget.CancelAfter(TimeSpan.FromSeconds(5));
        try
        {
            for (int i = 0; i < MaximumReceiptPages && !budget.IsCancellationRequested && isCurrent(); i++)
            {
                var page = await read(cursor, budget.Token).WaitAsync(budget.Token);
                if (budget.IsCancellationRequested || !isCurrent()) break;
                if (page.NextCursor is { } next && (next.Length == 0 || !seen.Add(next))) break;
                if (page.Items.FirstOrDefault(matches) is { } hit) return hit;
                if (page.NextCursor is null) break;
                cursor = page.NextCursor;
            }
        }
        catch (Exception) { /* An unavailable receipt stays unresolved. */ }
        return null;
    }

    internal static LocalUploadPlan InspectFiles(IEnumerable<string> paths, CancellationToken token, IProgress<int>? progress = null)
    {
        var plan = new LocalUploadPlan();
        var names = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        foreach (var path in paths)
        {
            token.ThrowIfCancellationRequested();
            string name = Path.GetFileName(path);
            if (names.Contains(name)) plan.Duplicate(path);
            else if (plan.Inspect(path, name)) names.Add(name);
            int inspected = plan.Files.Count + plan.Excluded.Count;
            if (inspected % 64 == 0) progress?.Report(inspected);
        }
        return plan;
    }

    internal static LocalUploadPlan InspectTree(string root, IProgress<int>? progress, CancellationToken token)
    {
        var plan = new LocalUploadPlan();
        var pending = new Queue<string>();
        pending.Enqueue("");
        int visited = 0;
        while (pending.TryDequeue(out var relative))
        {
            token.ThrowIfCancellationRequested();
            string folder = Path.Combine(root, relative);
            try
            {
                if (File.GetAttributes(folder).HasFlag(FileAttributes.ReparsePoint))
                {
                    plan.Excluded.Add((relative.Length == 0 ? root : relative) + "：不跟随目录链接");
                    continue;
                }
                bool empty = true;
                var names = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
                foreach (var entry in Directory.EnumerateFileSystemEntries(folder))
                {
                    token.ThrowIfCancellationRequested();
                    if (empty && relative.Length > 0) plan.Directories.Add(relative);
                    empty = false;
                    var name = Path.GetFileName(entry);
                    var child = Path.Combine(relative, name);
                    if (++visited % 64 == 0) progress?.Report(visited);
                    if (visited > MaximumTreeEntries || plan.Files.Count > MaximumUploads)
                    {
                        plan.IncompleteAt = child;
                        return plan;
                    }
                    if (!names.Add(name)) { plan.Duplicate(child); continue; }
                    try
                    {
                        var attributes = File.GetAttributes(entry);
                        if (attributes.HasFlag(FileAttributes.ReparsePoint)) plan.Excluded.Add(child + "：不跟随链接");
                        else if (!attributes.HasFlag(FileAttributes.Directory)) plan.Inspect(entry, child);
                        else if (!CanPreserveName(name)) plan.Excluded.Add(child + "：无法保留目录名");
                        else pending.Enqueue(child);
                    }
                    catch (Exception error) when (error is IOException or UnauthorizedAccessException)
                    { plan.Excluded.Add(child + "：无法读取属性"); }
                }
                if (empty && relative.Length > 0)
                {
                    plan.Directories.Add(relative);
                    plan.EmptyDirectories++;
                }
            }
            catch (Exception error) when (error is IOException or UnauthorizedAccessException)
            {
                plan.UnreadableDirectories++;
                plan.Excluded.Add((relative.Length == 0 ? root : relative) + "：无法完整读取目录，剩余文件数未知");
            }
        }
        return plan;
    }

    internal static bool CanPreserveName(string name) => name.Length > 0 && name == name.Trim().TrimEnd('.');
}

internal sealed class LocalUploadPlan
{
    internal List<(string Path, string Relative, long Bytes)> Files { get; } = [];
    internal List<string> Directories { get; } = [];
    internal List<string> Excluded { get; } = [];
    internal string? IncompleteAt { get; set; }
    internal int EmptyDirectories { get; set; }
    internal int UnreadableDirectories { get; set; }
    internal int Conflicts { get; private set; }
    internal long TotalBytes { get; private set; }

    internal void Duplicate(string path)
    {
        Conflicts++;
        Excluded.Add(path + "：本批次已有同名目标");
    }

    internal bool Inspect(string path, string relative)
    {
        try
        {
            var file = new FileInfo(path);
            if (file.Attributes.HasFlag(FileAttributes.ReparsePoint) && file.Exists)
            { Excluded.Add(path + "：不跟随文件链接"); return false; }
            long length = file.Length;
            TotalBytes = checked(TotalBytes + length);
            Files.Add((path, relative, length));
            return true;
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException or ArgumentException or NotSupportedException)
        { Excluded.Add(path + "：无法读取本地文件"); return false; }
    }
}

/// <summary>Every confirmed entry ends in one bucket. A missing history record is never proof of rejection.</summary>
internal sealed class BatchAdmission(IEnumerable<string> entries, int directoryCount = 0)
{
    private readonly string[] _entries = entries.ToArray();
    private int _position;
    internal int Accepted { get; private set; }
    internal List<string> Rejected { get; } = [];
    internal List<string> Unknown { get; } = [];
    internal int Remaining => _entries.Length - _position;
    internal bool Complete => Accepted == _entries.Length;
    internal string Summary => (directoryCount == 0 ? "" : $"已确认 {Math.Min(Accepted, directoryCount)} 个目录 · ") +
        $"已提交 {Math.Max(0, Accepted - directoryCount)} 个文件 · 失败 {Rejected.Count} 项 · 待核实 {Unknown.Count} 项 · 未提交 {Remaining} 项";
    internal string SummaryWithExclusions(int count) => count == 0 ? Summary : $"{Summary} · 预检未包含 {count} 项";
    internal IEnumerable<string> Unstarted => _entries.Skip(_position);
    internal void Accept() { _position++; Accepted++; }
    internal void Fail(Exception error, string message)
    {
        var bucket = BatchTransferPolicy.IsDefiniteRejection(error) ? Rejected : Unknown;
        bucket.Add(_entries[_position++] + "：" + message);
    }
}
