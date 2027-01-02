package com.fraggelabs.podde.ui.listen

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fraggelabs.podde.R
import com.fraggelabs.podde.core.common.TimeFormatters
import com.fraggelabs.podde.core.database.model.EpisodeWithPodcast
import com.fraggelabs.podde.core.database.model.QueueEpisodeItem
import com.fraggelabs.podde.core.designsystem.components.ArtworkImage
import com.fraggelabs.podde.core.designsystem.components.DownloadStatusButton
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ListenScreen(
    activeEpisodeId: Long?,
    isPlaying: Boolean,
    onPlayEpisode: (Long) -> Unit,
    onOpenPodcasts: () -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: ListenViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val downloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val snackbarHostState = remember { SnackbarHostState() }
    val pullRefreshState = rememberPullToRefreshState()
    val haptics = LocalHapticFeedback.current
    val lazyListState = rememberLazyListState()
    val context = LocalContext.current

    var showClearDialog by remember { mutableStateOf(false) }

    val displayedQueue = remember { mutableStateListOf<QueueEpisodeItem>() }
    var draggingEpisodeId by remember { mutableStateOf<Long?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(uiState.queueItems, draggingEpisodeId) {
        if (draggingEpisodeId == null) {
            displayedQueue.clear()
            displayedQueue.addAll(uiState.queueItems)
        }
    }

    LaunchedEffect(uiState.feedback) {
        val fb = uiState.feedback ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = fb.message.resolve(context),
            actionLabel = if (fb.undoAction != null) context.getString(R.string.action_undo) else null,
            duration = SnackbarDuration.Short
        )
        if (result == SnackbarResult.ActionPerformed && fb.undoAction != null) {
            viewModel.performUndo(fb.undoAction)
        } else if (fb.undoAction is ListenUndoAction.UndoQueueRemoval) {
            viewModel.finalizeQueueRemoval(fb.undoAction.episodeId, activeEpisodeId)
        }
        viewModel.consumeFeedback()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            LargeTopAppBar(
                title = { Text(stringResource(R.string.nav_listen), fontWeight = FontWeight.Bold) },
                actions = {
                    if (displayedQueue.isNotEmpty()) {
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
        // Attach scrollBehavior INSIDE PullToRefreshBox so upward scrolls expand LargeTopAppBar
        // before PullToRefreshBox can consume overscroll, and disable pull-to-refresh while collapsed.
        PullToRefreshBox(
            isRefreshing = uiState.isRefreshing,
            onRefresh = viewModel::refreshAll,
            state = pullRefreshState,
            enabled = scrollBehavior.state.collapsedFraction < 0.01f || uiState.isRefreshing,
            indicator = {
                PullToRefreshDefaults.LoadingIndicator(
                    state = pullRefreshState,
                    isRefreshing = uiState.isRefreshing,
                    modifier = Modifier.align(Alignment.TopCenter)
                )
            },
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
            ) {
                if (uiState.continueListening.isEmpty() && displayedQueue.isEmpty()) {
                    EmptyListenState(
                        onOpenPodcasts = onOpenPodcasts,
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                    )
                } else {
                    LazyColumn(
                        state = lazyListState,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        if (uiState.continueListening.isNotEmpty()) {
                            item(key = "section_continue_header") {
                                Text(
                                    text = stringResource(R.string.listen_section_continue),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                )
                            }

                            items(
                                items = uiState.continueListening,
                                key = { "c_${it.episode.id}" }
                            ) { item ->
                                ContinueListeningCard(
                                    item = item,
                                    isCurrentlyPlaying = item.episode.id == activeEpisodeId && isPlaying,
                                    liveDownloadProgress = downloadProgress[item.episode.id],
                                    onPlayClick = { onPlayEpisode(item.episode.id) },
                                    onDownloadClick = { viewModel.downloadEpisode(item.episode.id) },
                                    onDeleteDownloadClick = { viewModel.deleteDownload(item.episode.id) },
                                    onPlayNext = { viewModel.addPlayNext(item.episode.id) },
                                    onMarkPlayed = { viewModel.markCompleted(item.episode.id) },
                                    modifier = Modifier.animateItem()
                                )
                            }
                        }

                        if (displayedQueue.isNotEmpty()) {
                            item(key = "queue_summary_header") {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(
                                            start = 4.dp,
                                            end = 4.dp,
                                            top = if (uiState.continueListening.isNotEmpty()) 10.dp else 4.dp,
                                            bottom = 4.dp
                                        )
                                ) {
                                    if (uiState.continueListening.isNotEmpty()) {
                                        Text(
                                            text = stringResource(R.string.nav_up_next),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.padding(bottom = 2.dp)
                                        )
                                    }
                                    QueueSummaryBanner(
                                        count = displayedQueue.size,
                                        totalRemainingMs = uiState.totalRemainingMs,
                                        playbackSpeed = uiState.playbackSpeed
                                    )
                                }
                            }

                            val nextUpEpisodeId = displayedQueue
                                .firstOrNull { it.episode.id != activeEpisodeId }
                                ?.episode
                                ?.id

                            itemsIndexed(
                                items = displayedQueue,
                                key = { _, item -> "q_${item.episode.id}" }
                            ) { _, item ->
                                val epId = item.episode.id
                                val itemKey = "q_$epId"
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
                                                                    val finalOrder = displayedQueue.map { it.episode.id }
                                                                    draggingEpisodeId = null
                                                                    dragOffsetY = 0f
                                                                    viewModel.reorderQueue(finalOrder)
                                                                },
                                                                onDragCancel = {
                                                                    draggingEpisodeId = null
                                                                    dragOffsetY = 0f
                                                                    displayedQueue.clear()
                                                                    displayedQueue.addAll(uiState.queueItems)
                                                                },
                                                                onDrag = { change, dragAmount ->
                                                                    change.consume()
                                                                    dragOffsetY += dragAmount.y

                                                                    val currentIdx = displayedQueue.indexOfFirst { it.episode.id == epId }
                                                                    if (currentIdx == -1) return@detectDragGestures

                                                                    val visibleItems = lazyListState.layoutInfo.visibleItemsInfo
                                                                    val draggedInfo = visibleItems.firstOrNull { it.key == itemKey }
                                                                    val itemHeight = (draggedInfo?.size ?: 180).toFloat()
                                                                    val threshold = itemHeight * 0.6f

                                                                    if (dragOffsetY > threshold && currentIdx < displayedQueue.lastIndex) {
                                                                        val moved = displayedQueue.removeAt(currentIdx)
                                                                        displayedQueue.add(currentIdx + 1, moved)
                                                                        dragOffsetY -= itemHeight
                                                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                                    } else if (dragOffsetY < -threshold && currentIdx > 0) {
                                                                        val moved = displayedQueue.removeAt(currentIdx)
                                                                        displayedQueue.add(currentIdx - 1, moved)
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
            }
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text(stringResource(R.string.dialog_clear_queue_title)) },
            text = { Text(stringResource(R.string.dialog_clear_queue_body, displayedQueue.size)) },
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

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ContinueListeningCard(
    item: EpisodeWithPodcast,
    isCurrentlyPlaying: Boolean,
    liveDownloadProgress: Float?,
    onPlayClick: () -> Unit,
    onDownloadClick: () -> Unit,
    onDeleteDownloadClick: () -> Unit,
    onPlayNext: () -> Unit,
    onMarkPlayed: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ep = item.episode
    var menuExpanded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val remaining = remember(ep.durationMs, ep.playbackPositionMs, context) {
        TimeFormatters.formatRemainingHuman(context, ep.durationMs, ep.playbackPositionMs)
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (isCurrentlyPlaying) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        border = BorderStroke(
            width = 1.dp,
            color = if (isCurrentlyPlaying) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            }
        ),
        onClick = onPlayClick,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ArtworkImage(
                    url = item.effectiveArtworkUrl,
                    contentDescription = item.podcastTitle,
                    cornerRadius = 12.dp,
                    modifier = Modifier.size(50.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = ep.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = listOf(item.podcastTitle, remaining)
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
                    status = ep.downloadStatus,
                    liveProgress = liveDownloadProgress,
                    onDownload = onDownloadClick,
                    onDeleteOrCancel = onDeleteDownloadClick
                )
                FilledTonalIconButton(onClick = onPlayClick) {
                    Icon(
                        imageVector = if (isCurrentlyPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = stringResource(
                            if (isCurrentlyPlaying) R.string.action_pause else R.string.action_resume
                        )
                    )
                }
                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = stringResource(R.string.cd_more_options)
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_play_next)) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onPlayNext()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_mark_played)) },
                            leadingIcon = { Icon(Icons.Rounded.CheckCircleOutline, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onMarkPlayed()
                            }
                        )
                    }
                }
            }

            if (ep.playbackPositionMs >= 1_000L && ep.durationMs > 0L) {
                Spacer(modifier = Modifier.height(8.dp))
                LinearWavyProgressIndicator(
                    progress = { (ep.playbackPositionMs.toFloat() / ep.durationMs.toFloat()).coerceIn(0f, 1f) },
                    amplitude = { if (isCurrentlyPlaying) 0.7f else 0f },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun EmptyListenState(
    onOpenPodcasts: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(horizontal = 32.dp),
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
            text = stringResource(R.string.empty_listen_title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.empty_listen_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(20.dp))
        FilledTonalButton(onClick = onOpenPodcasts) {
            Icon(
                imageVector = Icons.Rounded.Podcasts,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(stringResource(R.string.nav_podcasts))
        }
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
        modifier = Modifier.fillMaxWidth()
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
