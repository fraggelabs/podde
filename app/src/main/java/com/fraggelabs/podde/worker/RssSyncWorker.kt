package com.fraggelabs.podde.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.fraggelabs.podde.data.datastore.UserPreferencesDataStore
import com.fraggelabs.podde.data.repository.PodcastRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first

@HiltWorker
class RssSyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val podcastRepository: PodcastRepository,
    private val preferencesDataStore: UserPreferencesDataStore,
    private val workScheduler: WorkScheduler
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            podcastRepository.refreshAllPodcasts()
            val settings = preferencesDataStore.settings.first()
            if (settings.autoDownloadEnabled) {
                workScheduler.enqueueAutoDownloadChain(wifiOnly = settings.autoDownloadWifiOnly)
            } else {
                workScheduler.enqueueStorageCleanup()
            }
            if (settings.syncEnabled) {
                workScheduler.enqueueSyncIfEnabled(delaySeconds = 0L)
            }
            Result.success()
        } catch (_: Exception) {
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }
}
