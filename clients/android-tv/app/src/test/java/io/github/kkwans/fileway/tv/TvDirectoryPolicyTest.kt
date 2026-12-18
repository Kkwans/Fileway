package io.github.kkwans.fileway.tv

import io.github.kkwans.fileway.tv.medialibrary.tvEraseCharacter
import io.github.kkwans.fileway.tv.medialibrary.tvSearchTokens
import io.github.kkwans.nasfilebrowser.app.ResourceRef
import io.github.kkwans.nasfilebrowser.app.mediaKey
import io.github.kkwans.nasfilebrowser.data.RecentAccessEntry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class TvDirectoryPolicyTest {
    private val movie = ResourceRef("/B.mkv", "/B.mkv", "B.mkv", false, "", 300, "2026-05-10T10:00:00+08:00")
    private val folder = ResourceRef("/目录", "/%E7%9B%AE%E5%BD%95", "目录", true, "", 0)
    private val second = ResourceRef("/a.mp4", "/a.mp4", "a.mp4", false, "", 80, "2026-05-10T07:00:00Z")

    @Test fun defaultKeepsExistingFolderFirstNameOrder() {
        val source = listOf(movie, folder, second)
        assertEquals(listOf(folder, second, movie), orderedTvDirectory(source, TvDirectoryOrder.DEFAULT))
    }

    @Test fun hashFolderPreferenceChangesOnlyTheVisibleDirectoryRows() {
        val hidden = ResourceRef("/#cache", "/%23cache", "#cache", true, "", 0)
        val photo = ResourceRef("/#photo.jpg", "/%23photo.jpg", "#photo.jpg", false, "image", 5)
        val child = ResourceRef("/#cache/plain", "/%23cache/plain", "plain", true, "", 0)
        val source = listOf(hidden, folder, photo, child)
        val defaults = TvState(rootEntries = source)
        val expected = listOf(folder, photo, child)
        assertEquals(expected, source.tvFolderVisibility(defaults.hideHashFolders))
        assertEquals(expected, remoteVisibleFiles(defaults, { error("home") }, { emptyList() }, { emptyList() }))
        assertEquals(source, source.tvFolderVisibility(false))
        assertEquals("/%23cache", source.first().wirePath)
    }

    @Test fun coversUseOnlyKnownPhotosUnderVisibleFoldersAndExactWireIdentities() {
        val albums = TvPhotoCovers()
        val first = ResourceRef("/�", "/%FF", "�", true, "", 0)
        val second = first.copy(wirePath = "/%FE")
        val image = ResourceRef("/�/#x.jpg", "/%FF/%23x.jpg", "#x.jpg", false, "image", 16)
        val hidden = RecentAccessEntry("1", "/�/#cache/x.jpg", "/%FE/%23cache/x.jpg", "x.jpg", false, 1L)
        albums.record(first.wirePath, image)
        val hints = albums.candidates("/", listOf(first, second), listOf(hidden), true)
        assertEquals(listOf(TvPhotoAlbum(first, image)), hints)
        assertEquals(2, albums.candidates("/", listOf(first, second), listOf(hidden), false).size)
        val item = JSONObject().put("wirePath", image.wirePath).put("name", image.name).put("isDir", false)
            .put("type", "image").put("size", 16)
        val row = JSONObject().put("wirePath", image.wirePath).put("status", 200).put("item", item)
        val rows = JSONArray().put(row)
        assertEquals(hints, verifiedTvPhotoAlbums(hints, rows))
        row.put("status", 403)
        assertEquals(emptyList<TvPhotoAlbum>(), verifiedTvPhotoAlbums(hints, rows))
        row.put("status", 200)
        item.put("wirePath", "/%FE/%23x.jpg")
        assertEquals(emptyList<TvPhotoAlbum>(), verifiedTvPhotoAlbums(hints, rows))
        albums.clear()
        assertEquals(emptyList<TvPhotoAlbum>(), albums.candidates("/", listOf(first), emptyList(), true))
    }

    @Test fun navigationReadsOnlyTheKnownRowUntilIdentityChanges() {
        var reads = 0
        val large = object : AbstractList<ResourceRef>() {
            override val size = 2_000
            override fun get(index: Int): ResourceRef {
                reads++
                return if (index == 1_627) movie else folder
            }
        }
        val position = TvDirectorySelection(movie.mediaKey, 1_627)
        assertEquals(1_627, position.resolve(large, 0))
        assertEquals(1, reads)
        assertEquals(1, position.resolve(listOf(second, movie, folder), 0))
        assertEquals(0, position.resolve(listOf(second, folder), 0))
    }

    @Test fun aDifferentFileAtTheSamePositionCannotInheritSelection() {
        val position = TvDirectorySelection(movie.mediaKey, 1)
        assertEquals(2, position.resolve(listOf(folder, second, movie), 0))
        assertEquals(0, position.resolve(listOf(movie, second), 1))
    }

    @Test fun actualSizeTimeAndCaseInsensitiveNamesKeepDirectoryFirst() {
        val visible = listOf(movie, folder, second)
        fun ordered(order: TvDirectoryOrder) = orderedTvDirectory(visible, order)
        assertEquals(listOf(folder, second, movie), ordered(TvDirectoryOrder.ASC))
        assertEquals(listOf(folder, movie, second), ordered(TvDirectoryOrder.DESC))
        assertEquals(listOf(folder, movie, second), ordered(TvDirectoryOrder.SIZE))
        assertEquals(listOf(folder, second, movie), ordered(TvDirectoryOrder.MODIFIED))
    }

    @Test fun searchableRomanizationRetainsInitialsAndMixedDigits() {
        assertEquals(listOf("dianying4k", "dy4"), tvSearchTokens("Dian Ying-4K"))
        assertEquals("片名", tvEraseCharacter("片名🎬"))
        assertEquals("", tvEraseCharacter(""))
    }
}
