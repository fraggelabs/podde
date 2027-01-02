package com.fraggelabs.podde.ui.listen

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fraggelabs.podde.R
import com.fraggelabs.podde.core.database.model.EpisodeWithPodcast
import com.fraggelabs.podde.core.database.model.QueueEpisodeItem
import com.fraggelabs.podde.data.datastore.UserPreferencesDataStore
import com.fraggelabs.podde.data.repository.EpisodeRepository
import com.fraggelabs.podde.data.repository.PodcastRepository
import com.fraggelabs.podde.data.repository.QueueRepository
import com.fraggelabs.podde.data.storage.DownloadProgressStore
import com.fraggelabs.podde.playback.PlaybackQueueSync
import com.fraggelabs.podde.ui.podcasts.UiText
import com.fraggelabs.podde.worker.WorkScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface ListenUndoAction {
    data class UndoQueueRemoval(
        val episodeId: Long,
        val previousOrderedIds: List<Long>
    ) : ListenUndoAction

    data class UndoMarkPlayed(val episodeId: Long) : ListenUndoAction
}

data class ListenFeedback(
    val message: UiText,
    val undoAction: ListenUndoAction? = null
)

data class ListenUiState(
    val continueListening: List<EpisodeWithPodcast> = emptyList(),
    val queueItems: List<QueueEpisodeItem> = emptyList(),
    val totalRemainingMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val isRefreshing: Boolean = false,
    val feedback: ListenFeedback? = null
)

