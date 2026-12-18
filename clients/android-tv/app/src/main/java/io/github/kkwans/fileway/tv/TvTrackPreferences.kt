package io.github.kkwans.fileway.tv

import io.github.kkwans.nasfilebrowser.player.AudioSelectionCandidate
import io.github.kkwans.nasfilebrowser.player.InitialTrackPreferences

// Track metadata only. Never match the movie name, or put these labels back into track identities.
private val languageNames = buildMap<String, String> {
    fun names(display: String, vararg aliases: String) = aliases.forEach { put(it, display) }
    names("中文", "zh", "chi", "zho", "chinese")
    names("简体中文", "chs", "zh-cn", "zh-sg", "zh-hans", "zh-hans-cn", "chinese simplified", "simplified chinese")
    names("繁体中文", "cht", "zh-tw", "zh-hk", "zh-mo", "zh-hant", "zh-hant-tw", "zh-hant-hk", "chinese traditional", "traditional chinese")
    names("普通话", "cmn", "mandarin")
    names("粤语", "yue", "cantonese")
    names("中英双语", "chien", "chieng", "zhen", "zhoen", "zhoeng", "engchi", "enzh", "engzh", "engzho")
    names("中英双语（简体）", "chsen", "chseng")
    names("中英双语（繁体）", "chten", "chteng")
    names("英语", "en", "eng", "english")
    names("英语（美国）", "en-us")
    names("英语（英国）", "en-gb")
    names("日语", "ja", "jpn", "japanese", "日本語")
    names("韩语", "ko", "kor", "korean", "한국어")
    names("法语", "fr", "fra", "fre", "french")
    names("德语", "de", "deu", "ger", "german")
    names("西班牙语", "es", "spa", "spanish")
    names("俄语", "ru", "rus", "russian")
    names("意大利语", "it", "ita", "italian")
    names("葡萄牙语", "pt", "por", "portuguese")
    names("泰语", "th", "tha", "thai")
    names("越南语", "vi", "vie", "vietnamese")
    names("阿拉伯语", "ar", "ara", "arabic")
    names("印地语", "hi", "hin", "hindi")
}

private val languageToken = Regex(
    "(?<![a-z0-9])(?:" + languageNames.keys.sortedByDescending { it.length }
        .joinToString("|") { it.replace("-", "[-_]") } + ")(?![a-z0-9])", RegexOption.IGNORE_CASE)
private val languagePair = Regex("""(?:[简繁]体)?中文[\s/+&·._-]*英语|英语[\s/+&·._-]*(?:[简繁]体)?中文""")
private val subtitleFile = Regex("""\.(?:ass|ssa|srt|sub|sup|vtt|smi|sami|ttml|dfxp)$""", RegexOption.IGNORE_CASE)
private val chinese = Regex("中文|简体|繁体|簡體|繁體|简中|繁中|簡中|中字|国语|國語|普通话|粤语|粵語|华语|華語")
private val chineseEnglish = Regex("中英|英中|简英|簡英|繁英|英简|英簡|英繁")
private val english = Regex("英语|英文|英語")
private val original = Regex("""(?<![a-z0-9])original(?![a-z0-9])|(?<!非)原[声音聲]|オリジナル""", RegexOption.IGNORE_CASE)
private val commentary = Regex("""(?<![a-z0-9])commentary(?![a-z0-9])|评论|評論|解说|解說|讲评|講評""", RegexOption.IGNORE_CASE)

private fun localizeTrackTokens(value: String): String {
    val translated = languageToken.replace(value) { languageNames[it.value.lowercase().replace('_', '-')] ?: it.value }
    return languagePair.replace(translated) {
        when {
            "简体" in it.value -> "中英双语（简体）"
            "繁体" in it.value -> "中英双语（繁体）"
            else -> "中英双语"
        }
    }
}

internal fun tvTrackLanguage(language: String): String? = when (val code = language.trim().lowercase().replace('_', '-')) {
    "", "und", "unknown" -> null
    else -> languageNames[code] ?: localizeTrackTokens(language.trim())
}

internal fun tvTrackTitle(title: String, language: String): String {
    // Imported tracks can carry a literal filename, optionally followed by a SAMI language.
    val file = title.substringBeforeLast(" · ")
    if (subtitleFile.containsMatchIn(file)) {
        return if (file == title) title else "$file · " + (tvTrackLanguage(title.substringAfterLast(" · ")) ?: "语言未标注")
    }
    val name = tvTrackLanguage(language)
    val label = tvTrackLanguage(title) ?: return name ?: "语言未标注"
    if (name == null || name in label) return label
    if (name.substringBefore('（') == label) return name
    if (chineseEnglish.containsMatchIn(label) && (chinese.containsMatchIn(name) || english.containsMatchIn(name))) return label
    if (name == "中文" && chinese.containsMatchIn(label)) return label
    if (label == "中文" && chinese.containsMatchIn(name)) return name
    return "$name · $label"
}

internal object TvTrackPreferences : InitialTrackPreferences {
    override fun audioChoice(tracks: List<AudioSelectionCandidate>): Int? {
        val main = tracks.filterNot { it.role.commentary || commentary.containsMatchIn(it.label) }
        val playable = main.filter { it.supported }
        fun language(track: AudioSelectionCandidate): String? {
            val declared = tvTrackLanguage(track.language)?.substringBefore('（')?.substringBefore('-')
            if (declared != null && declared !in setOf("mul", "mis", "zxx")) return declared
            val label = localizeTrackTokens(track.label)
            return languageNames.values.firstOrNull { it in label }?.substringBefore('（')
        }
        // An unsupported original still identifies the language of another playable mix.
        val originals = main.filter { it.role.original }.ifEmpty { main.filter { original.containsMatchIn(it.label) } }
        val languages = originals.mapNotNull(::language).toSet()
        fun priority(track: AudioSelectionCandidate): Int {
            if (track in originals) return 4
            val spoken = language(track)
            return when {
                spoken in languages -> 3
                spoken == "英语" -> 2
                track.default -> 1
                else -> 0
            }
        }
        val best = playable.maxWithOrNull(compareBy<AudioSelectionCandidate> { priority(it) }.thenBy { it.default })
        return best?.takeIf { priority(it) > 0 || main.size < tracks.size }?.id
    }

    override fun subtitlePriority(language: String, label: String, default: Boolean): Int {
        if (default) return 3
        val text = tvTrackLanguage(language).orEmpty() + " " + localizeTrackTokens(label)
        if (chineseEnglish.containsMatchIn(text)) return 2
        if (!chinese.containsMatchIn(text)) return 0
        return if (english.containsMatchIn(text)) 2 else 1
    }
}

internal fun preferredTvSourceAudio(tracks: List<TvSourceTrack>): Int? =
    TvTrackPreferences.audioChoice(tracks.map { AudioSelectionCandidate(it.index, it.language, it.preferred, label = it.label) })
        ?: tracks.firstOrNull { it.preferred }?.index ?: tracks.firstOrNull()?.index

internal fun preferredTvSourceSubtitle(tracks: List<TvSourceTrack>): TvSourceTrack? {
    fun priority(track: TvSourceTrack) = TvTrackPreferences.subtitlePriority(track.language, track.label, track.preferred)
    return tracks.maxByOrNull(::priority)?.takeIf { priority(it) > 0 }
}
