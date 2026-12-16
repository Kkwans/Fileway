using System.Text;

namespace Fileway.App;

/// <summary>WinUI and the Markdown editor can normalize line breaks independently of user edits.</summary>
internal static class TextEditPolicy
{
    internal static string Normalize(string text) =>
        text.Replace("\r\n", "\n", StringComparison.Ordinal).Replace('\r', '\n');

    internal static string LineEndings(string text)
    {
        string? first = null;
        foreach (var ending in Breaks(text))
        {
            first ??= ending;
            if (first != ending) return "混合换行";
        }
        return first switch { "\r\n" => "CRLF", "\r" => "CR", "\n" => "LF", _ => "无换行" };
    }

    // Apply to successive snapshots, keeping the unchanged prefix and suffix anchored even
    // when a paste inserts/removes several lines. New breaks use the original first style.
    internal static string Restore(string previous, string draft)
    {
        var before = Normalize(previous);
        var after = Normalize(draft);
        if (before == after) return previous;
        var fallback = Breaks(previous).FirstOrDefault() ?? Environment.NewLine;
        if (!after.Contains('\n')) return after;
        if (LineEndings(previous) != "混合换行")
            return after.Replace("\n", fallback, StringComparison.Ordinal);

        var start = before.AsSpan().CommonPrefixLength(after.AsSpan());
        int oldEnd = before.Length, newEnd = after.Length;
        while (oldEnd > start && newEnd > start && before[oldEnd - 1] == after[newEnd - 1])
        {
            oldEnd--;
            newEnd--;
        }
        int oldCount = before.AsSpan(start, oldEnd - start).Count('\n');
        using var endings = Breaks(previous).GetEnumerator();
        var result = new StringBuilder(after.Length);
        for (int index = 0; index < after.Length; index++)
        {
            if (index == newEnd)
                for (int skip = 0; skip < oldCount; skip++) endings.MoveNext();
            char ch = after[index];
            if (ch != '\n') { result.Append(ch); continue; }
            bool inserted = index >= start && index < newEnd && --oldCount < 0;
            result.Append(!inserted && endings.MoveNext() ? endings.Current : fallback);
        }
        return result.ToString();
    }

    private static IEnumerable<string> Breaks(string text)
    {
        for (int i = 0; i < text.Length; i++)
        {
            if (text[i] == '\n') yield return "\n";
            else if (text[i] == '\r')
            {
                if (i + 1 < text.Length && text[i + 1] == '\n') { i++; yield return "\r\n"; }
                else yield return "\r";
            }
        }
    }
}
