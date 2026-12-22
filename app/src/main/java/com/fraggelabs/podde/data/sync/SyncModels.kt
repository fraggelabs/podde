package com.fraggelabs.podde.data.sync

import kotlinx.serialization.Serializable

@Serializable
data class SyncSubscriptionDelta(
    val feedUrl: String,
    val subscribedAt: Long = 0L,
    val deleted: Boolean = false,
    val updatedAt: Long = 0L
)

@Serializable
data class SyncEpisodeState(
    val feedUrl: String,
    val guid: String,
    val playbackPositionMs: Long = 0L,
    val isCompleted: Boolean = false,
    val completedAt: Long? = null,
    val isArchived: Boolean = false,
    val lastPlayedAt: Long? = null,
    val updatedAt: Long = 0L
)

@Serializable
data class SyncQueueEntry(
    val feedUrl: String,
    val guid: String
)

@Serializable
data class SyncQueueState(
    val items: List<SyncQueueEntry> = emptyList(),
    val updatedAt: Long = 0L
)

@Serializable
data class SyncRequest(
    val since: Long = 0L,
    val subscriptions: List<SyncSubscriptionDelta> = emptyList(),
    val episodeStates: List<SyncEpisodeState> = emptyList(),
    val queue: SyncQueueState? = null
)

@Serializable
data class SyncResponse(
    val serverTime: Long = 0L,
    val subscriptions: List<SyncSubscriptionDelta> = emptyList(),
    val episodeStates: List<SyncEpisodeState> = emptyList(),
    val queue: SyncQueueState? = null
)

@Serializable
data class SyncHealthResponse(
    val status: String = "",
    val service: String = "",
    val version: String = ""
)
