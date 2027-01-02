package com.fraggelabs.podde.data.repository

import com.fraggelabs.podde.core.database.dao.EpisodeDao
import com.fraggelabs.podde.core.database.dao.PodcastDao
import com.fraggelabs.podde.core.database.dao.QueueDao
import com.fraggelabs.podde.core.database.dao.SyncTombstoneDao
import com.fraggelabs.podde.core.database.entity.EpisodeEntity
import com.fraggelabs.podde.core.database.entity.PodcastEntity
import com.fraggelabs.podde.core.database.entity.SyncTombstoneEntity
import com.fraggelabs.podde.core.database.model.PodcastWithStats
import com.fraggelabs.podde.data.datastore.UserPreferencesDataStore
import com.fraggelabs.podde.data.network.FeedFetchResult
import com.fraggelabs.podde.data.network.ItunesSearchApi
import com.fraggelabs.podde.data.network.ParsedPodcastFeed
import com.fraggelabs.podde.data.network.PodcastSearchResult
import com.fraggelabs.podde.data.network.RssFeedFetcher
import com.fraggelabs.podde.data.opml.OpmlSubscription
import com.fraggelabs.podde.data.storage.EpisodeFileManager
import com.fraggelabs.podde.worker.WorkScheduler
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import javax.inject.Inject
import javax.inject.Singleton

data class SubscribeResult(
    val podcastId: Long,
    val title: String,
    val episodeCount: Int,
    val alreadySubscribed: Boolean
)

data class OpmlImportSummary(
    val importedCount: Int,
    val alreadySubscribedCount: Int,
    val failedCount: Int
)

