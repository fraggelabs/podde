package com.fraggelabs.podde.ui.podcasts

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.fraggelabs.podde.R
import com.fraggelabs.podde.core.common.TimeFormatters
import com.fraggelabs.podde.core.designsystem.components.ArtworkImage
import com.fraggelabs.podde.data.network.ParsedEpisode
import com.fraggelabs.podde.data.repository.PodcastRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class PodcastPreviewUiState(
    val feedUrl: String = "",
    val title: String = "",
    val author: String = "",
    val artworkUrl: String = "",
    val description: String = "",
    val episodes: List<ParsedEpisode> = emptyList(),
    val isLoading: Boolean = true,
    val isSubscribing: Boolean = false,
    val subscribedPodcastId: Long? = null,
    val hasError: Boolean = false
)

@HiltViewModel
class PodcastPreviewViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val podcastRepository: PodcastRepository
) : ViewModel() {

    private val feedUrl: String = checkNotNull(savedStateHandle["feedUrl"])
    private val initialTitle: String = savedStateHandle["title"] ?: ""
    private val initialAuthor: String = savedStateHandle["author"] ?: ""
    private val initialArtworkUrl: String = savedStateHandle["artworkUrl"] ?: ""

    private val _uiState = MutableStateFlow(
        PodcastPreviewUiState(
            feedUrl = feedUrl,
            title = initialTitle,
            author = initialAuthor,
            artworkUrl = initialArtworkUrl
        )
    )
    val uiState: StateFlow<PodcastPreviewUiState> = _uiState.asStateFlow()

    init {
        loadPreview()
    }

    fun loadPreview() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, hasError = false) }
            val existing = runCatching { podcastRepository.getPodcastByFeedUrl(feedUrl) }.getOrNull()
            if (existing != null) {
                _uiState.update { it.copy(subscribedPodcastId = existing.id) }
            }

            runCatching { podcastRepository.fetchFeedPreview(feedUrl) }
                .onSuccess { feed ->
                    _uiState.update { current ->
                        current.copy(
                            title = feed.title.ifBlank { current.title },
                            author = feed.author.ifBlank { current.author },
                            artworkUrl = feed.artworkUrl.ifBlank { current.artworkUrl },
                            description = feed.description,
                            episodes = feed.episodes.take(40),
                            isLoading = false,
                            hasError = false
                        )
                    }
                }
                .onFailure {
                    _uiState.update { it.copy(isLoading = false, hasError = true) }
                }
        }
    }

    fun subscribe(onSubscribed: (Long) -> Unit) {
        if (_uiState.value.isSubscribing) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSubscribing = true) }
            runCatching {
                podcastRepository.subscribeByFeedUrl(
                    feedUrl = feedUrl,
                    fallbackArtworkUrl = _uiState.value.artworkUrl,
                    addLatestToQueue = true
                )
            }.onSuccess { result ->
                _uiState.update {
                    it.copy(
                        isSubscribing = false,
                        subscribedPodcastId = result.podcastId
                    )
                }
                onSubscribed(result.podcastId)
            }.onFailure {
                _uiState.update { it.copy(isSubscribing = false, hasError = true) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PodcastPreviewScreen(
    onBack: () -> Unit,
    onOpenSubscribedPodcast: (Long) -> Unit,
    viewModel: PodcastPreviewViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = uiState.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            item(key = "preview_header") {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ArtworkImage(
                            url = uiState.artworkUrl,
                            contentDescription = uiState.title,
                            cornerRadius = 22.dp,
                            modifier = Modifier.size(104.dp)
                        )
                        Spacer(modifier = Modifier.width(16.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = uiState.title,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (uiState.author.isNotBlank()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = uiState.author,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    // Primary Subscribe / Open in Library CTA
                    val subscribedId = uiState.subscribedPodcastId
                    if (subscribedId != null) {
                        FilledTonalButton(
                            onClick = { onOpenSubscribedPodcast(subscribedId) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.Check, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.action_open_library))
                        }
                    } else {
                        Button(
                            onClick = { viewModel.subscribe(onOpenSubscribedPodcast) },
                            enabled = !uiState.isSubscribing,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (uiState.isSubscribing) {
                                LoadingIndicator(
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            } else {
                                Icon(Icons.Rounded.Add, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(R.string.action_subscribe))
                            }
                        }
                    }

                    val cleanDescription = remember(uiState.description) {
                        TimeFormatters.stripHtml(uiState.description)
                    }
                    if (cleanDescription.isNotBlank()) {
                        var expanded by remember { mutableStateOf(false) }
                        Text(
                            text = cleanDescription,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = if (expanded) Int.MAX_VALUE else 4,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (cleanDescription.length > 160) {
                            TextButton(
                                onClick = { expanded = !expanded },
                                contentPadding = PaddingValues(0.dp)
                            ) {
                                Text(
                                    stringResource(
                                        if (expanded) R.string.action_show_less else R.string.action_read_more
                                    )
                                )
                            }
                        }
                    }
                }
            }

            when {
                uiState.isLoading -> {
                    item(key = "preview_loading") {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 36.dp)
                        ) {
                            LoadingIndicator()
                            Text(
                                text = stringResource(R.string.preview_loading),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                uiState.hasError -> {
                    item(key = "preview_error") {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 28.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.error_preview_failed),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                            FilledTonalButton(onClick = viewModel::loadPreview) {
                                Text(stringResource(R.string.action_retry))
                            }
                        }
                    }
                }
                uiState.episodes.isNotEmpty() -> {
                    item(key = "episodes_header") {
                        Text(
                            text = stringResource(R.string.preview_episodes_header, uiState.episodes.size),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }

                    items(uiState.episodes, key = { it.guid }) { ep ->
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                                val dateLabel = remember(ep.publishedAt, context) {
                                    TimeFormatters.formatPublishedDate(context, ep.publishedAt)
                                }
                                val durationLabel = remember(ep.durationMs) {
                                    TimeFormatters.formatDurationHuman(ep.durationMs)
                                }
                                val meta = listOf(dateLabel, durationLabel)
                                    .filter { it.isNotBlank() }
                                    .joinToString(" · ")
                                if (meta.isNotBlank()) {
                                    Text(
                                        text = meta,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                }
                                Text(
                                    text = ep.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val snippet = remember(ep.descriptionHtml) {
                                    TimeFormatters.stripHtml(ep.descriptionHtml)
                                }
                                if (snippet.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = snippet,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
