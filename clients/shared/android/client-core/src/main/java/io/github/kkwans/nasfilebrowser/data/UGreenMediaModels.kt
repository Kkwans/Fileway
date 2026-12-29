package io.github.kkwans.nasfilebrowser.data

import org.json.JSONObject

data class UGreenConnection(
    val configured: Boolean,
    val host: String,
    val port: Int,
    val username: String,
    val revision: Long,
    val insecureSkipVerify: Boolean = true,
)

data class UGreenArtwork(val id: String, val url: String)

data class UGreenLibrary(
    val id: Long,
    val name: String,
    val videoCount: Long,
    val status: Int,
    val canView: Boolean,
)

data class UGreenLibraryPage(
    val items: List<UGreenLibrary>,
    val revision: Long?,
)

data class UGreenLibraryPreview(
    val id: Long,
    val name: String,
    val videoCount: Long,
    val posters: List<UGreenArtwork>,
    val backdrops: List<UGreenArtwork>,
)

data class UGreenVideo(
    val id: Long,
    val categoryId: String,
    val name: String,
    val year: Int,
    val score: Double,
    val type: Int,
    val durationMs: Long,
    val introduction: String,
    val tagline: String,
    val libraryId: Long,
    val clarity: Int,
    val poster: UGreenArtwork?,
    val backdrop: UGreenArtwork?,
    val sourceRevision: Long? = null,
)

data class UGreenVideoPage(
    val items: List<UGreenVideo>,
    val total: Long,
    val hasMore: Boolean,
    val revision: Long? = null,
)

data class UGreenSearchResult(
    val movies: List<UGreenVideo>,
    val tv: List<UGreenVideo>,
    val hasMore: Boolean = false,
    val revision: Long? = null,
)

data class UGreenFile(
    val id: Long,
    val name: String,
    val size: Long,
    val durationMs: Long,
    val clarity: Int,
    val clarityShow: String,
    val episode: Int,
    val season: Int = 0,
    val episodeId: Long = 0,
    val episodeName: String = "",
    val version: String = "",
)

data class UGreenActor(
    val id: Long,
    val name: String,
    val role: String,
    val department: String,
    val avatar: UGreenArtwork? = null,
)

data class UGreenDetail(
    val video: UGreenVideo,
    val actors: List<UGreenActor>,
    val files: List<UGreenFile>,
    val progressMs: Long,
    val progressFileId: Long = 0,
    val revision: Long? = null,
)

data class UGreenPlayback(val url: String, val expiresAt: String)

fun ugreenClarityLabel(value: Int): String = when (value) {
    1 -> "8K"; 2 -> "4K"; 3 -> "2K"; 4 -> "1080P"; 5 -> "720P"; 6 -> "480P"; 7 -> "360P"; else -> ""
}

fun ugreenVideoSubtitle(video: UGreenVideo): String = listOfNotNull(
    video.year.takeIf { it > 0 }?.toString(),
    video.score.takeIf { it > 0 }?.let { "绿联评分 $it" },
    ugreenClarityLabel(video.clarity).takeIf(String::isNotBlank),
).joinToString(" · ")

fun ugreenRoleLabel(value: String): String = when (value.trim().lowercase()) {
    "director", "directing" -> "导演"
    "writer", "writing" -> "编剧"
    "actor", "acting" -> "演员"
    "producer", "production" -> "制片"
    else -> value.trim()
}

fun ugreenActorRole(actor: UGreenActor): String = ugreenRoleLabel(actor.department.ifBlank { actor.role })

fun ugreenResumeMs(detail: UGreenDetail, file: UGreenFile): Long {
    if (detail.progressMs <= 0) return 0
    return if (detail.progressFileId == file.id || detail.progressFileId == 0L && detail.files.size == 1) detail.progressMs else 0
}

fun ugreenFileSubtitle(videoType: Int, file: UGreenFile): String = listOfNotNull(
    file.clarityShow.ifBlank { ugreenClarityLabel(file.clarity) },
    file.episode.takeIf { videoType == 2 && it > 0 }?.let { "第 $it 集" },
).joinToString(" · ")

internal fun parseUGreenConnection(row: JSONObject): UGreenConnection = UGreenConnection(
    configured = row.ugreenBoolean("configured"),
    host = row.ugreenOptionalText("host").orEmpty(),
    port = row.ugreenLong("port", 9443).toInt(),
    username = row.ugreenOptionalText("username").orEmpty(),
    revision = row.ugreenLong("revision", 0),
    insecureSkipVerify = if (row.has("insecureSkipVerify")) row.ugreenBoolean("insecureSkipVerify") else true,
)

internal fun parseUGreenArtwork(row: JSONObject): UGreenArtwork = UGreenArtwork(
    id = row.ugreenText("id"),
    url = row.ugreenText("url"),
)

internal fun parseUGreenLibrary(row: JSONObject): UGreenLibrary = UGreenLibrary(
    id = row.ugreenLong("media_lib_set_id"),
    name = row.ugreenText("media_name"),
    videoCount = row.ugreenLong("video_count"),
    status = row.ugreenLong("scan_status").toInt(),
    canView = row.ugreenBoolean("could_view"),
)

