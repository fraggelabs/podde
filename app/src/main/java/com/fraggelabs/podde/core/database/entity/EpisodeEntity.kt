package com.fraggelabs.podde.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "episodes",
    foreignKeys = [
        ForeignKey(
            entity = PodcastEntity::class,
            parentColumns = ["id"],
            childColumns = ["podcastId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["podcastId", "guid"], unique = true),
        Index(value = ["publishedAt"]),
        Index(value = ["lastPlayedAt"]),
        Index(value = ["downloadStatus"])
    ]
)
data class EpisodeEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val podcastId: Long,
    val guid: String,
    val title: String,
    val descriptionHtml: String = "",
    val audioUrl: String,
    val mimeType: String = "audio/mpeg",
    val audioSizeBytes: Long = 0L,
    val artworkUrl: String? = null,
    val publishedAt: Long,
    val durationMs: Long = 0L,
    val playbackPositionMs: Long = 0L,
    val lastPlayedAt: Long? = null,
    val isCompleted: Boolean = false,
    val completedAt: Long? = null,
    val isArchived: Boolean = false,
    val downloadStatus: DownloadStatus = DownloadStatus.NOT_DOWNLOADED,
    val localFilePath: String? = null,
    val downloadedAt: Long? = null,
    @ColumnInfo(defaultValue = "0")
    val updatedAt: Long = 0L
)
