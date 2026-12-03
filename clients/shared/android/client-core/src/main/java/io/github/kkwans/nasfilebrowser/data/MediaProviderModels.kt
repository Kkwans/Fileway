package io.github.kkwans.nasfilebrowser.data

import org.json.JSONObject

data class MediaProviderStatus(
    val credentialStoreAvailable: Boolean, val candidateSearchAvailable: Boolean,
    val matchConfirmationAvailable: Boolean, val networkJobsAvailable: Boolean,
    val candidatePresentationAvailable: Boolean = false,
)

enum class MediaProviderOwner { USER, INSTANCE, UNKNOWN }
enum class MediaProviderConnectionState { CONFIGURED, MISSING, UNKNOWN }

/** A configured credential is stored by the server; it has not necessarily been accepted by TMDB. */
class MediaProviderConnection internal constructor(
    val id: String, val provider: String, val owner: MediaProviderOwner, val ownerUserId: Long?,
    val state: MediaProviderConnectionState, val revision: Long, internal val scope: MediaSessionScope,
) {
    override fun toString(): String = "MediaProviderConnection(redacted)"
}

/** A continuation is valid only for the account, session and page size which produced it. */
class MediaProviderConnectionCursor internal constructor(
    private val value: String, private val scope: MediaSessionScope, private val deviceSession: String, private val limit: Int,
) {
    internal fun use(scope: MediaSessionScope, deviceSession: String, limit: Int): String {
        require(this.scope == scope && this.deviceSession == deviceSession && this.limit == limit) { "资料连接分页不属于当前会话" }
        return value
    }
    override fun toString(): String = "MediaProviderConnectionCursor(redacted)"
}
data class MediaProviderConnectionPage(val items: List<MediaProviderConnection>, val nextCursor: MediaProviderConnectionCursor?)
data class MediaProviderCheck(val connectionId: String, val revision: Long, val reachable: Boolean)

enum class MediaProviderPolicyMode(internal val wire: String) {
    LOCAL_ONLY("local_only"), LOCAL_FIRST_ONLINE("local_first_online"), ONLINE_FIRST("online_first"), UNKNOWN("")
}
data class MediaProviderPolicy(
    val libraryId: String, val mode: MediaProviderPolicyMode, val connectionId: String?,
    val language: String, val region: String, val allowEditorJobs: Boolean, val revision: Long,
    val movieMinMinutes: Int = 60, val seriesMinMinutes: Int = 10,
)

/** Credential writes deliberately have no durable journal entry; refresh after an unknown outcome. */
sealed interface MediaProviderCredentialResult {
    val scope: MediaSessionScope
    val operation: MediaOperation
    data class Success(
        override val scope: MediaSessionScope, override val operation: MediaOperation,
        val connection: MediaProviderConnection, val sessionHealth: SessionHealth?, val sessionSyncIncomplete: Boolean = false,
    ) : MediaProviderCredentialResult
    data class Failure(
        override val scope: MediaSessionScope, override val operation: MediaOperation, val error: MediaFailure,
    ) : MediaProviderCredentialResult
}

enum class MediaProviderMatchKind(internal val wire: String) { MOVIE("movie"), SERIES("series") }
data class MediaProviderDeclaredId(val provider: String, val mediaType: String?, val id: String)
data class MediaTechnicalTrack(val index: Int, val codec: String, val language: String?, val title: String?, val default: Boolean, val forced: Boolean)
data class MediaTechnicalObservation(
    val durationMs: Long, val videoCodec: String?, val videoProfile: String?, val pixelFormat: String?,
    val videoBitDepth: Int?, val width: Int?, val height: Int?, val colorTransfer: String?, val dynamicRange: String?,
    val audioTracks: List<MediaTechnicalTrack>, val subtitleTracks: List<MediaTechnicalTrack>, val formatTitle: String? = null,
)
object MediaTechnicalFormatter {
    fun badges(observation: MediaTechnicalObservation): List<String> = buildList {
        val width = observation.width
        val height = observation.height
        if (width != null && height != null && width > 0 && height > 0) add("${width}×${height}")
        observation.videoCodec?.takeIf(String::isNotBlank)?.let { add(it.uppercase()) }
        observation.videoBitDepth?.takeIf { it > 0 }?.let { add("$it-bit") }
        observation.pixelFormat?.takeIf(String::isNotBlank)?.let { add(it.uppercase()) }
        when (observation.dynamicRange) {
            "sdr" -> add("SDR")
            "pq" -> add("HDR PQ")
            "hlg" -> add("HDR HLG")
            "dolby-vision" -> add("Dolby Vision")
        }
    }

