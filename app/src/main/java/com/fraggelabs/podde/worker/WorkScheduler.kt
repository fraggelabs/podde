package com.fraggelabs.podde.worker

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.fraggelabs.podde.core.database.dao.EpisodeDao
import com.fraggelabs.podde.core.database.entity.DownloadStatus
import com.fraggelabs.podde.data.storage.DownloadProgressStore
import com.fraggelabs.podde.data.storage.EpisodeFileManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WorkScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val episodeDao: EpisodeDao,
    private val fileManager: EpisodeFileManager,
    private val progressStore: DownloadProgressStore
) {
    private val workManager: WorkManager
        get() = WorkManager.getInstance(context)

    fun ensurePeriodicRssSyncScheduled() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = PeriodicWorkRequestBuilder<RssSyncWorker>(3, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()

        workManager.enqueueUniquePeriodicWork(
            UNIQUE_PERIODIC_RSS_SYNC,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    /**
     * Manual user-triggered download for a single episode.
     * Uses CONNECTED (not UNMETERED) so an explicit tap works on cellular too.
     */
    suspend fun enqueueManualDownload(episodeId: Long) {
        episodeDao.updateDownloadState(
            episodeId = episodeId,
            status = DownloadStatus.QUEUED,
            localFilePath = null,
            downloadedAt = null
        )

        val request = OneTimeWorkRequestBuilder<AutoDownloadWorker>()
            .setInputData(workDataOf(AutoDownloadWorker.KEY_EPISODE_ID to episodeId))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .addTag(episodeWorkTag(episodeId))
            .build()

        workManager.enqueueUniqueWork(
            "podde_download_ep_$episodeId",
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    /**
     * Single-episode automatic download (used for "Latest 1 on manual subscribe"),
     * respecting Wi-Fi-only and battery constraints.
     */
    suspend fun enqueueConstrainedSingleDownload(episodeId: Long, wifiOnly: Boolean) {
        episodeDao.updateDownloadState(
            episodeId = episodeId,
            status = DownloadStatus.QUEUED,
            localFilePath = null,
            downloadedAt = null
        )

        val downloadReq = OneTimeWorkRequestBuilder<AutoDownloadWorker>()
            .setInputData(workDataOf(AutoDownloadWorker.KEY_EPISODE_ID to episodeId))
            .setConstraints(autoDownloadConstraints(wifiOnly))
            .addTag(episodeWorkTag(episodeId))
            .build()

        val cleanupReq = OneTimeWorkRequestBuilder<StorageCleanupWorker>().build()

        workManager
            .beginUniqueWork("podde_download_ep_$episodeId", ExistingWorkPolicy.KEEP, downloadReq)
            .then(cleanupReq)
            .enqueue()
    }

    /**
     * Chains AutoDownloadWorker → StorageCleanupWorker for newly published episodes.
     */
    fun enqueueAutoDownloadChain(wifiOnly: Boolean) {
        val downloadReq = OneTimeWorkRequestBuilder<AutoDownloadWorker>()
            .setConstraints(autoDownloadConstraints(wifiOnly))
            .build()

        val cleanupReq = OneTimeWorkRequestBuilder<StorageCleanupWorker>().build()

        workManager
            .beginUniqueWork(UNIQUE_AUTO_DOWNLOAD_CHAIN, ExistingWorkPolicy.REPLACE, downloadReq)
            .then(cleanupReq)
            .enqueue()
    }

    fun enqueueStorageCleanup(delayMs: Long = 0L) {
        val builder = OneTimeWorkRequestBuilder<StorageCleanupWorker>()
        if (delayMs > 0L) {
            builder.setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
        }
        val name = if (delayMs > 0L) UNIQUE_DELAYED_CLEANUP else UNIQUE_IMMEDIATE_CLEANUP
        workManager.enqueueUniqueWork(
            name,
            ExistingWorkPolicy.REPLACE,
            builder.build()
        )
    }

    suspend fun deleteDownload(episodeId: Long) {
        workManager.cancelAllWorkByTag(episodeWorkTag(episodeId))
        progressStore.clearProgress(episodeId)
        val ep = episodeDao.getById(episodeId)
        fileManager.deleteFile(ep?.localFilePath)
        episodeDao.updateDownloadState(
            episodeId = episodeId,
            status = DownloadStatus.NOT_DOWNLOADED,
            localFilePath = null,
            downloadedAt = null
        )
    }

    suspend fun clearAllDownloads() {
        workManager.cancelUniqueWork(UNIQUE_AUTO_DOWNLOAD_CHAIN)
        fileManager.deleteAllDownloads()
        episodeDao.resetAllDownloadStates()
    }

    private fun autoDownloadConstraints(wifiOnly: Boolean): Constraints =
        Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()

    private fun episodeWorkTag(episodeId: Long) = "download_ep_$episodeId"

    companion object {
        const val UNIQUE_PERIODIC_RSS_SYNC = "podde_periodic_rss_sync"
        const val UNIQUE_AUTO_DOWNLOAD_CHAIN = "podde_auto_download_chain"
        const val UNIQUE_IMMEDIATE_CLEANUP = "podde_storage_cleanup_immediate"
        const val UNIQUE_DELAYED_CLEANUP = "podde_storage_cleanup_delayed"
    }
}
