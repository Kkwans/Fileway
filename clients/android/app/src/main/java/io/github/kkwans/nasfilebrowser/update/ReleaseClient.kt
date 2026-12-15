package io.github.kkwans.nasfilebrowser.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.coroutines.resumeWithException

internal data class ReleaseCatalog(val releases: List<AppRelease>, val complete: Boolean, val warning: String? = null)

internal data class CachedReleaseCatalog(val etag: String, val json: String)

internal interface ReleaseCatalogCache {
    fun load(): CachedReleaseCatalog?
    fun save(etag: String, json: String)
}

internal class ReleaseClient(
    private val serverBaseUrl: String? = null,
    private val cache: ReleaseCatalogCache? = null,
    private val apiReleasesUrl: String = "${UpdatePolicy.RELEASES}&page=1",
    private val atomFeedUrl: String = UpdatePolicy.RELEASES_ATOM,
    private val expandedAssetsBaseUrl: String = UpdatePolicy.EXPANDED_ASSETS,
    private val downloadOrigin: String = "https://github.com",
    private val resolveAssetSize: (suspend (String) -> Long?)? = null,
    httpClient: OkHttpClient? = null,
) {
    private val client = httpClient ?: OkHttpClient.Builder()
        .cache(null)
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .build()

    private val redirectClient = client.newBuilder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .build()

    suspend fun catalog(onProgress: (String) -> Unit = {}): ReleaseCatalog = withContext(Dispatchers.IO) {
        var lastFailure: Exception? = null

        try {
            onProgress("正在从 GitHub Releases 获取最新版本…")
            return@withContext fetchGitHubApi(onProgress)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            lastFailure = failure
        }

        try {
            onProgress("正在从 GitHub Releases 获取最新版本…")
            return@withContext fetchGitHubAtom()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            lastFailure = failure
        }

        val base = serverBaseUrl?.trimEnd('/')?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        if (base != null) {
            try {
                onProgress("GitHub 暂不可达，正在从 NAS 兜底源获取…")
                return@withContext fetchProxy(base)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                lastFailure = failure
            }
        }

        throw IOException("检查更新失败，请检查网络连接后重试", lastFailure)
    }

    private suspend fun fetchGitHubApi(onProgress: (String) -> Unit = {}): ReleaseCatalog {
        val cached = cache?.load()
        val builder = Request.Builder()
            .url(apiReleasesUrl)
            .header("User-Agent", USER_AGENT)
            .header("Cache-Control", "no-cache")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", GITHUB_API_VERSION)
        if (cached != null && cached.etag.isNotBlank()) {
            builder.header("If-None-Match", cached.etag)
        }

        return awaitResponse(client, builder.build()).use { response ->
            if (response.code == 304) {
                val cachedReleases = cached?.let { runCatching { parseReleases(it.json) }.getOrNull() }.orEmpty()
                if (cachedReleases.isEmpty()) throw IOException("缓存的更新目录为空")
                onProgress("已通过本地缓存校验版本")
                return@use ReleaseCatalog(cachedReleases.distinctBy { it.tag }, true)
            }
            check(response.code != 429 && !(response.code == 403 && response.header("X-RateLimit-Remaining") == "0")) {
                "更新服务暂时限流"
            }
            check(response.isSuccessful) { "更新服务暂不可用（HTTP ${response.code}）" }
            val json = readBody(response, MAX_CATALOG_BYTES).toString(Charsets.UTF_8)
            val releases = parseReleases(json)
            if (releases.isEmpty()) throw IOException("发布目录中没有手机版本")
            val etag = response.header("ETag")?.trim()?.takeIf { it.isNotEmpty() }
            if (etag != null) {
                cache?.save(etag, json)
            }
            ReleaseCatalog(releases.distinctBy { it.tag }, true)
        }
    }

    private suspend fun fetchGitHubAtom(): ReleaseCatalog {
        val atomRequest = Request.Builder()
            .url(atomFeedUrl)
            .header("User-Agent", USER_AGENT)
            .header("Cache-Control", "no-cache")
            .header("Accept", "application/atom+xml, application/xml, text/xml")
            .build()

        val xml = awaitResponse(client, atomRequest).use { response ->
            check(response.isSuccessful) { "更新页面暂不可用（HTTP ${response.code}）" }
            readBody(response, MAX_CATALOG_BYTES).toString(Charsets.UTF_8)
        }

        val parsed = parseAtomReleases(xml)
        if (parsed.isEmpty()) throw IOException("发布目录中没有手机版本")

        val sorted = parsed.sortedWith(
            compareByDescending<AppRelease> { UpdatePolicy.releaseVersion(it)!! }
                .thenBy { it.preview },
        )
        // Fetch expanded_assets for the newest release of each channel (stable & preview)
        // while keeping older entries for release history.
        val targetTags = sorted.groupBy { it.preview }.values.mapNotNull { it.firstOrNull()?.tag }.toSet()
        val enriched = sorted.map { release ->
            if (release.tag !in targetTags) {
                release
            } else {
                val assets = runCatching { fetchExpandedAssets(release.tag) }.getOrDefault(emptyList())
                release.copy(assets = assets)
            }
        }
        if (enriched.none { it.assets.isNotEmpty() }) {
            throw IOException("未找到可用的安装包资源")
        }
        return ReleaseCatalog(enriched.distinctBy { it.tag }, true)
    }

    private suspend fun fetchExpandedAssets(tag: String): List<UpdateAsset> {
        val url = "${expandedAssetsBaseUrl.trimEnd('/')}/$tag"
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Cache-Control", "no-cache")
            .header("Accept", "text/html,application/xhtml+xml")
            .build()

        val html = awaitResponse(client, request).use { response ->
            check(response.isSuccessful) { "资源列表暂不可用（HTTP ${response.code}）" }
            readBody(response, MAX_CATALOG_BYTES).toString(Charsets.UTF_8)
        }

        val candidates = parseExpandedAssets(html, tag, downloadOrigin)
        if (candidates.isEmpty()) return emptyList()

        return candidates.map { candidate ->
            val exactSize = headAssetSize(candidate.url)
            val resolvedSize = exactSize ?: candidate.approxSize ?: 0L
            UpdateAsset(
                id = stableAssetId(candidate.url),
                name = candidate.name,
                url = candidate.url,
                size = resolvedSize,
            )
        }
    }

    private suspend fun headAssetSize(url: String): Long? {
        val resolver = resolveAssetSize
        if (resolver != null) {
            return runCatching { resolver(url) }
                .getOrNull()
                ?.takeIf { it in 1..UpdatePolicy.MAX_APK_BYTES }
        }
        val request = Request.Builder()
            .url(url)
            .head()
            .header("User-Agent", USER_AGENT)
            .build()
        return runCatching {
            awaitResponse(redirectClient, request).use { response ->
                if (!response.isSuccessful) return@use null
                response.header("Content-Length")
                    ?.toLongOrNull()
                    ?.takeIf { it in 1..UpdatePolicy.MAX_APK_BYTES }
            }
        }.getOrNull()
    }

    private suspend fun fetchProxy(base: String): ReleaseCatalog {
        val request = Request.Builder()
            .url("$base/api/app-updates/releases?refresh=1")
            .header("User-Agent", USER_AGENT)
            .header("Cache-Control", "no-cache")
            .build()

        val releases = awaitResponse(client, request).use { response ->
            check(response.isSuccessful) { "更新服务暂不可用（HTTP ${response.code}）" }
            val json = readBody(response, MAX_CATALOG_BYTES).toString(Charsets.UTF_8)
            parseReleases(json)
        }
        if (releases.isEmpty()) throw IOException("服务器没有返回手机版本")
        val rewritten = releases.map { rel ->
            rel.copy(assets = rel.assets.map { asset ->
                val encoded = URLEncoder.encode(asset.url, "UTF-8")
                asset.copy(url = "$base/api/app-updates/download?url=$encoded")
            })
        }
        return ReleaseCatalog(rewritten.distinctBy { it.tag }, true)
    }

    /** The continuation owns the whole response, including body reads, so cancellation closes it. */
    private suspend fun awaitResponse(targetClient: OkHttpClient, request: Request): Response {
        val call = targetClient.newCall(request)
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(IOException("检查更新失败，请检查网络连接后重试", e))
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    if (!continuation.isActive) {
                        response.close()
                        return
                    }
                    continuation.resume(response) { _, value, _ -> value.close() }
                }
            })
        }
    }

    private fun readBody(response: Response, limit: Int): ByteArray {
        check(limit > 0) { "更新信息超过读取预算" }
        return response.body?.byteStream()?.use { stream ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                check(output.size() + count <= limit) { "更新信息超过读取预算" }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        } ?: error("更新信息为空")
    }

    private companion object {
        const val USER_AGENT = "Fileway-Android-Update"
        const val GITHUB_API_VERSION = "2022-11-28"
        const val MAX_CATALOG_BYTES = 4 * 1024 * 1024
    }
}

