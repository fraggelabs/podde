package com.fraggelabs.podde.core.database.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "queue_items",
    foreignKeys = [
        ForeignKey(
            entity = EpisodeEntity::class,
            parentColumns = ["id"],
            childColumns = ["episodeId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        // Non-unique index so transactional shifts/reorders never trip row-by-row SQLite UNIQUE checks
        Index(value = ["position"], unique = false)
    ]
)
data class QueueItemEntity(
    @PrimaryKey
    val episodeId: Long,
    val position: Int,
    val addedAt: Long
)