    fun lines(observation: MediaTechnicalObservation): List<String> = buildList {
        add("片长 ${(observation.durationMs + 30_000) / 60_000} 分钟")
        trackLine("音轨", observation.audioTracks)?.let(::add)
        trackLine("字幕", observation.subtitleTracks)?.let(::add)
    }

    private fun trackLine(label: String, tracks: List<MediaTechnicalTrack>): String? {
        if (tracks.isEmpty()) return null
        val codecs = tracks.map { it.codec.trim().uppercase() }.filter(String::isNotBlank).distinct()
        val languages = tracks.mapNotNull { it.language?.trim()?.lowercase() }.mapNotNull(::languageLabel).distinct()
        val languageSummary = when {
            languages.size <= 3 -> languages.joinToString(" / ")
            else -> languages.take(3).joinToString(" / ") + "等 ${languages.size} 种"
        }
        return listOf("$label ${tracks.size}", codecs.takeIf(List<String>::isNotEmpty)?.joinToString(" / "), languageSummary)
            .filterNotNull().filter(String::isNotBlank).joinToString(" · ")
    }

    private fun languageLabel(value: String): String? = when (value) {
        "eng" -> "英语"; "zho", "chi" -> "中文"; "jpn" -> "日语"; "kor" -> "韩语"
        "fra", "fre" -> "法语"; "deu", "ger" -> "德语"; "spa" -> "西班牙语"
        "ita" -> "意大利语"; "rus" -> "俄语"; else -> null
    }
}

data class MediaProviderSeasonEpisode(val season: Int, val episode: Int)
data class MediaProviderIdentificationFile(
    val filename: String, val parsedTitle: String, val year: Int?, val typeHint: String,
    val providerIds: List<MediaProviderDeclaredId>, val state: String, val issues: List<String>, val revision: Long,
    val technical: MediaTechnicalObservation? = null,
    val directoryTitle: String? = null, val directoryYear: Int? = null,
    val seasonEpisodes: List<MediaProviderSeasonEpisode> = emptyList(), val absoluteEpisodes: List<Int> = emptyList(),
    val parts: List<Int> = emptyList(), val dateHint: String? = null,
) {
    override fun toString(): String = "MediaProviderIdentificationFile(redacted)"
}
class MediaProviderIdentification internal constructor(
    val ref: MediaCatalogRef, val title: String, val structureKind: MediaItemKind, val matchState: MediaCatalogMatchState,
    val itemRevision: Long, val structureRevision: Long, val externalIds: List<MediaExternalId>,
    val externalIdsNextCursor: String?, val file: MediaProviderIdentificationFile?,
    val undoMatchRevision: Long? = null, val undoMappingRevision: String? = null,
    val year: Int? = null, val yearScope: String? = null, val requestedSeason: Int? = null, val seasonYear: Int? = null,
    val protectedFields: List<String> = emptyList(),
) {
    override fun toString(): String = "MediaProviderIdentification(redacted)"
}

/** Candidates retain the exact item revisions and connection selected for this search. */
data class MediaProviderCandidateSeason(val number: Int, val title: String?, val year: Int?)
class MediaProviderCandidate internal constructor(
    val ref: MediaCatalogRef, val kind: MediaProviderMatchKind, val externalId: String,
    val title: String, val originalTitle: String?, val year: Int?, val evidence: List<String>,
    val itemRevision: Long, val structureRevision: Long, val canConfirm: Boolean, internal val connectionId: String?,
    val candidateSetId: String = "",
    val provider: String = "tmdb", val posterEndpoint: String? = null, val cast: List<String> = emptyList(),
    val season: MediaProviderCandidateSeason? = null,
) {
    override fun toString(): String = "MediaProviderCandidate(redacted)"
}
data class MediaProviderCandidatePage(val items: List<MediaProviderCandidate>, val page: Int, val hasMore: Boolean, val candidateSetId: String = "")
data class MediaProviderMatchReceipt(
    val libraryId: String, val itemId: String, val kind: MediaProviderMatchKind, val externalId: String, val itemRevision: Long,
)
data class MediaProviderUndoReceipt(val libraryId: String, val itemId: String, val itemRevision: Long, val restored: Boolean)
data class MediaOnlineMatch(
    val provider: String, val kind: MediaProviderMatchKind, val externalId: String, val fetchedAt: Long,
    val decisionSource: String = "", val language: String = "", val region: String = "", val evidence: List<String> = emptyList(),
)