internal data class ParsedExpandedAsset(val name: String, val url: String, val approxSize: Long?)

private val EXPANDED_ASSET_REGEX = Regex(
    """<a\b[^>]*\bhref\s*=\s*["']([^"']+/releases/download/([^/"']+)/([^"'/?#]+\.[aA][pP][kK]))["'][^>]*>""",
    RegexOption.IGNORE_CASE,
)
private val EXPANDED_SIZE_REGEX = Regex(
    """\b(\d+(?:\.\d+)?)\s*(Bytes?|KB|KiB|MB|MiB|GB|GiB)\b""",
    RegexOption.IGNORE_CASE,
)

internal fun parseExpandedAssets(html: String, tag: String, downloadOrigin: String): List<ParsedExpandedAsset> {
    val origin = downloadOrigin.trimEnd('/')
    val seen = linkedSetOf<String>()
    val assets = mutableListOf<ParsedExpandedAsset>()
    for (match in EXPANDED_ASSET_REGEX.findAll(html)) {
        val href = match.groupValues[1]
        val urlTag = match.groupValues[2]
        val name = match.groupValues[3]
        if (urlTag != tag) continue
        val isAbsolute = href.startsWith("http://") || href.startsWith("https://")
        val normalizedPath = if (isAbsolute) href.substringAfter("://").substringAfter('/', "") else href.trimStart('/')
        if (!normalizedPath.startsWith("Kkwans/Fileway/releases/download/", ignoreCase = true)) continue
        val url = if (isAbsolute) href else "$origin/${href.trimStart('/')}"
        if (!seen.add(url)) continue
        val windowEnd = minOf(html.length, match.range.last + 1 + 1200)
        val snippet = html.substring(match.range.last + 1, windowEnd).substringBefore("</li>")
        assets += ParsedExpandedAsset(name = name, url = url, approxSize = parseHumanSize(snippet))
    }
    return assets
}

