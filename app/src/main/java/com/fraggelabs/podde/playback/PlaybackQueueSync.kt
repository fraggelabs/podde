package com.fraggelabs.podde.playback

import com.fraggelabs.podde.core.database.model.QueueEpisodeItem

/**
 * Pure queue synchronization and duration helpers shared between
 * [PoddePlaybackService] and the Up Next UI.
 */
object PlaybackQueueSync {

    /**
     * Returns the ordered list of upcoming episode IDs that should follow
     * [currentEpisodeId] inside ExoPlayer's timeline.
     */
    fun computeUpcomingQueueIds(
        currentEpisodeId: Long?,
        queueEpisodeIds: List<Long>
    ): List<Long> = if (currentEpisodeId == null) {
        queueEpisodeIds
    } else {
        queueEpisodeIds.filterNot { it == currentEpisodeId }
    }

    /**
     * Calculates total remaining listening time across [items], adjusted for [playbackSpeed].
     */
    fun calculateSpeedAdjustedRemainingMs(
        items: List<QueueEpisodeItem>,
        playbackSpeed: Float
    ): Long {
        val safeSpeed = playbackSpeed.coerceIn(0.5f, 3.0f)
        val rawRemainingMs = items.sumOf { item ->
            val dur = item.episode.durationMs
            if (dur <= 0L) 0L else (dur - item.episode.playbackPositionMs).coerceAtLeast(0L)
        }
        return (rawRemainingMs / safeSpeed).toLong()
    }
}
