using Fileway.Core.Contracts;

namespace Fileway.App.Controls.Playback;

internal static class PlaybackTrackLabelPolicy
{
    // Container metadata often uses ISO 639-2/B or ISO 639-2/T for the same language.
    // Unknown forms stay verbatim rather than assigning a different language.
    private static readonly Dictionary<string, (string Chinese, string English)> Names = new(StringComparer.OrdinalIgnoreCase)
    {
        ["zh"] = ("中文", "Chinese"), ["zho"] = ("中文", "Chinese"), ["chi"] = ("中文", "Chinese"),
        ["cmn"] = ("普通话", "Mandarin"), ["yue"] = ("粤语", "Cantonese"),
        ["en"] = ("英语", "English"), ["eng"] = ("英语", "English"),
        ["ja"] = ("日语", "Japanese"), ["jpn"] = ("日语", "Japanese"),
        ["ko"] = ("韩语", "Korean"), ["kor"] = ("韩语", "Korean"),
        ["fr"] = ("法语", "French"), ["fra"] = ("法语", "French"), ["fre"] = ("法语", "French"),
        ["de"] = ("德语", "German"), ["deu"] = ("德语", "German"), ["ger"] = ("德语", "German"),
        ["es"] = ("西班牙语", "Spanish"), ["spa"] = ("西班牙语", "Spanish"),
        ["ru"] = ("俄语", "Russian"), ["rus"] = ("俄语", "Russian"),
        ["it"] = ("意大利语", "Italian"), ["ita"] = ("意大利语", "Italian"),
        ["pt"] = ("葡萄牙语", "Portuguese"), ["por"] = ("葡萄牙语", "Portuguese"),
        ["ar"] = ("阿拉伯语", "Arabic"), ["ara"] = ("阿拉伯语", "Arabic"),
        ["hi"] = ("印地语", "Hindi"), ["hin"] = ("印地语", "Hindi"),
        ["th"] = ("泰语", "Thai"), ["tha"] = ("泰语", "Thai"),
        ["vi"] = ("越南语", "Vietnamese"), ["vie"] = ("越南语", "Vietnamese"),
        ["und"] = ("语言未标注", "Language unspecified"),
    };

    internal static (string Title, string Detail) Describe(MediaTrack track, bool english) =>
        Describe(track, english, localizeDuplicate: true);

    internal static (string Title, string Detail)[] DescribeMenu(IReadOnlyList<MediaTrack> tracks, bool english)
    {
        var labels = tracks.Select(track => Describe(track, english)).ToArray();
        if (english || labels.Length < 2) return labels;

        // Only the menu can tell whether a translated title merges previously
        // distinct sibling rows. Keep both legacy strings for affected rows.
        var previous = tracks.Select(track => Describe(track, english, localizeDuplicate: false)).ToArray();
        if (labels.SequenceEqual(previous)) return labels;
        var toolTips = NewCollisions(previous, labels, static label => ToolTip(label.Title, label.Detail));
        var names = NewCollisions(previous, labels, static label => AutomationName(label.Title, label.Detail, english: false));
        for (int i = 0; i < labels.Length; i++)
        {
            var label = labels[i];
            if (label != previous[i] && (toolTips.Contains(ToolTip(label.Title, label.Detail)) ||
                names.Contains(AutomationName(label.Title, label.Detail, english: false))))
                labels[i] = previous[i];
        }
        return labels;
    }

    private static HashSet<string> NewCollisions((string Title, string Detail)[] previous,
        (string Title, string Detail)[] labels, Func<(string Title, string Detail), string> format)
    {
        var firstPreviousByLabel = new Dictionary<string, string>(StringComparer.Ordinal);
        var collisions = new HashSet<string>(StringComparer.Ordinal);
        for (int i = 0; i < labels.Length; i++)
        {
            var label = format(labels[i]);
            var preceding = format(previous[i]);
            if (firstPreviousByLabel.TryGetValue(label, out var firstPrevious))
            {
                if (!StringComparer.Ordinal.Equals(firstPrevious, preceding)) collisions.Add(label);
            }
            else firstPreviousByLabel.Add(label, preceding);
        }
        return collisions;
    }

    internal static string ToolTip(string title, string? detail) =>
        title + (string.IsNullOrWhiteSpace(detail) ? "" : " · " + detail);

