package io.github.kkwans.fileway.tv

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

class TvDownloadMigration : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `downloads` (`id` TEXT NOT NULL, `jobId` INTEGER NOT NULL, `accountKey` TEXT NOT NULL, `profileId` TEXT NOT NULL, `sourceRevision` INTEGER NOT NULL, `path` TEXT NOT NULL, `wirePath` TEXT NOT NULL, `name` TEXT NOT NULL, `type` TEXT NOT NULL, `expectedSize` INTEGER NOT NULL, `modified` TEXT NOT NULL, `identity` TEXT NOT NULL, `sourceLabel` TEXT NOT NULL, `treeUri` TEXT NOT NULL, `localUri` TEXT NOT NULL, `status` TEXT NOT NULL, `downloaded` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `generation` INTEGER NOT NULL, `error` TEXT NOT NULL, `positionMs` INTEGER NOT NULL, `durationMs` INTEGER NOT NULL, `relativeDirectory` TEXT NOT NULL DEFAULT '', `activeMillis` INTEGER NOT NULL DEFAULT 0, `timingComplete` INTEGER NOT NULL DEFAULT 0, `progressIdentity` TEXT NOT NULL DEFAULT '', `progressUpdatedAt` INTEGER NOT NULL DEFAULT 0, `mediaLibraryId` TEXT NOT NULL DEFAULT '', `mediaItemId` TEXT NOT NULL DEFAULT '', `mediaEditionId` TEXT NOT NULL DEFAULT '', `mediaVariantId` TEXT NOT NULL DEFAULT '', `mediaBindingId` TEXT NOT NULL DEFAULT '', `mediaFileRevision` INTEGER NOT NULL DEFAULT 0, `mediaIdentityEpoch` INTEGER NOT NULL DEFAULT 0, `mediaWorkId` TEXT NOT NULL DEFAULT '', `mediaWorkTitle` TEXT NOT NULL DEFAULT '', `mediaSeasonId` TEXT NOT NULL DEFAULT '', `mediaEpisodeNumber` INTEGER NOT NULL DEFAULT 0, `mediaPosterPath` TEXT NOT NULL DEFAULT '', PRIMARY KEY(`id`))")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_downloads_jobId` ON `downloads` (`jobId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_downloads_accountKey_createdAt` ON `downloads` (`accountKey`, `createdAt`)")
    }
}
