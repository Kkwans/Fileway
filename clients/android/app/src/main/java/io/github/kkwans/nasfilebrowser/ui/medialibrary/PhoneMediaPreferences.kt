package io.github.kkwans.nasfilebrowser.ui.medialibrary

import android.content.Context
import android.content.SharedPreferences
import io.github.kkwans.nasfilebrowser.data.MediaAccountScope
import java.io.Closeable
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray

internal enum class PhoneMediaServiceSource(val label: String, val fullLabel: String) {
    FILEWAY("栖卷影视", "自建栖卷影视中心"),
    UGREEN("绿联云", "绿联云影视中心"),
}

internal enum class MediaCenterThemeMode(val label: String, val summary: String) {
    FOLLOW_GLOBAL("跟随全局", "与软件主题保持一致"),
    DARK("深色沉浸", "始终呈现影院暗调"),
    LIGHT("浅色画廊", "始终呈现清透浅底"),
}

internal object MediaThemePreference {
    private const val PREF_FILE = "phone_media_theme_preferences"
    private const val KEY_MODE = "media_center_theme_mode"
    private val lock = Any()
    @Volatile private var flow: MutableStateFlow<MediaCenterThemeMode>? = null

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)

    private fun readMode(context: Context): MediaCenterThemeMode {
        val raw = prefs(context).getString(KEY_MODE, null)
        return MediaCenterThemeMode.entries.firstOrNull { it.name == raw }
            ?: MediaCenterThemeMode.FOLLOW_GLOBAL
    }

    private fun ensureFlow(context: Context): MutableStateFlow<MediaCenterThemeMode> {
        flow?.let { return it }
        return synchronized(lock) {
            flow ?: MutableStateFlow(readMode(context)).also { flow = it }
        }
    }

    fun observe(context: Context): StateFlow<MediaCenterThemeMode> = ensureFlow(context).asStateFlow()

    fun set(context: Context, mode: MediaCenterThemeMode) {
        prefs(context).edit().putString(KEY_MODE, mode.name).apply()
        ensureFlow(context).value = mode
    }
}

internal enum class PhoneMediaHomeSection(val label: String) {
    FEATURED("精选"),
    CONTINUE("继续观看"),
    RECENTLY_ADDED("最近添加"),
    RECENTLY_UPDATED_SERIES("最近更新剧集"),
}

/** Local presentation only. Core navigation, playback and season/episode selection are not optional. */
internal data class PhoneMediaDisplayPreferences(
    val homeSectionOrder: List<PhoneMediaHomeSection> = PhoneMediaHomeSection.entries,
    val hiddenHomeSections: Set<PhoneMediaHomeSection> = emptySet(),
    val libraryNavigationEnabled: Boolean = true,
    val libraryNavigationOrder: List<String> = emptyList(),
    val hiddenLibraryNavigation: Set<String> = emptySet(),
    val catalogView: PhoneMediaView = PhoneMediaView.POSTERS,
    val carouselAutoAdvance: Boolean = true,
    val showCardRatings: Boolean = true,
    val density: PhoneMediaDensity = PhoneMediaDensity.COMFORTABLE,
    val showOverview: Boolean = true,
    val showCredits: Boolean = true,
    val showRatings: Boolean = true,
    val showTechnical: Boolean = true,
    val showExternalLinks: Boolean = true,
    val showFiles: Boolean = true,
    val episodeNumbers: Boolean = false,
    val useStandardFont: Boolean = false,
    val activeServiceSource: PhoneMediaServiceSource = PhoneMediaServiceSource.FILEWAY,
) {
    fun isHomeSectionVisible(section: PhoneMediaHomeSection): Boolean = section !in hiddenHomeSections

    /** Library IDs absent from this response stay stored; missing access is not a deletion. */
    fun orderedLibraryIds(availableIds: List<String>): List<String> {
        val available = availableIds.filter(String::isNotBlank).distinct()
        val known = available.toSet()
        return (libraryNavigationOrder.filter { it in known } + available).distinct()
    }

    fun visibleLibraryIds(availableIds: List<String>): List<String> = if (!libraryNavigationEnabled) emptyList()
        else orderedLibraryIds(availableIds).filterNot { it in hiddenLibraryNavigation }

    fun moveLibraryNavigation(availableIds: List<String>, libraryId: String, offset: Int): PhoneMediaDisplayPreferences {
        val current = orderedLibraryIds(availableIds).toMutableList()
        val from = current.indexOf(libraryId)
        if (from < 0) return this
        val to = (from + offset).coerceIn(0, current.lastIndex)
        if (from == to) return this
        current.add(to, current.removeAt(from))
        val available = availableIds.toSet()
        val remaining = ArrayDeque(current)
        val merged = mutableListOf<String>()
        libraryNavigationOrder.distinct().forEach { id ->
            if (id !in available) merged.add(id) else if (remaining.isNotEmpty()) merged.add(remaining.removeFirst())
        }
        merged.addAll(remaining)
        return copy(libraryNavigationOrder = merged)
    }

    fun moveHomeSection(section: PhoneMediaHomeSection, offset: Int): PhoneMediaDisplayPreferences {
        val ordered = normalizedHomeOrder(homeSectionOrder).toMutableList()
        val from = ordered.indexOf(section)
        val to = (from + offset).coerceIn(0, ordered.lastIndex)
        if (from >= 0 && from != to) ordered.add(to, ordered.removeAt(from))
        return copy(homeSectionOrder = ordered)
    }
}