data class MediaMetadataRefreshPreview(
    val currentLanguage: String, val targetLanguage: String, val changedFields: List<String>,
    val protectedFields: List<String>, val preservedFields: List<String>, val canRefresh: Boolean,
)

data class MediaMetadataRefreshLibraryPreview(
    val libraryId: String, val targetLanguage: String, val region: String, val mode: String,
    val policyRevision: Long, val matchedItems: Int, val languageMismatchItems: Int,
    val episodeMetadataItems: Int, val alreadyCurrentItems: Int, val lockedItems: Int, val explicitClearItems: Int,
    val nfoPreservedItems: Int, val protectedFields: Map<String, Int>, val preservedFields: Map<String, Int>,
    val currentLanguages: Map<String, Int>, val fieldChangesRequireItemPreview: Boolean, val canRefresh: Boolean,
)

data class MediaMetadataRefreshJob(
    val jobId: String, val libraryId: String, val status: String, val failureCode: String,
    val generation: Long, val language: String, val region: String, val total: Long,
    val refreshed: Long, val alreadyCurrent: Long, val preserved: Long, val sourceChanged: Long,
    val failed: Long, val pending: Long, val undone: Long,
)

data class MediaMetadataRefreshJobResult(val jobId: String)
data class MediaMetadataRefreshUndoResult(val jobId: String, val undone: Long)

internal fun requireProviderConnectionId(value: String) {
    require(value.matches(Regex("pc_[0-9a-f]{32}"))) { "资料连接标识无效" }
}

internal fun requireProviderExternalId(value: String) {
    val number = value.toLongOrNull()
    require(number != null && number > 0 && number.toString() == value) { "资料条目标识无效" }
}

internal fun requireProviderPolicy(mode: MediaProviderPolicyMode, connectionId: String?, language: String, region: String,
    movieMinMinutes: Int = 60, seriesMinMinutes: Int = 10) {
    require(mode != MediaProviderPolicyMode.UNKNOWN)
    connectionId?.let(::requireProviderConnectionId)
    require(mode == MediaProviderPolicyMode.LOCAL_ONLY || connectionId != null)
    require(language.isEmpty() || language.matches(Regex("[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8}){0,2}")))
    require(region.isEmpty() || region.matches(Regex("[A-Z]{2}")))
    require(movieMinMinutes in 1..1440 && seriesMinMinutes in 1..1440)
}

private fun JSONObject.providerText(key: String, maxBytes: Int = 4096): String =
    (get(key) as? String ?: error("在线资料响应无效")).also { require(it.toByteArray(Charsets.UTF_8).size <= maxBytes) }
private fun JSONObject.providerOptionalText(key: String, maxBytes: Int = 4096): String? =
    if (!has(key) || isNull(key)) null else providerText(key, maxBytes)
private fun JSONObject.providerLong(key: String, minimum: Long = 0): Long {
    val number = (get(key) as? Number)?.toString()?.toLongOrNull()
    require(number != null && number >= minimum) { "在线资料响应无效" }
    return number
}
private fun JSONObject.providerBoolean(key: String): Boolean = get(key) as? Boolean ?: error("在线资料响应无效")
private fun JSONObject.providerOptionalObject(key: String): JSONObject? =
    if (!has(key) || isNull(key)) null else getJSONObject(key)
private fun JSONObject.providerStrings(key: String, maxItems: Int, maxBytes: Int = 512): List<String> {
    if (!has(key) || isNull(key)) return emptyList()
    val values = getJSONArray(key)
    require(values.length() <= maxItems)
    return (0 until values.length()).map { index ->
        (values.get(index) as? String ?: error("在线资料响应无效")).also { require(it.toByteArray(Charsets.UTF_8).size <= maxBytes) }
    }
}

