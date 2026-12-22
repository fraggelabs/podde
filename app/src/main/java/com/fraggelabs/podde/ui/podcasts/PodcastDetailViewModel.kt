package com.fraggelabs.podde.ui.podcasts

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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

enum class PodcastEpisodeFilter(val label: String) {
    ALL("All"),
    UNPLAYED("Unplayed"),
    DOWNLOADED("Downloaded")
}

data class PodcastDetailUiState(
    val podcast: PodcastEntity? = null,
    val allEpisodeCount: Int = 0,
    val unplayedCount: Int = 0,
    val downloadedCount: Int = 0,
    val selectedFilter: PodcastEpisodeFilter = PodcastEpisodeFilter.ALL,
    val episodes: List<EpisodeWithPodcast> = emptyList(),
    val isRefreshing: Boolean = false,
    val message: String? = null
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
    private val message = MutableStateFlow<String?>(null)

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
                if (newIds.isNotEmpty()) {
                    message.value = "${newIds.size} new episode${if (newIds.size == 1) "" else "s"}"
                }
            } catch (_: Exception) {
                message.value = "Refresh failed"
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
            workScheduler.enqueueManualDownload(episodeId)
            message.value = "Downloading episode"
        }
    }

    fun deleteDownload(episodeId: Long) {
        viewModelScope.launch {
            workScheduler.deleteDownload(episodeId)
            message.value = "Download removed"
        }
    }

    fun addPlayNext(episodeId: Long) {
        viewModelScope.launch {
            queueRepository.addPlayNext(episodeId)
            message.value = "Added to Play Next"
        }
    }

    fun addPlayLast(episodeId: Long) {
        viewModelScope.launch {
            queueRepository.addPlayLast(episodeId)
            message.value = "Added to Play Last"
        }
    }

    fun markCompleted(episodeId: Long, completed: Boolean) {
        viewModelScope.launch {
            episodeRepository.markCompleted(episodeId, completed)
            message.value = if (completed) "Marked as played" else "Marked as unplayed"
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