private const val DISPLAY_SCHEMA = 2
private const val KEY_VERSION = "schema_version"
private const val KEY_HOME_ORDER = "home_order"
private const val KEY_HOME_HIDDEN = "home_hidden"
private const val KEY_LIBRARY_NAVIGATION_ENABLED = "library_navigation_enabled"
private const val KEY_LIBRARY_NAVIGATION_ORDER = "library_navigation_order"
private const val KEY_LIBRARY_NAVIGATION_HIDDEN = "library_navigation_hidden"
private const val KEY_CATALOG_VIEW = "catalog_view"
private const val KEY_CAROUSEL_AUTO_ADVANCE = "carousel_auto_advance"
private const val KEY_CARD_RATINGS = "card_ratings"
private const val KEY_DENSITY = "card_density"
private const val KEY_OVERVIEW = "detail_overview"
private const val KEY_CREDITS = "detail_credits"
private const val KEY_RATINGS = "detail_ratings"
private const val KEY_TECHNICAL = "detail_technical"
private const val KEY_EXTERNAL = "detail_external"
private const val KEY_FILES = "detail_files"
private const val KEY_EPISODE_NUMBERS = "episode_numbers"
private const val KEY_USE_STANDARD_FONT = "use_standard_font"
private const val KEY_SERVICE_SOURCE = "active_service_source"

internal class PhoneMediaPreferenceSync {
    val writes = Mutex()
    @Volatile var writing = false
    @Volatile var lastAccepted: Map<String, Any?>? = null
    @Volatile var unresolvedRestoration: Map<String, Any?> = emptyMap()
    val observers = CopyOnWriteArraySet<() -> Unit>()
    fun publish() { observers.forEach { it() } }
}

private val preferenceScopes = ConcurrentHashMap<String, PhoneMediaPreferenceSync>()