internal fun parseProviderStatus(row: JSONObject): MediaProviderStatus = MediaProviderStatus(
    row.providerBoolean("credentialStoreAvailable"), row.providerBoolean("candidateSearchAvailable"),
    row.providerBoolean("matchConfirmationAvailable"), row.providerBoolean("networkJobsAvailable"),
    if (row.has("candidatePresentationAvailable")) row.providerBoolean("candidatePresentationAvailable") else false,
)

internal fun parseProviderConnection(row: JSONObject, scope: MediaSessionScope): MediaProviderConnection {
    val id = row.providerText("id", 64).also(::requireProviderConnectionId)
    val owner = when (row.providerText("ownerKind", 32)) {
        "user" -> MediaProviderOwner.USER; "instance" -> MediaProviderOwner.INSTANCE; else -> MediaProviderOwner.UNKNOWN
    }
    val userId = if (row.has("ownerUserId") && !row.isNull("ownerUserId")) row.providerLong("ownerUserId", 1) else null
    if (owner == MediaProviderOwner.USER) require(userId != null)
    val state = when (row.providerText("status", 32)) {
        "configured" -> MediaProviderConnectionState.CONFIGURED; "missing" -> MediaProviderConnectionState.MISSING
        else -> MediaProviderConnectionState.UNKNOWN
    }
    return MediaProviderConnection(id, row.providerText("provider", 64), owner, userId, state, row.providerLong("revision", 1), scope)
}

internal fun parseProviderCheck(row: JSONObject, connectionId: String): MediaProviderCheck {
    val id = row.providerText("connectionId", 64).also(::requireProviderConnectionId)
    require(id == connectionId && row.providerBoolean("reachable"))
    return MediaProviderCheck(id, row.providerLong("revision", 1), true)
}

internal fun parseProviderPolicy(row: JSONObject): MediaProviderPolicy {
    val library = row.providerText("libraryId", 200).also(::requireMediaRouteId)
    val mode = MediaProviderPolicyMode.entries.firstOrNull { it != MediaProviderPolicyMode.UNKNOWN && it.wire == row.providerText("mode", 32) }
        ?: MediaProviderPolicyMode.UNKNOWN
    val connection = row.providerOptionalText("connectionId", 64)?.also(::requireProviderConnectionId)
    val language = row.providerText("language", 64).ifEmpty { "zh-CN" }
    val region = row.providerText("region", 2).ifEmpty { "CN" }
    val movieMinMinutes = if (row.has("movieMinMinutes")) row.providerLong("movieMinMinutes", 1).toInt() else 60
    val seriesMinMinutes = if (row.has("seriesMinMinutes")) row.providerLong("seriesMinMinutes", 1).toInt() else 10
    require(movieMinMinutes <= 1440 && seriesMinMinutes <= 1440)
    if (mode != MediaProviderPolicyMode.UNKNOWN) requireProviderPolicy(mode, connection, language, region, movieMinMinutes, seriesMinMinutes)
    return MediaProviderPolicy(library, mode, connection, language, region, row.providerBoolean("allowEditorJobs"), row.providerLong("revision"), movieMinMinutes, seriesMinMinutes)
}

private fun providerKind(value: String): MediaProviderMatchKind = when (value) {
    "movie" -> MediaProviderMatchKind.MOVIE; "series" -> MediaProviderMatchKind.SERIES
    else -> error("在线资料类型无效")
}

private fun JSONObject.requireProviderRef(ref: MediaCatalogRef) {
    val actual = getJSONObject("ref")
    require(actual.providerText("libraryId", 200) == ref.libraryId && actual.providerText("itemId", 200) == ref.itemId)
}

