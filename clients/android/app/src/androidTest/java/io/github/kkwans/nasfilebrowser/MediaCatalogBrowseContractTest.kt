package io.github.kkwans.nasfilebrowser

import android.content.Context
import android.content.ContextWrapper
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.kkwans.nasfilebrowser.app.SessionContext
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaRouteState
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaPage
import io.github.kkwans.nasfilebrowser.ui.medialibrary.MediaBrowsePage
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaBrowseSelection
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaHomeState
import io.github.kkwans.nasfilebrowser.ui.medialibrary.PhoneMediaRefreshTarget
import io.github.kkwans.nasfilebrowser.ui.medialibrary.sameMediaFailure
import io.github.kkwans.nasfilebrowser.core.TransportException
import io.github.kkwans.nasfilebrowser.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Synthetic transport fixtures exercise the shared phone/TV repository. */
@RunWith(AndroidJUnit4::class)
class MediaCatalogBrowseContractTest {
    private fun isolatedContext(): Context {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(base.cacheDir, "catalog-browse-${UUID.randomUUID()}")
        check(dir.mkdirs())
        return object : ContextWrapper(base) { override fun getFilesDir(): File = dir }
    }
    private fun token(sid: String = "", marker: String = "initial"): String {
        val payload = JSONObject().put("user", JSONObject().put("id", 7).put("username", "fixture")).put("sid", sid).put("marker", marker)
        return "header." + Base64.encodeToString(payload.toString().toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING) + ".signature"
    }
    private suspend fun bound(profile: ServerProfile, generation: Int = 1, initialToken: String = token(), native: suspend (JSONObject) -> Any?): SessionContext {
        val account = AccountRecord("fixture-account", profile.id, profile.sourceRevision, 7, "fixture", "fixture-ref", 0)
        return SessionContext(profile, account, NasSession.restore(profile, initialToken, 7, native), generation, "fixture-owner-$generation")
    }
    private fun reply(status: Int, value: JSONObject = JSONObject()) = JSONObject().put("status", status).put("body", value.toString())
    private fun actions(play: Boolean = false) = JSONObject().put("play", play).put("openDetails", true).put("editMetadata", true)
        .put("manageSources", true).put("manageMembers", true)
    private fun counts(series: String = "series_1", season: String? = null, state: String = "ready") = JSONObject().apply {
        val ready = state == "ready"
        put("collected", if (ready) if (season == "season_0") 0 else 2 else JSONObject.NULL)
        put("available", if (ready) if (season == "season_0") 0 else 1 else JSONObject.NULL)
        put("specials", if (ready) if (season == "season_0") 2 else 0 else JSONObject.NULL); put("unmappedFileCount", JSONObject.NULL)
        put("total", JSONObject.NULL); put("totalBasis", JSONObject.NULL); put("countState", state)
        if (ready) put("orderId", "order_1")
        put("endpoint", "/api/media-library/v1/libraries/lib_1/items/$series/episode-counts" + (season?.let { "?seasonId=$it" } ?: ""))
    }
    private fun card(id: String, kind: String, availability: String = "available", parentSeries: String = "series_1") = JSONObject().apply {
        put("ref", JSONObject().put("libraryId", "lib_1").put("itemId", id)); put("revision", 3)
        put("structureKind", kind); put("contentCategories", JSONArray()); put("matchState", if (kind == "video") "unmatched" else "local_confirmed")
        put("title", "Fixture $id"); put("originalTitle", JSONObject.NULL); put("year", JSONObject.NULL)
        put("displayMode", if (kind == "episode") "landscape" else if (kind == "video") "unmatched" else "poster")
        put("artwork", JSONObject.NULL); put("primaryRating", JSONObject.NULL); put("duration", JSONObject.NULL)
        put("episodes", when (kind) { "series" -> counts(id, state = "deferred"); "season" -> counts(parentSeries, id); else -> JSONObject.NULL })
        put("availability", availability); put("metadataState", "available"); put("firstAddedAt", 1)
        put("seriesUpdatedAt", JSONObject.NULL); put("size", if (kind == "video") 20 else JSONObject.NULL)
        put("canActions", actions(kind == "video" || kind == "episode")); put("actionReasons", JSONObject())
    }
    private fun page(items: JSONArray, state: String = "ready", next: String? = null, order: String? = null) = JSONObject().apply {
        put("items", items); put("pageState", state); put("hasMore", next != null); put("revision", "revision_1")
        next?.let { put("nextCursor", it) }; order?.let { put("orderId", it) }
    }
    private fun row(id: String, state: String = "ready", next: String? = null, items: JSONArray? = null) = JSONObject().apply {
        put("id", id); put("kind", id.replace('-', '_')); put("state", state); put("endpoint", "/api/media-library/v1/home/rows/$id")
        put("hasMore", next != null); put("revision", "revision_1"); next?.let { put("nextCursor", it) }; items?.let { put("items", it) }
    }
    private fun home() = JSONObject().put("schemaVersion", 1).put("state", "partial")
        .put("libraries", JSONArray().put(JSONObject().put("id", "lib_1").put("name", "Fixture").put("revision", 1).put("role", "owner").put("archived", false)))
        .put("rows", JSONArray().put(row("recently-added", "partial", "row +/=")))
        .put("capabilities", JSONObject().put("watchState", false)).put("canActions", JSONObject().put("createLibrary", true)).put("actionReasons", JSONObject())
    private fun detail() = JSONObject().put("item", JSONObject().put("id", "series_1").put("libraryId", "lib_1").put("kind", "series")
        .put("title", "Fixture series").put("revision", 3).put("createdAt", 1).put("sourceState", "available").put("metadataState", "restricted"))
        .put("metadataRevision", 0).put("fields", JSONObject()).put("credits", JSONArray()).put("ratings", JSONArray())
        .put("artwork", JSONArray()).put("externalIds", JSONArray()).put("issues", JSONArray()).put("candidates", JSONArray())
        .put("pageState", "partial_metadata").put("card", card("series_1", "series"))
    private fun variant() = JSONObject().put("itemId", "episode_1").put("editionId", "edition_1").put("variantId", "variant_1")
        .put("bindingId", "binding_1").put("sourceFileId", "file_1").put("editionName", "").put("isDefault", true)
        .put("sourceLabel", "Local").put("displayName", "fixture.mkv").put("contentType", "video/x-matroska")
        .put("size", 20).put("fileRevision", 4).put("identityEpoch", 1).put("weakIdentity", false)
        .put("durationSeconds", JSONObject.NULL).put("resolution", JSONObject.NULL)
    private fun resolution(includeEndpoint: Boolean = true) = JSONObject().put("itemId", "episode_1").put("editionId", "edition_1")
        .put("variantId", "variant_1").put("sourceFileId", "file_1").put("fileRevision", 4).put("identityEpoch", 1)
        .put("weakIdentity", false).put("canResumeAcrossOpen", false).put("resumeRequiresSameRevision", true)
        .put("displayName", "fixture.mkv").put("contentType", "video/x-matroska").put("size", 20)
        .put("durationSeconds", JSONObject.NULL).put("resolution", JSONObject.NULL).put("rangeSupported", true)
        .put("url", "/prefix/api/media-library/v1/streams/lease_fixture/original").put("expiresAt", 99_999_999_999L)
        .put("sessionId", "session_fixture").put("leaseId", "lease_fixture").put("leaseGeneration", 2)
        .put("renewAfter", 999L).put("resumeMode", "same_lease").put("timelineToken", "timeline_fixture")
        .apply { if (includeEndpoint) put("endpoint", "/api/media-library/v1/streams/lease_fixture/original") }

