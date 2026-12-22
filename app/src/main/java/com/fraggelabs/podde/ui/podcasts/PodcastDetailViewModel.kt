package com.fraggelabs.podde.ui.podcasts

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fraggelabs.podde.R
import com.fraggelabs.podde.core.database.entity.DownloadStatus
import com.fraggelabs.podde.core.database.entity.PodcastEntity
import com.fraggelabs.podde.core.database.model.EpisodeWithPodcast
import com.fraggelabs.podde.data.repository.EpisodeRepository
import com.fraggelabs.podde.data.repository.PodcastRepository
import com.fraggelabs.podde.data.repository.QueueRepository
import com.fraggelabs.podde.data.storage.DownloadProgressStore
import com.fraggelabs.podde.worker.WorkScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class PodcastEpisodeFilter(@StringRes val labelRes: Int) {
    ALL(R.string.filter_all),
    UNPLAYED(R.string.filter_unplayed),
    DOWNLOADED(R.string.filter_downloaded)
}

data class PodcastDetailUiState(
    val podcast: PodcastEntity? = null,
    val allEpisodeCount: Int = 0,
    val unplayedCount: Int = 0,
    val downloadedCount: Int = 0,
    val selectedFilter: PodcastEpisodeFilter = PodcastEpisodeFilter.ALL,
    val episodes: List<EpisodeWithPodcast> = emptyList(),
    val isRefreshing: Boolean = false,
    val message: UiText? = null
)

@HiltViewModel
class PodcastDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val podcastRepository: PodcastRepository,
    private val episodeRepository: EpisodeRepository,
    private val queueRepository: QueueRepository,
    private val workScheduler: WorkScheduler,
    downloadProgressStore: DownloadProgressStore
) : ViewModel() {

    private val podcastId: Long = checkNotNull(savedStateHandle["podcastId"])
    private val selectedFilter = MutableStateFlow(PodcastEpisodeFilter.ALL)
    private val isRefreshing = MutableStateFlow(false)
    private val message = MutableStateFlow<UiText?>(null)

    val downloadProgress: StateFlow<Map<Long, Float>> = downloadProgressStore.progressByEpisodeId

    val uiState: StateFlow<PodcastDetailUiState> = combine(
        podcastRepository.observePodcast(podcastId),
        episodeRepository.observeEpisodesForPodcast(podcastId),
        selectedFilter,
        isRefreshing,
        message
    ) { podcast, allEpisodes, filter, refreshing, msg ->
        val unplayed = allEpisodes.filter { !it.episode.isCompleted && !it.episode.isArchived }
        val downloaded = allEpisodes.filter { it.episode.downloadStatus == DownloadStatus.DOWNLOADED }
        val filtered = when (filter) {
            PodcastEpisodeFilter.ALL -> allEpisodes
            PodcastEpisodeFilter.UNPLAYED -> unplayed
            PodcastEpisodeFilter.DOWNLOADED -> downloaded
        }
        PodcastDetailUiState(
            podcast = podcast,
            allEpisodeCount = allEpisodes.size,
            unplayedCount = unplayed.size,
            downloadedCount = downloaded.size,
            selectedFilter = filter,
            episodes = filtered,
            isRefreshing = refreshing,
            message = msg
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = PodcastDetailUiState()
    )

    fun selectFilter(filter: PodcastEpisodeFilter) {
        selectedFilter.value = filter
    }

    fun refresh() {
        if (isRefreshing.value) return
        viewModelScope.launch {
            isRefreshing.value = true
            try {
                val newIds = podcastRepository.refreshPodcast(podcastId)
                if (newIds.size == 1) {
                    message.value = UiText.Res(R.string.feedback_new_episode_one)
                } else if (newIds.size > 1) {
                    message.value = UiText.Res(R.string.feedback_new_episodes_many, listOf(newIds.size))
                }
            } catch (_: Exception) {
                message.value = UiText.Res(R.string.feedback_refresh_failed)
            }
            isRefreshing.value = false
        }
    }

    fun setAutoDownload(enabled: Boolean) {
        viewModelScope.launch {
            podcastRepository.setAutoDownloadEnabled(podcastId, enabled)
        }
    }

    fun downloadEpisode(episodeId: Long) {
        viewModelScope.launch {
            queueRepository.ensureQueued(episodeId)
            workScheduler.enqueueManualDownload(episodeId)
            message.value = UiText.Res(R.string.feedback_downloading)
        }
    }

    fun deleteDownload(episodeId: Long) {
        viewModelScope.launch {
            workScheduler.deleteDownload(episodeId)
            message.value = UiText.Res(R.string.feedback_download_removed)
        }
    }

    fun addPlayNext(episodeId: Long) {
        viewModelScope.launch {
            queueRepository.addPlayNext(episodeId)
            message.value = UiText.Res(R.string.feedback_added_play_next)
        }
    }

    fun addPlayLast(episodeId: Long) {
        viewModelScope.launch {
            queueRepository.addPlayLast(episodeId)
            message.value = UiText.Res(R.string.feedback_added_play_last)
        }
    }

    fun markCompleted(episodeId: Long, completed: Boolean) {
        viewModelScope.launch {
            episodeRepository.markCompleted(episodeId, completed)
            message.value = UiText.Res(
                if (completed) R.string.feedback_marked_played else R.string.feedback_marked_unplayed
            )
        }
    }

    fun markAllPlayed() {
        viewModelScope.launch {
            val count = episodeRepository.markAllCompletedForPodcast(podcastId)
            message.value = if (count > 0) {
                UiText.Res(R.string.feedback_marked_count_played, listOf(count))
            } else {
                UiText.Res(R.string.feedback_all_already_played)
            }
        }
    }

    fun markAllUnplayed() {
        viewModelScope.launch {
            val count = episodeRepository.markAllUnplayedForPodcast(podcastId)
            if (count > 0) {
                message.value = UiText.Res(R.string.feedback_marked_count_unplayed, listOf(count))
            }
        }
    }

    fun markOlderPlayed(upToPublishedAt: Long) {
        viewModelScope.launch {
            val count = episodeRepository.markOlderCompletedForPodcast(podcastId, upToPublishedAt)
            message.value = if (count > 0) {
                UiText.Res(R.string.feedback_marked_count_played, listOf(count))
            } else {
                UiText.Res(R.string.feedback_all_already_played)
            }
        }
    }

    fun consumeMessage() {
        message.value = null
    }

    fun unsubscribe(onDone: () -> Unit) {
        viewModelScope.launch {
            podcastRepository.unsubscribe(podcastId)
            onDone()
        }
    }
}