internal fun parseProviderIdentification(row: JSONObject, ref: MediaCatalogRef): MediaProviderIdentification {
    row.requireProviderRef(ref)
    val kind = when (row.providerText("structureKind", 32)) {
        "movie" -> MediaItemKind.MOVIE; "series" -> MediaItemKind.SERIES; "season" -> MediaItemKind.SEASON
        "episode" -> MediaItemKind.EPISODE; "video" -> MediaItemKind.VIDEO; else -> MediaItemKind.UNKNOWN
    }
    val state = when (row.providerText("matchState", 64)) {
        "unmatched" -> MediaCatalogMatchState.UNMATCHED; "local_confirmed" -> MediaCatalogMatchState.LOCAL_CONFIRMED
        "provider_confirmed" -> MediaCatalogMatchState.PROVIDER_CONFIRMED; "needs_review" -> MediaCatalogMatchState.NEEDS_REVIEW
        else -> MediaCatalogMatchState.UNKNOWN
    }
    val ids = row.getJSONArray("externalIds")
    require(ids.length() <= 20)
    val file = row.providerOptionalObject("file")?.let { file ->
        val year = if (file.has("year") && !file.isNull("year")) file.providerLong("year", 1).also { require(it <= 9999) }.toInt() else null
        val providerIds = if (file.has("providerIds") && !file.isNull("providerIds")) file.getJSONArray("providerIds") else null
        require(providerIds == null || providerIds.length() <= 128)
        val technical = file.providerOptionalObject("technical")?.let(::parseMediaTechnicalObservation)
        fun numbers(key: String, max: Int): List<Int> {
            if (!file.has(key) || file.isNull(key)) return emptyList()
            val values = file.getJSONArray(key)
            require(values.length() <= 128)
            return (0 until values.length()).map { index ->
                val value = (values.get(index) as? Number)?.toString()?.toIntOrNull()
                require(value != null && value in 0..max); value
            }
        }
        val positions = if (file.has("seasonEpisodes") && !file.isNull("seasonEpisodes")) file.getJSONArray("seasonEpisodes") else null
        require(positions == null || positions.length() <= 128)
        val seasonEpisodes = (0 until (positions?.length() ?: 0)).map { index ->
            val position = requireNotNull(positions).getJSONObject(index)
            MediaProviderSeasonEpisode(position.providerLong("season").also { require(it <= 999) }.toInt(),
                position.providerLong("episode").also { require(it <= 9999) }.toInt())
        }
        MediaProviderIdentificationFile(file.providerText("filename", 8192), file.providerText("parsedTitle", 4096), year,
            file.providerText("typeHint", 64), (0 until (providerIds?.length() ?: 0)).map { i ->
                val id = requireNotNull(providerIds).getJSONObject(i)
                MediaProviderDeclaredId(id.providerText("provider", 64), id.providerOptionalText("mediaType", 64), id.providerText("id", 256))
            }, file.providerText("state", 64), file.providerStrings("issues", 128), file.providerLong("revision", 1), technical,
            file.providerOptionalText("directoryTitle", 4096),
            if (file.has("directoryYear") && !file.isNull("directoryYear")) file.providerLong("directoryYear", 1).also { require(it <= 9999) }.toInt() else null,
            seasonEpisodes, numbers("absoluteEpisodes", 9999), numbers("parts", 9999), file.providerOptionalText("dateHint", 64))
    }
    fun optionalInt(key: String, minimum: Long, maximum: Long): Int? =
        if (row.has(key) && !row.isNull(key)) row.providerLong(key, minimum).also { require(it <= maximum) }.toInt() else null
    val yearScope = row.providerOptionalText("yearScope", 32)?.also { require(it in setOf("work", "season", "unresolved")) }
    val requestedSeason = optionalInt("requestedSeason", 0, 999)
    val seasonYear = optionalInt("seasonYear", 1000, 9999)
    require(yearScope != "season" || requestedSeason != null && seasonYear != null)
    return MediaProviderIdentification(ref, row.providerText("title", 4096), kind, state, row.providerLong("itemRevision", 1),
        row.providerLong("structureRevision", 1), (0 until ids.length()).map { index ->
            parseMediaExternalId(ids.getJSONObject(index)).also {
                require(it.provider.toByteArray(Charsets.UTF_8).size <= 64 && it.entityKind.toByteArray(Charsets.UTF_8).size <= 64 && it.value.toByteArray(Charsets.UTF_8).size <= 256)
            }
        },
        row.providerOptionalText("externalIdsNextCursor", 256)?.also(::mediaCursor), file,
        if (row.has("undoMatchRevision")) row.providerLong("undoMatchRevision", 1) else null,
        row.providerOptionalText("undoMappingRevision", 200)?.also(::requireMediaRouteId),
        optionalInt("year", 1, 9999), yearScope, requestedSeason, seasonYear, row.providerStrings("protectedFields", 128, 128))
}

