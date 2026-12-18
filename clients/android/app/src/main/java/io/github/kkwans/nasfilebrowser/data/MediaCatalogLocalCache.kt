package io.github.kkwans.nasfilebrowser.data

import android.content.Context
import android.util.LruCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

private const val MEDIA_CATALOG_CACHE_DIR = "media-catalog-cache"
private const val MEDIA_CATALOG_MAX_DISK_BYTES = 32L * 1024L * 1024L
private const val MEDIA_CATALOG_EVICT_TARGET_BYTES = 28L * 1024L * 1024L

/**
 * Two-layer cache for media catalog projections:
 * 1. In-memory [LruCache] for synchronous 0ms reads on navigation/back.
 * 2. Scope-isolated JSON disk persistence under `filesDir/media-catalog-cache/<scopeHash>/`
 *    with a 32MB total cap, oldest-first auto-eviction, and fault-tolerant parsing.
 */
class MediaCatalogLocalCache(
    context: Context,
    private val scope: CoroutineScope,
) {
    private val rootDir = File(context.filesDir, MEDIA_CATALOG_CACHE_DIR)
    private val diskLock = Mutex()
    // Live catalog references carry an owner and a generation. Only serialized
    // data can cross a new login, because deserialization rebinds every ref.
    private fun liveKey(session: MediaSessionScope) =
        "${scopeHash(session)}|${session.generation}|${session.owner.length}:${session.owner}"

    @Volatile private var invalidation = 0L

    // Queue disk work in submission order before switching dispatcher. This also
    // fences cache clears behind older writes and ahead of subsequent reads.
    private fun enqueueDisk(block: () -> Unit) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            diskLock.withLock { withContext(Dispatchers.IO) { block() } }
        }
    }

    private val homeMemory = LruCache<String, MediaCatalogHome>(8)
    private val catalogMemory = LruCache<String, List<MediaCatalogCard>>(48)
    private val detailMemory = LruCache<String, MediaCatalogDetail.Complete>(96)
    private val episodesMemory = LruCache<String, List<MediaCatalogEpisode>>(96)
    private val collectionsMemory = LruCache<String, List<MediaCatalogCollection>>(32)

    // --- Synchronous 0ms memory reads ---

    fun peekHome(sessionScope: MediaSessionScope): MediaCatalogHome? =
        homeMemory.get(liveKey(sessionScope))

    fun peekCatalog(
        sessionScope: MediaSessionScope,
        libraryId: String?,
        kind: String,
        sort: MediaCatalogSort,
        filterKey: String = "",
    ): List<MediaCatalogCard>? =
        catalogMemory.get(catalogKey(liveKey(sessionScope), libraryId, kind, sort, filterKey))

    fun peekDetail(sessionScope: MediaSessionScope, itemId: String): MediaCatalogDetail.Complete? =
        detailMemory.get(detailKey(liveKey(sessionScope), itemId))

    fun peekEpisodes(
        sessionScope: MediaSessionScope,
        itemId: String,
        seasonId: String,
    ): List<MediaCatalogEpisode>? =
        episodesMemory.get(episodesKey(liveKey(sessionScope), itemId, seasonId))

    private fun collectionKey(hash: String, libraryId: String?) = "$hash|" + (libraryId ?: "*")
    private fun collectionFile(hash: String, libraryId: String?) =
        File(scopeDir(hash), "collections-${sha256(collectionKey(hash, libraryId))}.json")

    fun peekCollections(sessionScope: MediaSessionScope, libraryId: String?): List<MediaCatalogCollection>? =
        collectionsMemory.get(collectionKey(liveKey(sessionScope), libraryId))

    private fun episodeFile(hash: String, itemId: String, seasonId: String) =
        File(scopeDir(hash), "episodes_${sha256("$itemId\u0000$seasonId").take(24)}.json")

    /** Remove only the rejected resource, including snapshots from earlier
     * sessions of this account. Disk work shares the same queue as backfills. */
    fun invalidateDetail(session: MediaSessionScope, itemId: String) {
        val hash = scopeHash(session)
        invalidation++
        detailMemory.snapshot().keys.filter { it.startsWith("$hash|") && it.endsWith("|$itemId") }
            .forEach { detailMemory.remove(it) }
        enqueueDisk { File(scopeDir(hash), "detail_${sha256(itemId).take(24)}.json").delete() }
        invalidateEpisodes(session, itemId)
    }

    fun invalidateEpisodes(session: MediaSessionScope, itemId: String, seasonId: String? = null) {
        val hash = scopeHash(session)
        invalidation++
        episodesMemory.snapshot().keys.filter {
            it.startsWith("$hash|") && it.substringBeforeLast('|').endsWith("|$itemId") &&
                (seasonId == null || it.endsWith("|$seasonId"))
        }.forEach { episodesMemory.remove(it) }
        enqueueDisk {
            if (seasonId != null) {
                episodeFile(hash, itemId, seasonId).delete()
            } else {
                // Older snapshots hash series and season together. Recover the
                // season from the first row and verify the exact file name before
                // removing it. A season ID alone is not unique across libraries.
                scopeDir(hash).listFiles()?.filter { it.name.startsWith("episodes_") && it.extension == "json" }
                    ?.forEach { file ->
                        val first = runCatching {
                            JSONObject(file.readText()).getJSONArray("items").optJSONObject(0)
                        }.getOrNull() ?: return@forEach
                        val season = first.optString("seasonId")
                        if (file == episodeFile(hash, itemId, season)) file.delete()
                    }
            }
        }
    }

    fun invalidateCollection(session: MediaSessionScope, ref: MediaCatalogCollectionRef) {
        val hash = scopeHash(session)
        invalidation++
        collectionsMemory.snapshot().forEach { (key, groups) ->
            if (key.startsWith("$hash|") && groups.any { it.ref == ref }) {
                collectionsMemory.put(key, groups.filterNot { it.ref == ref })
            }
        }
        enqueueDisk {
            // The same preview can appear in both the library and all-libraries index.
            collectionFile(hash, ref.libraryId).delete()
            collectionFile(hash, null).delete()
        }
    }

    // --- Suspend reads with disk backfill ---

    suspend fun getHome(repository: MediaLibraryRepository): MediaCatalogHome? {
        val hash = scopeHash(repository.scope)
        val key = liveKey(repository.scope)
        homeMemory.get(key)?.let { return it }
        val loaded = readFromDisk(File(scopeDir(hash), "home.json")) { json ->
            deserializeHome(json, repository)
        } ?: return null
        homeMemory.get(key)?.let { return it }
        homeMemory.put(key, loaded)
        return loaded
    }

    suspend fun getCatalog(
        repository: MediaLibraryRepository,
        libraryId: String?,
        kind: String,
        sort: MediaCatalogSort,
        filterKey: String = "",
    ): List<MediaCatalogCard>? {
        val hash = scopeHash(repository.scope)
        val memKey = catalogKey(liveKey(repository.scope), libraryId, kind, sort, filterKey)
        catalogMemory.get(memKey)?.let { return it }
        val fileName = "catalog_${sha256("${libraryId.orEmpty()}\u0000$kind\u0000${sort.name}\u0000$filterKey").take(24)}.json"
        val loaded = readFromDisk(File(scopeDir(hash), fileName)) { json ->
            deserializeCardList(json.getJSONArray("items"), repository)
        } ?: return null
        catalogMemory.get(memKey)?.let { return it }
        catalogMemory.put(memKey, loaded)
        return loaded
    }

    suspend fun getDetail(repository: MediaLibraryRepository, itemId: String): MediaCatalogDetail.Complete? {
        val hash = scopeHash(repository.scope)
        val memKey = detailKey(liveKey(repository.scope), itemId)
        detailMemory.get(memKey)?.let { return it }
        val fileName = "detail_${sha256(itemId).take(24)}.json"
        val loaded = readFromDisk(File(scopeDir(hash), fileName)) { json ->
            deserializeDetail(json, repository)
        } ?: return null
        detailMemory.get(memKey)?.let { return it }
        detailMemory.put(memKey, loaded)
        return loaded
    }

    suspend fun getEpisodes(
        repository: MediaLibraryRepository,
        itemId: String,
        seasonId: String,
    ): List<MediaCatalogEpisode>? {
        val hash = scopeHash(repository.scope)
        val memKey = episodesKey(liveKey(repository.scope), itemId, seasonId)
        episodesMemory.get(memKey)?.let { return it }
        val loaded = readFromDisk(episodeFile(hash, itemId, seasonId)) { json ->
            deserializeEpisodes(json.getJSONArray("items"), repository)
        } ?: return null
        episodesMemory.get(memKey)?.let { return it }
        episodesMemory.put(memKey, loaded)
        return loaded
    }

    suspend fun getCollections(repository: MediaLibraryRepository, libraryId: String?): List<MediaCatalogCollection>? {
        val hash = scopeHash(repository.scope)
        val key = collectionKey(liveKey(repository.scope), libraryId)
        collectionsMemory.get(key)?.let { return it }
        val loaded = readFromDisk(collectionFile(hash, libraryId)) { json ->
            deserializeCollections(json.getJSONArray("items"), repository)
        } ?: return null
        collectionsMemory.get(key)?.let { return it }
        collectionsMemory.put(key, loaded)
        return loaded
    }

    // --- Write-through memory + async disk persistence ---

    fun putHome(repository: MediaLibraryRepository, value: MediaCatalogHome) {
        val hash = scopeHash(repository.scope)
        homeMemory.put(liveKey(repository.scope), value)
        persistAsync(File(scopeDir(hash), "home.json")) { serializeHome(value, repository) }
    }

    fun putCatalog(
        repository: MediaLibraryRepository,
        libraryId: String?,
        kind: String,
        sort: MediaCatalogSort,
        filterKey: String = "",
        items: List<MediaCatalogCard>,
    ) {
        val hash = scopeHash(repository.scope)
        val memKey = catalogKey(liveKey(repository.scope), libraryId, kind, sort, filterKey)
        val snapshot = items.toList()
        catalogMemory.put(memKey, snapshot)
        val fileName = "catalog_${sha256("${libraryId.orEmpty()}\u0000$kind\u0000${sort.name}\u0000$filterKey").take(24)}.json"
        persistAsync(File(scopeDir(hash), fileName)) {
            JSONObject().put("items", serializeCardList(snapshot, repository))
        }
    }

    fun putDetail(repository: MediaLibraryRepository, itemId: String, value: MediaCatalogDetail.Complete) {
        val hash = scopeHash(repository.scope)
        detailMemory.put(detailKey(liveKey(repository.scope), itemId), value)
        val fileName = "detail_${sha256(itemId).take(24)}.json"
        persistAsync(File(scopeDir(hash), fileName)) { serializeDetail(value, repository) }
    }

    fun putEpisodes(
        repository: MediaLibraryRepository,
        itemId: String,
        seasonId: String,
        items: List<MediaCatalogEpisode>,
    ) {
        val hash = scopeHash(repository.scope)
        val snapshot = items.toList()
        episodesMemory.put(episodesKey(liveKey(repository.scope), itemId, seasonId), snapshot)
        persistAsync(episodeFile(hash, itemId, seasonId)) {
            JSONObject().put("items", serializeEpisodes(snapshot, repository))
        }
    }

    fun putCollections(repository: MediaLibraryRepository, libraryId: String?, items: List<MediaCatalogCollection>) {
        val hash = scopeHash(repository.scope)
        val snapshot = items.toList()
        collectionsMemory.put(collectionKey(liveKey(repository.scope), libraryId), snapshot)
        persistAsync(collectionFile(hash, libraryId)) {
            JSONObject().put("items", serializeCollections(snapshot, repository))
        }
    }

    fun clearScope(sessionScope: MediaSessionScope) {
        val hash = scopeHash(sessionScope)
        invalidation++
        removePrefixed(homeMemory, "$hash|")
        removePrefixed(collectionsMemory, "$hash|")
        removePrefixed(catalogMemory, "$hash|")
        removePrefixed(detailMemory, "$hash|")
        removePrefixed(episodesMemory, "$hash|")
        enqueueDisk { runCatching { scopeDir(hash).deleteRecursively() } }
    }

    fun clearAll() {
        invalidation++
        homeMemory.evictAll()
        catalogMemory.evictAll()
        detailMemory.evictAll()
        episodesMemory.evictAll()
        collectionsMemory.evictAll()
        enqueueDisk { runCatching { rootDir.deleteRecursively() } }
    }

    // --- Internal disk I/O & eviction ---

    private fun <V : Any> removePrefixed(cache: LruCache<String, V>, prefix: String) {
        cache.snapshot().keys.filter { it.startsWith(prefix) }.forEach { cache.remove(it) }
    }

    private suspend fun <T> readFromDisk(file: File, parse: (JSONObject) -> T?): T? {
        val before = invalidation
        val result = diskLock.withLock {
            withContext(Dispatchers.IO) {
                if (!file.isFile) return@withContext null
                runCatching { parse(JSONObject(file.readText())) }.getOrNull()
            }
        }
        currentCoroutineContext().ensureActive()
        return if (before == invalidation) result else null
    }

    private fun persistAsync(file: File, serialize: () -> JSONObject) = enqueueDisk {
        runCatching {
            val parent = file.parentFile ?: return@runCatching
            if (!parent.isDirectory && !parent.mkdirs()) return@runCatching
            val temp = File(parent, "${file.name}.tmp")
            try {
                temp.writeText(serialize().toString())
                temp.renameTo(file)
            } finally {
                if (temp.exists()) temp.delete()
            }
            evictIfNeededLocked()
        }
    }

    private fun evictIfNeededLocked() {
        if (!rootDir.isDirectory) return
        val files = rootDir.walkTopDown()
            .filter { it.isFile && !it.name.endsWith(".tmp") }
            .toMutableList()
        var total = files.sumOf { it.length() }
        if (total <= MEDIA_CATALOG_MAX_DISK_BYTES) return
        files.sortBy { it.lastModified() }
        for (candidate in files) {
            if (total <= MEDIA_CATALOG_EVICT_TARGET_BYTES) break
            val size = candidate.length()
            if (candidate.delete()) {
                total -= size
            }
        }
    }

    private fun scopeHash(sessionScope: MediaSessionScope): String = sha256(
        "${sessionScope.account.profileId}\u0000${sessionScope.account.sourceRevision}\u0000${sessionScope.account.accountKey}\u0000${sessionScope.account.userId}"
    ).take(32)

    private fun scopeDir(hash: String): File = File(rootDir, hash)

    private fun catalogKey(
        scopeHash: String,
        libraryId: String?,
        kind: String,
        sort: MediaCatalogSort,
        filterKey: String,
    ): String = "$scopeHash|${libraryId.orEmpty()}|$kind|${sort.name}|$filterKey"

    private fun detailKey(scopeHash: String, itemId: String): String = "$scopeHash|$itemId"

    private fun episodesKey(scopeHash: String, itemId: String, seasonId: String): String = "$scopeHash|$itemId|$seasonId"

    private fun sha256(input: String): String = MessageDigest.getInstance("SHA-256")
        .digest(input.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 255) }

    // --- JSON Serialization / Deserialization ---

    private fun serializeHome(home: MediaCatalogHome, repository: MediaLibraryRepository): JSONObject =
        JSONObject()
            .put("schemaVersion", home.schemaVersion)
            .put("state", home.state.name)
            .put("libraries", JSONArray().apply {
                home.libraries.forEach { lib ->
                    put(
                        JSONObject()
                            .put("id", lib.id)
                            .put("name", lib.name)
                            .put("revision", lib.revision)
                            .put("role", lib.role.name)
                            .put("archived", lib.archived)
                            .put("contentKind", lib.contentKind.name)
                    )
                }
            })
            .put("hero", home.hero?.let { serializeHomeRow(it, repository) } ?: JSONObject.NULL)
            .put("rows", JSONArray().apply {
                home.rows.forEach { put(serializeHomeRow(it, repository)) }
            })
            .put("capabilities", JSONObject().apply {
                home.capabilities.forEach { (k, v) -> put(k, v) }
            })
            .put("actions", serializeActions(home.actions))
            .put("queryCapabilities", home.queryCapabilities?.let { qc ->
                JSONObject()
                    .put("sorts", JSONArray(qc.sorts.map { it.name }))
                    .put("directions", JSONArray(qc.directions.map { it.name }))
                    .put("filters", JSONArray(qc.filters.toList()))
                    .put("facets", qc.facets)
                    .put("favorites", qc.favorites)
            } ?: JSONObject.NULL)

    private fun deserializeHome(json: JSONObject, repository: MediaLibraryRepository): MediaCatalogHome? = runCatching {
        val librariesJson = json.getJSONArray("libraries")
        val libraries = (0 until librariesJson.length()).map { i ->
            val o = librariesJson.getJSONObject(i)
            MediaLibrarySummary(
                id = o.getString("id"),
                name = o.getString("name"),
                revision = o.getLong("revision"),
                role = MediaLibraryRole.valueOf(o.getString("role")),
                archived = o.getBoolean("archived"),
                contentKind = runCatching { MediaLibraryKind.valueOf(o.getString("contentKind")) }.getOrDefault(MediaLibraryKind.MIXED),
            )
        }
        val hero = json.optJSONObject("hero")?.let { deserializeHomeRow(it, repository) }
        val rowsJson = json.getJSONArray("rows")
        val rows = (0 until rowsJson.length()).mapNotNull { i ->
            deserializeHomeRow(rowsJson.getJSONObject(i), repository)
        }
        val capsJson = json.getJSONObject("capabilities")
        val capabilities = capsJson.keys().asSequence().associateWith { capsJson.getBoolean(it) }
        val actions = deserializeActions(json.getJSONObject("actions")) ?: return null
        val queryCapabilities = json.optJSONObject("queryCapabilities")?.let { qc ->
            MediaCatalogQueryCapabilities(
                sorts = qc.getJSONArray("sorts").toStringList().mapNotNull { runCatching { MediaCatalogSort.valueOf(it) }.getOrNull() }.toSet(),
                directions = qc.getJSONArray("directions").toStringList().mapNotNull { runCatching { MediaCatalogDirection.valueOf(it) }.getOrNull() }.toSet(),
                filters = qc.getJSONArray("filters").toStringList().toSet(),
                facets = qc.getBoolean("facets"),
                favorites = qc.getBoolean("favorites"),
            )
        }
        MediaCatalogHome(
            schemaVersion = json.getLong("schemaVersion"),
            state = MediaCatalogHomeState.valueOf(json.getString("state")),
            libraries = libraries,
            hero = hero,
            rows = rows,
            capabilities = capabilities,
            actions = actions,
            queryCapabilities = queryCapabilities,
        )
    }.getOrNull()

    private fun serializeHomeRow(row: MediaCatalogHomeRow, repository: MediaLibraryRepository): JSONObject =
        JSONObject()
            .put("id", row.id.name)
            .put("kind", row.kind)
            .put("state", row.state.name)
            .put("items", serializeCardList(row.items, repository))
            .put("hasMore", row.hasMore)
            .put("revision", row.revision)

    private fun deserializeHomeRow(json: JSONObject, repository: MediaLibraryRepository): MediaCatalogHomeRow? = runCatching {
        MediaCatalogHomeRow(
            id = runCatching { MediaCatalogRowId.valueOf(json.getString("id")) }.getOrDefault(MediaCatalogRowId.UNKNOWN),
            kind = json.getString("kind"),
            state = MediaCatalogPageState.valueOf(json.getString("state")),
            items = deserializeCardList(json.getJSONArray("items"), repository),
            nextCursor = null,
            hasMore = json.getBoolean("hasMore"),
            revision = json.getString("revision"),
            continuing = emptyList(),
        )
    }.getOrNull()

    private fun serializeCardList(items: List<MediaCatalogCard>, repository: MediaLibraryRepository): JSONArray =
        JSONArray().apply { items.forEach { put(serializeCard(it, repository)) } }

    private fun deserializeCardList(array: JSONArray, repository: MediaLibraryRepository): List<MediaCatalogCard> =
        (0 until array.length()).mapNotNull { deserializeCard(array.getJSONObject(it), repository) }

    private fun serializeCard(card: MediaCatalogCard, repository: MediaLibraryRepository): JSONObject =
        JSONObject()
            .put("libraryId", card.ref.libraryId)
            .put("itemId", card.ref.itemId)
            .put("revision", card.revision)
            .put("structureKind", card.structureKind.name)
            .put("contentCategories", JSONArray(card.contentCategories))
            .put("matchState", card.matchState.name)
            .put("title", card.title)
            .put("originalTitle", card.originalTitle ?: JSONObject.NULL)
            .put("year", card.year ?: JSONObject.NULL)
            .put("displayMode", card.displayMode.name)
            .put("artwork", card.artwork?.let { serializeArtwork(it, repository) } ?: JSONObject.NULL)
            .put("backdrop", card.backdrop?.let { serializeArtwork(it, repository) } ?: JSONObject.NULL)
            .put("primaryRating", card.primaryRating?.let { r ->
                JSONObject()
                    .put("provider", r.provider)
                    .put("metric", r.metric.name)
                    .put("value", r.value)
                    .put("scale", r.scale)
                    .put("audience", r.audience ?: JSONObject.NULL)
                    .put("count", r.count ?: JSONObject.NULL)
                    .put("countKind", r.countKind ?: JSONObject.NULL)
                    .put("countPrecision", r.countPrecision ?: JSONObject.NULL)
            } ?: JSONObject.NULL)
            .put("duration", card.duration?.let { d ->
                JSONObject()
                    .put("seconds", d.seconds)
                    .put("basis", d.basis)
                    .put("editionId", d.editionId ?: JSONObject.NULL)
            } ?: JSONObject.NULL)
            .put("episodes", card.episodes?.let { e ->
                JSONObject()
                    .put("collected", e.collected ?: JSONObject.NULL)
                    .put("available", e.available ?: JSONObject.NULL)
                    .put("specials", e.specials ?: JSONObject.NULL)
                    .put("unmappedFileCount", e.unmappedFileCount ?: JSONObject.NULL)
                    .put("total", e.total ?: JSONObject.NULL)
                    .put("totalBasis", e.totalBasis ?: JSONObject.NULL)
                    .put("orderId", e.orderId ?: JSONObject.NULL)
                    .put("state", e.state.name)
                    .put("totalSource", e.totalSource ?: JSONObject.NULL)
                    .put("totalAsOf", e.totalAsOf ?: JSONObject.NULL)
                    .put("hasEndpoint", e.hasEndpoint)
            } ?: JSONObject.NULL)
            .put("availability", card.availability.name)
            .put("metadataState", card.metadataState.name)
            .put("firstAddedAt", card.firstAddedAt)
            .put("seriesUpdatedAt", card.seriesUpdatedAt ?: JSONObject.NULL)
            .put("size", card.size ?: JSONObject.NULL)
            .put("extension", card.extension ?: JSONObject.NULL)
            .put("actions", serializeActions(card.actions))
            .put("userState", card.userState?.let { u ->
                JSONObject()
                    .put("favorite", u.favorite)
                    .put("manualWatched", u.manualWatched ?: JSONObject.NULL)
                    .put("revision", u.revision)
                    .put("watchResetRevision", u.watchResetRevision)
            } ?: JSONObject.NULL)
            .put("countries", JSONArray(card.countries))
            .put("effectiveWatchState", card.effectiveWatchState?.name ?: JSONObject.NULL)
            .put("officialCollection", card.officialCollection?.let { c ->
                JSONObject()
                    .put("libraryId", c.ref.libraryId)
                    .put("collectionId", c.ref.collectionId)
                    .put("name", c.name)
            } ?: JSONObject.NULL)

    private fun deserializeCard(json: JSONObject, repository: MediaLibraryRepository): MediaCatalogCard? = runCatching {
        val ref = repository.catalogRef(json.getString("libraryId"), json.getString("itemId"))
        val actions = deserializeActions(json.getJSONObject("actions")) ?: return null
        MediaCatalogCard(
            ref = ref,
            revision = json.getLong("revision"),
            structureKind = MediaItemKind.valueOf(json.getString("structureKind")),
            contentCategories = json.getJSONArray("contentCategories").toStringList(),
            matchState = MediaCatalogMatchState.valueOf(json.getString("matchState")),
            title = json.getString("title"),
            originalTitle = json.optNullableString("originalTitle"),
            year = json.optNullableLong("year"),
            displayMode = MediaCatalogDisplayMode.valueOf(json.getString("displayMode")),
            artwork = json.optJSONObject("artwork")?.let { deserializeArtwork(it, repository) },
            primaryRating = json.optJSONObject("primaryRating")?.let { r ->
                MediaCatalogRating(
                    provider = r.getString("provider"),
                    metric = MediaRatingMetric.valueOf(r.getString("metric")),
                    value = r.getDouble("value"),
                    scale = r.getDouble("scale"),
                    audience = r.optNullableString("audience"),
                    count = r.optNullableLong("count"),
                    countKind = r.optNullableString("countKind"),
                    countPrecision = r.optNullableString("countPrecision"),
                )
            },
            duration = json.optJSONObject("duration")?.let { d ->
                MediaCatalogDuration(
                    seconds = d.getDouble("seconds"),
                    basis = d.getString("basis"),
                    editionId = d.optNullableString("editionId"),
                )
            },
            episodes = json.optJSONObject("episodes")?.let { e ->
                MediaCatalogEpisodeCounts(
                    collected = e.optNullableLong("collected"),
                    available = e.optNullableLong("available"),
                    specials = e.optNullableLong("specials"),
                    unmappedFileCount = e.optNullableLong("unmappedFileCount"),
                    total = e.optNullableLong("total"),
                    totalBasis = e.optNullableString("totalBasis"),
                    orderId = e.optNullableString("orderId"),
                    state = MediaCatalogCountState.valueOf(e.getString("state")),
                    totalSource = e.optNullableString("totalSource"),
                    totalAsOf = e.optNullableLong("totalAsOf"),
                    hasEndpoint = e.getBoolean("hasEndpoint"),
                )
            },
            availability = MediaCatalogAvailability.valueOf(json.getString("availability")),
            metadataState = MediaCatalogMetadataState.valueOf(json.getString("metadataState")),
            firstAddedAt = json.getLong("firstAddedAt"),
            seriesUpdatedAt = json.optNullableLong("seriesUpdatedAt"),
            size = json.optNullableLong("size"),
            extension = json.optNullableString("extension"),
            actions = actions,
            backdrop = json.optJSONObject("backdrop")?.let { deserializeArtwork(it, repository) },
            userState = json.optJSONObject("userState")?.let { u ->
                MediaCatalogUserState(
                    favorite = u.getBoolean("favorite"),
                    manualWatched = if (u.isNull("manualWatched")) null else u.getBoolean("manualWatched"),
                    revision = u.getLong("revision"),
                    watchResetRevision = u.getLong("watchResetRevision"),
                )
            },
            countries = json.optJSONArray("countries")?.toStringList().orEmpty(),
            effectiveWatchState = json.optNullableString("effectiveWatchState")?.let { MediaCatalogEffectiveWatchState.valueOf(it) },
            officialCollection = json.optJSONObject("officialCollection")?.let { c ->
                MediaOfficialCollection(
                    ref = MediaCatalogCollectionRef(c.getString("libraryId"), c.getString("collectionId")),
                    name = c.getString("name"),
                )
            },
        )
    }.getOrNull()

    private fun serializeDetail(complete: MediaCatalogDetail.Complete, repository: MediaLibraryRepository): JSONObject {
        val d = complete.detail
        val item = d.item
        val detailJson = JSONObject()
            .put("item", JSONObject()
                .put("id", item.id)
                .put("libraryId", item.libraryId)
                .put("kind", item.kind.name)
                .put("parentId", item.parentId ?: JSONObject.NULL)
                .put("title", item.title)
                .put("revision", item.revision)
                .put("createdAt", item.createdAt)
                .put("sourceState", item.sourceState.name)
                .put("metadataState", item.metadataState.name)
            )
            .put("metadataRevision", d.metadataRevision)
            .put("fields", JSONObject().apply {
                d.fields.forEach { (k, f) ->
                    put(k, JSONObject()
                        .put("values", JSONArray(f.values))
                        .put("source", f.source.name)
                        .put("locked", f.locked)
                        .put("explicitClear", f.explicitClear)
                        .put("revision", f.revision)
                    )
                }
            })
            .put("credits", JSONObject()
                .put("revision", d.credits.revision)
                .put("nextCursor", d.credits.nextCursor ?: JSONObject.NULL)
                .put("items", JSONArray().apply {
                    d.credits.items.forEach { c ->
                        put(JSONObject()
                            .put("id", c.id)
                            .put("personId", c.personId)
                            .put("name", c.name)
                            .put("kind", c.kind)
                            .put("role", c.role)
                            .put("roles", JSONArray(c.roles))
                            .put("position", c.position)
                            .put("portraitEndpoint", c.portraitEndpoint ?: JSONObject.NULL)
                        )
                    }
                })
            )
            .put("ratings", JSONObject()
                .put("revision", d.ratings.revision)
                .put("nextCursor", d.ratings.nextCursor ?: JSONObject.NULL)
                .put("items", JSONArray().apply {
                    d.ratings.items.forEach { r ->
                        put(JSONObject()
                            .put("id", r.id)
                            .put("scope", r.scope)
                            .put("origin", r.origin)
                            .put("importedAt", r.importedAt)
                            .put("rating", JSONObject()
                                .put("rawSource", r.rating.rawSource)
                                .put("rawScale", r.rating.rawScale ?: JSONObject.NULL)
                                .put("fields", JSONObject().apply {
                                    r.rating.fields.forEach { (fk, fv) -> put(fk, JSONArray(fv)) }
                                })
                                .put("provider", r.rating.provider ?: JSONObject.NULL)
                                .put("metric", r.rating.metric.name)
                                .put("audience", r.rating.audience ?: JSONObject.NULL)
                                .put("value", r.rating.value ?: JSONObject.NULL)
                                .put("scale", r.rating.scale ?: JSONObject.NULL)
                                .put("count", r.rating.count ?: JSONObject.NULL)
                                .put("countKind", r.rating.countKind ?: JSONObject.NULL)
                                .put("countPrecision", r.rating.countPrecision ?: JSONObject.NULL)
                                .put("default", r.rating.default ?: JSONObject.NULL)
                                .put("issues", JSONArray(r.rating.issues))
                            )
                        )
                    }
                })
            )
            .put("artwork", JSONObject()
                .put("revision", d.artwork.revision)
                .put("nextCursor", d.artwork.nextCursor ?: JSONObject.NULL)
                .put("items", JSONArray().apply {
                    d.artwork.items.forEach { a ->
                        put(JSONObject().put("id", a.id).put("role", a.role).put("status", a.status.name))
                    }
                })
            )
            .put("externalIds", JSONObject()
                .put("revision", d.externalIds.revision)
                .put("nextCursor", d.externalIds.nextCursor ?: JSONObject.NULL)
                .put("items", JSONArray().apply {
                    d.externalIds.items.forEach { e ->
                        put(JSONObject().put("provider", e.provider).put("entityKind", e.entityKind).put("value", e.value))
                    }
                })
            )
            .put("issues", JSONArray(d.issues))
            .put("candidates", JSONObject()
                .put("revision", d.candidates.revision)
                .put("nextCursor", d.candidates.nextCursor ?: JSONObject.NULL)
                .put("items", JSONArray().apply {
                    d.candidates.items.forEach { c ->
                        put(JSONObject().put("code", c.code).put("sourceKinds", JSONArray(c.sourceKinds)))
                    }
                })
            )
            .put("onlineMatch", d.onlineMatch?.let { m ->
                JSONObject()
                    .put("provider", m.provider)
                    .put("kind", m.kind.name)
                    .put("externalId", m.externalId)
                    .put("fetchedAt", m.fetchedAt)
                    .put("decisionSource", m.decisionSource)
                    .put("language", m.language)
                    .put("region", m.region)
                    .put("evidence", JSONArray(m.evidence))
            } ?: JSONObject.NULL)
            .put("collections", d.collections?.let { cols ->
                JSONObject()
                    .put("revision", cols.revision)
                    .put("nextCursor", cols.nextCursor ?: JSONObject.NULL)
                    .put("items", JSONArray().apply {
                        cols.items.forEach { col ->
                            put(JSONObject().put("name", col.name).put("number", col.number ?: JSONObject.NULL))
                        }
                    })
            } ?: JSONObject.NULL)

        return JSONObject()
            .put("detail", detailJson)
            .put("card", complete.card?.let { serializeCard(it, repository) } ?: JSONObject.NULL)
            .put("state", complete.state.name)
    }

    private fun deserializeDetail(json: JSONObject, repository: MediaLibraryRepository): MediaCatalogDetail.Complete? = runCatching {
        val d = json.getJSONObject("detail")
        val itemJson = d.getJSONObject("item")
        val item = MediaItemSummary(
            id = itemJson.getString("id"),
            libraryId = itemJson.getString("libraryId"),
            kind = MediaItemKind.valueOf(itemJson.getString("kind")),
            parentId = itemJson.optNullableString("parentId"),
            title = itemJson.getString("title"),
            revision = itemJson.getLong("revision"),
            createdAt = itemJson.getLong("createdAt"),
            sourceState = MediaItemSourceState.valueOf(itemJson.getString("sourceState")),
            metadataState = MediaItemMetadataState.valueOf(itemJson.getString("metadataState")),
        )
        val fieldsJson = d.getJSONObject("fields")
        val fields = fieldsJson.keys().asSequence().associateWith { k ->
            val f = fieldsJson.getJSONObject(k)
            MediaMetadataField(
                values = f.getJSONArray("values").toStringList(),
                source = MediaMetadataSource.valueOf(f.getString("source")),
                locked = f.getBoolean("locked"),
                explicitClear = f.getBoolean("explicitClear"),
                revision = f.getLong("revision"),
            )
        }
        val creditsObj = d.getJSONObject("credits")
        val credits = MediaRevisionPage(
            items = creditsObj.getJSONArray("items").let { arr ->
                (0 until arr.length()).map { i ->
                    val c = arr.getJSONObject(i)
                    MediaCredit(
                        id = c.getString("id"),
                        personId = c.getString("personId"),
                        name = c.getString("name"),
                        kind = c.getString("kind"),
                        role = c.getString("role"),
                        roles = c.getJSONArray("roles").toStringList(),
                        position = c.getLong("position"),
                        portraitEndpoint = c.optNullableString("portraitEndpoint"),
                    )
                }
            },
            nextCursor = creditsObj.optNullableString("nextCursor"),
            revision = creditsObj.getLong("revision"),
        )
        val ratingsObj = d.getJSONObject("ratings")
        val ratings = MediaRevisionPage(
            items = ratingsObj.getJSONArray("items").let { arr ->
                (0 until arr.length()).map { i ->
                    val r = arr.getJSONObject(i)
                    val rv = r.getJSONObject("rating")
                    val rvFields = rv.getJSONObject("fields")
                    MediaRating(
                        id = r.getString("id"),
                        scope = r.getString("scope"),
                        origin = r.getString("origin"),
                        importedAt = r.getLong("importedAt"),
                        rating = MediaRatingValue(
                            rawSource = rv.getString("rawSource"),
                            rawScale = rv.optNullableString("rawScale"),
                            fields = rvFields.keys().asSequence().associateWith { fk -> rvFields.getJSONArray(fk).toStringList() },
                            provider = rv.optNullableString("provider"),
                            metric = MediaRatingMetric.valueOf(rv.getString("metric")),
                            audience = rv.optNullableString("audience"),
                            value = rv.optNullableDouble("value"),
                            scale = rv.optNullableDouble("scale"),
                            count = rv.optNullableLong("count"),
                            countKind = rv.optNullableString("countKind"),
                            countPrecision = rv.optNullableString("countPrecision"),
                            default = if (rv.isNull("default")) null else rv.getBoolean("default"),
                            issues = rv.getJSONArray("issues").toStringList(),
                        ),
                    )
                }
            },
            nextCursor = ratingsObj.optNullableString("nextCursor"),
            revision = ratingsObj.getLong("revision"),
        )
        val artworkObj = d.getJSONObject("artwork")
        val artwork = MediaRevisionPage(
            items = artworkObj.getJSONArray("items").let { arr ->
                (0 until arr.length()).map { i ->
                    val a = arr.getJSONObject(i)
                    MediaArtwork(a.getString("id"), a.getString("role"), MediaArtworkStatus.valueOf(a.getString("status")))
                }
            },
            nextCursor = artworkObj.optNullableString("nextCursor"),
            revision = artworkObj.getLong("revision"),
        )
        val extObj = d.getJSONObject("externalIds")
        val externalIds = MediaRevisionPage(
            items = extObj.getJSONArray("items").let { arr ->
                (0 until arr.length()).map { i ->
                    val e = arr.getJSONObject(i)
                    MediaExternalId(e.getString("provider"), e.getString("entityKind"), e.getString("value"))
                }
            },
            nextCursor = extObj.optNullableString("nextCursor"),
            revision = extObj.getLong("revision"),
        )
        val candObj = d.getJSONObject("candidates")
        val candidates = MediaRevisionPage(
            items = candObj.getJSONArray("items").let { arr ->
                (0 until arr.length()).map { i ->
                    val c = arr.getJSONObject(i)
                    MediaMetadataCandidate(c.getString("code"), c.getJSONArray("sourceKinds").toStringList())
                }
            },
            nextCursor = candObj.optNullableString("nextCursor"),
            revision = candObj.getLong("revision"),
        )
        val onlineMatch = d.optJSONObject("onlineMatch")?.let { m ->
            MediaOnlineMatch(
                provider = m.getString("provider"),
                kind = MediaProviderMatchKind.valueOf(m.getString("kind")),
                externalId = m.getString("externalId"),
                fetchedAt = m.getLong("fetchedAt"),
                decisionSource = m.optString("decisionSource"),
                language = m.optString("language"),
                region = m.optString("region"),
                evidence = m.optJSONArray("evidence")?.toStringList().orEmpty(),
            )
        }
        val collections = d.optJSONObject("collections")?.let { cols ->
            MediaRevisionPage(
                items = cols.getJSONArray("items").let { arr ->
                    (0 until arr.length()).map { i ->
                        val c = arr.getJSONObject(i)
                        MediaCollection(c.getString("name"), c.optNullableString("number"))
                    }
                },
                nextCursor = cols.optNullableString("nextCursor"),
                revision = cols.getLong("revision"),
            )
        }
        val detail = MediaItemDetail(
            item = item,
            metadataRevision = d.getLong("metadataRevision"),
            fields = fields,
            credits = credits,
            ratings = ratings,
            artwork = artwork,
            externalIds = externalIds,
            issues = d.getJSONArray("issues").toStringList(),
            candidates = candidates,
            onlineMatch = onlineMatch,
            collections = collections,
        )
        MediaCatalogDetail.Complete(
            detail = detail,
            card = json.optJSONObject("card")?.let { deserializeCard(it, repository) },
            state = MediaCatalogDetailState.valueOf(json.getString("state")),
        )
    }.getOrNull()

    private fun serializeEpisodes(items: List<MediaCatalogEpisode>, repository: MediaLibraryRepository): JSONArray =
        JSONArray().apply {
            items.forEach { ep ->
                put(JSONObject()
                    .put("libraryId", ep.ref.libraryId)
                    .put("itemId", ep.ref.itemId)
                    .put("seasonId", ep.seasonId)
                    .put("seasonNumber", ep.seasonNumber)
                    .put("episodeNumber", ep.episodeNumber)
                    .put("orderId", ep.orderId)
                    .put("card", serializeCard(ep.card, repository))
                    .put("playback", ep.playback?.let { p ->
                        JSONObject()
                            .put("mode", p.mode.name)
                            .put("independentStart", p.independentStart)
                            .put("coveredEpisodes", JSONArray().apply {
                                p.coveredEpisodes.forEach { ce ->
                                    put(JSONObject().put("libraryId", ce.libraryId).put("itemId", ce.itemId))
                                }
                            })
                            .put("coverageState", p.coverageState.name)
                            .put("label", p.label ?: JSONObject.NULL)
                    } ?: JSONObject.NULL)
                    .put("overview", ep.overview ?: JSONObject.NULL)
                    .put("progress", ep.progress?.toDouble() ?: JSONObject.NULL)
                    .put("progressUpdatedAt", ep.progressUpdatedAt ?: JSONObject.NULL)
                )
            }
        }

    private fun deserializeEpisodes(array: JSONArray, repository: MediaLibraryRepository): List<MediaCatalogEpisode> =
        (0 until array.length()).mapNotNull { i ->
            runCatching {
                val o = array.getJSONObject(i)
                val card = deserializeCard(o.getJSONObject("card"), repository) ?: return@runCatching null
                MediaCatalogEpisode(
                    ref = repository.catalogRef(o.getString("libraryId"), o.getString("itemId")),
                    seasonId = o.getString("seasonId"),
                    seasonNumber = o.getLong("seasonNumber"),
                    episodeNumber = o.getLong("episodeNumber"),
                    orderId = o.getString("orderId"),
                    card = card,
                    playback = o.optJSONObject("playback")?.let { p ->
                        val cov = p.getJSONArray("coveredEpisodes")
                        MediaCatalogEpisodePlayback(
                            mode = MediaCatalogPlaybackMode.valueOf(p.getString("mode")),
                            independentStart = p.getBoolean("independentStart"),
                            coveredEpisodes = (0 until cov.length()).map { j ->
                                val ce = cov.getJSONObject(j)
                                repository.catalogRef(ce.getString("libraryId"), ce.getString("itemId"))
                            },
                            coverageState = MediaCatalogCoverageState.valueOf(p.getString("coverageState")),
                            label = p.optNullableString("label"),
                        )
                    },
                    overview = o.optNullableString("overview"),
                    progress = o.optNullableDouble("progress")?.toFloat(),
                    progressUpdatedAt = o.optNullableLong("progressUpdatedAt"),
                )
            }.getOrNull()
        }

    private fun serializeCollections(items: List<MediaCatalogCollection>, repository: MediaLibraryRepository): JSONArray =
        JSONArray().apply {
            items.forEach { col ->
                put(JSONObject()
                    .put("libraryId", col.ref.libraryId)
                    .put("collectionId", col.ref.collectionId)
                    .put("name", col.name)
                    .put("preview", serializeCardList(col.preview, repository))
                )
            }
        }

    private fun deserializeCollections(array: JSONArray, repository: MediaLibraryRepository): List<MediaCatalogCollection> =
        (0 until array.length()).mapNotNull { i ->
            runCatching {
                val o = array.getJSONObject(i)
                MediaCatalogCollection(
                    ref = MediaCatalogCollectionRef(o.getString("libraryId"), o.getString("collectionId")),
                    name = o.getString("name"),
                    preview = deserializeCardList(o.getJSONArray("preview"), repository),
                )
            }.getOrNull()
        }

    private fun serializeActions(actions: MediaCatalogActions): JSONObject {
        val allowed = JSONObject()
        val reasons = JSONObject()
        MediaCatalogAction.entries.forEach { action ->
            if (actions.can(action)) allowed.put(action.name, true)
            actions.reason(action)?.let { reasons.put(action.name, it) }
        }
        return JSONObject().put("allowed", allowed).put("reasons", reasons)
    }

    private fun deserializeActions(json: JSONObject): MediaCatalogActions? = runCatching {
        val allowedObj = json.getJSONObject("allowed")
        val reasonsObj = json.getJSONObject("reasons")
        val allowed = MediaCatalogAction.entries.associateWith { allowedObj.optBoolean(it.name, false) }
        val reasons = MediaCatalogAction.entries.mapNotNull { action ->
            reasonsObj.optNullableString(action.name)?.let { action to it }
        }.toMap()
        val ctor = MediaCatalogActions::class.java.declaredConstructors.firstOrNull {
            !it.isSynthetic && it.parameterCount == 2
        } ?: return null
        ctor.isAccessible = true
        ctor.newInstance(allowed, reasons) as MediaCatalogActions
    }.getOrNull()

    private fun serializeArtwork(artwork: MediaCatalogArtwork, repository: MediaLibraryRepository): JSONObject? {
        val endpoint = runCatching { repository.artworkEndpoint(artwork) }.getOrNull() ?: return null
        return JSONObject()
            .put("libraryId", artwork.ref.libraryId)
            .put("itemId", artwork.ref.itemId)
            .put("assetId", artwork.assetId)
            .put("revision", artwork.revision)
            .put("role", artwork.role)
            .put("endpoint", endpoint)
    }

    private fun deserializeArtwork(json: JSONObject, repository: MediaLibraryRepository): MediaCatalogArtwork? = runCatching {
        val ref = repository.catalogRef(json.getString("libraryId"), json.getString("itemId"))
        val ctor = MediaCatalogArtwork::class.java.declaredConstructors.firstOrNull {
            !it.isSynthetic && it.parameterCount == 5
        } ?: return null
        ctor.isAccessible = true
        ctor.newInstance(
            ref,
            json.getString("assetId"),
            json.getLong("revision"),
            json.getString("role"),
            json.getString("endpoint"),
        ) as MediaCatalogArtwork
    }.getOrNull()

    private fun JSONArray.toStringList(): List<String> = (0 until length()).map { getString(it) }

    private fun JSONObject.optNullableString(key: String): String? =
        if (!has(key) || isNull(key)) null else optString(key)

    private fun JSONObject.optNullableLong(key: String): Long? =
        if (!has(key) || isNull(key)) null else optLong(key)

    private fun JSONObject.optNullableDouble(key: String): Double? =
        if (!has(key) || isNull(key)) null else optDouble(key).takeIf { it.isFinite() }
}
