package com.fraggelabs.podde.core.database

import androidx.room.TypeConverter
import com.fraggelabs.podde.core.database.entity.DownloadStatus

class PoddeConverters {
    @TypeConverter
    fun fromDownloadStatus(status: DownloadStatus): String = status.name

    @TypeConverter
    fun toDownloadStatus(value: String): DownloadStatus =
        runCatching { DownloadStatus.valueOf(value) }.getOrDefault(DownloadStatus.NOT_DOWNLOADED)
}
