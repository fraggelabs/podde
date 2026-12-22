package com.fraggelabs.podde.worker

import com.fraggelabs.podde.core.database.model.DownloadedEpisodeRecord
import com.fraggelabs.podde.data.datastore.AutoDeleteMode
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.TimeUnit

class StorageRetentionPlannerTest {

    @Test
    fun selectEpisodesToDelete_enforces24HourCompletionDelayAndProtectsActiveAndQueuedEpisodes() {
        val now = 1_766_500_000_000L
        val h = TimeUnit.HOURS.toMillis(1)

        val downloaded = listOf(
            // Completed 30h ago -> deleted by 24h completion rule
            downloadedRecord(id = 1L, podcastId = 10L, publishedAt = now - 10 * h, isCompleted = true, completedAt = now - 30 * h),
            // Completed 12h ago -> kept for now (under 24h)
            downloadedRecord(id = 2L, podcastId = 10L, publishedAt = now - 20 * h, isCompleted = true, completedAt = now - 12 * h),
            // Unplayed queued episode -> NEVER deleted by cleanup
            downloadedRecord(id = 3L, podcastId = 10L, publishedAt = now - 5 * h),
            // Completed 40h ago BUT still in queue -> PROTECTED!
            downloadedRecord(id = 4L, podcastId = 10L, publishedAt = now - 40 * h, isCompleted = true, completedAt = now - 40 * h),
            // Completed 60h ago BUT currently active in player -> PROTECTED!
            downloadedRecord(id = 5L, podcastId = 10L, publishedAt = now - 60 * h, isCompleted = true, completedAt = now - 60 * h)
        )

        val toDelete = StorageRetentionPlanner.selectEpisodesToDelete(
            downloaded = downloaded,
            autoDeleteMode = AutoDeleteMode.AFTER_24_HOURS,
            nowMs = now,
            activeEpisodeId = 5L,
            queuedEpisodeIds = setOf(3L, 4L)
        )

        assertEquals(listOf(1L), toDelete.map { it.episodeId })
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
            nowMs = now,
            activeEpisodeId = null,
            queuedEpisodeIds = emptySet()
        )

        assertEquals(listOf(1L), toDelete.map { it.episodeId })
    }

    @Test
    fun selectEpisodesToDelete_offModeDeletesNothing() {
        val now = 1_766_500_000_000L
        val downloaded = listOf(
            downloadedRecord(id = 1L, podcastId = 10L, publishedAt = now - 1_000L, isCompleted = true, completedAt = now - 100_000_000L)
        )

        val toDelete = StorageRetentionPlanner.selectEpisodesToDelete(
            downloaded = downloaded,
            autoDeleteMode = AutoDeleteMode.OFF,
            nowMs = now
        )

        assertEquals(emptyList<DownloadedEpisodeRecord>(), toDelete)
    }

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
