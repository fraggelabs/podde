package com.fraggelabs.podde.data.repository

import com.fraggelabs.podde.core.database.dao.EpisodeDao
import com.fraggelabs.podde.core.database.dao.QueueDao
import com.fraggelabs.podde.core.database.model.EpisodeWithPodcast
import com.fraggelabs.podde.core.database.model.QueueEpisodeItem
import com.fraggelabs.podde.data.datastore.UserPreferencesDataStore
import com.fraggelabs.podde.worker.WorkScheduler
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class EpisodeRepository @Inject constructor(
    private val episodeDao: EpisodeDao,
    private val workScheduler: WorkScheduler
) {
    fun observeNewReleases(windowDays: Int): Flow<List<EpisodeWithPodcast>> {
        val cutoffMs = if (windowDays <= 0) {
            0L
        } else {
            System.currentTimeMillis() - TimeUnit.DAYS.toMillis(windowDays.toLong())
        }
        return episodeDao.observeNewReleases(cutoffMs)
    }

    fun observeInProgress(): Flow<List<EpisodeWithPodcast>> =
        episodeDao.observeInProgress()

    fun observeDownloaded(): Flow<List<EpisodeWithPodcast>> =
        episodeDao.observeDownloaded()

    fun observeEpisodesForPodcast(podcastId: Long): Flow<List<EpisodeWithPodcast>> =
        episodeDao.observeEpisodesForPodcast(podcastId)

    fun observeEpisode(episodeId: Long): Flow<EpisodeWithPodcast?> =
        episodeDao.observeById(episodeId)

    suspend fun updatePlaybackProgress(
        episodeId: Long,
        positionMs: Long,
        durationMs: Long = 0L
    ) {
        episodeDao.updatePlaybackProgress(
            episodeId = episodeId,
            positionMs = positionMs,
            lastPlayedAt = System.currentTimeMillis(),
            durationMs = durationMs
        )
    }

    suspend fun markCompleted(episodeId: Long, completed: Boolean) {
        val now = System.currentTimeMillis()
        episodeDao.setCompleted(
            episodeId = episodeId,
            completed = completed,
            completedAt = if (completed) now else null,
            updatedAt = now
        )
        workScheduler.enqueueSyncIfEnabled()
    }

    suspend fun markAllCompletedForPodcast(podcastId: Long): Int {
        val count = episodeDao.markAllCompletedForPodcast(podcastId, System.currentTimeMillis())
        if (count > 0) workScheduler.enqueueSyncIfEnabled()
        return count
    }

    suspend fun markAllUnplayedForPodcast(podcastId: Long): Int {
        val count = episodeDao.markAllUnplayedForPodcast(podcastId, System.currentTimeMillis())
        if (count > 0) workScheduler.enqueueSyncIfEnabled()
        return count
    }

    suspend fun markOlderCompletedForPodcast(podcastId: Long, upToPublishedAt: Long): Int {
        val count = episodeDao.markOlderCompletedForPodcast(
            podcastId = podcastId,
            upToPublishedAt = upToPublishedAt,
            completedAt = System.currentTimeMillis()
        )
        if (count > 0) workScheduler.enqueueSyncIfEnabled()
        return count
    }

    suspend fun markAllCompletedGlobally(): Int {
        val count = episodeDao.markAllCompletedGlobally(System.currentTimeMillis())
        if (count > 0) workScheduler.enqueueSyncIfEnabled()
        return count
    }

    suspend fun setArchived(episodeId: Long, archived: Boolean) {
        episodeDao.setArchived(episodeId, archived, System.currentTimeMillis())
        workScheduler.enqueueSyncIfEnabled()
    }
}

@Singleton
class QueueRepository @Inject constructor(
    private val queueDao: QueueDao,
    private val preferencesDataStore: UserPreferencesDataStore,
    private val workScheduler: WorkScheduler
) {
    fun observeQueue(): Flow<List<QueueEpisodeItem>> = queueDao.observeQueue()

    suspend fun addPlayNext(episodeId: Long) {
        queueDao.addPlayNext(episodeId)
        touchQueueAndSync(triggerAutoDownload = true)
    }

    suspend fun addPlayLast(episodeId: Long) {
        queueDao.addPlayLast(episodeId)
        touchQueueAndSync(triggerAutoDownload = true)
    }

    /**
     * Ensures [episodeId] is present in Up Next without disturbing its position if already queued.
     * Used when manually downloading an episode so downloaded episodes appear in Up Next.
     */
    suspend fun ensureQueued(episodeId: Long) {
        val added = queueDao.prependNewEpisodesNewestFirst(listOf(episodeId))
        if (added > 0) {
            touchQueueAndSync(triggerAutoDownload = false)
        }
    }

    suspend fun removeFromQueue(episodeId: Long) {
        queueDao.removeAndCompact(episodeId)
        touchQueueAndSync(triggerAutoDownload = false)
    }

    suspend fun reorderQueue(orderedEpisodeIds: List<Long>) {
        queueDao.reorder(orderedEpisodeIds)
        touchQueueAndSync(triggerAutoDownload = true)
    }

    suspend fun clearQueue() {
        queueDao.clearAll()
        touchQueueAndSync(triggerAutoDownload = false)
    }

    private suspend fun touchQueueAndSync(triggerAutoDownload: Boolean) {
        preferencesDataStore.setQueueUpdatedAt(System.currentTimeMillis())
        if (triggerAutoDownload) {
            val settings = preferencesDataStore.settings.first()
            if (settings.autoDownloadEnabled) {
                workScheduler.enqueueAutoDownloadChain(wifiOnly = settings.autoDownloadWifiOnly)
            }
        }
        workScheduler.enqueueSyncIfEnabled()
    }
}
