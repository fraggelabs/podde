package com.fraggelabs.podde.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.fraggelabs.podde.core.database.entity.DownloadStatus
import com.fraggelabs.podde.core.database.entity.EpisodeEntity
import com.fraggelabs.podde.core.database.model.AutoDownloadCandidate
import com.fraggelabs.podde.core.database.model.DownloadedEpisodeRecord
import com.fraggelabs.podde.core.database.model.EpisodeWithPodcast
import com.fraggelabs.podde.core.database.model.SyncEpisodeStateRow
import kotlinx.coroutines.flow.Flow

@Dao
interface EpisodeDao {

    companion object {
        const val IN_PROGRESS_THRESHOLD_MS = 5_000L
    }

    /**
     * Smart Playlist: New Releases.
     * Strictly mutually exclusive with In Progress via the 5-second playback threshold.
     */
    @Query(
        """
        SELECT e.*, p.title AS podcastTitle, p.artworkUrl AS podcastArtworkUrl
        FROM episodes e
        INNER JOIN podcasts p ON e.podcastId = p.id
        WHERE e.isCompleted = 0
          AND e.isArchived = 0
          AND e.playbackPositionMs < $IN_PROGRESS_THRESHOLD_MS
          AND e.publishedAt >= :cutoffEpochMs
        ORDER BY e.publishedAt DESC
        """
    )
    fun observeNewReleases(cutoffEpochMs: Long): Flow<List<EpisodeWithPodcast>>

    /**
     * Smart Playlist: In Progress.
     * Any episode with >= 5s playback progress that is neither completed nor archived.
     */
    @Query(
        """
        SELECT e.*, p.title AS podcastTitle, p.artworkUrl AS podcastArtworkUrl
        FROM episodes e
        INNER JOIN podcasts p ON e.podcastId = p.id
        WHERE e.playbackPositionMs >= $IN_PROGRESS_THRESHOLD_MS
          AND e.isCompleted = 0
          AND e.isArchived = 0
        ORDER BY COALESCE(e.lastPlayedAt, e.publishedAt) DESC
        """
    )
    fun observeInProgress(): Flow<List<EpisodeWithPodcast>>

    @Query(
        """
        SELECT e.*, p.title AS podcastTitle, p.artworkUrl AS podcastArtworkUrl
        FROM episodes e
        INNER JOIN podcasts p ON e.podcastId = p.id
        WHERE e.downloadStatus IN ('DOWNLOADED', 'DOWNLOADING', 'QUEUED')
        ORDER BY COALESCE(e.downloadedAt, e.publishedAt) DESC
        """
    )
    fun observeDownloaded(): Flow<List<EpisodeWithPodcast>>

    @Query(
        """
        SELECT e.*, p.title AS podcastTitle, p.artworkUrl AS podcastArtworkUrl
        FROM episodes e
        INNER JOIN podcasts p ON e.podcastId = p.id
        WHERE e.podcastId = :podcastId
        ORDER BY e.publishedAt DESC
        """
    )
    fun observeEpisodesForPodcast(podcastId: Long): Flow<List<EpisodeWithPodcast>>

    @Query(
        """
        SELECT e.*, p.title AS podcastTitle, p.artworkUrl AS podcastArtworkUrl
        FROM episodes e
        INNER JOIN podcasts p ON e.podcastId = p.id
        WHERE e.id = :episodeId
        LIMIT 1
        """
    )
    fun observeById(episodeId: Long): Flow<EpisodeWithPodcast?>

    @Query("SELECT * FROM episodes WHERE id = :episodeId LIMIT 1")
    suspend fun getById(episodeId: Long): EpisodeEntity?

    @Query("SELECT * FROM episodes WHERE id IN (:episodeIds)")
    suspend fun getByIds(episodeIds: List<Long>): List<EpisodeEntity>

    /**
     * Returns queued episodes eligible for automatic offline download,
     * ordered top-down (newest / played-next first).
     */
    @Query(
        """
        SELECT e.id
        FROM queue_items q
        INNER JOIN episodes e ON q.episodeId = e.id
        WHERE e.isCompleted = 0
          AND e.isArchived = 0
          AND e.downloadStatus IN ('NOT_DOWNLOADED', 'QUEUED')
        ORDER BY q.position ASC
        """
    )
    suspend fun getQueuedEpisodeIdsToDownload(): List<Long>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(episodes: List<EpisodeEntity>): List<Long>