internal fun parseMediaTechnicalObservation(row: JSONObject): MediaTechnicalObservation {
    val duration = row.providerLong("durationMs", 1).also { require(it <= 604_800_000) }
    fun optionalInt(key: String, maximum: Int): Int? = if (row.has(key) && !row.isNull(key)) row.providerLong(key).also { require(it <= maximum) }.toInt() else null
    fun tracks(key: String): List<MediaTechnicalTrack> {
        if (!row.has(key) || row.isNull(key)) return emptyList()
        val values = row.getJSONArray(key)
        require(values.length() <= 64)
        return (0 until values.length()).map { index ->
            val track = values.getJSONObject(index)
            MediaTechnicalTrack(track.providerLong("index").toInt(), track.providerText("codec", 128),
                track.providerOptionalText("language", 32), track.providerOptionalText("title", 256),
                track.optBoolean("default", false), track.optBoolean("forced", false))
        }
    }
    val range = row.providerOptionalText("dynamicRange", 128)
    require(range == null || range in setOf("unknown", "sdr", "pq", "hlg", "dolby-vision"))
    return MediaTechnicalObservation(duration, row.providerOptionalText("videoCodec", 128), row.providerOptionalText("videoProfile", 128),
        row.providerOptionalText("pixelFormat", 128), optionalInt("videoBitDepth", 16), optionalInt("width", 16384), optionalInt("height", 16384),
        row.providerOptionalText("colorTransfer", 128), range, tracks("audioTracks"), tracks("subtitleTracks"), row.providerOptionalText("formatTitle", 4096))
}

internal fun parseProviderUndoReceipt(row: JSONObject) = MediaProviderUndoReceipt(
    row.providerText("libraryId", 200).also(::requireMediaRouteId),
    row.providerText("itemId", 200).also(::requireMediaRouteId),
    row.providerLong("itemRevision", 1), row.providerBoolean("restored"),
)

internal fun parseProviderCandidates(
    row: JSONObject, identification: MediaProviderIdentification, kind: MediaProviderMatchKind, page: Int, connectionId: String?,
): MediaProviderCandidatePage {
    row.requireProviderRef(identification.ref)
    require(row.providerLong("itemRevision", 1) == identification.itemRevision &&
        row.providerLong("structureRevision", 1) == identification.structureRevision && row.providerLong("page", 1) == page.toLong())
    val more = row.providerBoolean("hasMore")
    require(!more || page < 500)
    val rows = row.getJSONArray("items")
    require(rows.length() <= 100)
    val candidateSetId = row.providerOptionalText("candidateSetId", 200)?.also(::requireMediaRouteId) ?: ""
    val items = (0 until rows.length()).map { index ->
        val candidate = rows.getJSONObject(index)
        val provider = candidate.providerText("provider", 64)
        require(provider == "tmdb" && providerKind(candidate.providerText("kind", 32)) == kind)
        val id = candidate.providerText("externalId", 32).also(::requireProviderExternalId)
        val year = if (candidate.has("year") && !candidate.isNull("year")) candidate.providerLong("year", 1).also { require(it <= 9999) }.toInt() else null
        val canConfirm = when (kind) {
            MediaProviderMatchKind.MOVIE -> identification.structureKind in setOf(MediaItemKind.MOVIE, MediaItemKind.VIDEO)
            MediaProviderMatchKind.SERIES -> identification.structureKind == MediaItemKind.SERIES
        }
        val poster = candidate.providerOptionalText("posterEndpoint", 1024)?.also {
            require(candidateSetId.isNotBlank() && it == "/api/media-library/v1/libraries/${identification.ref.libraryId}/items/${identification.ref.itemId}/match-candidates/$candidateSetId/${kind.wire}/$id/poster")
        }
        val cast = candidate.providerStrings("cast", 3, 512).also { names -> require(names.all { it.isNotBlank() && it.none(Char::isISOControl) }) }
        val season = candidate.providerOptionalObject("season")?.let { value ->
            require(kind == MediaProviderMatchKind.SERIES)
            MediaProviderCandidateSeason(value.providerLong("number").also { require(it <= 999) }.toInt(),
                value.providerOptionalText("title", 512)?.also { require(it.none(Char::isISOControl)) },
                if (value.has("year") && !value.isNull("year")) value.providerLong("year", 1).also { require(it <= 9999) }.toInt() else null)
        }
        MediaProviderCandidate(identification.ref, kind, id, candidate.providerText("title", 4096), candidate.providerOptionalText("originalTitle", 4096),
            year, candidate.providerStrings("evidence", 32, 128), identification.itemRevision, identification.structureRevision, canConfirm, connectionId,
            candidateSetId, provider, poster, cast, season)
    }
    return MediaProviderCandidatePage(items, page, more, candidateSetId)
}