@HiltViewModel
class ListenViewModel @Inject constructor(
    private val queueRepository: QueueRepository,
    private val episodeRepository: EpisodeRepository,
    private val podcastRepository: PodcastRepository,
    private val workScheduler: WorkScheduler,
    downloadProgressStore: DownloadProgressStore,
    preferencesDataStore: UserPreferencesDataStore
) : ViewModel() {

    private val isRefreshing = MutableStateFlow(false)
    private val feedback = MutableStateFlow<ListenFeedback?>(null)
    private var pendingDeletionJob: Job? = null
    private var pendingDeletionEpisodeId: Long? = null

    val downloadProgress: StateFlow<Map<Long, Float>> = downloadProgressStore.progressByEpisodeId

    val uiState: StateFlow<ListenUiState> = combine(
        queueRepository.observeQueue(),
        episodeRepository.observeInProgress(),
        preferencesDataStore.settings,
        isRefreshing,
        feedback
    ) { queueItems, inProgress, settings, refreshing, fb ->
        val visibleQueue = filterQueueExcludingInProgress(queueItems, inProgress)
        ListenUiState(
            continueListening = inProgress,
            queueItems = visibleQueue,
            totalRemainingMs = PlaybackQueueSync.calculateSpeedAdjustedRemainingMs(
                items = visibleQueue,
                playbackSpeed = settings.playbackSpeed
            ),
            playbackSpeed = settings.playbackSpeed,
            isRefreshing = refreshing,
            feedback = fb
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ListenUiState()
    )

    fun refreshAll() {
        if (isRefreshing.value) return
        viewModelScope.launch {
            isRefreshing.value = true
            try {
                val newIds = podcastRepository.refreshAllPodcasts()
                if (newIds.size == 1) {
                    feedback.value = ListenFeedback(UiText.Res(R.string.feedback_new_episode_one))
                } else if (newIds.size > 1) {
                    feedback.value = ListenFeedback(
                        UiText.Res(R.string.feedback_new_episodes_many, listOf(newIds.size))
                    )
                }
            } catch (_: Exception) {
                feedback.value = ListenFeedback(UiText.Res(R.string.feedback_refresh_failed))
            }
            isRefreshing.value = false
        }
    }

    fun reorderQueue(orderedVisibleEpisodeIds: List<Long>) {
        viewModelScope.launch {
            val fullCurrentIds = queueRepository.observeQueue().first().map { it.episode.id }
            val visibleSet = orderedVisibleEpisodeIds.toSet()
            // Preserve any in-progress queued episodes (currently lifted into "Continue listening")
            val hiddenInProgressQueuedIds = fullCurrentIds.filterNot { it in visibleSet }
            queueRepository.reorderQueue(hiddenInProgressQueuedIds + orderedVisibleEpisodeIds)
        }
    }

    fun removeFromQueue(item: QueueEpisodeItem, activeEpisodeId: Long?) {
        val previousPendingId = pendingDeletionEpisodeId
        pendingDeletionJob?.cancel()
        pendingDeletionJob = null
        pendingDeletionEpisodeId = null

        viewModelScope.launch {
            val snapshotIds = queueRepository.observeQueue().first().map { it.episode.id }
            if (previousPendingId != null && previousPendingId != activeEpisodeId) {
                workScheduler.deleteDownload(previousPendingId)
            }
            queueRepository.removeFromQueue(item.episode.id)
            feedback.value = ListenFeedback(
                message = UiText.Res(R.string.queue_removed_snackbar),
                undoAction = ListenUndoAction.UndoQueueRemoval(
                    episodeId = item.episode.id,
                    previousOrderedIds = snapshotIds
                )
            )
            // Fallback timer in viewModelScope guarantees local file cleanup even if the user
            // switches tabs before the snackbar finishes dismissing.
            pendingDeletionEpisodeId = item.episode.id
            pendingDeletionJob = viewModelScope.launch {
                delay(UNDO_CLEANUP_FALLBACK_MS)
                finalizeQueueRemoval(item.episode.id, activeEpisodeId)
            }
        }
    }

    fun finalizeQueueRemoval(episodeId: Long, activeEpisodeId: Long?) {
        if (pendingDeletionEpisodeId != episodeId) return
        pendingDeletionJob?.cancel()
        pendingDeletionJob = null
        pendingDeletionEpisodeId = null
        viewModelScope.launch {
            if (episodeId != activeEpisodeId) {
                workScheduler.deleteDownload(episodeId)
            }
        }
    }

    fun performUndo(action: ListenUndoAction) {
        viewModelScope.launch {
            when (action) {
                is ListenUndoAction.UndoQueueRemoval -> {
                    if (pendingDeletionEpisodeId == action.episodeId) {
                        pendingDeletionJob?.cancel()
                        pendingDeletionJob = null
                        pendingDeletionEpisodeId = null
                    }
                    queueRepository.reorderQueue(action.previousOrderedIds)
                }
                is ListenUndoAction.UndoMarkPlayed -> {
                    episodeRepository.markCompleted(action.episodeId, false)
                }
            }
        }
    }

    fun addPlayNext(episodeId: Long) {
        viewModelScope.launch {
            queueRepository.addPlayNext(episodeId)
            feedback.value = ListenFeedback(UiText.Res(R.string.feedback_added_play_next))
        }
    }

    fun markCompleted(episodeId: Long) {
        viewModelScope.launch {
            episodeRepository.markCompleted(episodeId, true)
            queueRepository.removeFromQueue(episodeId)
            feedback.value = ListenFeedback(
                message = UiText.Res(R.string.feedback_marked_played),
                undoAction = ListenUndoAction.UndoMarkPlayed(episodeId)
            )
        }
    }

    fun downloadEpisode(episodeId: Long) {
        viewModelScope.launch {
            workScheduler.enqueueManualDownload(episodeId)
        }
    }

    fun deleteDownload(episodeId: Long) {
        viewModelScope.launch {
            workScheduler.deleteDownload(episodeId)
        }
    }

    fun clearQueue(activeEpisodeId: Long?) {
        val idsToDelete = uiState.value.queueItems
            .map { it.episode.id }
            .filter { it != activeEpisodeId }
        viewModelScope.launch {
            queueRepository.clearQueue()
            idsToDelete.forEach { id -> workScheduler.deleteDownload(id) }
        }
    }

    fun consumeFeedback() {
        feedback.value = null
    }

    companion object {
        private const val UNDO_CLEANUP_FALLBACK_MS = 4_500L

        /**
         * All in-progress episodes are lifted into the top "Continue listening" section
         * (Spotify style), so exclude them from the Up Next list below to avoid duplicates.
         */
        internal fun filterQueueExcludingInProgress(
            queueItems: List<QueueEpisodeItem>,
            inProgress: List<EpisodeWithPodcast>
        ): List<QueueEpisodeItem> {
            val inProgressIds = inProgress.mapTo(HashSet(inProgress.size)) { it.episode.id }
            return queueItems.filterNot { it.episode.id in inProgressIds }
        }
    }
}
