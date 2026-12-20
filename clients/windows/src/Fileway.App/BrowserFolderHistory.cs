using Fileway.Core.Contracts;

namespace Fileway.App;

/// <summary>Window-local presentation state. A remembered row never authorizes an operation.</summary>
internal sealed class BrowserFolderHistory
{
    private const int MaxVisits = 64;
    private const int MaxSelections = 1024;
    private readonly List<Visit> _back = [];
    private readonly List<Visit> _forward = [];

    internal bool CanGoBack => _back.Count > 0;
    internal bool CanGoForward => _forward.Count > 0;

    internal void Clear()
    {
        _back.Clear();
        _forward.Clear();
    }

    internal void Leave(Visit? current, RemoteResourceRef next)
    {
        if (current is null || current.Folder.Account != next.Account) { Clear(); return; }
        if (SameDirectory(current.Folder, next)) return;
        Push(_back, current);
        _forward.Clear();
    }

    internal Visit? Move(Visit? current, bool forward)
    {
        var from = forward ? _forward : _back;
        if (from.Count == 0) return null;
        var target = from[^1];
        if (current is null || target.Session != current.Session || !SameDirectory(target.Trail[0], current.Trail[0]))
        {
            Clear();
            return null;
        }
        from.RemoveAt(from.Count - 1);
        Push(forward ? _back : _forward, current);
        return target;
    }

    private static void Push(List<Visit> stack, Visit value)
    {
        if (stack.Count == MaxVisits) stack.RemoveAt(0);
        stack.Add(value);
    }

    internal static bool SameDirectory(RemoteResourceRef expected, RemoteResourceRef actual) =>
        expected.Account == actual.Account && expected.WirePath == actual.WirePath &&
        expected.SourceVersion == actual.SourceVersion;

    // Do not unescape, normalize or case-fold server paths, or substitute display labels.
    private static bool IsChild(RemoteResourceRef folder, RemoteResourceRef item)
    {
        if (item.Account != folder.Account || item.WirePath.Length < 2 || item.WirePath[^1] == '/') return false;
        int slash = item.WirePath.LastIndexOf('/');
        return slash == 0 ? folder.WirePath == "/" :
            slash > 0 && item.WirePath.AsSpan(0, slash).SequenceEqual(folder.WirePath);
    }

    internal static Visit? Capture(ConnectionSession session, RemoteResourceRef root, RemoteResourceRef directory,
        IReadOnlyList<RemoteResourceRef> trail, string filter, IEnumerable<RemoteFile> selected, RemoteFile? firstVisible,
        BrowserPreferences preferences)
    {
        if (trail.Count == 0 || session.Account != directory.Account || !SameDirectory(trail[0], root) ||
            !SameDirectory(trail[^1], directory) || trail.Any(r => r.Account != session.Account)) return null;

        var marks = new Dictionary<string, Mark>(StringComparer.Ordinal);
        bool incomplete = false;
        foreach (var item in selected)
        {
            // A partial multi-selection can make the next batch action surprising. For very
            // large selections restore the position, but require a new explicit selection.
            if (marks.Count == MaxSelections || !IsChild(directory, item.Resource) ||
                !marks.TryAdd(item.Resource.WirePath, Mark.Of(item)))
            {
                marks.Clear();
                incomplete = true;
                break;
            }
        }
        return new(session.Id, trail.ToArray(), filter, preferences, marks, incomplete,
            firstVisible is not null && IsChild(directory, firstVisible.Resource) ? Mark.Of(firstVisible) : null);
    }

    internal readonly record struct Mark(string Path, string? Version, bool Folder, DateTimeOffset? Created,
        DateTimeOffset? Modified, long Size)
    {
        internal static Mark Of(RemoteFile item) => new(item.Resource.WirePath, item.Resource.SourceVersion, item.IsDirectory,
            item.Created, item.Modified, item.Size);
    }

    internal sealed record Visit(Guid Session, RemoteResourceRef[] Trail, string Filter, BrowserPreferences Preferences,
        IReadOnlyDictionary<string, Mark> Selection, bool Incomplete, Mark? FirstVisible)
    {
        internal RemoteResourceRef Folder => Trail[^1];

        internal bool Matches(ConnectionSession session, RemoteResourceRef directory) =>
            Session == session.Id && session.Account == Folder.Account && SameDirectory(Folder, directory);

        // Count identities across the complete, freshly loaded directory, not just its
        // filtered projection. Two records with the same opaque key are ambiguous.
        internal (HashSet<RemoteFile> Selected, RemoteFile? Anchor) Resolve(IEnumerable<RemoteFile> listing)
        {
            var selected = new HashSet<RemoteFile>(ReferenceEqualityComparer.Instance);
            if (Selection.Count == 0 && FirstVisible is null) return (selected, null);
            var found = new Dictionary<string, RemoteFile?>(StringComparer.Ordinal);
            foreach (var item in listing)
            {
                var key = item.Resource.WirePath;
                if (key != FirstVisible?.Path && !Selection.ContainsKey(key)) continue;
                if (!found.TryAdd(key, item)) found[key] = null;
            }
            RemoteFile? Match(Mark mark) => found.GetValueOrDefault(mark.Path) is { } file &&
                IsChild(Folder, file.Resource) && Mark.Of(file) == mark ? file : null;
            foreach (var value in Selection.Values)
                if (Match(value) is { } file) selected.Add(file);
            return (selected, FirstVisible is { } anchor ? Match(anchor) : null);
        }
    }
}