internal fun parseUGreenLibraryPage(row: JSONObject): UGreenLibraryPage {
    val items = row.getJSONArray("items")
    return UGreenLibraryPage((0 until items.length()).map { parseUGreenLibrary(items.getJSONObject(it)) }, row.ugreenRevision())
}

internal fun parseUGreenLibraryPreview(row: JSONObject): UGreenLibraryPreview = UGreenLibraryPreview(
    id = row.ugreenLong("id"),
    name = row.ugreenText("name"),
    videoCount = row.ugreenLong("videoCount"),
    posters = row.optJSONArray("posters")?.ugreenArtworkList().orEmpty(),
    backdrops = row.optJSONArray("backdrops")?.ugreenArtworkList().orEmpty(),
)

internal fun parseUGreenVideo(row: JSONObject): UGreenVideo = UGreenVideo(
    id = row.ugreenLong("id"),
    categoryId = row.ugreenText("categoryId"),
    name = row.ugreenText("name"),
    year = row.ugreenLong("year").toInt(),
    score = row.ugreenDouble("score"),
    type = row.ugreenLong("type").toInt(),
    durationMs = row.ugreenLong("duration") * 1000,
    introduction = row.ugreenOptionalText("introduction").orEmpty(),
    tagline = row.ugreenOptionalText("tagline").orEmpty(),
    libraryId = row.ugreenLong("libraryId"),
    clarity = row.ugreenLong("clarity").toInt(),
    poster = row.optJSONObject("poster")?.let(::parseUGreenArtwork),
    backdrop = row.optJSONObject("backdrop")?.let(::parseUGreenArtwork),
)

internal fun parseUGreenVideoPage(row: JSONObject): UGreenVideoPage = UGreenVideoPage(
    items = row.getJSONArray("items").ugreenVideoList(),
    total = row.ugreenLong("total"),
    hasMore = row.ugreenBoolean("hasMore"),
    revision = row.ugreenRevision(),
)

internal fun parseUGreenSearchResult(row: JSONObject): UGreenSearchResult = UGreenSearchResult(
    movies = row.optJSONArray("movies")?.ugreenVideoList().orEmpty(),
    tv = row.optJSONArray("tv")?.ugreenVideoList().orEmpty(),
    hasMore = row.ugreenBoolean("hasMore"),
    revision = row.ugreenRevision(),
)

internal fun parseUGreenDetail(row: JSONObject): UGreenDetail = UGreenDetail(
    video = parseUGreenVideo(row.getJSONObject("video")),
    actors = row.getJSONArray("actors").ugreenActorList(),
    files = row.getJSONArray("files").ugreenFileList(),
    progressMs = row.ugreenLong("progressMs"),
    progressFileId = row.ugreenLong("progressFileId"),
    revision = row.ugreenRevision(),
)

internal fun parseUGreenPlayback(row: JSONObject): UGreenPlayback = UGreenPlayback(
    url = row.ugreenText("url"),
    expiresAt = row.ugreenOptionalText("expiresAt").orEmpty(),
)

private fun JSONObject.ugreenText(key: String): String = optString(key).also { require(it.isNotBlank()) }
private fun JSONObject.ugreenOptionalText(key: String): String? = optString(key).takeIf { it.isNotBlank() && it != "null" }
private fun JSONObject.ugreenLong(key: String, fallback: Long = 0): Long = optLong(key, fallback)
private fun JSONObject.ugreenRevision(): Long? = if (has("revision")) optLong("revision", 0) else null
private fun JSONObject.ugreenBoolean(key: String): Boolean = optBoolean(key, false)
private fun JSONObject.ugreenDouble(key: String): Double = optDouble(key, 0.0)

private fun org.json.JSONArray.ugreenArtworkList(): List<UGreenArtwork> =
    (0 until length()).map { parseUGreenArtwork(getJSONObject(it)) }

private fun org.json.JSONArray.ugreenVideoList(): List<UGreenVideo> =
    (0 until length()).map { parseUGreenVideo(getJSONObject(it)) }

private fun org.json.JSONArray.ugreenActorList(): List<UGreenActor> =
    (0 until length()).map { index ->
        val row = getJSONObject(index)
        UGreenActor(row.ugreenLong("id"), row.ugreenText("name"), row.ugreenOptionalText("role").orEmpty(), row.ugreenOptionalText("department").orEmpty(),
            row.optJSONObject("avatar")?.let(::parseUGreenArtwork))
    }

private fun org.json.JSONArray.ugreenFileList(): List<UGreenFile> =
    (0 until length()).map { index ->
        val row = getJSONObject(index)
        UGreenFile(
            id = row.ugreenLong("id"),
            name = row.ugreenText("name"),
            size = row.ugreenLong("size"),
            durationMs = row.ugreenLong("duration") * 1000,
            clarity = row.ugreenLong("clarity").toInt(),
            clarityShow = row.ugreenOptionalText("clarityShow").orEmpty(),
            episode = row.ugreenLong("episode").toInt(),
            season = row.ugreenLong("season").toInt(),
            episodeId = row.ugreenLong("episodeId"),
            episodeName = row.ugreenOptionalText("episodeName").orEmpty(),
            version = row.ugreenOptionalText("version").orEmpty(),
        )
    }
