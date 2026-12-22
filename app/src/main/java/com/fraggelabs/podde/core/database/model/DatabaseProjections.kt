package com.fraggelabs.podde.core.database.model

import androidx.room.Embedded
import com.fraggelabs.podde.core.database.entity.DownloadStatus
import com.fraggelabs.podde.core.database.entity.EpisodeEntity
import com.fraggelabs.podde.core.database.entity.PodcastEntity

data class EpisodeWithPodcast(
    @Embedded val episode: EpisodeEntity,
    val podcastTitle: String,
    val podcastArtworkUrl: String
) {
    val effectiveArtworkUrl: String
        get() = episode.artworkUrl?.takeIf { it.isNotBlank() } ?: podcastArtworkUrl
}

data class QueueEpisodeItem(
    @Embedded val episode: EpisodeEntity,
    val podcastTitle: String,
    val podcastArtworkUrl: String,
    val queuePosition: Int
) {
    val effectiveArtworkUrl: String
        get() = episode.artworkUrl?.takeIf { it.isNotBlank() } ?: podcastArtworkUrl
}

data class PodcastWithStats(
    @Embedded val podcast: PodcastEntity,
    val unplayedCount: Int,
    val totalEpisodeCount: Int
)

data class AutoDownloadCandidate(
    val episodeId: Long,
    val podcastId: Long,
    val publishedAt: Long,
    val isCompleted: Boolean,
    val isArchived: Boolean,
    val downloadStatus: DownloadStatus,
    val podcastSubscribedAt: Long,
    val podcastAutoDownloadEnabled: Boolean,
    val keepLatestOverride: Int?
)

data class DownloadedEpisodeRecord(
    val episodeId: Long,
    val podcastId: Long,
    val publishedAt: Long,
    val isCompleted: Boolean,
    val completedAt: Long?,
    val localFilePath: String?,
    val keepLatestOverride: Int?
)

data class SyncEpisodeStateRow(
    val feedUrl: String,
    val guid: String,
    val playbackPositionMs: Long,
    val isCompleted: Boolean,
    val completedAt: Long?,
    val isArchived: Boolean,
    val lastPlayedAt: Long?,
    val updatedAt: Long
)

data class SyncQueueEntryRow(
    val feedUrl: String,
    val guid: String
)