@Singleton
class PodcastRepository @Inject constructor(
    private val podcastDao: PodcastDao,
    private val episodeDao: EpisodeDao,
    private val queueDao: QueueDao,
    private val syncTombstoneDao: SyncTombstoneDao,
    private val rssFeedFetcher: RssFeedFetcher,
    private val itunesSearchApi: ItunesSearchApi,
    private val preferencesDataStore: UserPreferencesDataStore,
    private val fileManager: EpisodeFileManager,
    private val workScheduler: WorkScheduler
) {
    fun observePodcastsWithStats(): Flow<List<PodcastWithStats>> =
        podcastDao.observeAllWithStats()

    fun observePodcast(podcastId: Long): Flow<PodcastEntity?> =
        podcastDao.observeById(podcastId)

    fun observeSubscribedFeedUrls(): Flow<Set<String>> =
        podcastDao.observeSubscribedFeedUrls().map { it.toSet() }

    suspend fun searchPodcasts(query: String): List<PodcastSearchResult> =
        itunesSearchApi.searchPodcasts(query)

    suspend fun getPodcastByFeedUrl(feedUrl: String): PodcastEntity? =
        podcastDao.getByFeedUrl(feedUrl.trim())

    suspend fun fetchFeedPreview(feedUrl: String): ParsedPodcastFeed {
        val result = rssFeedFetcher.fetch(feedUrl.trim()) as FeedFetchResult.Success
        return result.feed
    }

    /**
     * Fetches and subscribes to a podcast feed by URL.
     * Records [subscribedAt] so background auto-download never downloads the full back catalog.
     * When [addLatestToQueue] is true (manual subscribe), inserts only the 1 newest unplayed
     * episode into Listen sorted by release date (OPML import & server sync keep this false).
     */
    suspend fun subscribeByFeedUrl(
        feedUrl: String,
        fallbackArtworkUrl: String = "",
        addLatestToQueue: Boolean = false,
        triggerRemoteSync: Boolean = true,
        updatedAtOverride: Long? = null
    ): SubscribeResult {
        val normalizedInput = feedUrl.trim()
        require(normalizedInput.startsWith("http://", true) || normalizedInput.startsWith("https://", true)) {
            "Feed URL must start with http:// or https://"
        }

        val existingByInput = podcastDao.getByFeedUrl(normalizedInput)
        if (existingByInput != null) {
            return SubscribeResult(
                podcastId = existingByInput.id,
                title = existingByInput.title,
                episodeCount = 0,
                alreadySubscribed = true
            )
        }

        val fetchResult = rssFeedFetcher.fetch(normalizedInput) as FeedFetchResult.Success
        val canonicalUrl = fetchResult.finalUrl

        val existingByCanonical = podcastDao.getByFeedUrl(canonicalUrl)
        if (existingByCanonical != null) {
            return SubscribeResult(
                podcastId = existingByCanonical.id,
                title = existingByCanonical.title,
                episodeCount = 0,
                alreadySubscribed = true
            )
        }

        val now = System.currentTimeMillis()
        val parsed = fetchResult.feed
        val resolvedArtwork = parsed.artworkUrl.ifBlank { fallbackArtworkUrl }

        syncTombstoneDao.deleteByFeedUrl(canonicalUrl)

        val podcastId = podcastDao.insert(
            PodcastEntity(
                feedUrl = canonicalUrl,
                title = parsed.title,
                author = parsed.author,
                description = parsed.description,
                artworkUrl = resolvedArtwork,
                websiteUrl = parsed.websiteUrl,
                etag = fetchResult.etag,
                lastModified = fetchResult.lastModified,
                subscribedAt = now,
                lastSyncedAt = now,
                autoDownloadEnabled = true,
                updatedAt = updatedAtOverride ?: now
            )
        )

        val episodes = parsed.episodes.map { ep ->
            EpisodeEntity(
                podcastId = podcastId,
                guid = ep.guid,
                title = ep.title,
                descriptionHtml = ep.descriptionHtml,
                audioUrl = ep.audioUrl,
                mimeType = ep.mimeType,
                audioSizeBytes = ep.audioSizeBytes,
                artworkUrl = ep.artworkUrl,
                publishedAt = ep.publishedAt.takeIf { it > 0L } ?: now,
                durationMs = ep.durationMs
            )
        }
        episodeDao.upsertPreservingLocalState(episodes)

        if (addLatestToQueue) {
            val latestUnplayedId = episodeDao.getLatestUnplayedEpisodeId(podcastId)
            if (latestUnplayedId != null) {
                val added = queueDao.insertSortedByPublishedAt(listOf(latestUnplayedId), now)
                if (added > 0) {
                    preferencesDataStore.setQueueUpdatedAt(now)
                    val settings = preferencesDataStore.settings.first()
                    if (settings.autoDownloadEnabled) {
                        workScheduler.enqueueAutoDownloadChain(wifiOnly = settings.autoDownloadWifiOnly)
                    }
                }
            }
        }

        if (triggerRemoteSync) {
            workScheduler.enqueueSyncIfEnabled()
        }

        return SubscribeResult(
            podcastId = podcastId,
            title = parsed.title,
            episodeCount = episodes.size,
            alreadySubscribed = false
        )
    }

    /**
     * Refreshes a single podcast feed using conditional GET headers.
     * Returns the IDs of newly inserted episodes.
     */
    suspend fun refreshPodcast(podcastId: Long): List<Long> {
        val podcast = podcastDao.getById(podcastId) ?: return emptyList()
        return refreshPodcastEntity(podcast)
    }

    /**
     * Refreshes all subscribed podcasts with bounded concurrency (4 feeds in parallel).
     * Failures on individual feeds are isolated so one dead feed never blocks the rest.
     */
    suspend fun refreshAllPodcasts(): List<Long> = coroutineScope {
        val podcasts = podcastDao.getAll()
        val semaphore = Semaphore(4)
        podcasts.map { podcast ->
            async {
                semaphore.withPermit {
                    runCatching { refreshPodcastEntity(podcast) }.getOrDefault(emptyList())
                }
            }
        }.awaitAll().flatten()
    }

    private suspend fun refreshPodcastEntity(podcast: PodcastEntity): List<Long> {
        val result = rssFeedFetcher.fetch(
            feedUrl = podcast.feedUrl,
            etag = podcast.etag,
            lastModified = podcast.lastModified
        )
        val now = System.currentTimeMillis()
        return when (result) {
            FeedFetchResult.NotModified -> {
                podcastDao.updateMetadata(
                    podcastId = podcast.id,
                    title = podcast.title,
                    author = podcast.author,
                    description = podcast.description,
                    artworkUrl = podcast.artworkUrl,
                    websiteUrl = podcast.websiteUrl,
                    etag = podcast.etag,
                    lastModified = podcast.lastModified,
                    lastSyncedAt = now
                )
                emptyList()
            }
            is FeedFetchResult.Success -> {
                val parsed = result.feed
                podcastDao.updateMetadata(
                    podcastId = podcast.id,
                    title = parsed.title.ifBlank { podcast.title },
                    author = parsed.author.ifBlank { podcast.author },
                    description = parsed.description.ifBlank { podcast.description },
                    artworkUrl = parsed.artworkUrl.ifBlank { podcast.artworkUrl },
                    websiteUrl = parsed.websiteUrl.ifBlank { podcast.websiteUrl },
                    etag = result.etag ?: podcast.etag,
                    lastModified = result.lastModified ?: podcast.lastModified,
                    lastSyncedAt = now
                )
                val episodes = parsed.episodes.map { ep ->
                    EpisodeEntity(
                        podcastId = podcast.id,
                        guid = ep.guid,
                        title = ep.title,
                        descriptionHtml = ep.descriptionHtml,
                        audioUrl = ep.audioUrl,
                        mimeType = ep.mimeType,
                        audioSizeBytes = ep.audioSizeBytes,
                        artworkUrl = ep.artworkUrl,
                        publishedAt = ep.publishedAt.takeIf { it > 0L } ?: now,
                        durationMs = ep.durationMs
                    )
                }
                val newlyInsertedIds = episodeDao.upsertPreservingLocalState(episodes)
                if (podcast.autoDownloadEnabled && newlyInsertedIds.isNotEmpty()) {
                    val eligibleNewIds = episodeDao.getByIds(newlyInsertedIds)
                        .filter { !it.isCompleted && !it.isArchived && it.publishedAt >= podcast.subscribedAt }
                        .sortedByDescending { it.publishedAt }
                        .map { it.id }

                    if (eligibleNewIds.isNotEmpty()) {
                        val addedCount = queueDao.insertSortedByPublishedAt(eligibleNewIds, now)
                        if (addedCount > 0) {
                            preferencesDataStore.setQueueUpdatedAt(now)
                            val settings = preferencesDataStore.settings.first()
                            if (settings.autoDownloadEnabled) {
                                workScheduler.enqueueAutoDownloadChain(wifiOnly = settings.autoDownloadWifiOnly)
                            }
                            workScheduler.enqueueSyncIfEnabled()
                        }
                    }
                }
                newlyInsertedIds
            }
        }
    }

    suspend fun setAutoDownloadEnabled(podcastId: Long, enabled: Boolean) {
        podcastDao.setAutoDownloadEnabled(podcastId, enabled)
    }

    suspend fun getAllPodcasts(): List<PodcastEntity> = podcastDao.getAll()

    /**
     * Imports subscriptions from OPML concurrently with bounded parallelism.
     * Explicitly passes `allowAutoDownloadLatest = false` so importing a large library
     * NEVER triggers a flood of automatic back-catalog downloads.
     */
    suspend fun importOpmlSubscriptions(subscriptions: List<OpmlSubscription>): OpmlImportSummary =
        coroutineScope {
            val semaphore = Semaphore(4)
            val outcomes = subscriptions.map { sub ->
                async {
                    semaphore.withPermit {
                        runCatching {
                            subscribeByFeedUrl(
                                feedUrl = sub.feedUrl,
                                addLatestToQueue = false
                            )
                        }
                    }
                }
            }.awaitAll()

            var imported = 0
            var existing = 0
            var failed = 0
            outcomes.forEach { result ->
                result.fold(
                    onSuccess = { subResult ->
                        if (subResult.alreadySubscribed) existing++ else imported++
                    },
                    onFailure = { failed++ }
                )
            }
            OpmlImportSummary(
                importedCount = imported,
                alreadySubscribedCount = existing,
                failedCount = failed
            )
        }

    suspend fun unsubscribe(podcastId: Long) {
        val existing = podcastDao.getById(podcastId)
        fileManager.deletePodcastFiles(podcastId)
        podcastDao.deleteById(podcastId)
        if (existing != null) {
            syncTombstoneDao.upsert(
                SyncTombstoneEntity(
                    feedUrl = existing.feedUrl,
                    deletedAt = System.currentTimeMillis()
                )
            )
            workScheduler.enqueueSyncIfEnabled()
        }
    }
}