/** Length-framed opaque IDs avoid exposing addresses or ambiguities in the file name. */
internal fun phoneMediaPreferencesName(scope: MediaAccountScope): String {
    val digest = MessageDigest.getInstance("SHA-256")
    listOf(scope.profileId, scope.sourceRevision.toString(), scope.accountKey, scope.userId.toString()).forEach { part ->
        val bytes = part.toByteArray(Charsets.UTF_8)
        digest.update(java.nio.ByteBuffer.allocate(Int.SIZE_BYTES).putInt(bytes.size).array())
        digest.update(bytes)
    }
    return "phone_media_display_" + digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

private fun normalizedHomeOrder(order: List<PhoneMediaHomeSection>): List<PhoneMediaHomeSection> =
    (order + PhoneMediaHomeSection.entries).distinct()

private fun tokens(value: Any?): List<String> = (value as? String).orEmpty().split(',').filter(String::isNotBlank)

private fun libraryIds(value: Any?): List<String> = try {
    val array = JSONArray(value as? String ?: "[]")
    (0 until array.length()).mapNotNull { (array.opt(it) as? String)?.takeIf(String::isNotBlank) }.distinct()
} catch (_: org.json.JSONException) { emptyList() }

/** Version 0 had no version marker. Missing fields are added as defaults in memory; later writes
 * touch only changed known fields, so fields from a newer version survive both edits and reset. */
internal fun readPhoneMediaDisplayPreferences(values: Map<String, *>): PhoneMediaDisplayPreferences {
    val sections = PhoneMediaHomeSection.entries.associateBy { it.name }
    val order = tokens(values[KEY_HOME_ORDER]).mapNotNull(sections::get)
    val hidden = tokens(values[KEY_HOME_HIDDEN]).mapNotNull(sections::get).toSet()
    fun flag(key: String) = values[key] as? Boolean ?: true
    return PhoneMediaDisplayPreferences(
        homeSectionOrder = normalizedHomeOrder(order), hiddenHomeSections = hidden,
        libraryNavigationEnabled = flag(KEY_LIBRARY_NAVIGATION_ENABLED),
        libraryNavigationOrder = libraryIds(values[KEY_LIBRARY_NAVIGATION_ORDER]),
        hiddenLibraryNavigation = libraryIds(values[KEY_LIBRARY_NAVIGATION_HIDDEN]).toSet(),
        catalogView = PhoneMediaView.entries.firstOrNull { it.name == values[KEY_CATALOG_VIEW] } ?: PhoneMediaView.POSTERS,
        carouselAutoAdvance = flag(KEY_CAROUSEL_AUTO_ADVANCE),
        showCardRatings = flag(KEY_CARD_RATINGS),
        density = PhoneMediaDensity.entries.firstOrNull { it.name == values[KEY_DENSITY] } ?: PhoneMediaDensity.COMFORTABLE,
        showOverview = flag(KEY_OVERVIEW), showCredits = flag(KEY_CREDITS), showRatings = flag(KEY_RATINGS),
        showTechnical = flag(KEY_TECHNICAL), showExternalLinks = flag(KEY_EXTERNAL), showFiles = flag(KEY_FILES),
        episodeNumbers = values[KEY_EPISODE_NUMBERS] as? Boolean ?: false,
        useStandardFont = values[KEY_USE_STANDARD_FONT] as? Boolean ?: false,
        activeServiceSource = PhoneMediaServiceSource.entries.firstOrNull { it.name == values[KEY_SERVICE_SOURCE] }
            ?: PhoneMediaServiceSource.FILEWAY,
    )
}

/** Keep tokens unknown to this version, including their order, while reordering known sections. */
private fun mergeSectionTokens(original: Any?, replacement: List<PhoneMediaHomeSection>): String {
    val known = PhoneMediaHomeSection.entries.map { it.name }.toSet()
    val remaining = ArrayDeque(replacement.map { it.name })
    val result = mutableListOf<String>()
    tokens(original).forEach { token ->
        if (token !in known) result.add(token)
        else if (remaining.isNotEmpty()) result.add(remaining.removeFirst())
    }
    result.addAll(remaining)
    return result.joinToString(",")
}

private fun displayChanges(
    old: PhoneMediaDisplayPreferences,
    new: PhoneMediaDisplayPreferences,
    raw: Map<String, *>,
): Map<String, Any> = buildMap {
    if (old.homeSectionOrder != new.homeSectionOrder) put(KEY_HOME_ORDER,
        mergeSectionTokens(raw[KEY_HOME_ORDER], normalizedHomeOrder(new.homeSectionOrder)))
    if (old.hiddenHomeSections != new.hiddenHomeSections) put(KEY_HOME_HIDDEN,
        mergeSectionTokens(raw[KEY_HOME_HIDDEN], PhoneMediaHomeSection.entries.filter { it in new.hiddenHomeSections }))
    if (old.libraryNavigationEnabled != new.libraryNavigationEnabled) put(KEY_LIBRARY_NAVIGATION_ENABLED, new.libraryNavigationEnabled)
    if (old.libraryNavigationOrder != new.libraryNavigationOrder) put(KEY_LIBRARY_NAVIGATION_ORDER, JSONArray(new.libraryNavigationOrder.distinct()).toString())
    if (old.hiddenLibraryNavigation != new.hiddenLibraryNavigation) put(KEY_LIBRARY_NAVIGATION_HIDDEN, JSONArray(new.hiddenLibraryNavigation.sorted()).toString())
    if (old.catalogView != new.catalogView) put(KEY_CATALOG_VIEW, new.catalogView.name)
    if (old.carouselAutoAdvance != new.carouselAutoAdvance) put(KEY_CAROUSEL_AUTO_ADVANCE, new.carouselAutoAdvance)
    if (old.showCardRatings != new.showCardRatings) put(KEY_CARD_RATINGS, new.showCardRatings)
    if (old.density != new.density) put(KEY_DENSITY, new.density.name)
    if (old.showOverview != new.showOverview) put(KEY_OVERVIEW, new.showOverview)
    if (old.showCredits != new.showCredits) put(KEY_CREDITS, new.showCredits)
    if (old.showRatings != new.showRatings) put(KEY_RATINGS, new.showRatings)
    if (old.showTechnical != new.showTechnical) put(KEY_TECHNICAL, new.showTechnical)
    if (old.showExternalLinks != new.showExternalLinks) put(KEY_EXTERNAL, new.showExternalLinks)
    if (old.showFiles != new.showFiles) put(KEY_FILES, new.showFiles)
    if (old.episodeNumbers != new.episodeNumbers) put(KEY_EPISODE_NUMBERS, new.episodeNumbers)
    if (old.useStandardFont != new.useStandardFont) put(KEY_USE_STANDARD_FONT, new.useStandardFont)
    if (old.activeServiceSource != new.activeServiceSource) put(KEY_SERVICE_SOURCE, new.activeServiceSource.name)
    if (isNotEmpty() && ((raw[KEY_VERSION] as? Int) ?: 0) < DISPLAY_SCHEMA) put(KEY_VERSION, DISPLAY_SCHEMA)
}

private fun applyDisplayFields(
    current: PhoneMediaDisplayPreferences,
    desired: PhoneMediaDisplayPreferences,
    fields: Set<String>,
): PhoneMediaDisplayPreferences = current.copy(
    homeSectionOrder = if (KEY_HOME_ORDER in fields) desired.homeSectionOrder else current.homeSectionOrder,
    hiddenHomeSections = if (KEY_HOME_HIDDEN in fields) desired.hiddenHomeSections else current.hiddenHomeSections,
    libraryNavigationEnabled = if (KEY_LIBRARY_NAVIGATION_ENABLED in fields) desired.libraryNavigationEnabled else current.libraryNavigationEnabled,
    libraryNavigationOrder = if (KEY_LIBRARY_NAVIGATION_ORDER in fields) desired.libraryNavigationOrder else current.libraryNavigationOrder,
    hiddenLibraryNavigation = if (KEY_LIBRARY_NAVIGATION_HIDDEN in fields) desired.hiddenLibraryNavigation else current.hiddenLibraryNavigation,
    catalogView = if (KEY_CATALOG_VIEW in fields) desired.catalogView else current.catalogView,
    carouselAutoAdvance = if (KEY_CAROUSEL_AUTO_ADVANCE in fields) desired.carouselAutoAdvance else current.carouselAutoAdvance,
    showCardRatings = if (KEY_CARD_RATINGS in fields) desired.showCardRatings else current.showCardRatings,
    density = if (KEY_DENSITY in fields) desired.density else current.density,
    showOverview = if (KEY_OVERVIEW in fields) desired.showOverview else current.showOverview,
    showCredits = if (KEY_CREDITS in fields) desired.showCredits else current.showCredits,
    showRatings = if (KEY_RATINGS in fields) desired.showRatings else current.showRatings,
    showTechnical = if (KEY_TECHNICAL in fields) desired.showTechnical else current.showTechnical,
    showExternalLinks = if (KEY_EXTERNAL in fields) desired.showExternalLinks else current.showExternalLinks,
    showFiles = if (KEY_FILES in fields) desired.showFiles else current.showFiles,
    episodeNumbers = if (KEY_EPISODE_NUMBERS in fields) desired.episodeNumbers else current.episodeNumbers,
    useStandardFont = if (KEY_USE_STANDARD_FONT in fields) desired.useStandardFont else current.useStandardFont,
    activeServiceSource = if (KEY_SERVICE_SOURCE in fields) desired.activeServiceSource else current.activeServiceSource,
)

private fun SharedPreferences.Editor.putValue(key: String, value: Any?): SharedPreferences.Editor = when (value) {
    null -> remove(key)
    is String -> putString(key, value)
    is Boolean -> putBoolean(key, value)
    is Int -> putInt(key, value)
    is Long -> putLong(key, value)
    is Float -> putFloat(key, value)
    is Set<*> -> putStringSet(key, value.filterIsInstance<String>().toSet())
    else -> error("Unsupported preference type")
}

/** A single route-owned instance per account. Writes are serialized across instances of that
 * account, optimistically reflected, and rolled back in memory if SharedPreferences cannot commit. */
internal class PhoneMediaPreferences internal constructor(
    private val preferences: SharedPreferences,
    private val sync: PhoneMediaPreferenceSync = PhoneMediaPreferenceSync(),
) : Closeable {
    constructor(context: Context, account: MediaAccountScope) : this(
        context.applicationContext.getSharedPreferences(phoneMediaPreferencesName(account), Context.MODE_PRIVATE),
        preferenceScopes.getOrPut(phoneMediaPreferencesName(account)) { PhoneMediaPreferenceSync() },
    )

    private val _state = MutableStateFlow(readPhoneMediaDisplayPreferences(effectiveSnapshot()))
    val state: StateFlow<PhoneMediaDisplayPreferences> = _state.asStateFlow()
    private val _saveFailed = MutableStateFlow(false)
    val saveFailed: StateFlow<Boolean> = _saveFailed.asStateFlow()
    // A failed disk commit also updates SharedPreferences' in-memory map. If even the
    // compensating edit fails, keep the last accepted values authoritative across
    // recreated stores in this process until repaired.
    private var pendingValue: PhoneMediaDisplayPreferences? = null
    private var pendingFields: Set<String> = emptySet()
    private var pendingRepair = false
    private val observer: () -> Unit = { _state.value = readPhoneMediaDisplayPreferences(effectiveSnapshot()) }
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        if (!sync.writing) observer()
    }

    init {
        sync.observers.add(observer)
        preferences.registerOnSharedPreferenceChangeListener(listener)
        if (!sync.writing) observer()
    }

    suspend fun update(change: (PhoneMediaDisplayPreferences) -> PhoneMediaDisplayPreferences): Boolean = sync.writes.withLock {
        persist(change)
    }

    suspend fun reset(): Boolean = update { PhoneMediaDisplayPreferences() }

    suspend fun retry(): Boolean = sync.writes.withLock {
        val value = pendingValue
        val fields = pendingFields
        if (value == null && !pendingRepair) return@withLock true
        persist({ current -> if (value == null) current else applyDisplayFields(current, value, fields) }, fields)
    }

    fun dismissFailure() {
        pendingValue = null
        pendingFields = emptySet()
        pendingRepair = false
        _saveFailed.value = false
    }

    private fun effectiveSnapshot(): Map<String, Any?> {
        if (sync.writing) sync.lastAccepted?.let { return it }
        return mutableMapOf<String, Any?>().apply {
            putAll(preferences.all)
            sync.unresolvedRestoration.forEach { (key, value) -> if (value == null) remove(key) else put(key, value) }
        }
    }

    private suspend fun persist(
        change: (PhoneMediaDisplayPreferences) -> PhoneMediaDisplayPreferences,
        acknowledge: Set<String> = emptySet(),
    ): Boolean = withContext(NonCancellable) {
        val raw = effectiveSnapshot()
        val before = readPhoneMediaDisplayPreferences(raw)
        val proposed = change(before).let { it.copy(homeSectionOrder = normalizedHomeOrder(it.homeSectionOrder)) }
        val changes = displayChanges(before, proposed, raw)
        val fields = changes.keys - KEY_VERSION
        val edits = sync.unresolvedRestoration + changes
        if (edits.isEmpty()) {
            pendingFields = pendingFields - acknowledge
            if (pendingFields.isEmpty()) pendingValue = null
            pendingRepair = false
            _saveFailed.value = pendingFields.isNotEmpty()
            _state.value = before
            return@withContext true
        }
        sync.lastAccepted = raw
        sync.writing = true
        _state.value = proposed
        // Once an edit starts, complete either commit or restoration even if its UI is disposed.
        val (saved, restored, cancellation) = withContext(Dispatchers.IO) {
            var cancellation: CancellationException? = null
            val committed = try {
                val editor = preferences.edit()
                edits.forEach { (key, value) -> editor.putValue(key, value) }
                editor.commit()
            } catch (failure: CancellationException) {
                cancellation = failure
                false
            } catch (_: Exception) { false }
            val rollback = if (!committed) {
                try {
                    val restore = preferences.edit()
                    edits.keys.forEach { key -> restore.putValue(key, raw[key]) }
                    restore.commit()
                } catch (failure: CancellationException) {
                    cancellation = failure
                    false
                } catch (_: Exception) { false }
            } else true
            Triple(committed, rollback, cancellation)
        }
        sync.unresolvedRestoration = if (saved || restored) emptyMap() else edits.keys.associateWith { raw[it] }
        if (saved) {
            pendingFields = pendingFields - fields - acknowledge
            if (pendingFields.isEmpty()) pendingValue = null
            pendingRepair = false
        } else if (fields.isNotEmpty()) {
            pendingValue = applyDisplayFields(pendingValue ?: before, proposed, fields)
            pendingFields = pendingFields + fields
        } else {
            pendingRepair = true
        }
        _saveFailed.value = pendingFields.isNotEmpty() || pendingRepair
        sync.writing = false
        sync.lastAccepted = null
        _state.value = if (saved) readPhoneMediaDisplayPreferences(effectiveSnapshot()) else before
        sync.publish()
        cancellation?.let { throw it }
        saved
    }

    override fun close() {
        preferences.unregisterOnSharedPreferenceChangeListener(listener)
        sync.observers.remove(observer)
    }
}
