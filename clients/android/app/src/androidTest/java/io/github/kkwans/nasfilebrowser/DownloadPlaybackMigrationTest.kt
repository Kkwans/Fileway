package io.github.kkwans.nasfilebrowser

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.kkwans.nasfilebrowser.data.ClientDatabase
import io.github.kkwans.nasfilebrowser.download.DownloadPlaybackMigration
import io.github.kkwans.nasfilebrowser.download.MediaDownloadMigration
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class DownloadPlaybackMigrationTest {
    @Test fun preservesOfflineProgressAndInitializesSyncMetadata(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "fileway-owned-playback-migration-${UUID.randomUUID()}.db"
        var room: ClientDatabase? = null
        try {
            val schema = JSONObject(InstrumentationRegistry.getInstrumentation().context.assets
                .open("io.github.kkwans.nasfilebrowser.data.ClientDatabase/9.json").bufferedReader().use { it.readText() })
                .getJSONObject("database")
            SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(name), null).use { old ->
                val entities = schema.getJSONArray("entities")
                for (i in 0 until entities.length()) {
                    val entity = entities.getJSONObject(i)
                    val table = entity.getString("tableName")
                    old.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                    val indices = entity.optJSONArray("indices") ?: org.json.JSONArray()
                    for (j in 0 until indices.length()) {
                        old.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                    }
                }
                old.execSQL("INSERT INTO downloads VALUES ('owned-id',7300001,'owned-account','owned-profile',2,'/owned.mkv','/%FF.mkv','owned.mkv','video',8,'2026-01-01T00:00:00Z','8/2026-01-01T00:00:00Z','Owned fixture','content://fixture.invalid/tree/owned','content://fixture.invalid/document/video','completed',8,1,99,3,'',42000,60000,'',0,1)")
                old.version = 9
            }
            room = Room.databaseBuilder(context, ClientDatabase::class.java, name)
                .addMigrations(DownloadPlaybackMigration(), MediaDownloadMigration()).build()
            val saved = room.downloads().get("owned-id")!!
            assertEquals(42000L, saved.positionMs)
            assertEquals(60000L, saved.durationMs)
            assertEquals("", saved.progressIdentity)
            assertEquals(99L, saved.progressUpdatedAt)
            assertFalse(saved.mediaDownload)
            assertEquals("", saved.mediaWorkKey)
            room.downloads().playback(saved.id, 50000, 60000, "v1:8:1767225600000000000", 100)
            assertEquals("v1:8:1767225600000000000", room.downloads().get(saved.id)!!.progressIdentity)
            assertEquals(100L, room.downloads().get(saved.id)!!.progressUpdatedAt)
        } finally {
            room?.close()
            context.deleteDatabase(name)
        }
    }
}
