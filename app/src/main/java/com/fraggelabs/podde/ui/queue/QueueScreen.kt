package com.fraggelabs.podde.ui.queue

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.fraggelabs.podde.R
import com.fraggelabs.podde.core.common.TimeFormatters
import com.fraggelabs.podde.core.database.model.QueueEpisodeItem
import com.fraggelabs.podde.core.designsystem.components.ArtworkImage
import com.fraggelabs.podde.core.designsystem.components.DownloadStatusButton
import com.fraggelabs.podde.data.datastore.UserPreferencesDataStore
import com.fraggelabs.podde.data.repository.QueueRepository
import com.fraggelabs.podde.data.storage.DownloadProgressStore
import com.fraggelabs.podde.playback.PlaybackQueueSync
import com.fraggelabs.podde.worker.WorkScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.abs

data class QueueRemovalUndo(
    val episodeId: Long,
    val title: String,
    val previousOrderedIds: List<Long>
)

data class QueueUiState(
    val items: List<QueueEpisodeItem> = emptyList(),
    val totalRemainingMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val pendingUndo: QueueRemovalUndo? = null
)

@HiltViewModel
class QueueViewModel @Inject constructor(
    private val queueRepository: QueueRepository,
    private val workScheduler: WorkScheduler,
    downloadProgressStore: DownloadProgressStore,
    preferencesDataStore: UserPreferencesDataStore
) : ViewModel() {

    private val pendingUndo = MutableStateFlow<QueueRemovalUndo?>(null)

    val downloadProgress: StateFlow<Map<Long, Float>> = downloadProgressStore.progressByEpisodeId

    val uiState: StateFlow<QueueUiState> = combine(
        queueRepository.observeQueue(),
        preferencesDataStore.settings,
        pendingUndo
    ) { items, settings, undo ->
        QueueUiState(
            items = items,
            totalRemainingMs = PlaybackQueueSync.calculateSpeedAdjustedRemainingMs(
                items = items,
                playbackSpeed = settings.playbackSpeed
            ),
            playbackSpeed = settings.playbackSpeed,
            pendingUndo = undo
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = QueueUiState()
    )

    fun reorderQueue(orderedEpisodeIds: List<Long>) {
        viewModelScope.launch {
            queueRepository.reorderQueue(orderedEpisodeIds)
        }
    }

    fun removeFromQueue(item: QueueEpisodeItem, activeEpisodeId: Long?) {
        val previousPending = pendingUndo.value
        val snapshotIds = uiState.value.items.map { it.episode.id }
        viewModelScope.launch {
            if (previousPending != null && previousPending.episodeId != activeEpisodeId) {
                workScheduler.deleteDownload(previousPending.episodeId)
            }
            queueRepository.removeFromQueue(item.episode.id)
            pendingUndo.value = QueueRemovalUndo(
                episodeId = item.episode.id,
                title = item.episode.title,
                previousOrderedIds = snapshotIds
            )
        }
    }

    fun finalizeRemoval(episodeId: Long, activeEpisodeId: Long?) {
        viewModelScope.launch {
            if (episodeId != activeEpisodeId) {
                workScheduler.deleteDownload(episodeId)
            }
        }
    }

    fun undoRemoval(undo: QueueRemovalUndo) {
        viewModelScope.launch {
            queueRepository.reorderQueue(undo.previousOrderedIds)
        }
    }

    fun consumeUndo() {
        pendingUndo.value = null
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
        val idsToDelete = uiState.value.items
            .map { it.episode.id }
            .filter { it != activeEpisodeId }
        viewModelScope.launch {
            queueRepository.clearQueue()
            idsToDelete.forEach { id -> workScheduler.deleteDownload(id) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun QueueScreen(
    activeEpisodeId: Long?,
    isPlaying: Boolean,
    onPlayEpisode: (Long) -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: QueueViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val downloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val snackbarHostState = remember { SnackbarHostState() }
    val haptics = LocalHapticFeedback.current
    val lazyListState = rememberLazyListState()
    val context = LocalContext.current

    var showClearDialog by remember { mutableStateOf(false) }

    val displayedItems = remember { mutableStateListOf<QueueEpisodeItem>() }
    var draggingEpisodeId by remember { mutableStateOf<Long?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(uiState.items, draggingEpisodeId) {
        if (draggingEpisodeId == null) {
            displayedItems.clear()
            displayedItems.addAll(uiState.items)
        }
    }

    LaunchedEffect(uiState.pendingUndo) {
        val undo = uiState.pendingUndo ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = context.getString(R.string.queue_removed_snackbar),
            actionLabel = context.getString(R.string.action_undo),
            duration = SnackbarDuration.Short
        )
        if (result == SnackbarResult.ActionPerformed) {
            viewModel.undoRemoval(undo)
        } else {
            viewModel.finalizeRemoval(undo.episodeId, activeEpisodeId)
        }
        viewModel.consumeUndo()
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            LargeTopAppBar(
                title = { Text(stringResource(R.string.nav_up_next), fontWeight = FontWeight.Bold) },
                actions = {
                    if (displayedItems.isNotEmpty()) {
                        IconButton(onClick = { showClearDialog = true }) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteSweep,
                                contentDescription = stringResource(R.string.cd_clear_queue)
                            )
                        }
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = stringResource(R.string.cd_settings)
                        )
                    }
                },
                scrollBehavior = scrollBehavior
            )
        }
    ) { innerPadding ->
        if (displayedItems.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.QueueMusic,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(44.dp)
                )
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = stringResource(R.string.empty_queue_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.empty_queue_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                state = lazyListState,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                item(key = "queue_summary_header") {
                    QueueSummaryBanner(
                        count = displayedItems.size,
                        totalRemainingMs = uiState.totalRemainingMs,
                        playbackSpeed = uiState.playbackSpeed
                    )
                }

                val nextUpEpisodeId = displayedItems
                    .firstOrNull { it.episode.id != activeEpisodeId }
                    ?.episode
                    ?.id

                itemsIndexed(
                    items = displayedItems,
                    key = { _, item -> item.episode.id }
                ) { index, item ->
                    val epId = item.episode.id
                    val isDragging = draggingEpisodeId == epId
                    val isCurrentPlaying = epId == activeEpisodeId && isPlaying
                    val isNextUp = epId == nextUpEpisodeId && !isCurrentPlaying

                    val elevation by animateDpAsState(
                        targetValue = if (isDragging) 10.dp else 0.dp,
                        label = "queueDragElevation"
                    )
                    val scale by animateFloatAsState(
                        targetValue = if (isDragging) 1.025f else 1f,
                        label = "queueDragScale"
                    )

                    val dismissState = rememberSwipeToDismissBoxState()
                    LaunchedEffect(dismissState.currentValue) {
                        if (dismissState.currentValue == SwipeToDismissBoxValue.EndToStart) {
                            viewModel.removeFromQueue(item, activeEpisodeId)
                        }
                    }

                    SwipeToDismissBox(
                        state = dismissState,
                        enableDismissFromStartToEnd = false,
                        enableDismissFromEndToStart = !isDragging,
                        backgroundContent = {
                            Box(
                                contentAlignment = Alignment.CenterEnd,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(MaterialTheme.colorScheme.errorContainer)
                                    .padding(horizontal = 20.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = stringResource(R.string.cd_remove),
                                    tint = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        },
                        modifier = Modifier
                            .zIndex(if (isDragging) 1f else 0f)
                            .graphicsLayer {
                                translationY = if (isDragging) dragOffsetY else 0f
                                scaleX = scale
                                scaleY = scale
                            }
                            .then(if (!isDragging) Modifier.animateItem() else Modifier)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = when {
                                isDragging -> MaterialTheme.colorScheme.surfaceContainerHighest
                                isCurrentPlaying -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
                                else -> MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (isCurrentPlaying) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                                }
                            ),
                            shadowElevation = elevation,
                            onClick = { onPlayEpisode(epId) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(36.dp)
                                            .pointerInput(epId) {
                                                detectDragGestures(
                                                    onDragStart = {
                                                        draggingEpisodeId = epId
                                                        dragOffsetY = 0f
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    },
                                                    onDragEnd = {
                                                        val finalOrder = displayedItems.map { it.episode.id }
                                                        draggingEpisodeId = null
                                                        dragOffsetY = 0f
                                                        viewModel.reorderQueue(finalOrder)
                                                    },
                                                    onDragCancel = {
                                                        draggingEpisodeId = null
                                                        dragOffsetY = 0f
                                                        displayedItems.clear()
                                                        displayedItems.addAll(uiState.items)
                                                    },
                                                    onDrag = { change, dragAmount ->
                                                        change.consume()
                                                        dragOffsetY += dragAmount.y

                                                        val currentIdx = displayedItems.indexOfFirst { it.episode.id == epId }
                                                        if (currentIdx == -1) return@detectDragGestures

                                                        val visibleItems = lazyListState.layoutInfo.visibleItemsInfo
                                                        val draggedInfo = visibleItems.firstOrNull { it.key == epId }
                                                        val itemHeight = (draggedInfo?.size ?: 180).toFloat()
                                                        val threshold = itemHeight * 0.6f

                                                        if (dragOffsetY > threshold && currentIdx < displayedItems.lastIndex) {
                                                            val moved = displayedItems.removeAt(currentIdx)
                                                            displayedItems.add(currentIdx + 1, moved)
                                                            dragOffsetY -= itemHeight
                                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        } else if (dragOffsetY < -threshold && currentIdx > 0) {
                                                            val moved = displayedItems.removeAt(currentIdx)
                                                            displayedItems.add(currentIdx - 1, moved)
                                                            dragOffsetY += itemHeight
                                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        }
                                                    }
                                                )
                                            }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.DragHandle,
                                            contentDescription = stringResource(R.string.cd_drag_reorder),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    Spacer(modifier = Modifier.width(4.dp))

                                    ArtworkImage(
                                        url = item.effectiveArtworkUrl,
                                        contentDescription = item.podcastTitle,
                                        cornerRadius = 12.dp,
                                        modifier = Modifier.size(50.dp)
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        if (isNextUp) {
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = MaterialTheme.colorScheme.primaryContainer,
                                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.padding(bottom = 3.dp)
                                            ) {
                                                Text(
                                                    text = stringResource(R.string.queue_next_badge),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            text = item.episode.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val rem = TimeFormatters.formatRemainingHuman(
                                            context,
                                            item.episode.durationMs,
                                            item.episode.playbackPositionMs
                                        )
                                        Text(
                                            text = listOf(item.podcastTitle, rem)
                                                .filter { it.isNotBlank() }
                                                .joinToString(" · "),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    DownloadStatusButton(
                                        status = item.episode.downloadStatus,
                                        liveProgress = downloadProgress[epId],
                                        onDownload = { viewModel.downloadEpisode(epId) },
                                        onDeleteOrCancel = { viewModel.deleteDownload(epId) }
                                    )
                                    FilledTonalIconButton(onClick = { onPlayEpisode(epId) }) {
                                        Icon(
                                            imageVector = if (isCurrentPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                            contentDescription = stringResource(
                                                if (isCurrentPlaying) R.string.action_pause else R.string.action_play
                                            )
                                        )
                                    }
                                }

                                val ep = item.episode
                                if (!ep.isCompleted && ep.playbackPositionMs >= 1_000L && ep.durationMs > 0L) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    LinearWavyProgressIndicator(
                                        progress = { (ep.playbackPositionMs.toFloat() / ep.durationMs.toFloat()).coerceIn(0f, 1f) },
                                        amplitude = { if (isCurrentPlaying) 0.7f else 0f },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text(stringResource(R.string.dialog_clear_queue_title)) },
            text = { Text(stringResource(R.string.dialog_clear_queue_body, displayedItems.size)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearDialog = false
                        viewModel.clearQueue(activeEpisodeId)
                    }
                ) {
                    Text(
                        text = stringResource(R.string.action_clear),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

@Composable
private fun QueueSummaryBanner(
    count: Int,
    totalRemainingMs: Long,
    playbackSpeed: Float
) {
    val countLabel = if (count == 1) {
        stringResource(R.string.queue_count_one)
    } else {
        stringResource(R.string.queue_count_many, count)
    }
    val durationLabel = TimeFormatters.formatDurationHuman(totalRemainingMs)
    val speedSuffix = if (abs(playbackSpeed - 1.0f) >= 0.05f) {
        stringResource(R.string.queue_speed_suffix, playbackSpeed)
    } else {
        ""
    }
    val summary = if (durationLabel.isNotBlank()) {
        "$countLabel · ${stringResource(R.string.duration_left, durationLabel)}$speedSuffix"
    } else {
        countLabel
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp)
    ) {
        Text(
            text = summary,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = stringResource(R.string.queue_hint),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
