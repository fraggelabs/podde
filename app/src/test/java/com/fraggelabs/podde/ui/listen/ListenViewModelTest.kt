package com.fraggelabs.podde.ui.listen

import com.fraggelabs.podde.core.database.entity.EpisodeEntity
import com.fraggelabs.podde.core.database.model.EpisodeWithPodcast
import com.fraggelabs.podde.core.database.model.QueueEpisodeItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenViewModelTest {

    private fun episode(id: Long, title: String) = EpisodeEntity(
        id = id,
        podcastId = 1L,
        guid = "g-$id",
        title = title,
        audioUrl = "https://cdn.example.com/$id.mp3",
        publishedAt = 1_766_000_000_000L + id,
        durationMs = 1_800_000L,
        playbackPositionMs = 120_000L
    )

    @Test
    fun filterContinueListening_excludesEpisodesAlreadyPresentInUpNextQueue() {
        val ep1 = episode(1L, "In Queue & Started")
        val ep2 = episode(2L, "Old Back-Catalog Started")
        val ep3 = episode(3L, "Also In Queue")

        val inProgress = listOf(
            EpisodeWithPodcast(ep1, "Show A", ""),
            EpisodeWithPodcast(ep2, "Show B", ""),
            EpisodeWithPodcast(ep3, "Show A", "")
        )
        val queue = listOf(
            QueueEpisodeItem(ep1, "Show A", "", queuePosition = 0),
            QueueEpisodeItem(ep3, "Show A", "", queuePosition = 1)
        )

        val result = ListenViewModel.filterContinueListening(inProgress, queue)

        assertEquals(listOf(2L), result.map { it.episode.id })
    }

    @Test
    fun filterContinueListening_returnsEmptyWhenAllInProgressAreQueued() {
        val ep1 = episode(10L, "Queued Episode")
        val inProgress = listOf(EpisodeWithPodcast(ep1, "Show A", ""))
        val queue = listOf(QueueEpisodeItem(ep1, "Show A", "", queuePosition = 0))

        val result = ListenViewModel.filterContinueListening(inProgress, queue)

        assertTrue(result.isEmpty())
    }
}
