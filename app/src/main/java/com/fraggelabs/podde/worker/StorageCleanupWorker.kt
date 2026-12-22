package com.fraggelabs.podde.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.fraggelabs.podde.core.database.dao.EpisodeDao
import com.fraggelabs.podde.core.database.entity.DownloadStatus
import com.fraggelabs.podde.data.datastore.UserPreferencesDataStore
import com.fraggelabs.podde.data.storage.EpisodeFileManager
import com.fraggelabs.podde.playback.PlaybackController
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first

@HiltWorker
class StorageCleanupWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val episodeDao: EpisodeDao,
    private val preferencesDataStore: UserPreferencesDataStore,
    private val fileManager: EpisodeFileManager,
    private val playbackController: PlaybackController
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val settings = preferencesDataStore.settings.first()
        val downloaded = episodeDao.getDownloadedEpisodeRecords()
        val activeEpisodeId = playbackController.uiState.value.currentEpisode?.episode?.id
        val now = System.currentTimeMillis()

        val toDelete = StorageRetentionPlanner.selectEpisodesToDelete(
            downloaded = downloaded,
            autoDeleteMode = settings.autoDeleteMode,
            globalKeepLatestPerShow = settings.keepLatestDownloadsPerShow,
            nowMs = now,
            activeEpisodeId = activeEpisodeId
        )

        val deletedIds = mutableSetOf<Long>()
        for (record in toDelete) {
            fileManager.deleteFile(record.localFilePath)
            episodeDao.updateDownloadState(
                episodeId = record.episodeId,
                status = DownloadStatus.NOT_DOWNLOADED,
                localFilePath = null,
                downloadedAt = null
            )
            deletedIds += record.episodeId
        }

        // Sweep any orphaned files or stale .tmp partials left on disk
        val remainingValidPaths = downloaded
            .filterNot { it.episodeId in deletedIds }
            .mapNotNull { it.localFilePath }
            .toSet()
        fileManager.sweepOrphanFiles(validPaths = remainingValidPaths, nowMs = now)

        return Result.success()
    }
}
