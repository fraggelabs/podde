package com.fraggelabs.podde.worker

import com.fraggelabs.podde.core.database.entity.DownloadStatus
import com.fraggelabs.podde.core.database.model.AutoDownloadCandidate
import com.fraggelabs.podde.core.database.model.DownloadedEpisodeRecord
import com.fraggelabs.podde.data.datastore.AutoDeleteMode
import java.util.concurrent.TimeUnit

/**
 * Pure, deterministic planner for automatic episode downloads and storage cleanup.
 * Enforces back-catalog protection (`publishedAt >= podcastSubscribedAt`),
 * per-show "Keep latest N" retention, and completion auto-delete delays.
 */
object StorageRetentionPlanner {

    private val DELAY_24_HOURS_MS = TimeUnit.HOURS.toMillis(24)

    /**
     * Selects episode IDs eligible for automatic background download.
     * - Never downloads episodes published before `podcastSubscribedAt` (back-catalog protection).
     * - Never exceeds the show's `keepLatestN` cap (combining already downloaded + queued + newly picked).
     */
    fun selectEpisodesForAutoDownload(
        candidates: List<AutoDownloadCandidate>,
        globalKeepLatestPerShow: Int
    ): List<Long> {
        val selected = mutableListOf<Long>()

        val byPodcast = candidates.groupBy { it.podcastId }
        for ((_, showEpisodes) in byPodcast) {
            val effectiveLimit = (showEpisodes.firstOrNull()?.keepLatestOverride ?: globalKeepLatestPerShow)
                .coerceAtLeast(0) // 0 = Unlimited

            val sortedNewestFirst = showEpisodes
                .filter { it.podcastAutoDownloadEnabled && !it.isCompleted && !it.isArchived }
                .sortedByDescending { it.publishedAt }

            // Only consider the top N slots if a limit is configured so we never download
            // an episode that StorageCleanupWorker would immediately evict.
            val withinRetentionWindow = if (effectiveLimit > 0) {
                sortedNewestFirst.take(effectiveLimit)
            } else {
                sortedNewestFirst
            }

            withinRetentionWindow.forEach { ep ->
                val isPostSubscribe = ep.publishedAt >= ep.podcastSubscribedAt
                if (isPostSubscribe &&
                    (ep.downloadStatus == DownloadStatus.NOT_DOWNLOADED || ep.downloadStatus == DownloadStatus.QUEUED)
                ) {
                    selected += ep.episodeId
                }
            }
        }

        return selected
    }

    /**
     * Selects downloaded episodes whose local audio files should be deleted to reclaim storage.
     * Never deletes [activeEpisodeId] (currently loaded in playback).
     */
    fun selectEpisodesToDelete(
        downloaded: List<DownloadedEpisodeRecord>,
        autoDeleteMode: AutoDeleteMode,
        globalKeepLatestPerShow: Int,
        nowMs: Long,
        activeEpisodeId: Long? = null
    ): List<DownloadedEpisodeRecord> {
        val toDeleteIds = LinkedHashSet<Long>()
        val byId = downloaded.associateBy { it.episodeId }

        // Rule 1: Auto-delete completed episodes (immediately or after 24h)
        if (autoDeleteMode != AutoDeleteMode.OFF) {
            val requiredAgeMs = when (autoDeleteMode) {
                AutoDeleteMode.OFF -> Long.MAX_VALUE
                AutoDeleteMode.IMMEDIATE -> 0L
                AutoDeleteMode.AFTER_24_HOURS -> DELAY_24_HOURS_MS
            }
            for (ep in downloaded) {
                if (ep.episodeId == activeEpisodeId) continue
                if (ep.isCompleted) {
                    val completedAt = ep.completedAt ?: 0L
                    if (completedAt > 0L && (nowMs - completedAt) >= requiredAgeMs) {
                        toDeleteIds += ep.episodeId
                    } else if (autoDeleteMode == AutoDeleteMode.IMMEDIATE) {
                        toDeleteIds += ep.episodeId
                    }
                }
            }
        }

        // Rule 2: Keep latest N downloaded episodes per show (excluding already-marked deletions)
        val remainingByShow = downloaded
            .filterNot { it.episodeId in toDeleteIds }
            .groupBy { it.podcastId }

        for ((_, showDownloads) in remainingByShow) {
            val effectiveLimit = (showDownloads.firstOrNull()?.keepLatestOverride ?: globalKeepLatestPerShow)
                .coerceAtLeast(0)
            if (effectiveLimit == 0) continue // Unlimited

            val sortedNewestFirst = showDownloads.sortedByDescending { it.publishedAt }
            if (sortedNewestFirst.size > effectiveLimit) {
                sortedNewestFirst.drop(effectiveLimit).forEach { ep ->
                    if (ep.episodeId != activeEpisodeId) {
                        toDeleteIds += ep.episodeId
                    }
                }
            }
        }

        return toDeleteIds.mapNotNull { byId[it] }
    }
}
