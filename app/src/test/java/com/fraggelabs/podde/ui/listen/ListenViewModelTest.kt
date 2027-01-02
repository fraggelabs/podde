package com.fraggelabs.podde.ui.listen

import com.fraggelabs.podde.core.database.entity.EpisodeEntity
import com.fraggelabs.podde.core.database.model.EpisodeWithPodcast
import com.fraggelabs.podde.core.database.model.QueueEpisodeItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenViewModelTest {

    private fun episode(id: Long, title: String, posMs: Long = 0L) = EpisodeEntity(
        id = id,
        podcastId = 1L,
        guid = "g-$id",
        title = title,
        audioUrl = "https://cdn.example.com/$id.mp3",
        publishedAt = 1_766_000_000_000L + id,
        durationMs = 1_800_000L,
        playbackPositionMs = posMs
    )

    @Test
    fun filterQueueExcludingInProgress_liftsStartedEpisodesOutOfUpNextListWithoutDuplicates() {
        val ep1 = episode(1L, "Started From Queue", posMs = 120_000L)
        val ep2 = episode(2L, "Old Back-Catalog Started", posMs = 60_000L)
        val ep3 = episode(3L, "Unstarted Queued Episode", posMs = 0L)

        val inProgress = listOf(
            EpisodeWithPodcast(ep1, "Show A", ""),
            EpisodeWithPodcast(ep2, "Show B", "")
        )
        val queue = listOf(
            QueueEpisodeItem(ep1, "Show A", "", queuePosition = 0),
            QueueEpisodeItem(ep3, "Show A", "", queuePosition = 1)
        )

        val visibleQueue = ListenViewModel.filterQueueExcludingInProgress(queue, inProgress)

        assertEquals(listOf(3L), visibleQueue.map { it.episode.id })
    }

    @Test
    fun filterQueueExcludingInProgress_returnsEmptyWhenAllQueuedEpisodesAreInProgress() {
        val ep1 = episode(10L, "Queued & Started", posMs = 45_000L)
        val inProgress = listOf(EpisodeWithPodcast(ep1, "Show A", ""))
        val queue = listOf(QueueEpisodeItem(ep1, "Show A", "", queuePosition = 0))

        val visibleQueue = ListenViewModel.filterQueueExcludingInProgress(queue, inProgress)

        assertTrue(visibleQueue.isEmpty())
    }
}
