package com.fraggelabs.podde.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "podcasts",
    indices = [
        Index(value = ["feedUrl"], unique = true)
    ]
)
data class PodcastEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val feedUrl: String,
    val title: String,
    val author: String = "",
    val description: String = "",
    val artworkUrl: String = "",
    val websiteUrl: String = "",
    val etag: String? = null,
    val lastModified: String? = null,
    val subscribedAt: Long,
    val lastSyncedAt: Long = 0L,
    val autoDownloadEnabled: Boolean = true,
    val keepLatestDownloadsOverride: Int? = null,
    @ColumnInfo(defaultValue = "0")
    val updatedAt: Long = subscribedAt
)