    @Test fun offlineHomeRetriesOnlyFailedReadsAndInvalidatesARevokedProjection() = runBlocking<Unit> {
        val root = isolatedContext()
        val journal = MediaWriteJournal.open(root)
        val cache = MediaCatalogLocalCache(root, this)
        val profile = ServerProfile(name = "fixture", address = "https://example.invalid")
        var homeCalls = 0
        var catalogCalls = 0
        var homeStatus = 0
        var catalogStatus = 0
        var nextPage = false
        val session = bound(profile) { command ->
            when (command.getString("op")) {
                "open" -> "scope-A"
                "token" -> token()
                "request" -> {
                    val path = command.getString("endpoint")
                    when {
                        path == "/api/client-capabilities" -> reply(200, JSONObject().put("authMethod", "json")
                            .put("enableExec", false).put("minimumPasswordLength", 8).put("mediaLibraryVersion", 1))
                        path.endsWith("/home") -> {
                            homeCalls++
                            if (homeStatus == 0) throw TransportException("connection interrupted")
                            reply(homeStatus, home())
                        }
                        path.startsWith("/api/media-library/v1/catalog/items?") -> {
                            catalogCalls++
                            if (catalogStatus == 0) throw TransportException("connection interrupted")
                            nextPage = path.contains("cursor=")
                            reply(catalogStatus, page(JSONArray().put(card(if (nextPage) "series_2" else "series_1", "series")),
                                next = if (nextPage) null else "cursor_one"))
                        }
                        else -> error("Unexpected read")
                    }
                }
                else -> null
            }
        }
        val repository = MediaLibraryRepository(session, { true }, journal)
        val route = PhoneMediaRouteState(session, repository, this, cache)
        suspend fun settle() = withTimeout(6000) {
            while (route.homeRefreshing || route.catalogRefreshing) kotlinx.coroutines.delay(10)
        }
        try {
            route.start("all")
            settle()
            assertTrue(sameMediaFailure(route.homeProblem, route.catalogProblem))
            catalogStatus = 200
            route.retryHome()
            route.retryHome()
            settle()
            assertEquals(2, homeCalls)
            assertEquals(2, catalogCalls)
            assertEquals("series_1", route.catalog.single().ref.itemId)
            homeStatus = 200
            route.retryHome()
            settle()
            assertEquals(3, homeCalls)
            assertEquals("A successful list must survive a home retry", 2, catalogCalls)
            assertNotNull(route.home)
            assertNull(route.homeProblem)

            catalogStatus = 0
            route.loadCatalog(reset = false)
            settle()
            assertEquals(1, route.catalog.size)
            assertNotNull(route.catalogProblem)
            assertNotNull(route.catalogCursor)
            catalogStatus = 200
            route.retryCatalog()
            settle()
            assertTrue(nextPage)
            assertEquals(listOf("series_1", "series_2"), route.catalog.map { it.ref.itemId })

            homeStatus = 0
            catalogStatus = 0
            route.refreshHome(refreshCatalog = true)
            settle()
            assertTrue(route.homeStale && route.catalogStale)
            assertEquals(2, route.catalog.size)
            val fresh = bound(profile, generation = 2) { if (it.getString("op") == "open") "scope-B" else null }
            val rebound = MediaLibraryRepository(fresh, { true }, journal)
            assertNull(cache.peekHome(rebound.scope))
            assertNull(cache.peekCatalog(rebound.scope, null, "all", MediaCatalogSort.NEWEST))
            assertNotNull(cache.getHome(rebound))
            val reboundItems = cache.getCatalog(rebound, null, "all", MediaCatalogSort.NEWEST)
            assertEquals(rebound.scope, reboundItems?.single()?.ref?.scope)
            homeStatus = 403
            route.retryStale()
            settle()
            assertNull(route.home)
            assertTrue(route.catalog.isEmpty())
            assertNull(cache.getHome(rebound))
            assertNull(cache.getCatalog(rebound, null, "all", MediaCatalogSort.NEWEST))
        } finally {
            route.close()
            journal.close()
        }
    }

    @Test fun visibleRefreshCoalescesAndKeepsOnlyAuthorizedPages() = runBlocking<Unit> {
        val context = isolatedContext()
        val journal = MediaWriteJournal.open(context)
        val cache = MediaCatalogLocalCache(context, this)
        val paths = java.util.concurrent.CopyOnWriteArrayList<String>()
        val pendingPage = CompletableDeferred<Unit>()
        var pause = false
        var denied = false
        var deferred = false
        val session = bound(ServerProfile(name = "fixture", address = "https://example.invalid")) { command ->
            when (command.getString("op")) {
                "open" -> "visible-refresh"
                "token" -> token()
                "request" -> {
                    val path = command.getString("endpoint")
                    paths.add(path)
                    when {
                        path == "/api/client-capabilities" -> reply(200, JSONObject().put("authMethod", "json")
                            .put("enableExec", false).put("minimumPasswordLength", 8).put("mediaLibraryVersion", 1))
                        path.endsWith("/home") -> reply(200, home().put("hero",
                            if (deferred) row("hero", "deferred")
                            else row("hero", items = JSONArray().put(card("hero_1", "movie")))))
                        path.endsWith("/home/rows/hero") -> reply(200, row("hero", items = JSONArray().put(card("hero_2", "movie"))))
                        path.contains("/catalog/items?") -> {
                            if (pause) pendingPage.await()
                            val more = path.contains("cursor=")
                            val id = if (more) "item_2" else "item_1"
                            reply(if (denied) 403 else 200, page(JSONArray().put(card(id, "movie")),
                                next = if (more) null else "cursor_1"))
                        }
                        else -> error("Unexpected read")
                    }
                }
                else -> null
            }
        }
        val repository = MediaLibraryRepository(session, { true }, journal)
        val route = PhoneMediaRouteState(session, repository, this, cache)
        suspend fun settle() = withTimeout(6000) {
            while (route.homeRefreshing || route.catalogRefreshing || route.collectionHubLoading ||
                route.refreshingTarget != null) kotlinx.coroutines.delay(10)
        }
        try {
            route.start("all")
            settle()
            route.loadCatalog(reset = false)
            settle()
            assertEquals(2, route.catalog.size)
            paths.clear()
            deferred = true
            val target = PhoneMediaRefreshTarget(PhoneMediaPage.HOME, route.selection)
            route.refreshVisible(target)
            route.refreshVisible(target)
            settle()
            assertEquals(1, paths.count { it.endsWith("/home") })
            assertEquals(1, paths.count { it.contains("/catalog/items?") })
            assertEquals(2, route.catalog.size)
            assertEquals("hero_1", route.home?.hero?.items?.single()?.ref?.itemId)
            assertNotNull(route.rowProblem(MediaCatalogRowId.HERO))
            route.retryHomeRow(MediaCatalogRowId.HERO)
            withTimeout(6000) { while (route.rowProblem(MediaCatalogRowId.HERO) != null) kotlinx.coroutines.delay(10) }
            assertEquals("hero_2", route.home?.hero?.items?.single()?.ref?.itemId)
            assertEquals(1, paths.count { it.endsWith("/home") })
            paths.clear()
            pause = true
            val library = target.copy(page = PhoneMediaPage.LIBRARIES)
            route.refreshVisible(library)
            withTimeout(6000) { while (paths.isEmpty()) kotlinx.coroutines.delay(10) }
            assertEquals(library, route.refreshingTarget)
            assertEquals(2, route.catalog.size)
            assertFalse(route.catalogLoading)
            pause = false
            route.chooseFilter("movie")
            pendingPage.complete(Unit)
            settle()
            assertEquals("movie", route.filter)
            assertEquals(1, route.catalog.size)
            route.chooseFilter("all")
            assertEquals(2, route.catalog.size)
            assertTrue(paths.all { it.contains("/catalog/items?") })
            denied = true
            route.refreshVisible(library.copy(collections = true))
            settle()
            assertNull(route.home)
            assertTrue(route.catalog.isEmpty())
            assertNull(cache.getCatalog(repository, null, "all", MediaCatalogSort.NEWEST))
        } finally {
            pendingPage.complete(Unit)
            route.close()
            journal.close()
        }
    }

