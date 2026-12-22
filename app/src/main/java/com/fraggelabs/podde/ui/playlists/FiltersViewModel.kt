package com.fraggelabs.podde.ui.playlists

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fraggelabs.podde.core.database.model.EpisodeWithPodcast
import com.fraggelabs.podde.data.datastore.UserPreferencesDataStore
import com.fraggelabs.podde.data.repository.EpisodeRepository
import com.fraggelabs.podde.data.repository.PodcastRepository
import com.fraggelabs.podde.data.repository.QueueRepository
import com.fraggelabs.podde.data.storage.DownloadProgressStore
import com.fraggelabs.podde.worker.WorkScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class SmartPlaylistTab(val label: String) {
    NEW_RELEASES("New Releases"),
    IN_PROGRESS("In Progress")
}

sealed interface FiltersUndoAction {
    data class UndoMarkPlayed(val episodeId: Long) : FiltersUndoAction
    data class UndoArchive(val episodeId: Long) : FiltersUndoAction
}

data class FiltersFeedback(
    val message: String,
    val undoAction: FiltersUndoAction? = null
)

data class FiltersUiState(
    val selectedTab: SmartPlaylistTab = SmartPlaylistTab.NEW_RELEASES,
    val newReleases: List<EpisodeWithPodcast> = emptyList(),
    val inProgress: List<EpisodeWithPodcast> = emptyList(),
    val isRefreshing: Boolean = false,
    val feedback: FiltersFeedback? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class FiltersViewModel @Inject constructor(
    private val episodeRepository: EpisodeRepository,
    private val podcastRepository: PodcastRepository,
    private val queueRepository: QueueRepository,
    private val workScheduler: WorkScheduler,
    downloadProgressStore: DownloadProgressStore,
    preferencesDataStore: UserPreferencesDataStore
) : ViewModel() {

    val downloadProgress: StateFlow<Map<Long, Float>> = downloadProgressStore.progressByEpisodeId

    private val selectedTab = MutableStateFlow(SmartPlaylistTab.NEW_RELEASES)
    private val isRefreshing = MutableStateFlow(false)
    private val feedback = MutableStateFlow<FiltersFeedback?>(null)

    private val newReleasesFlow = preferencesDataStore.settings
        .map { it.newReleasesWindowDays }
        .distinctUntilChanged()
        .flatMapLatest { days -> episodeRepository.observeNewReleases(days) }

    val uiState: StateFlow<FiltersUiState> = combine(
        selectedTab,
        newReleasesFlow,
        episodeRepository.observeInProgress(),
        isRefreshing,
        feedback
    ) { tab, newReleases, inProgress, refreshing, fb ->
        FiltersUiState(
            selectedTab = tab,
            newReleases = newReleases,
            inProgress = inProgress,
            isRefreshing = refreshing,
            feedback = fb
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = FiltersUiState()
    )

    fun selectTab(tab: SmartPlaylistTab) {
        selectedTab.value = tab
    }

    fun refreshAll() {
        if (isRefreshing.value) return
        viewModelScope.launch {
            isRefreshing.value = true
            try {
                val newIds = podcastRepository.refreshAllPodcasts()
                if (newIds.isNotEmpty()) {
                    feedback.value = FiltersFeedback(
                        "${newIds.size} new episode${if (newIds.size == 1) "" else "s"}"
                    )
                }
            } catch (_: Exception) {
                feedback.value = FiltersFeedback("Refresh failed")
            }
            isRefreshing.value = false
        }
    }

    fun addPlayNext(episodeId: Long) {
        viewModelScope.launch {
            queueRepository.addPlayNext(episodeId)
            feedback.value = FiltersFeedback("Added to Play Next")
        }
    }

    fun addPlayLast(episodeId: Long) {
        viewModelScope.launch {
            queueRepository.addPlayLast(episodeId)
            feedback.value = FiltersFeedback("Added to Play Last")
        }
    }

    fun markCompleted(episodeId: Long) {
        viewModelScope.launch {
            episodeRepository.markCompleted(episodeId, true)
            queueRepository.removeFromQueue(episodeId)
            feedback.value = FiltersFeedback(
                message = "Marked as played",
                undoAction = FiltersUndoAction.UndoMarkPlayed(episodeId)
            )
        }
    }

    fun archiveEpisode(episodeId: Long) {
        viewModelScope.launch {
            episodeRepository.setArchived(episodeId, true)
            feedback.value = FiltersFeedback(
                message = "Archived",
                undoAction = FiltersUndoAction.UndoArchive(episodeId)
            )
        }
    }

    fun downloadEpisode(episodeId: Long) {
        viewModelScope.launch {
            workScheduler.enqueueManualDownload(episodeId)
            feedback.value = FiltersFeedback("Downloading episode")
        }
    }

    fun deleteDownload(episodeId: Long) {
        viewModelScope.launch {
            workScheduler.deleteDownload(episodeId)
            feedback.value = FiltersFeedback("Download removed")
        }
    }

    fun performUndo(action: FiltersUndoAction) {
        viewModelScope.launch {
            when (action) {
                is FiltersUndoAction.UndoMarkPlayed -> {
                    episodeRepository.markCompleted(action.episodeId, false)
                }
                is FiltersUndoAction.UndoArchive -> {
                    episodeRepository.setArchived(action.episodeId, false)
                }
            }
        }
    }

    fun consumeFeedback() {
        feedback.value = null
    }
}
