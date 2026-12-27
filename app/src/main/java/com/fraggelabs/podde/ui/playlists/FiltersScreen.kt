package com.fraggelabs.podde.ui.playlists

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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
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
import androidx.compose.material3.SplitButtonDefaults
import androidx.compose.material3.SplitButtonLayout
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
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
import com.fraggelabs.podde.data.storage.EpisodeFileManager

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun FiltersScreen(
    activeEpisodeId: Long?,
    isPlaying: Boolean,
    onPlayEpisode: (Long) -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: FiltersViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val downloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val snackbarHostState = remember { SnackbarHostState() }
    val pullRefreshState = rememberPullToRefreshState()
    val listState = rememberLazyListState()
    val context = LocalContext.current

    LaunchedEffect(uiState.feedback) {
        val fb = uiState.feedback ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = fb.message.resolve(context),
            actionLabel = if (fb.undoAction != null) context.getString(R.string.action_undo) else null,
            duration = SnackbarDuration.Short
        )
        if (result == SnackbarResult.ActionPerformed && fb.undoAction != null) {
            viewModel.performUndo(fb.undoAction)
        }
        viewModel.consumeFeedback()
    }

    val activeEpisodes = when (uiState.selectedTab) {
        SmartPlaylistTab.NEW_RELEASES -> uiState.newReleases
        SmartPlaylistTab.IN_PROGRESS -> uiState.inProgress
        SmartPlaylistTab.DOWNLOADED -> uiState.downloaded
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            LargeTopAppBar(
                title = { Text(stringResource(R.string.nav_listen), fontWeight = FontWeight.Bold) },
                actions = {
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
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    val tabs = SmartPlaylistTab.entries
                    tabs.forEachIndexed { index, tab ->
                        val count = when (tab) {
                            SmartPlaylistTab.NEW_RELEASES -> uiState.newReleases.size
                            SmartPlaylistTab.IN_PROGRESS -> uiState.inProgress.size
                            SmartPlaylistTab.DOWNLOADED -> uiState.downloaded.size
                        }
                        val shapes = when (index) {
                            0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                            tabs.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                            else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                        }
                        val label = stringResource(tab.labelRes)
                        ToggleButton(
                            checked = uiState.selectedTab == tab,
                            onCheckedChange = { if (it) viewModel.selectTab(tab) },
                            shapes = shapes,
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = label,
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

                if (activeEpisodes.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(40.dp)
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = stringResource(
                                when (uiState.selectedTab) {
                                    SmartPlaylistTab.NEW_RELEASES -> R.string.empty_new_releases_title
                                    SmartPlaylistTab.IN_PROGRESS -> R.string.empty_in_progress_title
                                    SmartPlaylistTab.DOWNLOADED -> R.string.empty_downloaded_title
                                }
                            ),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(
                                when (uiState.selectedTab) {
                                    SmartPlaylistTab.NEW_RELEASES -> R.string.empty_new_releases_body
                                    SmartPlaylistTab.IN_PROGRESS -> R.string.empty_in_progress_body
                                    SmartPlaylistTab.DOWNLOADED -> R.string.empty_downloaded_body
                                }
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        if (uiState.selectedTab == SmartPlaylistTab.DOWNLOADED) {
                            item(key = "downloaded_summary") {
                                val countLabel = if (activeEpisodes.size == 1) {
                                    stringResource(R.string.queue_count_one)
                                } else {
                                    stringResource(R.string.queue_count_many, activeEpisodes.size)
                                }
                                val sizeLabel = EpisodeFileManager.formatBytes(uiState.downloadedTotalBytes)
                                Text(
                                    text = "$countLabel · $sizeLabel",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                )
                            }
                        }
                        items(activeEpisodes, key = { it.episode.id }) { item ->
                            SmartPlaylistEpisodeCard(
                                item = item,
                                isCurrentlyPlaying = item.episode.id == activeEpisodeId && isPlaying,
                                liveDownloadProgress = downloadProgress[item.episode.id],
                                onPlayClick = { onPlayEpisode(item.episode.id) },
                                onDownloadClick = { viewModel.downloadEpisode(item.episode.id) },
                                onDeleteDownloadClick = { viewModel.deleteDownload(item.episode.id) },
                                onPlayNext = { viewModel.addPlayNext(item.episode.id) },
                                onPlayLast = { viewModel.addPlayLast(item.episode.id) },
                                onMarkPlayed = { viewModel.markCompleted(item.episode.id) },
                                onArchive = { viewModel.archiveEpisode(item.episode.id) },
                                modifier = Modifier.animateItem()
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SmartPlaylistEpisodeCard(
    item: EpisodeWithPodcast,
    isCurrentlyPlaying: Boolean,
    liveDownloadProgress: Float?,
    onPlayClick: () -> Unit,
    onDownloadClick: () -> Unit,
    onDeleteDownloadClick: () -> Unit,
    onPlayNext: () -> Unit,
    onPlayLast: () -> Unit,
    onMarkPlayed: () -> Unit,
    onArchive: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ep = item.episode
    var menuExpanded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val dateText = remember(ep.publishedAt, context) {
        TimeFormatters.formatPublishedDate(context, ep.publishedAt)
    }
    val durationText = remember(ep.durationMs, ep.playbackPositionMs, ep.isCompleted, context) {
        if (ep.isCompleted) {
            context.getString(R.string.duration_played)
        } else {
            TimeFormatters.formatRemainingHuman(context, ep.durationMs, ep.playbackPositionMs)
        }
    }

    Surface(
        shape = RoundedCornerShape(22.dp),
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
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ArtworkImage(
                    url = item.effectiveArtworkUrl,
                    contentDescription = item.podcastTitle,
                    cornerRadius = 14.dp,
                    modifier = Modifier.size(60.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.podcastTitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = ep.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = listOf(dateText, durationText).filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (!ep.isCompleted && ep.playbackPositionMs >= 1_000L && ep.durationMs > 0L) {
                Spacer(modifier = Modifier.height(10.dp))
                LinearWavyProgressIndicator(
                    progress = { (ep.playbackPositionMs.toFloat() / ep.durationMs.toFloat()).coerceIn(0f, 1f) },
                    amplitude = { if (isCurrentlyPlaying) 0.8f else 0f },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                DownloadStatusButton(
                    status = ep.downloadStatus,
                    liveProgress = liveDownloadProgress,
                    onDownload = onDownloadClick,
                    onDeleteOrCancel = onDeleteDownloadClick
                )

                Box {
                    SplitButtonLayout(
                        leadingButton = {
                            SplitButtonDefaults.TonalLeadingButton(
                                onClick = onPlayClick
                            ) {
                                Icon(
                                    imageVector = if (isCurrentlyPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(
                                        when {
                                            isCurrentlyPlaying -> R.string.action_pause
                                            ep.playbackPositionMs >= 5_000L -> R.string.action_resume
                                            else -> R.string.action_play
                                        }
                                    ),
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        },
                        trailingButton = {
                            SplitButtonDefaults.TonalTrailingButton(
                                checked = menuExpanded,
                                onCheckedChange = { menuExpanded = it }
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = stringResource(R.string.cd_more_options),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    )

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
                            text = { Text(stringResource(R.string.action_play_last)) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onPlayLast()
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
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_archive)) },
                            leadingIcon = { Icon(Icons.Rounded.Archive, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onArchive()
                            }
                        )
                    }
                }
            }
        }
    }
}