    @Test fun refreshingAnEmptyCategoryRechecksTheLibraryListBeforeEnablingCollections() = runBlocking<Unit> {
        val context = isolatedContext()
        val journal = MediaWriteJournal.open(context)
        var empty = true
        val session = bound(ServerProfile(name = "fixture", address = "https://example.invalid")) { command ->
            when (command.getString("op")) {
                "open" -> "empty-category"
                "token" -> token()
                "request" -> {
                    val path = command.getString("endpoint")
                    when {
                        path == "/api/client-capabilities" -> reply(200, JSONObject().put("authMethod", "json")
                            .put("enableExec", false).put("minimumPasswordLength", 8).put("mediaLibraryVersion", 1))
                        path.endsWith("/home") -> reply(200, home().apply {
                            getJSONObject("capabilities").put("collections", true)
                            if (empty) put("state", "no_libraries").put("libraries", JSONArray()).put("rows", JSONArray())
                        })
                        path.contains("/catalog/items?") -> reply(200, page(JSONArray()))
                        else -> error("Unexpected read")
                    }
                }
                else -> null
            }
        }
        val route = PhoneMediaRouteState(session, MediaLibraryRepository(session, { true }, journal), this)
        val root = PhoneMediaPage.CATEGORIES
        suspend fun settle() = withTimeout(6000) {
            while (route.homeRefreshing || route.catalogRefreshing || route.refreshingTarget != null) kotlinx.coroutines.delay(10)
        }
        try {
            route.start(PhoneMediaBrowseSelection(), root)
            settle()
            assertEquals(MediaCatalogHomeState.NO_LIBRARIES, route.home?.state)
            assertTrue(route.home?.actions?.can(MediaCatalogAction.CREATE_LIBRARY) == true)
            assertFalse(route.canBrowseCollections)
            empty = false
            route.refreshVisible(PhoneMediaRefreshTarget(root, route.selection))
            settle()
            assertEquals("lib_1", route.home?.libraries?.single()?.id)
            assertTrue(route.canBrowseCollections)
        } finally {
            route.close()
            journal.close()
        }
    }

    @Test fun browseNeighborsStayReadOnlyAndOnlyTheSettledPageTakesOverItsRead() = runBlocking<Unit> {
        val context = isolatedContext()
        val journal = MediaWriteJournal.open(context)
        val paths = java.util.concurrent.CopyOnWriteArrayList<String>()
        val gates = List(3) { CompletableDeferred<Unit>() }
        val session = bound(ServerProfile(name = "fixture", address = "https://example.invalid")) { command ->
            when (command.getString("op")) {
                "open" -> "browse-preview"
                "token" -> token()
                "request" -> {
                    val path = command.getString("endpoint")
                    when {
                        path == "/api/client-capabilities" -> reply(200, JSONObject().put("authMethod", "json")
                            .put("enableExec", false).put("minimumPasswordLength", 8).put("mediaLibraryVersion", 1))
                        path.endsWith("/home") -> reply(200, home())
                        path.contains("/catalog/items?") -> {
                            val n = paths.size
                            paths.add(path)
                            if (n in 1..3) gates[n - 1].await()
                            val kind = if (n == 2) "series" else "movie"
                            reply(200, page(JSONArray().put(card("${kind}_$n", kind)), next = "cursor_$n"))
                        }
                        else -> error("Unexpected read")
                    }
                }
                else -> null
            }
        }
        val repository = MediaLibraryRepository(session, { true }, journal)
        val route = PhoneMediaRouteState(session, repository, this, MediaCatalogLocalCache(context, this))
        suspend fun settle() = withTimeout(6000) {
            while (route.homeRefreshing || route.catalogRefreshing) kotlinx.coroutines.delay(10)
        }
        try {
            val root = PhoneMediaPage.CATEGORIES
            val original = PhoneMediaBrowseSelection()
            val first = MediaBrowsePage(root, category = "movie")
            val second = MediaBrowsePage(root, category = "series")
            route.start(original, root)
            settle()
            val originalGeneration = requireNotNull(route.filterReturnGeneration)
            val cursor = route.catalogCursor
            route.previewBrowsePage(first, first.queryFrom(original))
            withTimeout(6000) { while (paths.size < 2) kotlinx.coroutines.delay(10) }
            assertEquals(original, route.selection)
            assertSame(cursor, route.catalogCursor)
            assertEquals("movie_0", route.catalog.single().ref.itemId)
            route.previewBrowsePage(null, null)
            gates[0].complete(Unit)
            route.previewBrowsePage(second, second.queryFrom(original))
            withTimeout(6000) { while (paths.size < 3) kotlinx.coroutines.delay(10) }
            val preview = route.browseProjection(PhoneMediaHomeState("fixture"), second, second.queryFrom(original), false)
            assertTrue(preview.catalog.entries.isEmpty())
            assertEquals(original, route.selection)
            route.chooseSelection(second.queryFrom(original), root)
            gates[1].complete(Unit)
            settle()
            assertEquals(3, paths.size)
            assertEquals("series_2", route.catalog.single().ref.itemId)
            assertTrue(originalGeneration != route.filterReturnGeneration)
            assertTrue(originalGeneration == route.previewFilterGeneration(MediaBrowsePage(root, category = "all"), original))
            route.chooseSelection(original, root)
            assertTrue(originalGeneration == route.filterReturnGeneration)
            assertSame(cursor, route.catalogCursor)
            assertEquals("movie_0", route.catalog.single().ref.itemId)
            assertEquals(3, paths.size)

            // A write invalidates the original cursor. Leave while the replacement is
            // suspended, then return. Retained rows alone cannot mark the query complete.
            route.invalidateCatalog()
            assertNull(route.filterReturnGeneration)
            assertNull(route.catalogPageState)
            assertNull(route.catalogCursor)
            route.refreshInvalidatedCatalog()
            withTimeout(6000) { while (paths.size < 4) kotlinx.coroutines.delay(10) }
            route.chooseSelection(first.queryFrom(original), root)
            gates[2].complete(Unit)
            settle()
            assertEquals("movie_4", route.catalog.single().ref.itemId)
            route.chooseSelection(original, root)
            settle()
            assertEquals("movie_5", route.catalog.single().ref.itemId)
            assertTrue(originalGeneration != route.filterReturnGeneration)
            assertNotNull(route.catalogCursor)
            route.loadCatalog(reset = false)
            settle()
            assertEquals(listOf("movie_5", "movie_6"), route.catalog.map { it.ref.itemId })
            assertEquals(7, paths.size)
        } finally {
            gates.forEach { it.complete(Unit) }
            route.close()
            journal.close()
        }
    }