    @Query(
        """
        UPDATE episodes
        SET title = :title,
            descriptionHtml = :descriptionHtml,
            audioUrl = :audioUrl,
            mimeType = :mimeType,
            audioSizeBytes = CASE WHEN :audioSizeBytes > 0 THEN :audioSizeBytes ELSE audioSizeBytes END,
            artworkUrl = COALESCE(:artworkUrl, artworkUrl),
            publishedAt = :publishedAt,
            durationMs = CASE WHEN durationMs <= 0 AND :durationMs > 0 THEN :durationMs ELSE durationMs END
        WHERE podcastId = :podcastId AND guid = :guid
        """
    )
    suspend fun updateMetadataByGuid(
        podcastId: Long,
        guid: String,
        title: String,
        descriptionHtml: String,
        audioUrl: String,
        mimeType: String,
        audioSizeBytes: Long,
        artworkUrl: String?,
        publishedAt: Long,
        durationMs: Long
    )

    /**
     * Inserts newly discovered episodes and updates metadata on existing rows
     * WITHOUT touching playback position, completion, archive, or download state.
     * Returns the row IDs of newly inserted episodes.
     */
    @Transaction
    suspend fun upsertPreservingLocalState(episodes: List<EpisodeEntity>): List<Long> {
        if (episodes.isEmpty()) return emptyList()
        val insertResults = insertAllIgnore(episodes)
        val newlyInsertedIds = mutableListOf<Long>()
        insertResults.forEachIndexed { index, rowId ->
            if (rowId != -1L) {
                newlyInsertedIds += rowId
            } else {
                val ep = episodes[index]
                updateMetadataByGuid(
                    podcastId = ep.podcastId,
                    guid = ep.guid,
                    title = ep.title,
                    descriptionHtml = ep.descriptionHtml,
                    audioUrl = ep.audioUrl,
                    mimeType = ep.mimeType,
                    audioSizeBytes = ep.audioSizeBytes,
                    artworkUrl = ep.artworkUrl,
                    publishedAt = ep.publishedAt,
                    durationMs = ep.durationMs
                )
            }
        }
        return newlyInsertedIds
    }

    @Query(
        """
        UPDATE episodes
        SET playbackPositionMs = :positionMs,
            lastPlayedAt = :lastPlayedAt,
            durationMs = CASE WHEN :durationMs > 0 THEN :durationMs ELSE durationMs END,
            updatedAt = :lastPlayedAt
        WHERE id = :episodeId
        """
    )
    suspend fun updatePlaybackProgress(
        episodeId: Long,
        positionMs: Long,
        lastPlayedAt: Long,
        durationMs: Long = 0L
    )

    @Query(
        """
        UPDATE episodes
        SET isCompleted = :completed,
            completedAt = :completedAt,
            playbackPositionMs = CASE WHEN :completed = 1 THEN 0 ELSE playbackPositionMs END,
            updatedAt = :updatedAt
        WHERE id = :episodeId
        """
    )
    suspend fun setCompleted(
        episodeId: Long,
        completed: Boolean,
        completedAt: Long?,
        updatedAt: Long = completedAt ?: System.currentTimeMillis()
    )

    @Query(
        """
        UPDATE episodes
        SET isCompleted = 1,
            completedAt = COALESCE(completedAt, :completedAt),
            playbackPositionMs = 0,
            updatedAt = :completedAt
        WHERE podcastId = :podcastId AND isCompleted = 0
        """
    )
    suspend fun markAllCompletedForPodcast(podcastId: Long, completedAt: Long): Int

    @Query(
        """
        UPDATE episodes
        SET isCompleted = 0,
            completedAt = NULL,
            updatedAt = :updatedAt
        WHERE podcastId = :podcastId AND isCompleted = 1
        """
    )
    suspend fun markAllUnplayedForPodcast(
        podcastId: Long,
        updatedAt: Long = System.currentTimeMillis()
    ): Int

    @Query(
        """
        UPDATE episodes
        SET isCompleted = 1,
            completedAt = COALESCE(completedAt, :completedAt),
            playbackPositionMs = 0,
            updatedAt = :completedAt
        WHERE podcastId = :podcastId
          AND publishedAt <= :upToPublishedAt
          AND isCompleted = 0
        """
    )
    suspend fun markOlderCompletedForPodcast(
        podcastId: Long,
        upToPublishedAt: Long,
        completedAt: Long
    ): Int

    @Query(
        """
        UPDATE episodes
        SET isCompleted = 1,
            completedAt = COALESCE(completedAt, :completedAt),
            playbackPositionMs = 0,
            updatedAt = :completedAt
        WHERE isCompleted = 0
        """
    )
    suspend fun markAllCompletedGlobally(completedAt: Long): Int

