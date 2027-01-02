package com.fraggelabs.podde.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.fraggelabs.podde.R
import com.fraggelabs.podde.core.database.dao.EpisodeDao
import com.fraggelabs.podde.core.database.entity.DownloadStatus
import com.fraggelabs.podde.data.datastore.UserPreferencesDataStore
import com.fraggelabs.podde.data.storage.EpisodeDownloader
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

@HiltWorker
class AutoDownloadWorker @AssistedInject constructor(
    @Assisted private val appContext: Context,
    @Assisted params: WorkerParameters,
    private val episodeDao: EpisodeDao,
    private val preferencesDataStore: UserPreferencesDataStore,
    private val episodeDownloader: EpisodeDownloader
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val explicitEpisodeId = inputData.getLong(KEY_EPISODE_ID, -1L)

        val targetIds: List<Long> = if (explicitEpisodeId > 0L) {
            listOf(explicitEpisodeId)
        } else {
            val settings = preferencesDataStore.settings.first()
            if (!settings.autoDownloadEnabled) return Result.success()

            // Queue-driven auto-download: download all uncompleted episodes in Up Next (newest/top-most first)
            episodeDao.getQueuedEpisodeIdsToDownload()
        }

        if (targetIds.isEmpty()) return Result.success()

        // Mark batch items as QUEUED so the UI reflects pending downloads cleanly
        for (id in targetIds) {
            val existing = episodeDao.getById(id) ?: continue
            if (existing.downloadStatus == DownloadStatus.NOT_DOWNLOADED ||
                existing.downloadStatus == DownloadStatus.FAILED
            ) {
                episodeDao.updateDownloadState(
                    episodeId = id,
                    status = DownloadStatus.QUEUED,
                    localFilePath = null,
                    downloadedAt = null
                )
            }
        }

        // Promote to a dataSync foreground worker when actively downloading so OS does not throttle
        try {
            setForeground(
                createForegroundInfo(
                    appContext.getString(R.string.notification_downloads_in_progress),
                    0,
                    true
                )
            )
        } catch (_: Exception) {
            // Gracefully continue in background if foreground promotion is restricted
        }

        var anyFailed = false
        val remainingIds = targetIds.toMutableSet()
        try {
            for (episodeId in targetIds) {
                val ok = episodeDownloader.downloadEpisode(episodeId) { title, progress ->
                    val pct = (progress * 100f).toInt().coerceIn(0, 100)
                    try {
                        setForeground(createForegroundInfo(title, pct, false))
                    } catch (_: Exception) {
                    }
                }
                remainingIds.remove(episodeId)
                if (!ok) anyFailed = true
            }
        } finally {
            // If WorkManager cancels/stops this worker mid-batch, never leave unprocessed items stuck in QUEUED
            if (remainingIds.isNotEmpty()) {
                withContext(NonCancellable) {
                    episodeDao.resetStaleDownloadStates(remainingIds.toList())
                }
            }
        }

        return if (anyFailed && runAttemptCount < 2) Result.retry() else Result.success()
    }

    private fun createForegroundInfo(
        title: String,
        progressPct: Int,
        indeterminate: Boolean
    ): ForegroundInfo {
        ensureNotificationChannel()

        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_podde)
            .setContentTitle(appContext.getString(R.string.notification_downloads_title))
            .setContentText(title)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setProgress(100, progressPct, indeterminate)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureNotificationChannel() {
        val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                appContext.getString(R.string.notification_downloads_channel),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = appContext.getString(R.string.notification_downloads_channel_desc)
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    companion object {
        const val KEY_EPISODE_ID = "episode_id"
        private const val CHANNEL_ID = "podde_downloads"
        private const val NOTIFICATION_ID = 4021
    }
}