    @Test fun deniedEpisodesAndDetailStayEmptyOnOfflineReentry() = runBlocking<Unit> {
        val context = isolatedContext()
        val journal = MediaWriteJournal.open(context)
        val cache = MediaCatalogLocalCache(context, this)
        var detailStatus = 200
        var episodeStatus = 200
        fun respond(status: Int, body: JSONObject): JSONObject {
            if (status == 0) throw TransportException("offline")
            return reply(status, body)
        }
        val seasons = JSONArray()
        for (number in 0..1) {
            val id = "season_$number"
            seasons.put(JSONObject().put("seasonId", id).put("number", number).put("label", id)
                .put("orderId", "order_1").put("card", card(id, "season")))
        }
        val firstEpisode = JSONObject().put("episodeId", "episode_1").put("seasonId", "season_0")
            .put("seasonNumber", 0).put("episodeNumber", 1).put("orderId", "order_1").put("card", card("episode_1", "episode"))
        val session = bound(ServerProfile(name = "fixture", address = "https://example.invalid")) { command ->
            when (command.getString("op")) {
                "open" -> "revoked-series"
                "token" -> token()
                "request" -> {
                    val path = command.getString("endpoint")
                    when {
                        path.endsWith("/items/series_1") -> respond(detailStatus, detail())
                        path.contains("/seasons?") -> reply(200, page(seasons, order = "order_1"))
                        path.contains("/episodes?seasonId=season_0") ->
                            respond(episodeStatus, page(JSONArray().put(firstEpisode), order = "order_1"))
                        path.contains("/episodes?seasonId=season_1") -> reply(200, page(JSONArray(), order = "order_1"))
                        else -> reply(404)
                    }
                }
                else -> null
            }
        }
        val repository = MediaLibraryRepository(session, { true }, journal)
        val route = PhoneMediaRouteState(session, repository, this, cache)
        val series = repository.catalogRef("lib_1", "series_1")
        suspend fun awaitState(condition: () -> Boolean) = withTimeout(6000) {
            while (!condition()) kotlinx.coroutines.delay(10)
        }
        try {
            route.openDetail(series, "season_0")
            awaitState { route.episodes.singleOrNull()?.ref?.itemId == "episode_1" }
            episodeStatus = 403
            route.loadEpisodes(reset = true)
            awaitState { route.episodesProblem != null && !route.episodesLoading }
            assertTrue(route.episodes.isEmpty())
            route.selectSeason("season_1")
            awaitState { !route.episodesLoading }
            episodeStatus = 0
            route.selectSeason("season_0")
            assertTrue(route.episodes.isEmpty())
            awaitState { route.episodesProblem != null && !route.episodesLoading }
            assertTrue(route.episodes.isEmpty())

            episodeStatus = 200
            route.loadEpisodes(reset = true)
            awaitState { route.episodes.singleOrNull()?.ref?.itemId == "episode_1" }
            detailStatus = 404
            route.loadDetail()
            awaitState { route.detailProblem != null }
            assertNull(route.detail)
            assertTrue(route.seasons.isEmpty())
            assertTrue(route.episodes.isEmpty())
            route.closeDetail()
            detailStatus = 0
            route.openDetail(series, "season_0")
            assertNull(route.detail)
            awaitState { route.detailProblem != null && !route.detailLoading }
            assertNull(route.detail)
            assertTrue(route.seasons.isEmpty())
            assertTrue(route.episodes.isEmpty())
            assertNull(cache.getEpisodes(repository, "lib_1/series_1", "season_0"))
        } finally {
            route.close()
            journal.close()
        }
    }

    @Test fun deniedVisitedCollectionStaysOutOfOfflineHub() = runBlocking<Unit> {
        val context = isolatedContext()
        val journal = MediaWriteJournal.open(context)
        val cache = MediaCatalogLocalCache(context, this)
        var catalogOffline = false
        val session = bound(ServerProfile(name = "fixture", address = "https://example.invalid")) { command ->
            when (command.getString("op")) {
                "open" -> "revoked-collection"
                "token" -> token()
                "request" -> {
                    val path = command.getString("endpoint")
                    when {
                        path == "/api/client-capabilities" -> reply(200, JSONObject().put("authMethod", "json")
                            .put("enableExec", false).put("minimumPasswordLength", 8).put("mediaLibraryVersion", 1))
                        path.endsWith("/home") -> reply(200, home())
                        path.contains("/catalog/items?") -> {
                            if (catalogOffline) throw TransportException("offline")
                            reply(200, page(JSONArray()))
                        }
                        path.contains("/catalog/collections/group_1/works?") -> reply(403)
                        else -> reply(404)
                    }
                }
                else -> null
            }
        }
        val repository = MediaLibraryRepository(session, { true }, journal)
        val route = PhoneMediaRouteState(session, repository, this, cache)
        val group = MediaCatalogCollection(MediaCatalogCollectionRef("lib_1", "group_1"), "Fixture group", emptyList())
        try {
            route.start("all")
            withTimeout(6000) { while (route.homeRefreshing || route.catalogRefreshing) kotlinx.coroutines.delay(10) }
            cache.putCollections(repository, null, listOf(group))
            route.rememberCollection(group)
            assertEquals(group.ref, route.collectionHub.single().ref)
            route.openCollection(group.ref, group.name)
            withTimeout(6000) { while (route.collectionWorksProblem == null) kotlinx.coroutines.delay(10) }
            route.closeCollection()
            catalogOffline = true
            route.loadCollectionHub(reset = true)
            withTimeout(6000) { while (route.collectionHubLoading) kotlinx.coroutines.delay(10) }
            assertNotNull(route.collectionHubProblem)
            assertTrue(route.collectionHub.none { it.ref == group.ref })
            catalogOffline = false
            route.loadCollectionHub(reset = true)
            withTimeout(6000) { while (route.collectionHubLoading) kotlinx.coroutines.delay(10) }
            assertNull(route.collectionHubProblem)
            assertTrue(route.collectionHub.none { it.ref == group.ref })
        } finally {
            route.close()
            journal.close()
        }
    }

    @Test fun scanConfirmationStaysWithItsOriginalLibraryAndBinding() = runBlocking<Unit> {
        val journal = MediaWriteJournal.open(isolatedContext())
        val sent = mutableListOf<Pair<String, String>>()
        val session = bound(ServerProfile(name = "fixture", address = "https://example.invalid")) { command ->
            when (command.getString("op")) {
                "open" -> "scan-scope"
                "token" -> token()
                "request" -> {
                    val endpoint = command.getString("endpoint")
                    val library = endpoint.substringAfter("/libraries/").substringBefore('/')
                    when {
                        endpoint.contains("/variants?") -> reply(200, JSONObject().put("items", JSONArray().put(
                            variant().put("availability", "missing").put("recoveryAction", "rescan"))))
                        endpoint.endsWith("/scan-support") -> reply(200,
                            JSONObject().put("available", true).put("localRulesRevision", 1))
                        endpoint.contains("/sources?") -> reply(200, JSONObject().put("items", JSONArray().put(
                            JSONObject().put("id", "binding_1").put("sourceId", "source_1").put("libraryId", library)
                                .put("revision", 1).put("libraryRevision", 1).put("authorizationRevision", 1)
                                .put("access", "available").put("wireRoot", "/fixture").put("displayRoot", "/fixture"))))
                        endpoint.endsWith("/scans") -> {
                            sent += library to command.getJSONObject("body").getString("operationId")
                            throw TransportException("reply interrupted")
                        }
                        else -> reply(404)
                    }
                }
                else -> null
            }
        }
        val repository = MediaLibraryRepository(session, { true }, journal)
        val route = PhoneMediaRouteState(session, repository, this)
        suspend fun request(library: String) {
            route.openSources(repository.catalogRef(library, "episode_1"))
            withTimeout(6000) { while (route.sourcesLoading) kotlinx.coroutines.delay(10) }
            assertEquals(library, route.variants.single().ref.libraryId)
            route.recoverSource("edition_1/variant_1/binding_1")
            withTimeout(6000) { while (route.sourcesRecovering) kotlinx.coroutines.delay(10) }
            assertNotNull(route.sourcesProblem)
            route.closeSources()
        }
        try {
            request("lib_1")
            request("lib_2")
            request("lib_1")
            assertEquals(listOf("lib_1", "lib_2", "lib_1"), sent.map { it.first })
            assertNotEquals(sent[0].second, sent[1].second)
            assertEquals(sent[0], sent[2])
        } finally {
            route.close()
            journal.close()
        }
    }

