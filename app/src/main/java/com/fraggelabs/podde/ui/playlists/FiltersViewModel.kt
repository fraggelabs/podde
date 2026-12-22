package com.fraggelabs.podde.ui.playlists

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fraggelabs.podde.R
import com.fraggelabs.podde.core.database.model.EpisodeWithPodcast
import com.fraggelabs.podde.data.datastore.UserPreferencesDataStore
import com.fraggelabs.podde.data.repository.EpisodeRepository
import com.fraggelabs.podde.data.repository.PodcastRepository
import com.fraggelabs.podde.data.repository.QueueRepository
import com.fraggelabs.podde.data.storage.DownloadProgressStore
import com.fraggelabs.podde.ui.podcasts.UiText
import com.fraggelabs.podde.worker.WorkScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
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
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

enum class SmartPlaylistTab(@StringRes val labelRes: Int) {
    NEW_RELEASES(R.string.tab_new_releases),
    IN_PROGRESS(R.string.tab_in_progress),
    DOWNLOADED(R.string.tab_downloaded)
}

sealed interface FiltersUndoAction {
    data class UndoMarkPlayed(val episodeId: Long) : FiltersUndoAction
    data class UndoArchive(val episodeId: Long) : FiltersUndoAction
}

data class FiltersFeedback(
    val message: UiText,
    val undoAction: FiltersUndoAction? = null
)

data class FiltersUiState(
    val selectedTab: SmartPlaylistTab = SmartPlaylistTab.NEW_RELEASES,
    val newReleases: List<EpisodeWithPodcast> = emptyList(),
    val inProgress: List<EpisodeWithPodcast> = emptyList(),
    val downloaded: List<EpisodeWithPodcast> = emptyList(),
    val downloadedTotalBytes: Long = 0L,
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

    private data class EpisodeBuckets(
        val newReleases: List<EpisodeWithPodcast>,
        val inProgress: List<EpisodeWithPodcast>,
        val downloaded: List<EpisodeWithPodcast>,
        val downloadedBytes: Long
    )

    private val episodeBucketsFlow = combine(
        newReleasesFlow,
        episodeRepository.observeInProgress(),
        episodeRepository.observeDownloaded()
    ) { newReleases, inProgress, downloaded ->
        val totalBytes = withContext(Dispatchers.IO) {
            downloaded.sumOf { item ->
                val path = item.episode.localFilePath
                if (!path.isNullOrBlank()) {
                    File(path).takeIf { it.exists() }?.length() ?: item.episode.audioSizeBytes.coerceAtLeast(0L)
                } else {
                    0L
                }
            }
        }
        EpisodeBuckets(
            newReleases = newReleases,
            inProgress = inProgress,
            downloaded = downloaded,
            downloadedBytes = totalBytes
        )
    }

    val uiState: StateFlow<FiltersUiState> = combine(
        selectedTab,
        episodeBucketsFlow,
        isRefreshing,
        feedback
    ) { tab, buckets, refreshing, fb ->
        FiltersUiState(
            selectedTab = tab,
            newReleases = buckets.newReleases,
            inProgress = buckets.inProgress,
            downloaded = buckets.downloaded,
            downloadedTotalBytes = buckets.downloadedBytes,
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
                if (newIds.size == 1) {
                    feedback.value = FiltersFeedback(UiText.Res(R.string.feedback_new_episode_one))
                } else if (newIds.size > 1) {
                    feedback.value = FiltersFeedback(
                        UiText.Res(R.string.feedback_new_episodes_many, listOf(newIds.size))
                    )
                }
            } catch (_: Exception) {
                feedback.value = FiltersFeedback(UiText.Res(R.string.feedback_refresh_failed))
            }
            isRefreshing.value = false
        }
    }

    fun addPlayNext(episodeId: Long) {
        viewModelScope.launch {
            queueRepository.addPlayNext(episodeId)
            feedback.value = FiltersFeedback(UiText.Res(R.string.feedback_added_play_next))
        }
    }

    fun addPlayLast(episodeId: Long) {
        viewModelScope.launch {
            queueRepository.addPlayLast(episodeId)
            feedback.value = FiltersFeedback(UiText.Res(R.string.feedback_added_play_last))
        }
    }

    fun markCompleted(episodeId: Long) {
        viewModelScope.launch {
            episodeRepository.markCompleted(episodeId, true)
            queueRepository.removeFromQueue(episodeId)
            feedback.value = FiltersFeedback(
                message = UiText.Res(R.string.feedback_marked_played),
                undoAction = FiltersUndoAction.UndoMarkPlayed(episodeId)
            )
        }
    }

    fun archiveEpisode(episodeId: Long) {
        viewModelScope.launch {
            episodeRepository.setArchived(episodeId, true)
            feedback.value = FiltersFeedback(
                message = UiText.Res(R.string.feedback_archived),
                undoAction = FiltersUndoAction.UndoArchive(episodeId)
            )
        }
    }

    fun downloadEpisode(episodeId: Long) {
        viewModelScope.launch {
            queueRepository.ensureQueued(episodeId)
            workScheduler.enqueueManualDownload(episodeId)
            feedback.value = FiltersFeedback(UiText.Res(R.string.feedback_downloading))
        }
    }

    fun deleteDownload(episodeId: Long) {
        viewModelScope.launch {
            workScheduler.deleteDownload(episodeId)
            feedback.value = FiltersFeedback(UiText.Res(R.string.feedback_download_removed))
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
