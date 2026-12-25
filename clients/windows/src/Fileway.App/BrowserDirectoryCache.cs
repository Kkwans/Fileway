using Fileway.Core.Contracts;

namespace Fileway.App;

/// <summary>
/// Session- and permission-scoped bounded LRU cache for directory listings and
/// lightweight view state. Cached entries accelerate navigation and avoid loading
/// spinners on return; they never authorize remote mutations.
/// </summary>
internal sealed class BrowserDirectoryCache
{
    private readonly int _capacity;
    private readonly object _gate = new();
    private readonly Dictionary<DirectoryCacheKey, LinkedListNode<CacheNode>> _entries = [];
    private readonly LinkedList<CacheNode> _lru = new();

    internal BrowserDirectoryCache(int capacity = 64)
    {
        ArgumentOutOfRangeException.ThrowIfNegativeOrZero(capacity);
        _capacity = capacity;
    }

    internal int Count
    {
        get { lock (_gate) return _entries.Count; }
    }

    internal readonly record struct DirectoryCacheKey(
        AccountKey Account,
        Guid SessionId,
        PermissionSet Permissions,
        string WirePath,
        string? SourceVersion);

    internal sealed record DirectoryViewState(
        string Filter,
        IReadOnlyDictionary<string, BrowserFolderHistory.Mark> Selection,
        BrowserFolderHistory.Mark? FirstVisible,
        BrowserPreferences Preferences);

    internal sealed record DirectoryCacheEntry(
        RemoteResourceRef Directory,
        IReadOnlyList<RemoteFile> Items,
        DateTimeOffset UpdatedAt,
        DirectoryViewState? ViewState = null);

    private sealed class CacheNode(DirectoryCacheKey key, DirectoryCacheEntry entry)
    {
        internal DirectoryCacheKey Key { get; } = key;
        internal DirectoryCacheEntry Entry { get; set; } = entry;
    }

    internal static DirectoryCacheKey KeyFor(ConnectionSession session, RemoteResourceRef directory) =>
        new(session.Account, session.Id, session.Permissions, directory.WirePath, directory.SourceVersion);

    internal bool TryGet(ConnectionSession session, RemoteResourceRef directory, out DirectoryCacheEntry entry)
    {
        ArgumentNullException.ThrowIfNull(session);
        ArgumentNullException.ThrowIfNull(directory);
        if (directory.Account != session.Account)
        {
            entry = default!;
            return false;
        }
        var key = KeyFor(session, directory);
        lock (_gate)
        {
            if (!_entries.TryGetValue(key, out var node))
            {
                entry = default!;
                return false;
            }
            Promote(node);
            entry = node.Value.Entry;
            return true;
        }
    }

    internal void Set(ConnectionSession session, RemoteResourceRef directory, IReadOnlyList<RemoteFile> items,
        DateTimeOffset? updatedAt = null, DirectoryViewState? viewState = null)
    {
        ArgumentNullException.ThrowIfNull(session);
        ArgumentNullException.ThrowIfNull(directory);
        ArgumentNullException.ThrowIfNull(items);
        if (directory.Account != session.Account) return;
        var key = KeyFor(session, directory);
        var snapshot = Array.AsReadOnly(items.ToArray());
        var stamp = updatedAt ?? DateTimeOffset.UtcNow;
        lock (_gate)
        {
            if (_entries.TryGetValue(key, out var existing))
            {
                existing.Value.Entry = new DirectoryCacheEntry(
                    directory,
                    snapshot,
                    stamp,
                    viewState ?? existing.Value.Entry.ViewState);
                Promote(existing);
                return;
            }
            EvictIfNeeded();
            var node = _lru.AddFirst(new CacheNode(key, new DirectoryCacheEntry(directory, snapshot, stamp, viewState)));
            _entries.Add(key, node);
        }
    }