    @Query("UPDATE episodes SET isArchived = :archived, updatedAt = :updatedAt WHERE id = :episodeId")
    suspend fun setArchived(
        episodeId: Long,
        archived: Boolean,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query(
        """
        SELECT p.feedUrl AS feedUrl,
               e.guid AS guid,
               e.playbackPositionMs AS playbackPositionMs,
               e.isCompleted AS isCompleted,
               e.completedAt AS completedAt,
               e.isArchived AS isArchived,
               e.lastPlayedAt AS lastPlayedAt,
               e.updatedAt AS updatedAt
        FROM episodes e
        INNER JOIN podcasts p ON e.podcastId = p.id
        WHERE e.updatedAt > :since
        """
    )
    suspend fun getSyncableStatesSince(since: Long): List<SyncEpisodeStateRow>

    @Query("SELECT * FROM episodes WHERE podcastId = :podcastId AND guid = :guid LIMIT 1")
    suspend fun getByPodcastAndGuid(podcastId: Long, guid: String): EpisodeEntity?

    @Query(
        """
        UPDATE episodes
        SET playbackPositionMs = :playbackPositionMs,
            isCompleted = :isCompleted,
            completedAt = :completedAt,
            isArchived = :isArchived,
            lastPlayedAt = :lastPlayedAt,
            updatedAt = :updatedAt
        WHERE podcastId = :podcastId
          AND guid = :guid
          AND updatedAt < :updatedAt
        """
    )
    suspend fun applyRemoteStateIfNewer(
        podcastId: Long,
        guid: String,
        playbackPositionMs: Long,
        isCompleted: Boolean,
        completedAt: Long?,
        isArchived: Boolean,
        lastPlayedAt: Long?,
        updatedAt: Long
    ): Int

    @Query(
        """
        UPDATE episodes
        SET downloadStatus = :status,
            localFilePath = :localFilePath,
            downloadedAt = :downloadedAt
        WHERE id = :episodeId
        """
    )
    suspend fun updateDownloadState(
        episodeId: Long,
        status: DownloadStatus,
        localFilePath: String?,
        downloadedAt: Long?
    )

    @Query(
        """
        SELECT e.id AS episodeId,
               e.podcastId AS podcastId,
               e.publishedAt AS publishedAt,
               e.isCompleted AS isCompleted,
               e.isArchived AS isArchived,
               e.downloadStatus AS downloadStatus,
               p.subscribedAt AS podcastSubscribedAt,
               p.autoDownloadEnabled AS podcastAutoDownloadEnabled,
               p.keepLatestDownloadsOverride AS keepLatestOverride
        FROM episodes e
        INNER JOIN podcasts p ON e.podcastId = p.id
        WHERE p.autoDownloadEnabled = 1
          AND e.isCompleted = 0
          AND e.isArchived = 0
          AND e.downloadStatus IN ('NOT_DOWNLOADED', 'QUEUED', 'DOWNLOADED')
        ORDER BY e.publishedAt DESC
        """
    )
    suspend fun getAutoDownloadCandidates(): List<AutoDownloadCandidate>

    @Query(
        """
        SELECT e.id AS episodeId,
               e.podcastId AS podcastId,
               e.publishedAt AS publishedAt,
               e.isCompleted AS isCompleted,
               e.completedAt AS completedAt,
               e.localFilePath AS localFilePath,
               p.keepLatestDownloadsOverride AS keepLatestOverride
        FROM episodes e
        INNER JOIN podcasts p ON e.podcastId = p.id
        WHERE e.downloadStatus = 'DOWNLOADED'
        ORDER BY e.publishedAt DESC
        """
    )
    suspend fun getDownloadedEpisodeRecords(): List<DownloadedEpisodeRecord>

    @Query(
        """
        SELECT e.id
        FROM episodes e
        WHERE e.podcastId = :podcastId
          AND e.isCompleted = 0
          AND e.isArchived = 0
          AND e.downloadStatus = 'NOT_DOWNLOADED'
        ORDER BY e.publishedAt DESC
        LIMIT 1
        """
    )
    suspend fun getLatestUnplayedEpisodeId(podcastId: Long): Long?

    @Query("SELECT id FROM episodes WHERE downloadStatus = 'DOWNLOADING'")
    suspend fun getDownloadingEpisodeIds(): List<Long>

    @Query("SELECT id FROM episodes WHERE downloadStatus = 'QUEUED'")
    suspend fun getQueuedStatusEpisodeIds(): List<Long>

    @Query(
        """
        UPDATE episodes
        SET downloadStatus = 'NOT_DOWNLOADED',
            localFilePath = NULL,
            downloadedAt = NULL
        WHERE id IN (:episodeIds)
          AND downloadStatus IN ('DOWNLOADING', 'QUEUED')
        """
    )
    suspend fun resetStaleDownloadStates(episodeIds: List<Long>)

    @Query(
        """
        UPDATE episodes
        SET downloadStatus = 'NOT_DOWNLOADED',
            localFilePath = NULL,
            downloadedAt = NULL
        WHERE downloadStatus != 'NOT_DOWNLOADED'
        """
    )
    suspend fun resetAllDownloadStates()
}
