package io.github.kkwans.nasfilebrowser.update

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

class ReleaseClientTest {
    private lateinit var server: HttpServer
    private lateinit var baseUrl: String

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
    }

    @After
    fun tearDown() {
        server.stop(0)
    }

    private class InMemoryCatalogCache : ReleaseCatalogCache {
        var stored: CachedReleaseCatalog? = null
        override fun load(): CachedReleaseCatalog? = stored
        override fun save(etag: String, json: String) {
            stored = CachedReleaseCatalog(etag, json)
        }
    }

    private fun sampleApiJson(tag: String = "android-1.9.15", version: String = "1.9.15"): String = """
        [
          {
            "tag_name": "$tag",
            "draft": false,
            "prerelease": false,
            "body": "Release notes for $version",
            "assets": [
              {
                "id": 123456,
                "name": "fileway-android-$version.apk",
                "browser_download_url": "https://github.com/Kkwans/Fileway/releases/download/$tag/fileway-android-$version.apk",
                "size": 65432100,
                "state": "uploaded"
              }
            ]
          }
        ]
    """.trimIndent()

    @Test
    fun etagCacheSavesOn200AndHits304WithCorrectApiVersionHeader() = runBlocking {
        val requests = AtomicInteger(0)
        val seenApiVersions = mutableListOf<String?>()
        val seenIfNoneMatch = mutableListOf<String?>()
        server.createContext("/api/releases") { exchange ->
            val callIndex = requests.incrementAndGet()
            seenApiVersions += exchange.requestHeaders.getFirst("X-GitHub-Api-Version")
            seenIfNoneMatch += exchange.requestHeaders.getFirst("If-None-Match")
            if (callIndex == 1) {
                val bytes = sampleApiJson().toByteArray(Charsets.UTF_8)
                exchange.responseHeaders.add("ETag", "\"etag-v1\"")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            } else {
                exchange.sendResponseHeaders(304, -1)
                exchange.close()
            }
        }

        val cache = InMemoryCatalogCache()
        val client = ReleaseClient(
            cache = cache,
            apiReleasesUrl = "$baseUrl/api/releases",
            atomFeedUrl = "$baseUrl/unreachable.atom",
            expandedAssetsBaseUrl = "$baseUrl/expanded_assets",
        )

        val first = client.catalog()
        assertEquals(1, first.releases.size)
        assertEquals("android-1.9.15", first.releases.single().tag)
        assertEquals("\"etag-v1\"", cache.stored?.etag)

        val second = client.catalog()
        assertEquals(1, second.releases.size)
        assertEquals("android-1.9.15", second.releases.single().tag)

        assertEquals(listOf("2022-11-28", "2022-11-28"), seenApiVersions)
        assertEquals(listOf<String?>(null, "\"etag-v1\""), seenIfNoneMatch)
    }

    @Test
    fun rateLimited403FallsBackToAtomAndExpandedAssets() = runBlocking {
        server.createContext("/api/releases") { exchange ->
            exchange.responseHeaders.add("X-RateLimit-Remaining", "0")
            exchange.sendResponseHeaders(403, -1)
            exchange.close()
        }
        server.createContext("/releases.atom") { exchange ->
            val atom = """
                <?xml version="1.0" encoding="UTF-8"?>
                <feed xmlns="http://www.w3.org/2005/Atom">
                  <title>Release notes from Fileway</title>
                  <entry>
                    <id>tag:github.com,2008:Repository/1/server-1.9.15</id>
                    <link rel="alternate" type="text/html" href="https://github.com/Kkwans/Fileway/releases/tag/server-1.9.15"/>
                    <content type="html">&lt;p&gt;Server only&lt;/p&gt;</content>
                  </entry>
                  <entry>
                    <id>tag:github.com,2008:Repository/1/android-preview-1.9.16-r2-abc1234</id>
                    <link rel="alternate" type="text/html" href="https://github.com/Kkwans/Fileway/releases/tag/android-preview-1.9.16-r2-abc1234"/>
                    <content type="html">&lt;p&gt;Preview fixes&lt;/p&gt;</content>
                  </entry>
                  <entry>
                    <id>tag:github.com,2008:Repository/1/android-1.9.15</id>
                    <link rel="alternate" type="text/html" href="https://github.com/Kkwans/Fileway/releases/tag/android-1.9.15"/>
                    <content type="html">&lt;p&gt;Stable release&lt;/p&gt;</content>
                  </entry>
                  <entry>
                    <id>tag:github.com,2008:Repository/1/android-1.9.14</id>
                    <link rel="alternate" type="text/html" href="https://github.com/Kkwans/Fileway/releases/tag/android-1.9.14"/>
                    <content type="html">&lt;p&gt;Older release&lt;/p&gt;</content>
                  </entry>
                </feed>
            """.trimIndent().toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, atom.size.toLong())
            exchange.responseBody.use { it.write(atom) }
        }
        server.createContext("/expanded_assets/android-1.9.15") { exchange ->
            val html = """
                <ul>
                  <li class="Box-row">
                    <a href="/Kkwans/Fileway/releases/download/android-1.9.15/fileway-android-1.9.15.apk">fileway-android-1.9.15.apk</a>
                    <span class="color-fg-muted">62.4 MB</span>
                  </li>
                </ul>
            """.trimIndent().toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, html.size.toLong())
            exchange.responseBody.use { it.write(html) }
        }
        server.createContext("/expanded_assets/android-preview-1.9.16-r2-abc1234") { exchange ->
            val html = """
                <ul>
                  <li class="Box-row">
                    <a href="/Kkwans/Fileway/releases/download/android-preview-1.9.16-r2-abc1234/fileway-android-1.9.16-preview-r2.apk">apk</a>
                    <span class="color-fg-muted">63.1 MB</span>
                  </li>
                </ul>
            """.trimIndent().toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, html.size.toLong())
            exchange.responseBody.use { it.write(html) }
        }
        server.createContext("/Kkwans/Fileway/releases/download/android-1.9.15/fileway-android-1.9.15.apk") { exchange ->
            exchange.responseHeaders.add("Content-Length", "65432100")
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        server.createContext("/Kkwans/Fileway/releases/download/android-preview-1.9.16-r2-abc1234/fileway-android-1.9.16-preview-r2.apk") { exchange ->
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
        }

        val client = ReleaseClient(
            apiReleasesUrl = "$baseUrl/api/releases",
            atomFeedUrl = "$baseUrl/releases.atom",
            expandedAssetsBaseUrl = "$baseUrl/expanded_assets",
            downloadOrigin = baseUrl,
        )

        val catalog = client.catalog()
        assertTrue(catalog.complete)
        assertEquals(3, catalog.releases.size)

        val stable = catalog.releases.single { it.tag == "android-1.9.15" }
        assertFalse(stable.preview)
        assertEquals("Stable release", stable.notes)
        assertEquals(65432100L, stable.assets.single().size)
        assertTrue(stable.assets.single().id > 0L)

        val preview = catalog.releases.single { it.tag == "android-preview-1.9.16-r2-abc1234" }
        assertTrue(preview.preview)
        assertEquals(2, preview.previewRevision)
        assertEquals(63_100_000L, preview.assets.single().size)

        val older = catalog.releases.single { it.tag == "android-1.9.14" }
        assertTrue(older.assets.isEmpty())

        // Verify assets constructed with GitHub origin satisfy UpdatePolicy.trusted & compatible
        val githubParsed = parseExpandedAssets(
            """<li><a href="/Kkwans/Fileway/releases/download/android-1.9.15/fileway-android-1.9.15.apk">apk</a><span>62.4 MB</span></li>""",
            "android-1.9.15",
            "https://github.com",
        ).single()
        val trustedAsset = UpdateAsset(
            id = stableAssetId(githubParsed.url),
            name = githubParsed.name,
            url = githubParsed.url,
            size = 65432100L,
        )
        assertTrue(UpdatePolicy.trusted(trustedAsset, "android-1.9.15"))
        assertNotNull(UpdatePolicy.compatible(stable.copy(assets = listOf(trustedAsset)), listOf("arm64-v8a")))
    }

    @Test
    fun proxyFallbackSucceedsWithoutCacheMissHeader() = runBlocking {
        server.createContext("/api/releases") { exchange ->
            exchange.sendResponseHeaders(429, -1)
            exchange.close()
        }
        server.createContext("/releases.atom") { exchange ->
            exchange.sendResponseHeaders(503, -1)
            exchange.close()
        }
        server.createContext("/api/app-updates/releases") { exchange ->
            val bytes = sampleApiJson().toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("X-Fileway-Update-Cache", "hit")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }

        val client = ReleaseClient(
            serverBaseUrl = baseUrl,
            apiReleasesUrl = "$baseUrl/api/releases",
            atomFeedUrl = "$baseUrl/releases.atom",
            expandedAssetsBaseUrl = "$baseUrl/expanded_assets",
        )

        val catalog = client.catalog()
        val asset = catalog.releases.single().assets.single()
        assertTrue(asset.url.startsWith("$baseUrl/api/app-updates/download?url="))
    }

    @Test
    fun allChannelsFailingReturnsFriendlyNetworkErrorMessage() = runBlocking {
        server.createContext("/api/releases") { exchange ->
            exchange.sendResponseHeaders(500, -1)
            exchange.close()
        }
        server.createContext("/releases.atom") { exchange ->
            exchange.sendResponseHeaders(500, -1)
            exchange.close()
        }

        val client = ReleaseClient(
            serverBaseUrl = null,
            apiReleasesUrl = "$baseUrl/api/releases",
            atomFeedUrl = "$baseUrl/releases.atom",
            expandedAssetsBaseUrl = "$baseUrl/expanded_assets",
        )

        try {
            client.catalog()
            fail("Expected IOException when all update channels fail")
        } catch (error: IOException) {
            assertEquals("检查更新失败，请检查网络连接后重试", error.message)
            assertFalse(error.message.orEmpty().contains("中转服务器"))
            assertFalse(error.message.orEmpty().contains("连接 NAS"))
        }
    }
}