internal fun parseHumanSize(text: String): Long? {
    val match = EXPANDED_SIZE_REGEX.find(text) ?: return null
    val value = match.groupValues[1].toDoubleOrNull() ?: return null
    val multiplier = when (match.groupValues[2].lowercase()) {
        "b", "byte", "bytes" -> 1.0
        "kb" -> 1000.0
        "kib" -> 1024.0
        "mb" -> 1000.0 * 1000.0
        "mib" -> 1024.0 * 1024.0
        "gb" -> 1000.0 * 1000.0 * 1000.0
        "gib" -> 1024.0 * 1024.0 * 1024.0
        else -> return null
    }
    val bytes = (value * multiplier).toLong()
    return bytes.takeIf { it in 1..UpdatePolicy.MAX_APK_BYTES }
}

internal fun stableAssetId(url: String): Long {
    val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
    var value = 0L
    for (index in 0 until 8) {
        value = (value shl 8) or (digest[index].toLong() and 0xffL)
    }
    val positive = value and Long.MAX_VALUE
    return if (positive == 0L) 1L else positive
}

internal fun parseAtomReleases(xml: String): List<AppRelease> {
    val factory = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        isExpandEntityReferences = false
        setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
    }
    val document = factory.newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)))
    val entries = document.getElementsByTagName("entry")
    val releases = mutableListOf<AppRelease>()
    for (index in 0 until entries.length) {
        val entry = entries.item(index) as? Element ?: continue
        val tag = extractAtomTag(entry) ?: continue
        val version = UpdatePolicy.tagVersion(tag) ?: continue
        val previewRevision = UpdatePolicy.tagRevision(tag)
        val preview = tag.startsWith("android-preview-") || previewRevision != null
        val rawNotes = extractAtomNotes(entry)
        val release = AppRelease(
            tag = tag,
            version = version,
            notes = rawNotes.take(64 * 1024),
            preview = preview,
            assets = emptyList(),
            previewRevision = previewRevision,
            notesTruncated = rawNotes.length > 64 * 1024,
        )
        if (UpdatePolicy.releaseVersion(release) != null) {
            releases += release
        }
    }
    return releases
}