    @Test fun scopedBrowsePartialSeasonEpisodeAndPlaybackAreConnected() = runBlocking<Unit> {
        val seen = mutableListOf<String>()
        var resolutionBody = resolution()
        val profile = ServerProfile(name = "fixture", address = "https://example.invalid/prefix")
        val session = bound(profile) { command -> when (command.getString("op")) {
            "open" -> "catalog-fixture"
            "token" -> token()
            "request" -> {
                val endpoint = command.getString("endpoint"); seen += endpoint
                when {
                    endpoint == "/api/media-library/v1/home" -> reply(200, home())
                    endpoint.startsWith("/api/media-library/v1/home/rows/recently-added?") -> reply(200, row("recently-added", items = JSONArray().put(card("series_1", "series"))))
                    endpoint.startsWith("/api/media-library/v1/catalog/items?") && !endpoint.contains("cursor=") -> reply(200, page(JSONArray(), "partial", "opaque +/="))
                    endpoint.startsWith("/api/media-library/v1/catalog/items?") -> reply(200, page(JSONArray().put(card("series_1", "series")
                        .put("artwork", JSONObject().put("assetId", "art_1").put("revision", 3).put("role", "poster")
                            .put("endpoint", "/api/media-library/v1/libraries/lib_1/items/series_1/artwork/art_1")))))
                    endpoint.endsWith("/items/series_1") -> reply(200, JSONObject().put("pageState", "partial").put("nextCursor", "detail_cursor").put("hasMore", true))
                    endpoint.contains("/items/series_1?cursor=") -> reply(200, detail())
                    endpoint.contains("/seasons?") -> reply(200, page(JSONArray().put(JSONObject().put("seasonId", "season_0").put("number", 0)
                        .put("label", "特别篇").put("orderId", "order_1").put("card", card("season_0", "season"))), order = "order_1"))
                    endpoint.contains("/episodes?") -> reply(200, page(JSONArray().put(JSONObject().put("episodeId", "episode_1").put("seasonId", "season_0")
                        .put("seasonNumber", 0).put("episodeNumber", 1).put("orderId", "order_1").put("card", card("episode_1", "episode"))
                        .put("playback", JSONObject().put("playMode", "combined_file").put("independentStart", true)
                            .put("coveredEpisodeIds", JSONArray().put("episode_1").put("episode_2")).put("coverageState", "ready").put("label", "合并文件"))), order = "order_1"))
                    endpoint.contains("/episode-counts") -> reply(200, counts(season = "season_0"))
                    endpoint.contains("/variants?") -> reply(200, JSONObject().put("items", JSONArray().put(variant())))
                    endpoint.endsWith("/playback-resolutions") -> reply(200, resolutionBody)
                    else -> reply(404)
                }
            }
            else -> null
        } }
        val journal = MediaWriteJournal.open(isolatedContext())
        val repo = MediaLibraryRepository(session, { true }, journal)
        val shell = (repo.home() as MediaReadResult.Success).value
        assertEquals(MediaCatalogHomeState.PARTIAL, shell.state)
        assertEquals(MediaCatalogPageState.PARTIAL, shell.rows.single().state)
        assertTrue(shell.rows.single().items.isEmpty())
        val row = (repo.homeRow(MediaCatalogRowId.RECENTLY_ADDED, shell.rows.single().nextCursor) as MediaReadResult.Success).value
        assertEquals("series_1", row.items.single().ref.itemId)
        val query = MediaCatalogQuery(libraryId = "lib_1", limit = 2)
        val first = (repo.catalog(query) as MediaReadResult.Success).value
        assertEquals(MediaCatalogPageState.PARTIAL, first.state); assertTrue(first.items.isEmpty()); assertTrue(first.hasMore)
        val cursor = requireNotNull(first.nextCursor)
        assertFalse(cursor.toString().contains("opaque"))
        val second = (repo.catalog(query, cursor) as MediaReadResult.Success).value
        assertEquals(MediaCatalogPageState.READY, second.state); assertFalse(second.hasMore)
        val deferred = requireNotNull(second.items.single().episodes)
        assertEquals(MediaCatalogCountState.DEFERRED, deferred.state); assertNull(deferred.collected); assertTrue(deferred.hasEndpoint)
        val artwork = requireNotNull(second.items.single().artwork)
        assertEquals("/api/media-library/v1/libraries/lib_1/items/series_1/artwork/art_1", repo.artworkEndpoint(artwork))
        assertFalse(artwork.toString().contains("art_1"))
        assertTrue(seen.any { it.contains("cursor=opaque+%2B%2F%3D") })
        val requestsBefore = seen.size
        assertTrue(runCatching { repo.catalog(query.copy(limit = 3), cursor) }.exceptionOrNull() is IllegalArgumentException)
        assertEquals(requestsBefore, seen.size)
        val series = second.items.single().ref
        val detailCursor = (repo.catalogDetail(series) as MediaReadResult.Success).value as MediaCatalogDetail.Partial
        val detail = (repo.catalogDetail(series, detailCursor.nextCursor) as MediaReadResult.Success).value as MediaCatalogDetail.Complete
        assertEquals(MediaCatalogDetailState.PARTIAL_METADATA, detail.state); assertEquals(series, detail.card?.ref)
        val season = (repo.seasons(series, limit = 2) as MediaReadResult.Success).value.items.single()
        assertEquals(0L, season.number)
        val episode = (repo.episodes(series, season, limit = 2) as MediaReadResult.Success).value.items.single()
        val episodePlayback = requireNotNull(episode.playback)
        assertEquals(MediaCatalogPlaybackMode.COMBINED_FILE, episodePlayback.mode)
        assertFalse(episodePlayback.independentStart)
        assertEquals(listOf("episode_1", "episode_2"), episodePlayback.coveredEpisodes.map { it.itemId })
        assertEquals(2L, (repo.episodeCounts(series, season) as MediaReadResult.Success).value.specials)
        val source = (repo.playbackVariants(episode.ref) as MediaReadResult.Success).value.items.single()
        assertFalse(source.toString().contains("fixture.mkv"))
        val playback = (repo.resolvePlayback(source) as MediaReadResult.Success).value
        assertEquals("/api/media-library/v1/streams/lease_fixture/original", repo.playbackEndpoint(playback))
        assertEquals(2L, playback.leaseGeneration); assertEquals(999L, playback.renewAfter)
        assertFalse(playback.toString().contains("lease_fixture")); assertFalse(playback.toString().contains("timeline_fixture"))
        resolutionBody = resolution(includeEndpoint = false)
        assertNull((repo.resolvePlayback(source) as MediaReadResult.Success).value.endpoint)
        resolutionBody = resolution().put("endpoint", "https://example.invalid/api/media-library/v1/streams/lease_fixture/original")
        val invalidPlayback = (repo.resolvePlayback(source) as MediaReadResult.Failure).error
        assertEquals(MediaFailureKind.INVALID_RESPONSE, invalidPlayback.kind); assertTrue(invalidPlayback.mutationMayHaveCommitted)
        resolutionBody = resolution().put("leaseId", "different_lease")
        assertEquals(MediaFailureKind.INVALID_RESPONSE, (repo.resolvePlayback(source) as MediaReadResult.Failure).error.kind)
        assertTrue(seen.any { it.contains("cursor=row+%2B%2F%3D") })
        journal.close()
    }

