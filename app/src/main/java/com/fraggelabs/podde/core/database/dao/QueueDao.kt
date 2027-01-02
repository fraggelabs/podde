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

data class QueuePositionWithDate(
    val episodeId: Long,
    val position: Int,
    val addedAt: Long,
    val publishedAt: Long
)

data class EpisodePublishedAtRow(
    val episodeId: Long,
    val publishedAt: Long
)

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
     * Queue displays newest at the top (position 0) and plays top-down (newest first).
     * Therefore "Play Next" places the episode at the top (position 0) so it plays immediately next.
     */
    @Transaction
    suspend fun addPlayNext(episodeId: Long, now: Long = System.currentTimeMillis()) {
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
     * "Play Last" places the episode at the bottom of the queue so it plays last.
     */
    @Transaction
    suspend fun addPlayLast(episodeId: Long, now: Long = System.currentTimeMillis()) {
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

    @Query(
        """
        SELECT q.episodeId AS episodeId, q.position AS position, q.addedAt AS addedAt, e.publishedAt AS publishedAt
        FROM queue_items q
        INNER JOIN episodes e ON q.episodeId = e.id
        ORDER BY q.position ASC
        """
    )
    suspend fun getQueueItemsWithPublishedAt(): List<QueuePositionWithDate>

    @Query("SELECT id AS episodeId, publishedAt AS publishedAt FROM episodes WHERE id IN (:episodeIds)")
    suspend fun getEpisodePublishedAts(episodeIds: List<Long>): List<EpisodePublishedAtRow>

    /**
     * Inserts episodes into the queue at their chronological release-date position (newest first),
     * while preserving the relative order of already-queued items.
     * Episodes already present in the queue are left untouched.
     */
    @Transaction
    suspend fun insertSortedByPublishedAt(
        episodeIds: List<Long>,
        now: Long = System.currentTimeMillis()
    ): Int {
        if (episodeIds.isEmpty()) return 0
        val current = getQueueItemsWithPublishedAt().toMutableList()
        val existingIds = current.mapTo(HashSet(current.size)) { it.episodeId }
        val candidateIds = episodeIds.distinct().filterNot { it in existingIds }
        if (candidateIds.isEmpty()) return 0

        val newItems = getEpisodePublishedAts(candidateIds)
            .sortedByDescending { it.publishedAt }
        if (newItems.isEmpty()) return 0

        for (newItem in newItems) {
            val insertIdx = current.indexOfFirst { it.publishedAt < newItem.publishedAt }
            val entry = QueuePositionWithDate(
                episodeId = newItem.episodeId,
                position = 0,
                addedAt = now,
                publishedAt = newItem.publishedAt
            )
            if (insertIdx == -1) {
                current.add(entry)
            } else {
                current.add(insertIdx, entry)
            }
        }

        clearAll()
        upsertAll(
            current.mapIndexed { idx, item ->
                QueueItemEntity(
                    episodeId = item.episodeId,
                    position = idx,
                    addedAt = item.addedAt
                )
            }
        )
        return newItems.size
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