private fun extractAtomTag(entry: Element): String? {
    val links = entry.getElementsByTagName("link")
    for (index in 0 until links.length) {
        val link = links.item(index) as? Element ?: continue
        val rel = link.getAttribute("rel")
        if (rel.isEmpty() || rel == "alternate") {
            val href = link.getAttribute("href")
            val marker = "/releases/tag/"
            val pos = href.indexOf(marker)
            if (pos >= 0) {
                val tag = href.substring(pos + marker.length)
                    .substringBefore('?')
                    .substringBefore('#')
                    .trimEnd('/')
                if (tag.isNotEmpty()) return tag
            }
        }
    }
    val ids = entry.getElementsByTagName("id")
    val idText = ids.item(0)?.textContent?.trim().orEmpty()
    return idText.substringAfterLast('/').takeIf { it.isNotEmpty() }
}

private fun extractAtomNotes(entry: Element): String {
    val contents = entry.getElementsByTagName("content")
    val raw = contents.item(0)?.textContent.orEmpty()
    if (raw.isBlank()) return ""
    return raw
        .replace(Regex("(?i)<br\\s*/?>"), "\n")
        .replace(Regex("(?i)</(?:p|li|h[1-6]|div)>"), "\n")
        .replace(Regex("(?i)<li[^>]*>"), "- ")
        .replace(Regex("<[^>]+>"), "")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&nbsp;", " ")
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()
}

internal fun parseReleases(json: String): List<AppRelease> {
    val list = JSONArray(json)
    return (0 until list.length()).mapNotNull { index ->
        val item = list.optJSONObject(index) ?: return@mapNotNull null
        if (item.optBoolean("draft", true)) return@mapNotNull null
        val tag = item.optString("tag_name"); val version = UpdatePolicy.tagVersion(tag) ?: return@mapNotNull null
        val assets = item.optJSONArray("assets") ?: JSONArray()
        val notes = if (item.isNull("body")) "" else item.optString("body")
        AppRelease(tag, version, notes.take(64 * 1024), item.optBoolean("prerelease", true),
            (0 until assets.length()).mapNotNull { n -> assets.optJSONObject(n)?.takeIf { it.optString("state") == "uploaded" }?.let {
                UpdateAsset(it.optLong("id"), it.optString("name"), it.optString("browser_download_url"), it.optLong("size"))
            } }, previewRevision = UpdatePolicy.tagRevision(tag), notesTruncated = notes.length > 64 * 1024 || item.optBoolean("fileway_notes_truncated", false)).takeIf { UpdatePolicy.releaseVersion(it) != null }
    }
}

internal fun AppUpdate.serialize(): String = JSONObject().put("tag_name", release.tag).put("draft", false)
    .put("prerelease", release.preview).put("body", release.notes).put("fileway_notes_truncated", release.notesTruncated).put("assets", JSONArray().put(JSONObject()
        .put("id", asset.id).put("name", asset.name).put("browser_download_url", asset.url).put("size", asset.size).put("state", "uploaded"))).toString()
