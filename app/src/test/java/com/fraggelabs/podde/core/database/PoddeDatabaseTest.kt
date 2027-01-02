package com.fraggelabs.podde.core.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.fraggelabs.podde.core.database.dao.EpisodeDao
import com.fraggelabs.podde.core.database.dao.PodcastDao
import com.fraggelabs.podde.core.database.dao.QueueDao
import com.fraggelabs.podde.core.database.dao.SyncTombstoneDao
import com.fraggelabs.podde.core.database.entity.DownloadStatus
import com.fraggelabs.podde.core.database.entity.EpisodeEntity
import com.fraggelabs.podde.core.database.entity.PodcastEntity
import com.fraggelabs.podde.core.database.entity.SyncTombstoneEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PoddeDatabaseTest {

    private lateinit var db: PoddeDatabase
    private lateinit var podcastDao: PodcastDao
    private lateinit var episodeDao: EpisodeDao
    private lateinit var queueDao: QueueDao
    private lateinit var tombstoneDao: SyncTombstoneDao

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, PoddeDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        podcastDao = db.podcastDao()
        episodeDao = db.episodeDao()
        queueDao = db.queueDao()
        tombstoneDao = db.syncTombstoneDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun smartPlaylists_areMutuallyExclusiveAtFiveSecondThreshold() = runTest {
        val now = 1_766_000_000_000L
        val fourteenDaysAgo = now - TimeUnit.DAYS.toMillis(14)
        val podcastId = podcastDao.insert(
            PodcastEntity(
                feedUrl = "https://example.com/feed.xml",
                title = "Tech Talk",
                subscribedAt = now
            )
        )

        val ids = episodeDao.upsertPreservingLocalState(
            listOf(
                // Unplayed recent -> New Releases
                EpisodeEntity(
                    podcastId = podcastId,
                    guid = "ep-new-0",
                    title = "Fresh Release",
                    audioUrl = "https://cdn.example.com/1.mp3",
                    publishedAt = now - 1_000L
                ),
                // Accidental tap (4.9s) -> stays in New Releases, NOT In Progress
                EpisodeEntity(
                    podcastId = podcastId,
                    guid = "ep-accidental-tap",
                    title = "Accidental Tap",
                    audioUrl = "https://cdn.example.com/2.mp3",
                    publishedAt = now - 2_000L
                ),
                // Started (>= 5s) -> moves to In Progress
                EpisodeEntity(
                    podcastId = podcastId,
                    guid = "ep-started",
                    title = "Half Listened",
                    audioUrl = "https://cdn.example.com/3.mp3",
                    publishedAt = now - 3_000L
                ),
                // Old episode (> 14d) started -> still in In Progress
                EpisodeEntity(
                    podcastId = podcastId,
                    guid = "ep-old-started",
                    title = "Back Catalog Started",
                    audioUrl = "https://cdn.example.com/4.mp3",
                    publishedAt = now - TimeUnit.DAYS.toMillis(30)
                ),
                // Completed -> in NEITHER
                EpisodeEntity(
                    podcastId = podcastId,
                    guid = "ep-done",
                    title = "Completed Episode",
                    audioUrl = "https://cdn.example.com/5.mp3",
                    publishedAt = now - 500L
                )
            )
        )

        episodeDao.updatePlaybackProgress(ids[1], positionMs = 4_999L, lastPlayedAt = now - 500L)
        episodeDao.updatePlaybackProgress(ids[2], positionMs = 5_000L, lastPlayedAt = now - 100L)
        episodeDao.updatePlaybackProgress(ids[3], positionMs = 120_000L, lastPlayedAt = now)
        episodeDao.setCompleted(ids[4], completed = true, completedAt = now)

        val newReleases = episodeDao.observeNewReleases(fourteenDaysAgo).first()
        val inProgress = episodeDao.observeInProgress().first()

        assertEquals(listOf("ep-new-0", "ep-accidental-tap"), newReleases.map { it.episode.guid })
        // In Progress sorted by most recently played DESC
        assertEquals(listOf("ep-old-started", "ep-started"), inProgress.map { it.episode.guid })

        // Verify strict mutual exclusivity
        val overlap = newReleases.map { it.episode.id }.intersect(inProgress.map { it.episode.id }.toSet())
        assertTrue(overlap.isEmpty())
    }

    @Test
    fun upsertPreservingLocalState_updatesMetadataWithoutLosingProgressDownloadsOrQueue() = runTest {
        val now = 1_766_000_000_000L
        val podcastId = podcastDao.insert(
            PodcastEntity(
                feedUrl = "https://example.com/rss",
                title = "Original Show",
                subscribedAt = now
            )
        )

        val insertedIds = episodeDao.upsertPreservingLocalState(
            listOf(
                EpisodeEntity(
                    podcastId = podcastId,
                    guid = "guid-1",
                    title = "Old Title",
                    audioUrl = "https://cdn.example.com/a.mp3",
                    publishedAt = now
                )
            )
        )
        val epId = insertedIds.single()

        episodeDao.updatePlaybackProgress(epId, positionMs = 45_000L, lastPlayedAt = now + 500L)
        episodeDao.updateDownloadState(epId, DownloadStatus.DOWNLOADED, "/files/ep1.mp3", now + 600L)
        queueDao.addPlayLast(epId, now)

        // Simulate RSS refresh with updated title & newly published episode
        val newlyInserted = episodeDao.upsertPreservingLocalState(
            listOf(
                EpisodeEntity(
                    podcastId = podcastId,
                    guid = "guid-1",
                    title = "Updated Title From Feed",
                    audioUrl = "https://cdn.example.com/a.mp3",
                    publishedAt = now,
                    durationMs = 1_200_000L
                ),
                EpisodeEntity(
                    podcastId = podcastId,
                    guid = "guid-2",
                    title = "Brand New Episode",
                    audioUrl = "https://cdn.example.com/b.mp3",
                    publishedAt = now + 10_000L
                )
            )
        )

        assertEquals(1, newlyInserted.size)

        val reloaded = episodeDao.getById(epId)!!
        assertEquals("Updated Title From Feed", reloaded.title)
        assertEquals(45_000L, reloaded.playbackPositionMs)
        assertEquals(DownloadStatus.DOWNLOADED, reloaded.downloadStatus)
        assertEquals("/files/ep1.mp3", reloaded.localFilePath)
        assertEquals(1_200_000L, reloaded.durationMs)
        assertFalse(reloaded.isCompleted)

        // Queue entry must not have been cascade-deleted
        val queue = queueDao.observeQueue().first()
        assertEquals(listOf(epId), queue.map { it.episode.id })
    }

    @Test
    fun queueTransactions_playNextPlayLastReorderAndRemoveWithoutConstraintCrash() = runTest {
        val now = 1_766_000_000_000L
        val podcastId = podcastDao.insert(
            PodcastEntity(
                feedUrl = "https://example.com/q",
                title = "Queue Show",
                subscribedAt = now
            )
        )
        val ids = episodeDao.upsertPreservingLocalState(
            (1..3).map { n ->
                EpisodeEntity(
                    podcastId = podcastId,
                    guid = "q-$n",
                    title = "Episode $n",
                    audioUrl = "https://cdn.example.com/$n.mp3",
                    publishedAt = now + n
                )
            }
        )

        // Play Last appends to bottom; Play Next inserts at top (position 0, plays immediately next!)
        queueDao.addPlayLast(ids[0]) // [0]
        queueDao.addPlayLast(ids[1]) // [0, 1]
        queueDao.addPlayNext(ids[2]) // [2, 0, 1] -> 2 is at the top (next to play!)

        var queue = queueDao.observeQueue().first()
        assertEquals(listOf(ids[2], ids[0], ids[1]), queue.map { it.episode.id })
        assertEquals(listOf(0, 1, 2), queue.map { it.queuePosition })

        // Queued auto-download fetches top-down (newest / played-next first!)
        assertEquals(listOf(ids[2], ids[0], ids[1]), episodeDao.getQueuedEpisodeIdsToDownload())

        // Drag-to-reorder: [ids[0], ids[2], ids[1]]
        queueDao.reorder(listOf(ids[0], ids[2], ids[1]))
        queue = queueDao.observeQueue().first()
        assertEquals(listOf(ids[0], ids[2], ids[1]), queue.map { it.episode.id })
        assertEquals(listOf(0, 1, 2), queue.map { it.queuePosition })

        // Remove middle and compact positions: [ids[0] (pub now+1), ids[1] (pub now+2)]
        queueDao.removeAndCompact(ids[2])
        queue = queueDao.observeQueue().first()
        assertEquals(listOf(ids[0], ids[1]), queue.map { it.episode.id })
        assertEquals(listOf(0, 1), queue.map { it.queuePosition })

        // Chronological insertion places ids[2] (pub now+3, newest) above older items and skips duplicates
        val inserted = queueDao.insertSortedByPublishedAt(listOf(ids[2], ids[0]))
        assertEquals(1, inserted) // ids[0] already in queue -> skipped
        queue = queueDao.observeQueue().first()
        assertEquals(listOf(ids[2], ids[0], ids[1]), queue.map { it.episode.id })
        assertEquals(listOf(0, 1, 2), queue.map { it.queuePosition })

        // An older episode (pub now) inserted later lands at the bottom below newer episodes
        val olderId = episodeDao.upsertPreservingLocalState(
            listOf(
                EpisodeEntity(
                    podcastId = podcastId,
                    guid = "q-older",
                    title = "Older Episode",
                    audioUrl = "https://cdn.example.com/older.mp3",
                    publishedAt = now
                )
            )
        ).first()
        val olderInserted = queueDao.insertSortedByPublishedAt(listOf(olderId))
        assertEquals(1, olderInserted)
        queue = queueDao.observeQueue().first()
        assertEquals(listOf(ids[2], ids[0], ids[1], olderId), queue.map { it.episode.id })
        assertEquals(listOf(0, 1, 2, 3), queue.map { it.queuePosition })
    }

    @Test
    fun archiveAndUndo_hidesAndRestoresEpisodesAcrossSmartPlaylists() = runTest {
        val now = 1_766_000_000_000L
        val podcastId = podcastDao.insert(
            PodcastEntity(
                feedUrl = "https://example.com/archive",
                title = "Archive Show",
                subscribedAt = now
            )
        )
        val epId = episodeDao.upsertPreservingLocalState(
            listOf(
                EpisodeEntity(
                    podcastId = podcastId,
                    guid = "arch-1",
                    title = "Archive Test",
                    audioUrl = "https://cdn.example.com/arch.mp3",
                    publishedAt = now
                )
            )
        ).single()

        assertEquals(listOf(epId), episodeDao.observeNewReleases(0L).first().map { it.episode.id })

        episodeDao.setArchived(epId, true)
        assertTrue(episodeDao.observeNewReleases(0L).first().isEmpty())

        episodeDao.setArchived(epId, false)
        assertEquals(listOf(epId), episodeDao.observeNewReleases(0L).first().map { it.episode.id })
    }

    @Test
    fun bulkMarkPlayedAndOlderPlayed_updatesCorrectEpisodes() = runTest {
        val now = 1_766_000_000_000L
        val showA = podcastDao.insert(
            PodcastEntity(feedUrl = "https://example.com/a", title = "Show A", subscribedAt = now)
        )
        val showB = podcastDao.insert(
            PodcastEntity(feedUrl = "https://example.com/b", title = "Show B", subscribedAt = now)
        )

        val showAIds = episodeDao.upsertPreservingLocalState(
            listOf(
                EpisodeEntity(podcastId = showA, guid = "a1", title = "Oldest", audioUrl = "https://a/1.mp3", publishedAt = now - 30_000L),
                EpisodeEntity(podcastId = showA, guid = "a2", title = "Middle", audioUrl = "https://a/2.mp3", publishedAt = now - 20_000L),
                EpisodeEntity(podcastId = showA, guid = "a3", title = "Newest", audioUrl = "https://a/3.mp3", publishedAt = now - 10_000L)
            )
        )
        episodeDao.upsertPreservingLocalState(
            listOf(
                EpisodeEntity(podcastId = showB, guid = "b1", title = "B1", audioUrl = "https://b/1.mp3", publishedAt = now - 5_000L)
            )
        )

        // Mark Middle and Older as played -> only Newest (a3) remains unplayed in Show A
        val olderCount = episodeDao.markOlderCompletedForPodcast(showA, upToPublishedAt = now - 20_000L, completedAt = now)
        assertEquals(2, olderCount)
        val showAUnplayed = episodeDao.observeEpisodesForPodcast(showA).first().filter { !it.episode.isCompleted }
        assertEquals(listOf(showAIds[2]), showAUnplayed.map { it.episode.id })

        // Mark all unplayed for Show A -> all 3 back to unplayed
        assertEquals(2, episodeDao.markAllUnplayedForPodcast(showA))
        assertEquals(3, episodeDao.observeEpisodesForPodcast(showA).first().count { !it.episode.isCompleted })

        // Global mark all played clears both Show A and Show B
        assertEquals(4, episodeDao.markAllCompletedGlobally(now))
        assertTrue(episodeDao.observeNewReleases(0L).first().isEmpty())
    }

    @Test
    fun syncLwwRemoteStateAndTombstones_enforceTimestamps() = runTest {
        val t1 = 1_766_000_000_000L
        val t2 = t1 + 10_000L
        val t3 = t1 + 20_000L

        val showId = podcastDao.insert(
            PodcastEntity(feedUrl = "https://example.com/sync", title = "Sync Show", subscribedAt = t1, updatedAt = t1)
        )
        val epId = episodeDao.upsertPreservingLocalState(
            listOf(
                EpisodeEntity(
                    podcastId = showId,
                    guid = "ep-sync-1",
                    title = "Sync Ep",
                    audioUrl = "https://example.com/ep1.mp3",
                    publishedAt = t1
                )
            )
        ).single()

        // Local progress at t2
        episodeDao.updatePlaybackProgress(epId, positionMs = 120_000L, lastPlayedAt = t2)
        val delta = episodeDao.getSyncableStatesSince(t1)
        assertEquals(1, delta.size)
        assertEquals("https://example.com/sync", delta.single().feedUrl)
        assertEquals(120_000L, delta.single().playbackPositionMs)

        // Stale remote update (t1 < t2) must be ignored
        val staleApplied = episodeDao.applyRemoteStateIfNewer(
            podcastId = showId,
            guid = "ep-sync-1",
            playbackPositionMs = 30_000L,
            isCompleted = false,
            completedAt = null,
            isArchived = false,
            lastPlayedAt = t1,
            updatedAt = t1
        )
        assertEquals(0, staleApplied)
        assertEquals(120_000L, episodeDao.getById(epId)!!.playbackPositionMs)

        // Newer remote update (t3 > t2) must apply
        val freshApplied = episodeDao.applyRemoteStateIfNewer(
            podcastId = showId,
            guid = "ep-sync-1",
            playbackPositionMs = 0L,
            isCompleted = true,
            completedAt = t3,
            isArchived = false,
            lastPlayedAt = t3,
            updatedAt = t3
        )
        assertEquals(1, freshApplied)
        val updated = episodeDao.getById(epId)!!
        assertTrue(updated.isCompleted)
        assertEquals(t3, updated.updatedAt)

        // Queue sync items resolve canonical (feedUrl, guid)
        queueDao.addPlayLast(epId, t3)
        val queueSync = queueDao.getQueueSyncItems()
        assertEquals(1, queueSync.size)
        assertEquals("https://example.com/sync", queueSync.single().feedUrl)
        assertEquals("ep-sync-1", queueSync.single().guid)

        // Tombstones track unsubscriptions since last sync
        tombstoneDao.upsert(SyncTombstoneEntity("https://example.com/old", t2))
        assertEquals(1, tombstoneDao.getDeletedSince(t1).size)
        assertEquals(0, tombstoneDao.getDeletedSince(t2).size)
    }

    @Test
    fun observeDownloaded_tracksDownloadedAndQueuedEpisodesReactively() = runTest {
        val now = 1_766_000_000_000L
        val showId = podcastDao.insert(
            PodcastEntity(feedUrl = "https://example.com/dl", title = "DL Show", subscribedAt = now)
        )
        val ids = episodeDao.upsertPreservingLocalState(
            listOf(
                EpisodeEntity(podcastId = showId, guid = "dl-1", title = "Ep 1", audioUrl = "https://dl/1.mp3", publishedAt = now - 2_000L),
                EpisodeEntity(podcastId = showId, guid = "dl-2", title = "Ep 2", audioUrl = "https://dl/2.mp3", publishedAt = now - 1_000L)
            )
        )

        assertTrue(episodeDao.observeDownloaded().first().isEmpty())

        episodeDao.updateDownloadState(ids[0], DownloadStatus.DOWNLOADED, "/files/1.mp3", now + 100L)
        episodeDao.updateDownloadState(ids[1], DownloadStatus.QUEUED, null, null)
        assertEquals(2, episodeDao.observeDownloaded().first().size)

        episodeDao.updateDownloadState(ids[0], DownloadStatus.NOT_DOWNLOADED, null, null)
        assertEquals(listOf(ids[1]), episodeDao.observeDownloaded().first().map { it.episode.id })
    }

    private fun assertTrue(condition: Boolean) {
        org.junit.Assert.assertTrue(condition)
    }
}
