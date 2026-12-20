using System.Text.Json;
using Fileway.Core.Contracts;

namespace Fileway.Playback;

/// <summary>Only native seekable intervals count as buffered media time.</summary>
internal static class PlaybackCacheState
{
    internal static IReadOnlyList<BufferedTimeRange>? ParseRanges(JsonElement? value, TimeSpan? duration,
        IReadOnlyList<BufferedTimeRange>? previous = null)
    {
        if (value is not { ValueKind: JsonValueKind.Object } state ||
            !state.TryGetProperty("seekable-ranges", out var ranges) || ranges.ValueKind != JsonValueKind.Array)
            return null;

        // Most packets only move reader-pts inside an unchanged range. Match
        // the immutable previous prefix before allocating an interval list.
        List<BufferedTimeRange>? parsed = null;
        int matched = 0;
        foreach (var range in ranges.EnumerateArray())
        {
            if (range.ValueKind != JsonValueKind.Object || !range.TryGetProperty("start", out var start) ||
                !range.TryGetProperty("end", out var end) || start.ValueKind != JsonValueKind.Number ||
                end.ValueKind != JsonValueKind.Number || !start.TryGetDouble(out var from) ||
                !end.TryGetDouble(out var to) || !double.IsFinite(from) || !double.IsFinite(to) || to < from)
                continue;

            from = Math.Max(0, from);
            if (duration is { } limit) to = Math.Min(to, limit.TotalSeconds);
            if (to < from || from >= TimeSpan.MaxValue.TotalSeconds || to >= TimeSpan.MaxValue.TotalSeconds)
                continue;
            var interval = new BufferedTimeRange(TimeSpan.FromSeconds(from), TimeSpan.FromSeconds(to));
            if (parsed is null && previous is not null && matched < previous.Count && previous[matched] == interval)
            {
                matched++;
                continue;
            }
            if (parsed is null)
            {
                parsed = new List<BufferedTimeRange>(matched + 1);
                for (int i = 0; i < matched; i++) parsed.Add(previous![i]);
            }
            parsed.Add(interval);
        }

        if (parsed is null)
        {
            if (previous is not null && matched == previous.Count) return previous;
            if (matched == 0) return Array.Empty<BufferedTimeRange>();
            return Array.AsReadOnly(previous!.Take(matched).ToArray());
        }
        if (parsed.Count == 1) return parsed.AsReadOnly();
        parsed.Sort((left, right) => left.Start.CompareTo(right.Start));
        int count = 0;
        for (int i = 0; i < parsed.Count; i++)
        {
            var range = parsed[i];
            if (count > 0 && range.Start <= parsed[count - 1].End)
            {
                var last = parsed[count - 1];
                if (range.End > last.End) parsed[count - 1] = new BufferedTimeRange(last.Start, range.End);
            }
            else parsed[count++] = range;
        }
        if (count < parsed.Count) parsed.RemoveRange(count, parsed.Count - count);
        return previous is not null && parsed.SequenceEqual(previous) ? previous : parsed.AsReadOnly();
    }

    internal static TimeSpan? ReaderEnd(JsonElement? value, IReadOnlyList<BufferedTimeRange>? ranges)
    {
        if (ranges is null || value is not { ValueKind: JsonValueKind.Object } state ||
            !state.TryGetProperty("reader-pts", out var reader) || reader.ValueKind != JsonValueKind.Number ||
            !reader.TryGetDouble(out var seconds) || !double.IsFinite(seconds) || seconds < 0 ||
            seconds >= TimeSpan.MaxValue.TotalSeconds) return null;

        var position = TimeSpan.FromSeconds(seconds);
        foreach (var range in ranges)
            if (range.Start <= position && position <= range.End) return range.End;
        return null;
    }
}
