package com.fraggelabs.podde.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.fraggelabs.podde.data.sync.PoddeSyncManager
import com.fraggelabs.podde.data.sync.SyncOutcome
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val syncManager: PoddeSyncManager
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return when (syncManager.syncNow()) {
            SyncOutcome.Disabled,
            is SyncOutcome.Success -> Result.success()
            is SyncOutcome.AuthError -> Result.failure()
            is SyncOutcome.NetworkError -> if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}