internal fun parseProviderMatchReceipt(row: JSONObject): MediaProviderMatchReceipt = MediaProviderMatchReceipt(
    row.providerText("libraryId", 200).also(::requireMediaRouteId), row.providerText("itemId", 200).also(::requireMediaRouteId),
    providerKind(row.providerText("kind", 32)), row.providerText("externalId", 32).also(::requireProviderExternalId), row.providerLong("itemRevision", 1),
)

internal fun parseMediaOnlineMatch(row: JSONObject): MediaOnlineMatch {
    val provider = row.providerText("provider", 64)
    require(provider == "tmdb")
    return MediaOnlineMatch(provider, providerKind(row.providerText("kind", 32)),
        row.providerText("externalId", 32).also(::requireProviderExternalId), row.providerLong("fetchedAt"),
        row.providerOptionalText("decisionSource", 32) ?: "", row.providerOptionalText("language", 64) ?: "",
        row.providerOptionalText("region", 2) ?: "", row.providerStrings("evidence", 32, 128))
}

internal fun parseMetadataRefreshPreview(row: JSONObject): MediaMetadataRefreshPreview = MediaMetadataRefreshPreview(
    row.providerText("currentLanguage", 64), row.providerText("targetLanguage", 64),
    row.providerStrings("changedFields", 64, 128), row.providerStrings("protectedFields", 64, 128),
    row.providerStrings("preservedFields", 64, 128), row.providerBoolean("canRefresh"),
)

private fun JSONObject.providerCount(key: String): Int = providerLong(key).also {
    require(it <= Int.MAX_VALUE.toLong()) { "在线资料响应无效" }
}.toInt()

private fun JSONObject.providerCountMap(key: String): Map<String, Int> {
    val values = getJSONObject(key)
    val result = linkedMapOf<String, Int>()
    for (name in values.keys()) {
        result[name] = values.providerCount(name).also { require(it >= 0) { "在线资料响应无效" } }
    }
    return result
}

internal fun parseMetadataRefreshLibraryPreview(row: JSONObject): MediaMetadataRefreshLibraryPreview = MediaMetadataRefreshLibraryPreview(
    row.providerText("libraryId", 200).also(::requireMediaRouteId), row.providerText("targetLanguage", 64),
    row.providerText("region", 2), row.providerText("mode", 32), row.providerLong("policyRevision"),
    row.providerCount("matchedItems"), row.providerCount("languageMismatchItems"),
    if (row.has("episodeMetadataItems")) row.providerCount("episodeMetadataItems") else 0, row.providerCount("alreadyCurrentItems"),
    row.providerCount("lockedItems"), row.providerCount("explicitClearItems"), row.providerCount("nfoPreservedItems"),
    row.providerCountMap("protectedFields"), row.providerCountMap("preservedFields"), row.providerCountMap("currentLanguages"),
    row.providerBoolean("fieldChangesRequireItemPreview"), row.providerBoolean("canRefresh"),
)

internal fun parseMetadataRefreshJob(row: JSONObject): MediaMetadataRefreshJob = MediaMetadataRefreshJob(
    row.providerText("jobId", 200).also(::requireMediaRouteId), row.providerText("libraryId", 200).also(::requireMediaRouteId),
    row.providerText("status", 32), row.providerOptionalText("failureCode", 128).orEmpty(), row.providerLong("generation"),
    row.providerText("language", 64), row.providerText("region", 2), row.providerLong("total"), row.providerLong("refreshed"),
    row.providerLong("alreadyCurrent"), row.providerLong("preserved"), row.providerLong("sourceChanged"), row.providerLong("failed"),
    row.providerLong("pending"), row.providerLong("undone"),
)

internal fun parseMetadataRefreshJobResult(row: JSONObject): MediaMetadataRefreshJobResult =
    MediaMetadataRefreshJobResult(row.providerText("jobId", 200).also(::requireMediaRouteId))

internal fun parseMetadataRefreshUndoResult(row: JSONObject): MediaMetadataRefreshUndoResult = MediaMetadataRefreshUndoResult(
    row.providerText("jobId", 200).also(::requireMediaRouteId), row.providerLong("undone", 0),
)
