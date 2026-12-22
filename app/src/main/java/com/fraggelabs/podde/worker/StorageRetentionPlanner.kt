package com.fraggelabs.podde.worker

import com.fraggelabs.podde.core.database.model.DownloadedEpisodeRecord
import com.fraggelabs.podde.data.datastore.AutoDeleteMode
import java.util.concurrent.TimeUnit

/**
 * Pure, deterministic planner for automatic storage cleanup.
 * Protects both the currently playing episode and any episode still sitting in Up Next.
 */
object StorageRetentionPlanner {

    private val DELAY_24_HOURS_MS = TimeUnit.HOURS.toMillis(24)

    /**
     * Selects downloaded episodes whose local audio files should be deleted to reclaim storage.
     * - Deletes completed episodes immediately or after 24h based on [autoDeleteMode].
     * - Never deletes [activeEpisodeId] (currently loaded in playback) or any episode in [queuedEpisodeIds].
     */
    fun selectEpisodesToDelete(
        downloaded: List<DownloadedEpisodeRecord>,
        autoDeleteMode: AutoDeleteMode,
        nowMs: Long,
        activeEpisodeId: Long? = null,
        queuedEpisodeIds: Set<Long> = emptySet()
    ): List<DownloadedEpisodeRecord> {
        if (autoDeleteMode == AutoDeleteMode.OFF) return emptyList()

        val requiredAgeMs = when (autoDeleteMode) {
            AutoDeleteMode.OFF -> Long.MAX_VALUE
            AutoDeleteMode.IMMEDIATE -> 0L
            AutoDeleteMode.AFTER_24_HOURS -> DELAY_24_HOURS_MS
        }

        val toDelete = mutableListOf<DownloadedEpisodeRecord>()
        for (ep in downloaded) {
            if (ep.episodeId == activeEpisodeId || ep.episodeId in queuedEpisodeIds) continue
            if (ep.isCompleted) {
                val completedAt = ep.completedAt ?: 0L
                if (completedAt > 0L && (nowMs - completedAt) >= requiredAgeMs) {
                    toDelete += ep
                } else if (autoDeleteMode == AutoDeleteMode.IMMEDIATE) {
                    toDelete += ep
                }
            }
        }
        return toDelete
    }
}
