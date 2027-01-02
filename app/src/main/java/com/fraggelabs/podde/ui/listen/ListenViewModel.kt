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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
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

    val downloadProgress: StateFlow<Map<Long, Float>> = downloadProgressStore.progressByEpisodeId

    val uiState: StateFlow<ListenUiState> = combine(
        queueRepository.observeQueue(),
        episodeRepository.observeInProgress(),
        preferencesDataStore.settings,
        isRefreshing,
        feedback
    ) { queueItems, inProgress, settings, refreshing, fb ->
        val continueItems = filterContinueListening(inProgress, queueItems)
        ListenUiState(
            continueListening = continueItems,
            queueItems = queueItems,
            totalRemainingMs = PlaybackQueueSync.calculateSpeedAdjustedRemainingMs(
                items = queueItems,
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

    fun reorderQueue(orderedEpisodeIds: List<Long>) {
        viewModelScope.launch {
            queueRepository.reorderQueue(orderedEpisodeIds)
        }
    }

    fun removeFromQueue(item: QueueEpisodeItem, activeEpisodeId: Long?) {
        val previousUndo = feedback.value?.undoAction as? ListenUndoAction.UndoQueueRemoval
        val snapshotIds = uiState.value.queueItems.map { it.episode.id }
        viewModelScope.launch {
            if (previousUndo != null && previousUndo.episodeId != activeEpisodeId) {
                workScheduler.deleteDownload(previousUndo.episodeId)
            }
            queueRepository.removeFromQueue(item.episode.id)
            feedback.value = ListenFeedback(
                message = UiText.Res(R.string.queue_removed_snackbar),
                undoAction = ListenUndoAction.UndoQueueRemoval(
                    episodeId = item.episode.id,
                    previousOrderedIds = snapshotIds
                )
            )
        }
    }

    fun finalizeQueueRemoval(episodeId: Long, activeEpisodeId: Long?) {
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
        /**
         * Returns in-progress episodes that are NOT already in the Up Next queue
         * so nothing is ever duplicated on the unified Listen screen.
         */
        internal fun filterContinueListening(
            inProgress: List<EpisodeWithPodcast>,
            queueItems: List<QueueEpisodeItem>
        ): List<EpisodeWithPodcast> {
            val queuedIds = queueItems.mapTo(HashSet(queueItems.size)) { it.episode.id }
            return inProgress.filterNot { it.episode.id in queuedIds }
        }
    }
}
