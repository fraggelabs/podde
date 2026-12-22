package com.fraggelabs.podde.worker

import com.fraggelabs.podde.core.database.entity.DownloadStatus
import com.fraggelabs.podde.core.database.model.AutoDownloadCandidate
import com.fraggelabs.podde.core.database.model.DownloadedEpisodeRecord
import com.fraggelabs.podde.data.datastore.AutoDeleteMode
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.TimeUnit

class StorageRetentionPlannerTest {

    @Test
    fun selectEpisodesForAutoDownload_protectsBackCatalogAndHonorsKeepLatestCap() {
        val subscribedAt = 1_766_000_000_000L
        val candidates = listOf(
            // Post-subscribe newest 3 episodes (within limit=2 -> only top 2 picked!)
            candidate(id = 1L, podcastId = 10L, publishedAt = subscribedAt + 300L, subscribedAt = subscribedAt),
            candidate(id = 2L, podcastId = 10L, publishedAt = subscribedAt + 200L, subscribedAt = subscribedAt),
            candidate(id = 3L, podcastId = 10L, publishedAt = subscribedAt + 100L, subscribedAt = subscribedAt),
            // Pre-subscribe back-catalog episode -> NEVER auto-downloaded
            candidate(id = 4L, podcastId = 10L, publishedAt = subscribedAt - 10_000L, subscribedAt = subscribedAt),
            // Show with autoDownloadEnabled = false -> skipped completely
            candidate(
                id = 5L,
                podcastId = 20L,
                publishedAt = subscribedAt + 500L,
                subscribedAt = subscribedAt,
                autoDownloadEnabled = false
            )
        )

        val picked = StorageRetentionPlanner.selectEpisodesForAutoDownload(
            candidates = candidates,
            globalKeepLatestPerShow = 2
        )

        assertEquals(listOf(1L, 2L), picked)
    }

    @Test
    fun selectEpisodesForAutoDownload_neverDownloadsBackCatalogEvenWhenLimitIsLarge() {
        val subscribedAt = 1_766_000_000_000L
        val candidates = (1L..5L).map { idx ->
            candidate(
                id = idx,
                podcastId = 10L,
                publishedAt = subscribedAt - idx * 86_400_000L,
                subscribedAt = subscribedAt
            )
        }

        val picked = StorageRetentionPlanner.selectEpisodesForAutoDownload(
            candidates = candidates,
            globalKeepLatestPerShow = 5
        )

        assertEquals(emptyList<Long>(), picked)
    }

    @Test
    fun selectEpisodesToDelete_enforces24HourCompletionDelayKeepLatestAndProtectsActiveEpisode() {
        val now = 1_766_500_000_000L
        val h = TimeUnit.HOURS.toMillis(1)

        val downloaded = listOf(
            // Completed 30h ago -> deleted by 24h completion rule
            downloadedRecord(id = 1L, podcastId = 10L, publishedAt = now - 10 * h, isCompleted = true, completedAt = now - 30 * h),
            // Completed 12h ago -> kept for now (under 24h)
            downloadedRecord(id = 2L, podcastId = 10L, publishedAt = now - 20 * h, isCompleted = true, completedAt = now - 12 * h),
            // Unplayed newest -> kept (slot 1 of 2)
            downloadedRecord(id = 3L, podcastId = 10L, publishedAt = now - 5 * h),
            // Older unplayed -> exceeds keepLatest=2 -> deleted
            downloadedRecord(id = 4L, podcastId = 10L, publishedAt = now - 40 * h),
            // Even older unplayed BUT currently playing -> PROTECTED!
            downloadedRecord(id = 5L, podcastId = 10L, publishedAt = now - 60 * h)
        )

        val toDelete = StorageRetentionPlanner.selectEpisodesToDelete(
            downloaded = downloaded,
            autoDeleteMode = AutoDeleteMode.AFTER_24_HOURS,
            globalKeepLatestPerShow = 2,
            nowMs = now,
            activeEpisodeId = 5L
        )

        assertEquals(listOf(1L, 4L), toDelete.map { it.episodeId })
    }

    @Test
    fun selectEpisodesToDelete_immediateModeDeletesCompletedRightAway() {
        val now = 1_766_500_000_000L
        val downloaded = listOf(
            downloadedRecord(id = 1L, podcastId = 10L, publishedAt = now - 1_000L, isCompleted = true, completedAt = now),
            downloadedRecord(id = 2L, podcastId = 10L, publishedAt = now - 2_000L, isCompleted = false)
        )

        val toDelete = StorageRetentionPlanner.selectEpisodesToDelete(
            downloaded = downloaded,
            autoDeleteMode = AutoDeleteMode.IMMEDIATE,
            globalKeepLatestPerShow = 5,
            nowMs = now,
            activeEpisodeId = null
        )

        assertEquals(listOf(1L), toDelete.map { it.episodeId })
    }

    private fun candidate(
        id: Long,
        podcastId: Long,
        publishedAt: Long,
        subscribedAt: Long,
        autoDownloadEnabled: Boolean = true,
        status: DownloadStatus = DownloadStatus.NOT_DOWNLOADED
    ) = AutoDownloadCandidate(
        episodeId = id,
        podcastId = podcastId,
        publishedAt = publishedAt,
        isCompleted = false,
        isArchived = false,
        downloadStatus = status,
        podcastSubscribedAt = subscribedAt,
        podcastAutoDownloadEnabled = autoDownloadEnabled,
        keepLatestOverride = null
    )

    private fun downloadedRecord(
        id: Long,
        podcastId: Long,
        publishedAt: Long,
        isCompleted: Boolean = false,
        completedAt: Long? = null
    ) = DownloadedEpisodeRecord(
        episodeId = id,
        podcastId = podcastId,
        publishedAt = publishedAt,
        isCompleted = isCompleted,
        completedAt = completedAt,
        localFilePath = "/files/episodes/$podcastId/$id.mp3",
        keepLatestOverride = null
    )
}