    @Test fun playbackRenewsTheSameLeaseAndClosesBothEnds() = runBlocking<Unit> {
        val profile = ServerProfile(name = "fixture", address = "https://example.invalid/prefix")
        val stream = "/api/media-library/v1/streams/lease_fixture/original"
        val serverSession = "/api/media-library/v1/playback-sessions/session_fixture"
        val localUrl = "http://127.0.0.1:11080/stream/fixture"
        val now = System.currentTimeMillis()
        val renewed = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        var renewOperation: String? = null
        val session = bound(profile) { command ->
            when (command.getString("op")) {
                "open" -> "catalog-lease"
                "token" -> token()
                "asset" -> localUrl.also { assertEquals(stream, command.getString("endpoint")); events += "asset" }
                "revoke" -> null.also { assertEquals(localUrl, command.getString("url")); events += "revoke" }
                "request" -> when (val endpoint = command.getString("endpoint")) {
                    "$serverSession/renew" -> {
                        assertEquals("POST", command.getString("method"))
                        val body = command.getJSONObject("body")
                        assertEquals(2L, body.getLong("expectedLeaseGeneration"))
                        val operation = body.getString("operationId")
                        if (renewOperation == null) {
                            renewOperation = operation
                            reply(503)
                        } else {
                            assertEquals(renewOperation, operation)
                            events += "renew"
                            renewed.complete(Unit)
                            reply(200, JSONObject().put("sessionId", "session_fixture").put("leaseId", "lease_fixture")
                                .put("leaseGeneration", 3).put("renewAfter", now + 200_000).put("expiresAt", now + 300_000))
                        }
                    }
                    serverSession -> reply(204).also { assertEquals("DELETE", command.getString("method")); events += "close" }
                    else -> when {
                        "/variants?" in endpoint -> reply(200, JSONObject().put("items", JSONArray().put(variant())))
                        endpoint.endsWith("/playback-resolutions") -> reply(200, resolution().put("renewAfter", now - 1000)
                            .put("expiresAt", now + 300_000))
                        else -> reply(404)
                    }
                }
                else -> error("Unknown fixture command")
            }
        }
        val journal = MediaWriteJournal.open(isolatedContext())
        try {
            val repo = MediaLibraryRepository(session, { true }, journal)
            val ref = repo.catalogRef("lib_1", "episode_1")
            val source = (repo.playbackVariants(ref) as MediaReadResult.Success).value.items.single()
            val resolution = (repo.resolvePlayback(source) as MediaReadResult.Success).value
            val lease = repo.openPlaybackLease(resolution)
            assertEquals(localUrl, lease.url)
            val maintenance = launch { lease.maintain() }
            try { withTimeout(12_000) { renewed.await() } }
            finally { maintenance.cancelAndJoin(); lease.release() }
            assertEquals(listOf("asset", "renew", "revoke", "close"), events)
        } finally {
            journal.close()
        }
    }

    @Test fun watchAdmissionSupportsOldServersAndFlushesOrderedProgressBeforeClosing() = runBlocking<Unit> {
        val profile = ServerProfile(name = "fixture", address = "https://example.invalid")
        val sessionEndpoint = "/api/media-library/v1/playback-sessions/session_fixture"
        val events = mutableListOf<String>()
        var modern = false
        var firstBody: String? = null
        fun progress(sequence: Long, position: Long) = JSONObject().put("sequence", sequence)
            .put("positionMs", position).put("durationMs", 100_000).put("completed", false)
        val session = bound(profile) { command ->
            when (command.getString("op")) {
                "open" -> "watch-fixture"
                "token" -> token()
                "asset" -> "http://127.0.0.1:11080/stream/fixture"
                "revoke" -> null.also { events += "revoke" }
                "request" -> when (val endpoint = command.getString("endpoint")) {
                    "/api/client-capabilities" -> reply(200, JSONObject().apply { if (modern) put("catalogWatchProgressV1", true) })
                    "$sessionEndpoint/progress" -> {
                        val body = command.getJSONObject("body")
                        assertEquals(1L, body.getLong("sequence"))
                        assertEquals(40_000L, body.getLong("positionMs"))
                        if (firstBody == null) {
                            firstBody = body.toString()
                            events += "retry"
                            reply(503)
                        } else {
                            assertEquals(firstBody, body.toString())
                            events += "saved"
                            reply(200, progress(1, 40_000))
                        }
                    }
                    sessionEndpoint -> reply(204).also { events += "close" }
                    else -> when {
                        "/variants?" in endpoint -> reply(200, JSONObject().put("items", JSONArray().put(variant())))
                        endpoint.endsWith("/playback-resolutions") -> {
                            val body = command.getJSONObject("body")
                            if (!modern && body.length() != 3) reply(400)
                            else {
                                if (modern) assertTrue(body.getBoolean("watchProgress"))
                                val result = resolution()
                                if (modern) result.put("watchProgress", progress(0, if (body.optBoolean("fromStart")) 0 else 28_000))
                                reply(200, result)
                            }
                        }
                        else -> reply(404)
                    }
                }
                else -> error("Unknown fixture command")
            }
        }
        val journal = MediaWriteJournal.open(isolatedContext())
        try {
            val repo = MediaLibraryRepository(session, { true }, journal)
            val source = (repo.playbackVariants(repo.catalogRef("lib_1", "episode_1")) as MediaReadResult.Success).value.items.single()
            suspend fun open(fromStart: Boolean) = repo.openPlaybackLease(
                (repo.resolvePlayback(source, trackProgress = true, fromStart = fromStart) as MediaReadResult.Success).value)
            val legacy = open(fromStart = true)
            assertEquals(0L, legacy.startPositionMs)
            legacy.recordProgress(1_000, 100_000, false)
            legacy.release()
            assertEquals(listOf("revoke", "close"), events)
            events.clear()

            modern = true
            val resumable = open(fromStart = false)
            assertEquals(28_000L, resumable.startPositionMs)
            resumable.recordProgress(40_000, 100_000, false)
            resumable.release()
            assertEquals(listOf("retry", "saved", "revoke", "close"), events)
            val restart = open(fromStart = true)
            assertEquals(0L, restart.startPositionMs)
            restart.release()
        } finally {
            journal.close()
        }
    }

