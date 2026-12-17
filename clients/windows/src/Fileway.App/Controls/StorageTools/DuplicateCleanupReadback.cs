using Fileway.Core.Contracts;

namespace Fileway.App.Controls.StorageTools;

/// <summary>
/// Binds a server readback to the local confirmation snapshot. This policy never grants authority
/// or initiates cleanup; valid partial reports only confirm rows the server actually returned.
/// </summary>
internal static class DuplicateCleanupReadback
{
    internal static bool Matches(string reportId, DuplicateReport snapshot,
        IReadOnlyList<DuplicateCleanupSelection> confirmed, DuplicateCleanupResult result)
    {
        if (!string.Equals(result.ReportId, reportId, StringComparison.Ordinal) || result.Groups.Count > confirmed.Count)
            return false;

        var wanted = new Dictionary<string, string>(StringComparer.Ordinal);
        foreach (var selection in confirmed)
            if (!wanted.TryAdd(selection.Sha256, selection.KeepPath)) return false;

        var known = new Dictionary<string, IReadOnlyList<DuplicateFileInfo>>(StringComparer.Ordinal);
        foreach (var group in snapshot.Groups)
            if (wanted.ContainsKey(group.Sha256) && !known.TryAdd(group.Sha256, group.Files)) return false;

        var reported = new HashSet<string>(StringComparer.Ordinal);
        foreach (var group in result.Groups)
        {
            if (!reported.Add(group.Sha256) || !wanted.TryGetValue(group.Sha256, out string? keep) ||
                !string.Equals(keep, group.KeepPath, StringComparison.Ordinal) ||
                !known.TryGetValue(group.Sha256, out var members)) return false;

            var expected = new HashSet<string>(StringComparer.Ordinal);
            foreach (var member in members)
                if (!expected.Add(member.Path)) return false;
            if (!expected.Remove(keep) || group.Files.Count > expected.Count) return false;
            foreach (var row in group.Files)
                if (!expected.Remove(row.Path)) return false;
        }
        return true;
    }
}
