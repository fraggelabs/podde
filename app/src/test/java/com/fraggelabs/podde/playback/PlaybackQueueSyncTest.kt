package com.fraggelabs.podde.playback

import com.fraggelabs.podde.core.database.entity.EpisodeEntity
import com.fraggelabs.podde.core.database.model.QueueEpisodeItem
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackQueueSyncTest {

    @Test
    fun computeUpcomingQueueIds_excludesCurrentEpisodeAndPreservesExactOrder() {
        val queue = listOf(10L, 20L, 30L, 40L)

        assertEquals(
            listOf(10L, 30L, 40L),
            PlaybackQueueSync.computeUpcomingQueueIds(currentEpisodeId = 20L, queueEpisodeIds = queue)
        )
        assertEquals(
            listOf(10L, 20L, 30L, 40L),
            PlaybackQueueSync.computeUpcomingQueueIds(currentEpisodeId = 99L, queueEpisodeIds = queue)
        )
        assertEquals(
            listOf(10L, 20L, 30L, 40L),
            PlaybackQueueSync.computeUpcomingQueueIds(currentEpisodeId = null, queueEpisodeIds = queue)
        )
    }

    @Test
    fun calculateSpeedAdjustedRemainingMs_accountsForPartialProgressAndPlaybackSpeed() {
        val items = listOf(
            QueueEpisodeItem(
                episode = EpisodeEntity(
                    id = 1L,
                    podcastId = 1L,
                    guid = "1",
                    title = "Ep 1",
                    audioUrl = "https://example.com/1.mp3",
                    publishedAt = 1L,
                    durationMs = 3_600_000L, // 60m
                    playbackPositionMs = 600_000L // 10m played -> 50m left
                ),
                podcastTitle = "Show",
                podcastArtworkUrl = "",
                queuePosition = 0
            ),
            QueueEpisodeItem(
                episode = EpisodeEntity(
                    id = 2L,
                    podcastId = 1L,
                    guid = "2",
                    title = "Ep 2",
                    audioUrl = "https://example.com/2.mp3",
                    publishedAt = 2L,
                    durationMs = 2_400_000L, // 40m -> 40m left
                    playbackPositionMs = 0L
                ),
                podcastTitle = "Show",
                podcastArtworkUrl = "",
                queuePosition = 1
            )
        )

        // Raw remaining = 90m (5_400_000ms)
        assertEquals(5_400_000L, PlaybackQueueSync.calculateSpeedAdjustedRemainingMs(items, 1.0f))
        // At 1.5x -> 60m (3_600_000ms)
        assertEquals(3_600_000L, PlaybackQueueSync.calculateSpeedAdjustedRemainingMs(items, 1.5f))
        // At 2.0x -> 45m (2_700_000ms)
        assertEquals(2_700_000L, PlaybackQueueSync.calculateSpeedAdjustedRemainingMs(items, 2.0f))
    }
}
