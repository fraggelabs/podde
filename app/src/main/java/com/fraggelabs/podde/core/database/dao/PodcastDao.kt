package com.fraggelabs.podde.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.fraggelabs.podde.core.database.entity.PodcastEntity
import com.fraggelabs.podde.core.database.model.PodcastWithStats
import kotlinx.coroutines.flow.Flow

@Dao
interface PodcastDao {

    @Query(
        """
        SELECT p.*,
            (SELECT COUNT(*) FROM episodes e
             WHERE e.podcastId = p.id AND e.isCompleted = 0 AND e.isArchived = 0) AS unplayedCount,
            (SELECT COUNT(*) FROM episodes e
             WHERE e.podcastId = p.id) AS totalEpisodeCount
        FROM podcasts p
        ORDER BY p.title COLLATE NOCASE ASC
        """
    )
    fun observeAllWithStats(): Flow<List<PodcastWithStats>>

    @Query("SELECT * FROM podcasts ORDER BY title COLLATE NOCASE ASC")
    suspend fun getAll(): List<PodcastEntity>

    @Query("SELECT * FROM podcasts WHERE updatedAt > :since")
    suspend fun getModifiedSince(since: Long): List<PodcastEntity>

    @Query("UPDATE podcasts SET updatedAt = :updatedAt WHERE id = :podcastId")
    suspend fun touchUpdatedAt(podcastId: Long, updatedAt: Long)

    @Query("SELECT * FROM podcasts WHERE id = :podcastId")
    fun observeById(podcastId: Long): Flow<PodcastEntity?>

    @Query("SELECT * FROM podcasts WHERE id = :podcastId")
    suspend fun getById(podcastId: Long): PodcastEntity?

    @Query("SELECT * FROM podcasts WHERE feedUrl = :feedUrl LIMIT 1")
    suspend fun getByFeedUrl(feedUrl: String): PodcastEntity?

    @Query("SELECT feedUrl FROM podcasts")
    fun observeSubscribedFeedUrls(): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(podcast: PodcastEntity): Long

    @Query(
        """
        UPDATE podcasts
        SET title = :title,
            author = :author,
            description = :description,
            artworkUrl = :artworkUrl,
            websiteUrl = :websiteUrl,
            etag = :etag,
            lastModified = :lastModified,
            lastSyncedAt = :lastSyncedAt
        WHERE id = :podcastId
        """
    )
    suspend fun updateMetadata(
        podcastId: Long,
        title: String,
        author: String,
        description: String,
        artworkUrl: String,
        websiteUrl: String,
        etag: String?,
        lastModified: String?,
        lastSyncedAt: Long
    )

    @Query("UPDATE podcasts SET autoDownloadEnabled = :enabled WHERE id = :podcastId")
    suspend fun setAutoDownloadEnabled(podcastId: Long, enabled: Boolean)

    @Query("UPDATE podcasts SET keepLatestDownloadsOverride = :limit WHERE id = :podcastId")
    suspend fun setKeepLatestOverride(podcastId: Long, limit: Int?)

    @Query("DELETE FROM podcasts WHERE id = :podcastId")
    suspend fun deleteById(podcastId: Long)
}
