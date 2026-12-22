package com.fraggelabs.podde.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.fraggelabs.podde.core.database.entity.QueueItemEntity
import com.fraggelabs.podde.core.database.model.QueueEpisodeItem
import com.fraggelabs.podde.core.database.model.SyncQueueEntryRow
import kotlinx.coroutines.flow.Flow

@Dao
interface QueueDao {

    @Query(
        """
        SELECT e.*, p.title AS podcastTitle, p.artworkUrl AS podcastArtworkUrl, q.position AS queuePosition
        FROM queue_items q
        INNER JOIN episodes e ON q.episodeId = e.id
        INNER JOIN podcasts p ON e.podcastId = p.id
        ORDER BY q.position ASC
        """
    )
    fun observeQueue(): Flow<List<QueueEpisodeItem>>

    @Query("SELECT * FROM queue_items ORDER BY position ASC")
    suspend fun getAllQueueItems(): List<QueueItemEntity>

    @Query("SELECT episodeId FROM queue_items ORDER BY position ASC")
    suspend fun getQueuedEpisodeIds(): List<Long>

    @Query(
        """
        SELECT p.feedUrl AS feedUrl, e.guid AS guid
        FROM queue_items q
        INNER JOIN episodes e ON q.episodeId = e.id
        INNER JOIN podcasts p ON e.podcastId = p.id
        ORDER BY q.position ASC
        """
    )
    suspend fun getQueueSyncItems(): List<SyncQueueEntryRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<QueueItemEntity>)

    @Query("DELETE FROM queue_items WHERE episodeId = :episodeId")
    suspend fun deleteByEpisodeId(episodeId: Long)

    @Query("DELETE FROM queue_items")
    suspend fun clearAll()

    /**
     * Queue displays newest at the top (position 0) and oldest at the bottom,
     * while playback progresses bottom-up (oldest first).
     * Therefore "Play Next" places the episode at the bottom so it plays immediately next.
     */
    @Transaction
    suspend fun addPlayNext(episodeId: Long, now: Long = System.currentTimeMillis()) {
        val current = getAllQueueItems().filterNot { it.episodeId == episodeId }
        val updated = buildList {
            current.forEachIndexed { idx, item ->
                add(item.copy(position = idx))
            }
            add(QueueItemEntity(episodeId = episodeId, position = current.size, addedAt = now))
        }
        clearAll()
        upsertAll(updated)
    }

    /**
     * "Play Last" places the episode at the top of the queue (position 0) so it plays last.
     */
    @Transaction
    suspend fun addPlayLast(episodeId: Long, now: Long = System.currentTimeMillis()) {
        val current = getAllQueueItems().filterNot { it.episodeId == episodeId }
        val updated = buildList {
            add(QueueItemEntity(episodeId = episodeId, position = 0, addedAt = now))
            current.forEachIndexed { idx, item ->
                add(item.copy(position = idx + 1))
            }
        }
        clearAll()
        upsertAll(updated)
    }

    /**
     * Prepends newly released episodes (newest first) to the top of the queue,
     * leaving older queued episodes at the bottom to be played first.
     * Episodes already present in the queue are left untouched.
     */
    @Transaction
    suspend fun prependNewEpisodesNewestFirst(
        episodeIdsNewestFirst: List<Long>,
        now: Long = System.currentTimeMillis()
    ): Int {
        if (episodeIdsNewestFirst.isEmpty()) return 0
        val current = getAllQueueItems()
        val existingIds = current.map { it.episodeId }.toSet()
        val toAdd = episodeIdsNewestFirst.distinct().filterNot { it in existingIds }
        if (toAdd.isEmpty()) return 0

        val updated = buildList {
            toAdd.forEachIndexed { idx, epId ->
                add(QueueItemEntity(episodeId = epId, position = idx, addedAt = now))
            }
            current.forEachIndexed { idx, item ->
                add(item.copy(position = toAdd.size + idx))
            }
        }
        clearAll()
        upsertAll(updated)
        return toAdd.size
    }

    @Transaction
    suspend fun removeAndCompact(episodeId: Long) {
        val remaining = getAllQueueItems().filterNot { it.episodeId == episodeId }
        clearAll()
        if (remaining.isNotEmpty()) {
            upsertAll(remaining.mapIndexed { idx, item -> item.copy(position = idx) })
        }
    }

    @Transaction
    suspend fun reorder(orderedEpisodeIds: List<Long>) {
        val existingById = getAllQueueItems().associateBy { it.episodeId }
        val now = System.currentTimeMillis()
        val rewritten = orderedEpisodeIds.mapIndexed { idx, epId ->
            val old = existingById[epId]
            QueueItemEntity(
                episodeId = epId,
                position = idx,
                addedAt = old?.addedAt ?: now
            )
        }
        clearAll()
        if (rewritten.isNotEmpty()) {
            upsertAll(rewritten)
        }
    }
}
