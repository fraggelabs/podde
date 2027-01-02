package com.fraggelabs.podde.ui.podcasts

import android.content.Context
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fraggelabs.podde.R
import com.fraggelabs.podde.core.database.model.PodcastWithStats
import com.fraggelabs.podde.data.network.PodcastSearchResult
import com.fraggelabs.podde.data.repository.PodcastRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface UiText {
    data class Dynamic(val value: String) : UiText
    data class Res(@StringRes val resId: Int, val args: List<Any> = emptyList()) : UiText

    fun resolve(context: Context): String = when (this) {
        is Dynamic -> value
        is Res -> if (args.isEmpty()) context.getString(resId) else context.getString(resId, *args.toTypedArray())
    }
}

data class PodcastsUiState(
    val podcasts: List<PodcastWithStats> = emptyList(),
    val isRefreshing: Boolean = false,
    val message: UiText? = null
)

data class AddPodcastUiState(
    val query: String = "",
    val isSearching: Boolean = false,
    val searchResults: List<PodcastSearchResult> = emptyList(),
    val subscribedFeedUrls: Set<String> = emptySet(),
    val subscribingFeedUrls: Set<String> = emptySet(),
    val error: UiText? = null
) {
    val isDirectUrl: Boolean
        get() {
            val trimmed = query.trim()
            return trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true)
        }
}

@OptIn(FlowPreview::class)
@HiltViewModel
class PodcastsViewModel @Inject constructor(
    private val podcastRepository: PodcastRepository
) : ViewModel() {

    private val isRefreshing = MutableStateFlow(false)
    private val message = MutableStateFlow<UiText?>(null)

    val uiState: StateFlow<PodcastsUiState> = combine(
        podcastRepository.observePodcastsWithStats(),
        isRefreshing,
        message
    ) { podcasts, refreshing, msg ->
        PodcastsUiState(
            podcasts = podcasts,
            isRefreshing = refreshing,
            message = msg
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = PodcastsUiState()
    )

    private val searchQuery = MutableStateFlow("")
    private val _addState = MutableStateFlow(AddPodcastUiState())
    val addState: StateFlow<AddPodcastUiState> = combine(
        _addState,
        podcastRepository.observeSubscribedFeedUrls()
    ) { state, subscribedUrls ->
        state.copy(subscribedFeedUrls = subscribedUrls)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AddPodcastUiState()
    )

    init {
        viewModelScope.launch {
            searchQuery
                .debounce(350)
                .distinctUntilChanged()
                .collect { query ->
                    val trimmed = query.trim()
                    if (trimmed.isEmpty() ||
                        trimmed.startsWith("http://", true) ||
                        trimmed.startsWith("https://", true)
                    ) {
                        _addState.update { it.copy(isSearching = false, searchResults = emptyList(), error = null) }
                        return@collect
                    }
                    performSearch(trimmed)
                }
        }
    }

    fun onQueryChanged(value: String) {
        _addState.update { it.copy(query = value, error = null) }
        searchQuery.value = value
    }

    fun clearSearch() {
        searchQuery.value = ""
        _addState.update {
            it.copy(query = "", isSearching = false, searchResults = emptyList(), error = null)
        }
    }

    private suspend fun performSearch(query: String) {
        _addState.update { it.copy(isSearching = true, error = null) }
        runCatching { podcastRepository.searchPodcasts(query) }
            .onSuccess { results ->
                _addState.update { it.copy(isSearching = false, searchResults = results) }
            }
            .onFailure {
                _addState.update {
                    it.copy(
                        isSearching = false,
                        error = UiText.Res(R.string.error_search_failed)
                    )
                }
            }
    }

    fun subscribeToFeed(
        feedUrl: String,
        fallbackArtworkUrl: String = "",
        onSubscribed: () -> Unit = {}
    ) {
        val url = feedUrl.trim()
        if (url.isEmpty() || url in _addState.value.subscribingFeedUrls) return

        viewModelScope.launch {
            _addState.update {
                it.copy(subscribingFeedUrls = it.subscribingFeedUrls + url, error = null)
            }
            runCatching {
                podcastRepository.subscribeByFeedUrl(
                    feedUrl = url,
                    fallbackArtworkUrl = fallbackArtworkUrl,
                    addLatestToQueue = true
                )
            }
                .onSuccess { result ->
                    message.value = if (result.alreadySubscribed) {
                        UiText.Res(R.string.feedback_already_subscribed, listOf(result.title))
                    } else {
                        UiText.Res(R.string.feedback_subscribed, listOf(result.title))
                    }
                    onSubscribed()
                }
                .onFailure {
                    _addState.update {
                        it.copy(error = UiText.Res(R.string.error_subscribe_failed))
                    }
                }
            _addState.update { it.copy(subscribingFeedUrls = it.subscribingFeedUrls - url) }
        }
    }

    fun refreshAll() {
        if (isRefreshing.value) return
        viewModelScope.launch {
            isRefreshing.value = true
            runCatching { podcastRepository.refreshAllPodcasts() }
                .onSuccess { newIds ->
                    if (newIds.size == 1) {
                        message.value = UiText.Res(R.string.feedback_new_episode_one)
                    } else if (newIds.size > 1) {
                        message.value = UiText.Res(R.string.feedback_new_episodes_many, listOf(newIds.size))
                    }
                }
                .onFailure {
                    message.value = UiText.Res(R.string.feedback_refresh_failed)
                }
            isRefreshing.value = false
        }
    }

    fun consumeMessage() {
        message.value = null
    }
}
