package com.fraggelabs.podde.ui.podcasts

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RemoveDone
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fraggelabs.podde.R
import com.fraggelabs.podde.core.common.TimeFormatters
import com.fraggelabs.podde.core.database.model.EpisodeWithPodcast
import com.fraggelabs.podde.core.designsystem.components.ArtworkImage
import com.fraggelabs.podde.core.designsystem.components.DownloadStatusButton

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PodcastDetailScreen(
    activeEpisodeId: Long?,
    isPlaying: Boolean,
    onPlayEpisode: (Long) -> Unit,
    onBack: () -> Unit,
    viewModel: PodcastDetailViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val downloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showUnsubscribeDialog by remember { mutableStateOf(false) }
    var showMarkAllPlayedDialog by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current

    LaunchedEffect(uiState.message) {
        uiState.message?.let { msg ->
            snackbarHostState.showSnackbar(msg.resolve(context))
            viewModel.consumeMessage()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = uiState.podcast?.title.orEmpty(),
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
                },
                actions = {
                    IconButton(onClick = viewModel::refresh) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.cd_refresh_feed)
                        )
                    }
                    IconButton(onClick = { showOverflowMenu = true }) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = stringResource(R.string.cd_more_options)
                        )
                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_mark_all_played)) },
                                leadingIcon = { Icon(Icons.Rounded.DoneAll, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    showMarkAllPlayedDialog = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_mark_all_unplayed)) },
                                leadingIcon = { Icon(Icons.Rounded.RemoveDone, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    viewModel.markAllUnplayed()
                                }
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = stringResource(R.string.cd_unsubscribe),
                                        color = MaterialTheme.colorScheme.error
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                },
                                onClick = {
                                    showOverflowMenu = false
                                    showUnsubscribeDialog = true
                                }
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = uiState.isRefreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                uiState.podcast?.let { podcast ->
                    item(key = "header") {
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ArtworkImage(
                                    url = podcast.artworkUrl,
                                    contentDescription = podcast.title,
                                    cornerRadius = 22.dp,
                                    modifier = Modifier.size(104.dp)
                                )
                                Spacer(modifier = Modifier.width(16.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = podcast.title,
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (podcast.author.isNotBlank()) {
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = podcast.author,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }

                            val cleanDescription = remember(podcast.description) {
                                TimeFormatters.stripHtml(podcast.description)
                            }
                            if (cleanDescription.isNotBlank()) {
                                var expanded by remember { mutableStateOf(false) }
                                Text(
                                    text = cleanDescription,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = if (expanded) Int.MAX_VALUE else 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (cleanDescription.length > 140) {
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

                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(R.string.podcast_auto_download_title),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Medium
                                        )
                                        Text(
                                            text = stringResource(R.string.podcast_auto_download_subtitle),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = podcast.autoDownloadEnabled,
                                        onCheckedChange = viewModel::setAutoDownload
                                    )
                                }
                            }

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 4.dp)
                            ) {
                                val filters = PodcastEpisodeFilter.entries
                                filters.forEachIndexed { index, filter ->
                                    val count = when (filter) {
                                        PodcastEpisodeFilter.ALL -> uiState.allEpisodeCount
                                        PodcastEpisodeFilter.UNPLAYED -> uiState.unplayedCount
                                        PodcastEpisodeFilter.DOWNLOADED -> uiState.downloadedCount
                                    }
                                    val shapes = when (index) {
                                        0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                        filters.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                        else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                                    }
                                    ToggleButton(
                                        checked = uiState.selectedFilter == filter,
                                        onCheckedChange = { if (it) viewModel.selectFilter(filter) },
                                        shapes = shapes,
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text(
                                                text = stringResource(filter.labelRes),
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = count.toString(),
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    fontFeatureSettings = "tnum"
                                                ),
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                items(uiState.episodes, key = { it.episode.id }) { item ->
                    PodcastEpisodeRow(
                        item = item,
                        isCurrentlyPlaying = item.episode.id == activeEpisodeId && isPlaying,
                        liveDownloadProgress = downloadProgress[item.episode.id],
                        onPlayClick = { onPlayEpisode(item.episode.id) },
                        onDownloadClick = { viewModel.downloadEpisode(item.episode.id) },
                        onDeleteDownloadClick = { viewModel.deleteDownload(item.episode.id) },
                        onPlayNext = { viewModel.addPlayNext(item.episode.id) },
                        onPlayLast = { viewModel.addPlayLast(item.episode.id) },
                        onToggleCompleted = {
                            viewModel.markCompleted(item.episode.id, !item.episode.isCompleted)
                        },
                        onMarkOlderPlayed = {
                            viewModel.markOlderPlayed(item.episode.publishedAt)
                        }
                    )
                }
            }
        }
    }

    if (showMarkAllPlayedDialog) {
        AlertDialog(
            onDismissRequest = { showMarkAllPlayedDialog = false },
            title = { Text(stringResource(R.string.dialog_mark_all_played_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.dialog_mark_all_played_show_body,
                        uiState.podcast?.title.orEmpty()
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showMarkAllPlayedDialog = false
                        viewModel.markAllPlayed()
                    }
                ) {
                    Text(stringResource(R.string.action_mark_all_played))
                }
            },
            dismissButton = {
                TextButton(onClick = { showMarkAllPlayedDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    if (showUnsubscribeDialog) {
        AlertDialog(
            onDismissRequest = { showUnsubscribeDialog = false },
            title = { Text(stringResource(R.string.dialog_unsubscribe_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.dialog_unsubscribe_body,
                        uiState.podcast?.title.orEmpty()
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showUnsubscribeDialog = false
                        viewModel.unsubscribe(onBack)
                    }
                ) {
                    Text(
                        text = stringResource(R.string.cd_unsubscribe),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showUnsubscribeDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PodcastEpisodeRow(
    item: EpisodeWithPodcast,
    isCurrentlyPlaying: Boolean,
    liveDownloadProgress: Float?,
    onPlayClick: () -> Unit,
    onDownloadClick: () -> Unit,
    onDeleteDownloadClick: () -> Unit,
    onPlayNext: () -> Unit,
    onPlayLast: () -> Unit,
    onToggleCompleted: () -> Unit,
    onMarkOlderPlayed: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val ep = item.episode
    val context = LocalContext.current
    val dateLabel = remember(ep.publishedAt, context) {
        TimeFormatters.formatPublishedDate(context, ep.publishedAt)
    }
    val durationLabel = remember(ep.durationMs, ep.playbackPositionMs, ep.isCompleted, context) {
        if (ep.isCompleted) {
            context.getString(R.string.duration_played)
        } else {
            TimeFormatters.formatRemainingHuman(context, ep.durationMs, ep.playbackPositionMs)
        }
    }
    val showProgress = !ep.isCompleted && ep.playbackPositionMs >= 1_000L && ep.durationMs > 0L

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
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (dateLabel.isNotBlank()) {
                            Text(
                                text = dateLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (durationLabel.isNotBlank()) {
                            Text(
                                text = "· $durationLabel",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (ep.isCompleted) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = stringResource(R.string.duration_played),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = ep.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = if (ep.isCompleted) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                }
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
                            if (isCurrentlyPlaying) R.string.action_pause else R.string.action_play
                        )
                    )
                }
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = stringResource(R.string.cd_more_options)
                    )
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_play_next)) },
                            onClick = {
                                menuExpanded = false
                                onPlayNext()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_play_last)) },
                            onClick = {
                                menuExpanded = false
                                onPlayLast()
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    stringResource(
                                        if (ep.isCompleted) R.string.action_mark_unplayed else R.string.action_mark_played
                                    )
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onToggleCompleted()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_mark_older_played)) },
                            onClick = {
                                menuExpanded = false
                                onMarkOlderPlayed()
                            }
                        )
                    }
                }
            }

            if (showProgress) {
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
