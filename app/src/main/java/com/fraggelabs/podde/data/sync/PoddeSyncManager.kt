package com.fraggelabs.podde.data.sync

import com.fraggelabs.podde.core.database.dao.EpisodeDao
import com.fraggelabs.podde.core.database.dao.PodcastDao
import com.fraggelabs.podde.core.database.dao.QueueDao
import com.fraggelabs.podde.core.database.dao.SyncTombstoneDao
import com.fraggelabs.podde.core.database.entity.SyncTombstoneEntity
import com.fraggelabs.podde.data.datastore.UserPreferencesDataStore
import com.fraggelabs.podde.data.repository.PodcastRepository
import com.fraggelabs.podde.data.storage.EpisodeFileManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

sealed interface SyncOutcome {
    data object Disabled : SyncOutcome
    data class Success(
        val subscriptionsApplied: Int,
        val statesApplied: Int,
        val queueUpdated: Boolean,
        val serverTime: Long
    ) : SyncOutcome
    data class AuthError(val message: String) : SyncOutcome
    data class NetworkError(val message: String) : SyncOutcome
}

@Singleton
class PoddeSyncManager @Inject constructor(
    private val preferencesDataStore: UserPreferencesDataStore,
    private val podcastDao: PodcastDao,
    private val episodeDao: EpisodeDao,
    private val queueDao: QueueDao,
    private val syncTombstoneDao: SyncTombstoneDao,
    private val podcastRepository: PodcastRepository,
    private val fileManager: EpisodeFileManager,
    private val syncClient: PoddeSyncClient
) {
    private val mutex = Mutex()

    suspend fun syncNow(): SyncOutcome = mutex.withLock {
        val settings = preferencesDataStore.settings.first()
        if (!settings.syncEnabled || settings.syncServerUrl.isBlank() || settings.syncApiKey.isBlank()) {
            return@withLock SyncOutcome.Disabled
        }

        val since = settings.lastSyncAt

        // 1. Gather outgoing deltas strictly newer than lastSyncAt
        val modifiedPodcasts = podcastDao.getModifiedSince(since)
        val tombstones = syncTombstoneDao.getDeletedSince(since)
        val activeFeedUrls = modifiedPodcasts.map { it.feedUrl }.toSet()

        val outgoingSubs = buildList {
            modifiedPodcasts.forEach { p ->
                add(
                    SyncSubscriptionDelta(
                        feedUrl = p.feedUrl,
                        subscribedAt = p.subscribedAt,
                        deleted = false,
                        updatedAt = p.updatedAt.takeIf { it > 0L } ?: p.subscribedAt
                    )
                )
            }
            tombstones.forEach { t ->
                if (t.feedUrl !in activeFeedUrls) {
                    add(
                        SyncSubscriptionDelta(
                            feedUrl = t.feedUrl,
                            subscribedAt = 0L,
                            deleted = true,
                            updatedAt = t.deletedAt
                        )
                    )
                }
            }
        }

        val outgoingStates = episodeDao.getSyncableStatesSince(since).map { row ->
            SyncEpisodeState(
                feedUrl = row.feedUrl,
                guid = row.guid,
                playbackPositionMs = row.playbackPositionMs,
                isCompleted = row.isCompleted,
                completedAt = row.completedAt,
                isArchived = row.isArchived,
                lastPlayedAt = row.lastPlayedAt,
                updatedAt = row.updatedAt
            )
        }

        val outgoingQueue = if (settings.queueUpdatedAt > since) {
            val items = queueDao.getQueueSyncItems().map { entry ->
                SyncQueueEntry(feedUrl = entry.feedUrl, guid = entry.guid)
            }
            SyncQueueState(items = items, updatedAt = settings.queueUpdatedAt)
        } else {
            null
        }

        val request = SyncRequest(
            since = since,
            subscriptions = outgoingSubs,
            episodeStates = outgoingStates,
            queue = outgoingQueue
        )

        val response = try {
            syncClient.sync(settings.syncServerUrl, settings.syncApiKey, request)
        } catch (e: SyncAuthException) {
            return@withLock SyncOutcome.AuthError(e.message ?: "Unauthorized")
        } catch (e: Exception) {
            return@withLock SyncOutcome.NetworkError(e.message ?: "Sync failed")
        }

        // 2. Apply incoming subscription deltas (LWW)
        var subsApplied = 0
        for (sub in response.subscriptions) {
            val feedUrl = sub.feedUrl.trim()
            if (feedUrl.isEmpty()) continue

            if (sub.deleted) {
                val local = podcastDao.getByFeedUrl(feedUrl)
                if (local != null && local.updatedAt < sub.updatedAt) {
                    fileManager.deletePodcastFiles(local.id)
                    podcastDao.deleteById(local.id)
                    syncTombstoneDao.upsert(SyncTombstoneEntity(feedUrl, sub.updatedAt))
                    subsApplied++
                }
            } else {
                val local = podcastDao.getByFeedUrl(feedUrl)
                if (local == null) {
                    syncTombstoneDao.deleteByFeedUrl(feedUrl)
                    val subscribed = runCatching {
                        podcastRepository.subscribeByFeedUrl(
                            feedUrl = feedUrl,
                            allowAutoDownloadLatest = false,
                            triggerRemoteSync = false,
                            updatedAtOverride = sub.updatedAt
                        )
                    }.isSuccess
                    if (subscribed) subsApplied++
                }
            }
        }

        // 3. Apply incoming episode playback/completion/archive states (LWW)
        var statesApplied = 0
        val podcastIdCache = mutableMapOf<String, Long?>()
        for (st in response.episodeStates) {
            val podcastId = podcastIdCache.getOrPut(st.feedUrl) {
                podcastDao.getByFeedUrl(st.feedUrl)?.id
            } ?: continue

            val rowsUpdated = episodeDao.applyRemoteStateIfNewer(
                podcastId = podcastId,
                guid = st.guid,
                playbackPositionMs = st.playbackPositionMs,
                isCompleted = st.isCompleted,
                completedAt = st.completedAt,
                isArchived = st.isArchived,
                lastPlayedAt = st.lastPlayedAt,
                updatedAt = st.updatedAt
            )
            if (rowsUpdated > 0) statesApplied++
        }

        // 4. Apply incoming queue if newer than local queue timestamp
        var queueUpdated = false
        val remoteQueue = response.queue
        if (remoteQueue != null && remoteQueue.updatedAt > settings.queueUpdatedAt) {
            val resolvedIds = mutableListOf<Long>()
            for (entry in remoteQueue.items) {
                val podcastId = podcastIdCache.getOrPut(entry.feedUrl) {
                    podcastDao.getByFeedUrl(entry.feedUrl)?.id
                } ?: continue
                val ep = episodeDao.getByPodcastAndGuid(podcastId, entry.guid) ?: continue
                resolvedIds += ep.id
            }
            queueDao.reorder(resolvedIds)
            preferencesDataStore.setQueueUpdatedAt(remoteQueue.updatedAt)
            queueUpdated = true
        }

        val effectiveServerTime = response.serverTime.takeIf { it > 0L } ?: System.currentTimeMillis()
        preferencesDataStore.setLastSyncAt(effectiveServerTime)

        SyncOutcome.Success(
            subscriptionsApplied = subsApplied,
            statesApplied = statesApplied,
            queueUpdated = queueUpdated,
            serverTime = effectiveServerTime
        )
    }
}
