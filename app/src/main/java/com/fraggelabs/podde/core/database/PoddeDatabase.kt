package com.fraggelabs.podde.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.fraggelabs.podde.core.database.dao.EpisodeDao
import com.fraggelabs.podde.core.database.dao.PodcastDao
import com.fraggelabs.podde.core.database.dao.QueueDao
import com.fraggelabs.podde.core.database.dao.SyncTombstoneDao
import com.fraggelabs.podde.core.database.entity.EpisodeEntity
import com.fraggelabs.podde.core.database.entity.PodcastEntity
import com.fraggelabs.podde.core.database.entity.QueueItemEntity
import com.fraggelabs.podde.core.database.entity.SyncTombstoneEntity

@Database(
    entities = [
        PodcastEntity::class,
        EpisodeEntity::class,
        QueueItemEntity::class,
        SyncTombstoneEntity::class
    ],
    version = 2,
    exportSchema = true
)
@TypeConverters(PoddeConverters::class)
abstract class PoddeDatabase : RoomDatabase() {
    abstract fun podcastDao(): PodcastDao
    abstract fun episodeDao(): EpisodeDao
    abstract fun queueDao(): QueueDao
    abstract fun syncTombstoneDao(): SyncTombstoneDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE podcasts ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE episodes ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sync_tombstones` (
                        `feedUrl` TEXT NOT NULL,
                        `deletedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`feedUrl`)
                    )
                    """.trimIndent()
                )
                // Backfill timestamps for existing local library so initial sync pushes prior progress
                db.execSQL("UPDATE podcasts SET updatedAt = subscribedAt WHERE updatedAt = 0")
                db.execSQL(
                    """
                    UPDATE episodes
                    SET updatedAt = COALESCE(completedAt, lastPlayedAt, 0)
                    WHERE updatedAt = 0 AND (playbackPositionMs > 0 OR isCompleted = 1 OR isArchived = 1)
                    """.trimIndent()
                )
            }
        }
    }
}