    internal static string AutomationName(string title, string? detail, bool english) =>
        string.IsNullOrWhiteSpace(detail) ? title : title + (english ? ", " : "，") + detail;

    private static (string Title, string Detail) Describe(MediaTrack track, bool english, bool localizeDuplicate)
    {
        string? language = LanguageLabel(track.Language, english);
        var title = !string.IsNullOrWhiteSpace(track.Title) ? track.Title : language ?? (english ? $"Track {track.Id}" : $"轨道 {track.Id}");
        static bool Same(string? a, string? b) => string.Equals(a?.Trim(), b?.Trim(), StringComparison.OrdinalIgnoreCase);
        // In Chinese, an exact duplicate of a known, unqualified language is a
        // label. Authored titles, qualified tags and unknown/unspecified labels stay verbatim.
        if (localizeDuplicate && !english && language is not null && !Same(track.Language, "und") &&
            Names.TryGetValue(track.Language?.Trim() ?? "", out var known) &&
            (Same(title, track.Language) || Same(title, known.English)))
            title = language;

        // Suppress duplicate language detail only for an exact raw tag or exact
        // known presentation, never a substring match.
        if (language is not null && (Same(title, track.Language) || Same(title, language) ||
            (LanguageLabel(track.Language, !english) is { } alternate && Same(title, alternate))))
            language = null;
        var detail = string.Join(" · ", new[] { language, track.Codec, track.External ? english ? "External" : "外挂" : null }
            .Where(value => !string.IsNullOrWhiteSpace(value) && !string.Equals(value, title, StringComparison.OrdinalIgnoreCase)));
        return (title, detail);
    }

    internal static string? LanguageLabel(string? raw, bool english)
    {
        if (string.IsNullOrWhiteSpace(raw)) return null;
        var tag = raw.Trim();
        int separator = tag.IndexOf('-');
        var language = separator < 0 ? tag : tag[..separator];
        if (!Names.TryGetValue(language, out var name)) return raw;

        string result = english ? name.English : name.Chinese;
        if (separator < 0) return result;
        // Keep this display parser conservative: do not reduce unknown variants,
        // extensions or private tags to an apparently more specific language.
        var qualifiers = tag[(separator + 1)..].Split('-');
        if (qualifiers.Length is < 1 or > 2) return raw;
        string? script = null, region = null;
        foreach (var part in qualifiers)
        {
            if (part.Length == 4 && script is null && region is null && part.All(char.IsAsciiLetter))
                script = part;
            else if (region is null && (part.Length == 2 && part.All(char.IsAsciiLetter) ||
                                        part.Length == 3 && part.All(char.IsAsciiDigit)))
                region = part.ToUpperInvariant();
            else return raw;
        }
        if (script is not null)
        {
            bool chineseScript = language.Equals("zh", StringComparison.OrdinalIgnoreCase) ||
                language.Equals("zho", StringComparison.OrdinalIgnoreCase) ||
                language.Equals("chi", StringComparison.OrdinalIgnoreCase) ||
                language.Equals("cmn", StringComparison.OrdinalIgnoreCase) ||
                language.Equals("yue", StringComparison.OrdinalIgnoreCase);
            if (!chineseScript) return raw;
            string? scriptName = script.ToLowerInvariant() switch
            {
                "hans" => english ? "Simplified" : "简体",
                "hant" => english ? "Traditional" : "繁体",
                _ => null,
            };
            if (scriptName is null) return raw;
            result = english ? scriptName + " " + result : scriptName + result;
        }
        return region is null ? result : english ? $"{result} ({RegionLabel(region, true)})" : $"{result}（{RegionLabel(region, false)}）";
    }

    private static string RegionLabel(string region, bool english) => (region, english) switch
    {
        ("CN", false) => "中国大陆", ("CN", true) => "Mainland China",
        ("HK", false) => "香港", ("HK", true) => "Hong Kong",
        ("MO", false) => "澳门", ("MO", true) => "Macao",
        ("TW", false) => "台湾", ("TW", true) => "Taiwan",
        ("SG", false) => "新加坡", ("SG", true) => "Singapore",
        ("US", false) => "美国", ("US", true) => "US",
        ("GB", false) => "英国", ("GB", true) => "UK",
        ("BR", false) => "巴西", ("BR", true) => "Brazil",
        ("JP", false) => "日本", ("JP", true) => "Japan",
        ("KR", false) => "韩国", ("KR", true) => "Korea",
        _ => region,
    };
}