    @Test fun personalStateRetryUsesTheOriginalOperationAndReadsFreshState() = runBlocking<Unit> {
        val profile = ServerProfile(name = "fixture", address = "https://example.invalid")
        val endpoint = "/api/media-library/v1/libraries/lib_1/items/movie_1/user-state"
        var sent: String? = null
        var attempts = 0
        fun state(favorite: Boolean, revision: Long) = JSONObject().put("favorite", favorite)
            .put("manualWatched", JSONObject.NULL).put("revision", revision).put("watchResetRevision", 0)
        val session = bound(profile) { command ->
            when (command.getString("op")) {
                "open" -> "catalog-state"
                "token" -> token()
                "request" -> {
                    assertEquals(endpoint, command.getString("endpoint"))
                    if (command.getString("method") == "GET") reply(200, state(false, 2))
                    else {
                        assertEquals("PATCH", command.getString("method"))
                        val body = command.getJSONObject("body")
                        assertTrue(body.getBoolean("favorite"))
                        assertEquals(0L, body.getLong("expectedRevision"))
                        if (attempts++ == 0) {
                            sent = body.getString("operationId")
                            reply(503, JSONObject().put("code", "write_outcome_unknown"))
                        } else {
                            assertEquals(sent, body.getString("operationId"))
                            reply(200, state(true, 1))
                        }
                    }
                }
                else -> error("Unknown fixture command")
            }
        }
        val context = isolatedContext()
        val first = MediaWriteJournal.open(context)
        val repo = MediaLibraryRepository(session, { true }, first)
        val ref = repo.catalogRef("lib_1", "movie_1")
        val operation = repo.newOperation()
        val failed = repo.updateUserState(operation, ref, 0, favorite = true) as MediaWriteResult.Failure
        assertTrue(failed.error.mutationMayHaveCommitted)
        first.close()
        val reopened = MediaWriteJournal.open(context)
        try {
            val restored = MediaLibraryRepository(session, { true }, reopened)
            val item = restored.catalogRef("lib_1", "movie_1")
            assertEquals(operation, restored.pendingUserStateOperation(item))
            assertNull(restored.pendingUserStateOperation(restored.catalogRef("lib_1", "other_item")))
            val receipt = (restored.retryOperation(operation) as MediaWriteResult.Success).value as MediaCatalogUserState
            assertTrue(receipt.favorite)
            val fresh = (restored.getUserState(item) as MediaReadResult.Success).value
            assertFalse(fresh.favorite)
            assertEquals(2L, fresh.revision)
            restored.forgetResolvedOperation(operation)
            assertTrue(reopened.records(restored.scope.account).isEmpty())
        } finally { reopened.close() }
    }

