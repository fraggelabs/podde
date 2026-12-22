package com.fraggelabs.podde.data.repository

import com.fraggelabs.podde.core.database.dao.EpisodeDao
import com.fraggelabs.podde.core.database.dao.QueueDao
import com.fraggelabs.podde.core.database.model.EpisodeWithPodcast
import com.fraggelabs.podde.core.database.model.QueueEpisodeItem
import kotlinx.coroutines.flow.Flow
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class EpisodeRepository @Inject constructor(
    private val episodeDao: EpisodeDao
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
        episodeDao.setCompleted(
            episodeId = episodeId,
            completed = completed,
            completedAt = if (completed) System.currentTimeMillis() else null
        )
    }

    suspend fun markAllCompletedForPodcast(podcastId: Long): Int =
        episodeDao.markAllCompletedForPodcast(podcastId, System.currentTimeMillis())

    suspend fun markAllUnplayedForPodcast(podcastId: Long): Int =
        episodeDao.markAllUnplayedForPodcast(podcastId)

    suspend fun markOlderCompletedForPodcast(podcastId: Long, upToPublishedAt: Long): Int =
        episodeDao.markOlderCompletedForPodcast(
            podcastId = podcastId,
            upToPublishedAt = upToPublishedAt,
            completedAt = System.currentTimeMillis()
        )

    suspend fun markAllCompletedGlobally(): Int =
        episodeDao.markAllCompletedGlobally(System.currentTimeMillis())

    suspend fun setArchived(episodeId: Long, archived: Boolean) {
        episodeDao.setArchived(episodeId, archived)
    }
}

@Singleton
class QueueRepository @Inject constructor(
    private val queueDao: QueueDao
) {
    fun observeQueue(): Flow<List<QueueEpisodeItem>> = queueDao.observeQueue()

    suspend fun addPlayNext(episodeId: Long) = queueDao.addPlayNext(episodeId)

    suspend fun addPlayLast(episodeId: Long) = queueDao.addPlayLast(episodeId)

    suspend fun removeFromQueue(episodeId: Long) = queueDao.removeAndCompact(episodeId)

    suspend fun reorderQueue(orderedEpisodeIds: List<Long>) = queueDao.reorder(orderedEpisodeIds)

    suspend fun clearQueue() = queueDao.clearAll()
}
