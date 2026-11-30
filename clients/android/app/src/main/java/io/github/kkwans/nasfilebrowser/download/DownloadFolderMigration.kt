package io.github.kkwans.nasfilebrowser.download

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Existing tasks keep their original URI and resume position. */
class DownloadFolderMigration : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE downloads ADD COLUMN relativeDirectory TEXT NOT NULL DEFAULT ''")
    }
}

class DownloadPlaybackMigration : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE downloads ADD COLUMN progressIdentity TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE downloads ADD COLUMN progressUpdatedAt INTEGER NOT NULL DEFAULT 0")
        db.execSQL("UPDATE downloads SET progressUpdatedAt = updatedAt WHERE positionMs > 0")
    }
}