    @Test fun unknownStatesScopeAndCursorFailuresDoNotBecomeEmptySuccess() = runBlocking<Unit> {
        var responseMode = "partial"
        val profile = ServerProfile(name = "fixture", address = "https://example.invalid")
        val session = bound(profile) { command -> when (command.getString("op")) {
            "open" -> "catalog-errors"
            "token" -> token()
            "request" -> when (responseMode) {
                "partial" -> reply(200, page(JSONArray(), "partial", "cursor_fixture"))
                "repeat" -> reply(200, page(JSONArray(), "partial", "cursor_fixture"))
                "expired" -> reply(410)
                "stale" -> reply(409)
                "permission" -> reply(403)
                "missing" -> reply(404)
                "rate" -> reply(429)
                "invalid" -> reply(422)
                "unknown_page" -> reply(200, page(JSONArray(), "new_server_state"))
                "unknown_card" -> reply(200, page(JSONArray().put(card("video_1", "video", "future_state"))))
                "offline_card" -> reply(200, page(JSONArray().put(card("video_1", "video", "offline"))))
                "unsafe_art" -> reply(200, page(JSONArray().put(card("video_1", "video").put("artwork", JSONObject().put("assetId", "art_1")
                    .put("revision", 3).put("role", "poster").put("endpoint", "https://example.invalid/unsafe")))))
                "bad_deferred" -> reply(200, page(JSONArray().put(card("series_1", "series").put("episodes", counts(state = "deferred").put("collected", 2)))))
                else -> reply(503)
            }
            else -> null
        } }
        val journal = MediaWriteJournal.open(isolatedContext())
        val repo = MediaLibraryRepository(session, { true }, journal)
        val query = MediaCatalogQuery(limit = 2)
        val cursor = requireNotNull((repo.catalog(query) as MediaReadResult.Success).value.nextCursor)
        responseMode = "repeat"
        assertEquals(MediaFailureKind.INVALID_RESPONSE, (repo.catalog(query, cursor) as MediaReadResult.Failure).error.kind)
        responseMode = "expired"
        assertEquals(MediaFailureKind.CURSOR_EXPIRED, (repo.catalog(query, cursor) as MediaReadResult.Failure).error.kind)
        responseMode = "stale"
        assertEquals(MediaFailureKind.CURSOR_STALE, (repo.catalog(query, cursor) as MediaReadResult.Failure).error.kind)
        responseMode = "permission"
        assertEquals(MediaFailureKind.FORBIDDEN, (repo.catalog(query) as MediaReadResult.Failure).error.kind)
        responseMode = "missing"
        assertEquals(MediaFailureKind.NOT_FOUND, (repo.catalog(query) as MediaReadResult.Failure).error.kind)
        responseMode = "rate"
        assertEquals(MediaFailureKind.RATE_LIMITED, (repo.catalog(query) as MediaReadResult.Failure).error.kind)
        responseMode = "invalid"
        assertEquals(MediaFailureKind.INVALID, (repo.catalog(query) as MediaReadResult.Failure).error.kind)
        responseMode = "unknown_page"
        assertEquals(MediaFailureKind.INVALID_RESPONSE, (repo.catalog(query) as MediaReadResult.Failure).error.kind)
        responseMode = "unknown_card"
        val unknown = (repo.catalog(query) as MediaReadResult.Success).value.items.single()
        assertEquals(MediaCatalogAvailability.UNKNOWN, unknown.availability)
        assertFalse(unknown.actions.can(MediaCatalogAction.PLAY))
        responseMode = "offline_card"
        val offline = (repo.catalog(query) as MediaReadResult.Success).value.items.single()
        assertEquals(MediaCatalogAvailability.OFFLINE, offline.availability); assertFalse(offline.actions.can(MediaCatalogAction.PLAY))
        responseMode = "unsafe_art"
        assertEquals(MediaFailureKind.INVALID_RESPONSE, (repo.catalog(query) as MediaReadResult.Failure).error.kind)
        responseMode = "bad_deferred"
        assertEquals(MediaFailureKind.INVALID_RESPONSE, (repo.catalog(query) as MediaReadResult.Failure).error.kind)
        responseMode = "offline"
        assertEquals(MediaFailureKind.UNAVAILABLE, (repo.catalog(query) as MediaReadResult.Failure).error.kind)
        val other = MediaLibraryRepository(bound(profile, 2) { command -> when (command.getString("op")) { "open" -> "other"; "token" -> token(); else -> null } }, { true }, journal)
        assertTrue(runCatching { other.catalog(query, cursor) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { other.seasons(repo.catalogRef("lib_1", "series_1")) }.exceptionOrNull() is IllegalArgumentException)
        journal.close()
    }

    @Test fun explicitSeriesMappingRetainsUnknownConfirmationForReplay() = runBlocking<Unit> {
        val profile = ServerProfile(name = "fixture", address = "https://example.invalid")
        val base = "/api/media-library/v1/libraries/lib_1/items/video_1"
        var attempts = 0
        var originalOperation: String? = null
        val session = bound(profile) { command -> when (command.getString("op")) {
            "open" -> "mapping-fixture"
            "token" -> token()
            "request" -> {
                val endpoint = command.getString("endpoint")
                when (endpoint) {
                    "$base/identification" -> reply(200, JSONObject()
                        .put("ref", JSONObject().put("libraryId", "lib_1").put("itemId", "video_1"))
                        .put("title", "Fixture").put("structureKind", "video").put("matchState", "unmatched")
                        .put("itemRevision", 3).put("structureRevision", 4).put("externalIds", JSONArray()))
                    "$base/mapping-previews" -> {
                        val body = command.getJSONObject("body")
                        assertEquals("assign_series", body.getString("action"))
                        assertEquals(0, body.getInt("seasonNumber"))
                        assertEquals(listOf(1, 2), (0 until body.getJSONArray("episodeNumbers").length()).map { body.getJSONArray("episodeNumbers").getInt(it) })
                        reply(200, JSONObject().put("previewId", "mp_1").put("expiresAt", 2000000000000L)
                            .put("mapping", JSONObject().put("libraryId", "lib_1").put("itemId", "video_1")
                                .put("itemRevision", 3).put("structureRevision", 4).put("seasonNumber", 0)
                                .put("episodeNumbers", JSONArray().put(1).put(2)).put("newSeriesTitle", "Fixture series"))
                            .put("preservedManualFields", JSONArray().put("title"))
                            .put("playMode", "combined_file").put("independentStart", false))
                    }
                    "$base/mapping-commands" -> {
                        val body = command.getJSONObject("body")
                        assertEquals("mp_1", body.getString("previewId"))
                        if (attempts++ == 0) {
                            originalOperation = body.getString("operationId")
                            reply(503, JSONObject().put("code", "write_outcome_unknown"))
                        } else {
                            assertEquals(originalOperation, body.getString("operationId"))
                            reply(200, JSONObject().put("libraryId", "lib_1").put("itemId", "video_1")
                                .put("seriesId", "series_1").put("seasonId", "season_1")
                                .put("episodeIds", JSONArray().put("video_1").put("episode_2"))
                                .put("mappingRevision", "mr_1").put("itemRevision", 5).put("structureRevision", 6)
                                .put("playMode", "combined_file").put("independentStart", false))
                        }
                    }
                    else -> reply(404)
                }
            }
            else -> null
        } }
        val context = isolatedContext()
        val first = MediaWriteJournal.open(context)
        val repo = MediaLibraryRepository(session, { true }, first)
        val ref = repo.catalogRef("lib_1", "video_1")
        val item = (repo.identification(ref) as MediaReadResult.Success).value
        val preview = (repo.previewSeriesMapping(repo.newOperation(), item, "Fixture series", 0, listOf(1, 2)) as MediaReadResult.Success).value
        assertTrue(preview.combined)
        val operation = repo.newOperation()
        val uncertain = repo.confirmSeriesMapping(operation, preview) as MediaWriteResult.Failure
        assertTrue(uncertain.error.mutationMayHaveCommitted)
        first.close()
        val restoredJournal = MediaWriteJournal.open(context)
        try {
            val restored = MediaLibraryRepository(session, { true }, restoredJournal)
            assertEquals(operation, restored.pendingMatchConfirmation(restored.catalogRef("lib_1", "video_1")))
            val result = (restored.retryOperation(operation) as MediaWriteResult.Success).value as MediaSeriesMappingResult
            assertEquals("video_1", result.episodeIds.first())
            assertFalse(result.independentStart)
            restored.forgetResolvedOperation(operation)
        } finally { restoredJournal.close() }
    }

    @Test fun continuePagingRetriesTheFailedCursorAndClearsRevokedData() = runBlocking<Unit> {
        fun continuation(id: String) = JSONObject().put("card", card(id, "episode").apply {
            getJSONObject("canActions").put("resume", true)
        }).put("variant", variant().put("itemId", id).put("variantId", "variant_$id"))
            .put("revision", "a".repeat(43)).put("positionMs", 2_000).put("durationMs", 10_000)
        fun firstRow() = row("continue", "partial", "cursor_fixture")
            .put("continuing", JSONArray().put(continuation("episode_1")))
        val seen = mutableListOf<String>()
        var mode = "network"
        val profile = ServerProfile(name = "fixture", address = "https://example.invalid")
        val session = bound(profile) { command -> when (command.getString("op")) {
            "open" -> "continue-paging"
            "token" -> token()
            "request" -> {
                val endpoint = command.getString("endpoint")
                seen += endpoint
                when {
                    endpoint == "/api/media-library/v1/home" -> reply(200, home()
                        .put("rows", JSONArray().put(firstRow())).put("capabilities", JSONObject().put("watchState", true)))
                    mode == "network" -> reply(503)
                    mode == "expired" -> reply(410)
                    mode == "revoked" -> reply(403)
                    mode == "refresh" -> reply(200, firstRow())
                    else -> reply(200, row("continue").put("continuing", JSONArray().put(continuation("episode_2"))))
                }
            }
            else -> null
        } }
        val journal = MediaWriteJournal.open(isolatedContext())
        val repo = MediaLibraryRepository(session, { true }, journal)
        val watch = ContinueWatching(repo, this)
        try {
            val home = (repo.home() as MediaReadResult.Success).value
            watch.seed(home)
            watch.load(reset = false)
            val failed = withTimeout(5_000) { watch.state.first { it.error != null } }
            assertEquals("episode_1", failed.items.single().card.ref.itemId)
            assertTrue(failed.hasMore)
            val failedEndpoint = seen.last()
            assertTrue(failedEndpoint.contains("cursor=cursor_fixture"))
            mode = "success"
            watch.retry()
            val resumed = withTimeout(5_000) { watch.state.first { it.items.size == 2 } }
            assertEquals(failedEndpoint, seen.last())
            assertEquals(listOf("episode_1", "episode_2"), resumed.items.map { it.card.ref.itemId })
            assertFalse(resumed.hasMore)

            watch.seed(home)
            mode = "expired"
            watch.load(reset = false)
            val expired = withTimeout(5_000) { watch.state.first { it.error != null } }
            assertEquals("episode_1", expired.items.single().card.ref.itemId)
            assertFalse(expired.hasMore)
            mode = "refresh"
            watch.retry()
            withTimeout(5_000) { watch.state.first { it.error == null && it.hasMore } }
            assertEquals("/api/media-library/v1/home/rows/continue", seen.last())

            watch.seed(home)
            mode = "revoked"
            watch.load(reset = false)
            val revoked = withTimeout(5_000) { watch.state.first { it.error != null } }
            assertTrue(revoked.items.isEmpty())
            assertFalse(revoked.hasMore)
        } finally {
            watch.clear()
            journal.close()
        }
    }

    @Test fun changedDeviceSessionCancelsAResultButOrdinaryRenewalDoesNot() = runBlocking<Unit> {
        var currentToken = token("device_a")
        var nextToken = token("device_a", "renewed")
        val profile = ServerProfile(name = "fixture", address = "https://example.invalid")
        val session = bound(profile, initialToken = currentToken) { command -> when (command.getString("op")) {
            "open" -> "device-catalog"
            "token" -> currentToken
            "request" -> { currentToken = nextToken; reply(200, home()) }
            else -> null
        } }
        val journal = MediaWriteJournal.open(isolatedContext())
        val repo = MediaLibraryRepository(session, { true }, journal)
        assertTrue(repo.home() is MediaReadResult.Success)
        nextToken = token("device_b")
        assertTrue(runCatching { repo.home() }.exceptionOrNull() is CancellationException)
        journal.close()
    }
}