    internal void RememberViewState(ConnectionSession session, RemoteResourceRef directory, DirectoryViewState viewState)
    {
        ArgumentNullException.ThrowIfNull(session);
        ArgumentNullException.ThrowIfNull(directory);
        ArgumentNullException.ThrowIfNull(viewState);
        if (directory.Account != session.Account) return;
        var key = KeyFor(session, directory);
        lock (_gate)
        {
            if (!_entries.TryGetValue(key, out var existing)) return;
            existing.Value.Entry = existing.Value.Entry with { ViewState = viewState };
            Promote(existing);
        }
    }

    internal void Touch(ConnectionSession session, RemoteResourceRef directory, DateTimeOffset? updatedAt = null)
    {
        ArgumentNullException.ThrowIfNull(session);
        ArgumentNullException.ThrowIfNull(directory);
        if (directory.Account != session.Account) return;
        var key = KeyFor(session, directory);
        var stamp = updatedAt ?? DateTimeOffset.UtcNow;
        lock (_gate)
        {
            if (!_entries.TryGetValue(key, out var existing)) return;
            existing.Value.Entry = existing.Value.Entry with { UpdatedAt = stamp };
            Promote(existing);
        }
    }

    internal bool InvalidateDirectory(ConnectionSession session, RemoteResourceRef directory)
    {
        ArgumentNullException.ThrowIfNull(session);
        ArgumentNullException.ThrowIfNull(directory);
        var key = KeyFor(session, directory);
        lock (_gate)
        {
            if (!_entries.TryGetValue(key, out var node)) return false;
            _entries.Remove(key);
            _lru.Remove(node);
            return true;
        }
    }

    internal void Clear()
    {
        lock (_gate)
        {
            _entries.Clear();
            _lru.Clear();
        }
    }

    private void Promote(LinkedListNode<CacheNode> node)
    {
        if (ReferenceEquals(_lru.First, node)) return;
        _lru.Remove(node);
        _lru.AddFirst(node);
    }

    private void EvictIfNeeded()
    {
        while (_entries.Count >= _capacity && _lru.Last is { } oldest)
        {
            _lru.RemoveLast();
            _entries.Remove(oldest.Value.Key);
        }
    }

    internal static bool AreFileEquivalent(RemoteFile left, RemoteFile right)
    {
        if (ReferenceEquals(left, right)) return true;
        if (left.IsDirectory != right.IsDirectory ||
            left.Size != right.Size ||
            left.Modified != right.Modified ||
            left.Created != right.Created ||
            left.Resource.Account != right.Resource.Account)
            return false;
        return string.Equals(left.Resource.WirePath, right.Resource.WirePath, StringComparison.Ordinal) &&
            string.Equals(left.Resource.SourceVersion, right.Resource.SourceVersion, StringComparison.Ordinal) &&
            string.Equals(left.Resource.DisplayName, right.Resource.DisplayName, StringComparison.Ordinal);
    }

    internal static bool AreEquivalent(IReadOnlyList<RemoteFile> current, IReadOnlyList<RemoteFile> incoming)
    {
        ArgumentNullException.ThrowIfNull(current);
        ArgumentNullException.ThrowIfNull(incoming);
        if (current.Count != incoming.Count) return false;
        for (int i = 0; i < current.Count; i++)
        {
            if (!AreFileEquivalent(current[i], incoming[i])) return false;
        }
        return true;
    }

    /// <summary>
    /// Computes whether the visible sequence changed without mutating either list.
    /// Matching uses opaque WirePath keys.
    /// </summary>
    internal static bool AreEquivalentUnordered(IReadOnlyList<RemoteFile> current, IReadOnlyList<RemoteFile> incoming)
    {
        ArgumentNullException.ThrowIfNull(current);
        ArgumentNullException.ThrowIfNull(incoming);
        if (current.Count != incoming.Count) return false;
        if (AreEquivalent(current, incoming)) return true;
        var lookup = new Dictionary<string, RemoteFile>(current.Count, StringComparer.Ordinal);
        foreach (var file in current)
        {
            if (!lookup.TryAdd(file.Resource.WirePath, file))
                return false;
        }
        foreach (var file in incoming)
        {
            if (!lookup.TryGetValue(file.Resource.WirePath, out var existing)) return false;
            if (!AreFileEquivalent(existing, file)) return false;
        }
        return true;
    }
}
