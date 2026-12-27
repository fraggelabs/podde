package com.fraggelabs.podde.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import com.fraggelabs.podde.R
import com.fraggelabs.podde.core.common.TimeFormatters
import com.fraggelabs.podde.core.designsystem.components.ArtworkImage
import com.fraggelabs.podde.core.designsystem.components.WavySeekBar
import com.fraggelabs.podde.playback.PlaybackUiState
import com.fraggelabs.podde.playback.SleepTimerMode
import com.fraggelabs.podde.playback.SleepTimerState
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun NowPlayingScreen(
    state: PlaybackUiState,
    onCollapse: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSkipBack: () -> Unit,
    onSkipForward: () -> Unit,
    onSpeedSelected: (Float) -> Unit,
    onStartSleepTimer: (Int) -> Unit,
    onStartSleepTimerEndOfEpisode: () -> Unit,
    onExtendSleepTimer: () -> Unit,
    onCancelSleepTimer: () -> Unit,
    onOpenQueue: () -> Unit
) {
    BackHandler(onBack = onCollapse)

    val episode = state.currentEpisode ?: return

    var showSpeedSheet by remember { mutableStateOf(false) }
    var showSleepSheet by remember { mutableStateOf(false) }
    var showNotesSheet by remember { mutableStateOf(false) }

    val artworkScale by animateFloatAsState(
        targetValue = if (state.isPlaying) 1.0f else 0.93f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "artworkScale"
    )
    val playCorner by animateDpAsState(
        targetValue = if (state.isPlaying) 24.dp else 40.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "playCorner"
    )

    val isDarkSurface = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val artworkTint = rememberArtworkAccentColor(
        artworkUrl = episode.effectiveArtworkUrl,
        isDark = isDarkSurface
    )
    val animatedTint by animateColorAsState(
        targetValue = artworkTint ?: MaterialTheme.colorScheme.primaryContainer,
        animationSpec = tween(durationMillis = 600),
        label = "nowPlayingTint"
    )
    val ambientBrush = Brush.verticalGradient(
        colors = listOf(
            animatedTint.copy(alpha = if (isDarkSurface) 0.34f else 0.22f),
            animatedTint.copy(alpha = if (isDarkSurface) 0.12f else 0.06f),
            MaterialTheme.colorScheme.surface
        )
    )

    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dismissThresholdPx = with(density) { 120.dp.toPx() }
    val dismissVelocityPx = with(density) { 900.dp.toPx() }
    val dragOffsetY = remember { Animatable(0f) }
    val dragProgress = (dragOffsetY.value / dismissThresholdPx).coerceIn(0f, 1f)
    val sheetTopCorner = (28f * dragProgress).dp

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = sheetTopCorner, topEnd = sheetTopCorner),
        modifier = Modifier
            .fillMaxSize()
            .offset { IntOffset(0, dragOffsetY.value.roundToInt()) }
            .draggable(
                orientation = Orientation.Vertical,
                state = rememberDraggableState { delta ->
                    scope.launch {
                        dragOffsetY.snapTo((dragOffsetY.value + delta).coerceAtLeast(0f))
                    }
                },
                onDragStopped = { velocity ->
                    if (dragOffsetY.value > dismissThresholdPx || velocity > dismissVelocityPx) {
                        onCollapse()
                    } else {
                        scope.launch {
                            dragOffsetY.animateTo(
                                targetValue = 0f,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                )
                            )
                        }
                    }
                }
            )
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .background(ambientBrush)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 12.dp)
        ) {
            // Subtle swipe-down grab handle
            Box(
                modifier = Modifier
                    .padding(top = 2.dp, bottom = 6.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f))
            )

            // Top Bar
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                IconButton(onClick = onCollapse) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.cd_minimize_player),
                        modifier = Modifier.size(30.dp)
                    )
                }
                Text(
                    text = episode.podcastTitle,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.size(48.dp))
            }

            Spacer(modifier = Modifier.weight(0.5f))

            // Expressive Artwork Hero
            ArtworkImage(
                url = episode.effectiveArtworkUrl,
                contentDescription = episode.episode.title,
                cornerRadius = 28.dp,
                modifier = Modifier
                    .widthIn(max = 310.dp)
                    .fillMaxWidth(0.84f)
                    .aspectRatio(1f)
                    .graphicsLayer {
                        scaleX = artworkScale
                        scaleY = artworkScale
                    }
            )

            Spacer(modifier = Modifier.weight(0.6f))

            // Title & Date
            Text(
                text = episode.episode.title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(6.dp))
            val context = LocalContext.current
            Text(
                text = TimeFormatters.formatPublishedDate(context, episode.episode.publishedAt),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(26.dp))

            // Expressive Wavy Seek Bar
            WavySeekBar(
                positionMs = state.positionMs,
                durationMs = state.durationMs,
                isPlaying = state.isPlaying,
                onSeekFinished = onSeekTo
            )

            Spacer(modifier = Modifier.height(22.dp))

            // Primary Transport Controls
            Row(
                horizontalArrangement = Arrangement.spacedBy(22.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalIconButton(
                    onClick = onSkipBack,
                    modifier = Modifier.size(62.dp)
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Rounded.Replay,
                            contentDescription = stringResource(R.string.cd_skip_back, state.skipBackSeconds),
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = "${state.skipBackSeconds}s",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(playCorner),
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    tonalElevation = 4.dp,
                    onClick = onTogglePlayPause,
                    modifier = Modifier.size(80.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (state.isBuffering) {
                            LoadingIndicator(
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(36.dp)
                            )
                        } else {
                            Icon(
                                imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = stringResource(
                                    if (state.isPlaying) R.string.action_pause else R.string.action_play
                                ),
                                modifier = Modifier.size(38.dp)
                            )
                        }
                    }
                }

                FilledTonalIconButton(
                    onClick = onSkipForward,
                    modifier = Modifier.size(62.dp)
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Rounded.Replay,
                            contentDescription = stringResource(R.string.cd_skip_forward, state.skipForwardSeconds),
                            modifier = Modifier
                                .size(22.dp)
                                .graphicsLayer { scaleX = -1f }
                        )
                        Text(
                            text = "${state.skipForwardSeconds}s",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.weight(0.7f))

            // Compact Expressive Utility Bar
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    // Playback Speed Pill
                    UtilityPill(
                        selected = state.playbackSpeed != 1.0f,
                        onClick = { showSpeedSheet = true }
                    ) {
                        Icon(Icons.Rounded.Speed, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = formatSpeedLabel(state.playbackSpeed),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    // Sleep Timer Pill
                    UtilityPill(
                        selected = state.sleepTimer.isActive,
                        onClick = { showSleepSheet = true }
                    ) {
                        Icon(Icons.Rounded.Bedtime, contentDescription = stringResource(R.string.player_sleep_title), modifier = Modifier.size(18.dp))
                        if (state.sleepTimer.isActive) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = formatSleepPill(state.sleepTimer, stringResource(R.string.player_sleep_end_pill)),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    // Show Notes Pill
                    UtilityPill(
                        selected = false,
                        onClick = { showNotesSheet = true }
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Notes, contentDescription = stringResource(R.string.player_show_notes_title), modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.player_notes),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }

                    // Queue Pill
                    UtilityPill(
                        selected = false,
                        onClick = {
                            onCollapse()
                            onOpenQueue()
                        }
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = stringResource(R.string.nav_up_next), modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }

    if (showSpeedSheet) {
        PlaybackSpeedSheet(
            currentSpeed = state.playbackSpeed,
            onSpeedSelected = onSpeedSelected,
            onDismiss = { showSpeedSheet = false }
        )
    }

    if (showSleepSheet) {
        SleepTimerSheet(
            sleepTimer = state.sleepTimer,
            onSelectMinutes = { mins ->
                onStartSleepTimer(mins)
                showSleepSheet = false
            },
            onSelectEndOfEpisode = {
                onStartSleepTimerEndOfEpisode()
                showSleepSheet = false
            },
            onExtend5Min = onExtendSleepTimer,
            onCancel = {
                onCancelSleepTimer()
                showSleepSheet = false
            },
            onDismiss = { showSleepSheet = false }
        )
    }

    if (showNotesSheet) {
        ShowNotesSheet(
            episodeTitle = episode.episode.title,
            descriptionHtml = episode.episode.descriptionHtml,
            onTimestampClick = { targetMs ->
                onSeekTo(targetMs)
                showNotesSheet = false
            },
            onDismiss = { showNotesSheet = false }
        )
    }
}

@Composable
private fun UtilityPill(
    selected: Boolean,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        contentColor = if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        onClick = onClick
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            content()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PlaybackSpeedSheet(
    currentSpeed: Float,
    onSpeedSelected: (Float) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = stringResource(R.string.player_speed_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = formatSpeedLabel(currentSpeed),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Slider(
                value = currentSpeed,
                onValueChange = { raw ->
                    val stepped = (raw * 10f).roundToInt() / 10f
                    onSpeedSelected(stepped.coerceIn(0.5f, 3.0f))
                },
                valueRange = 0.5f..3.0f,
                steps = 24
            )

            Spacer(modifier = Modifier.height(14.dp))

            val presets = listOf(0.8f, 1.0f, 1.2f, 1.5f, 2.0f)
            Row(
                horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                modifier = Modifier.fillMaxWidth()
            ) {
                presets.forEachIndexed { index, preset ->
                    val shapes = when (index) {
                        0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                        presets.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                        else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                    }
                    ToggleButton(
                        checked = kotlin.math.abs(currentSpeed - preset) < 0.05f,
                        onCheckedChange = { if (it) onSpeedSelected(preset) },
                        shapes = shapes,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(formatSpeedLabel(preset), maxLines = 1)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SleepTimerSheet(
    sleepTimer: SleepTimerState,
    onSelectMinutes: (Int) -> Unit,
    onSelectEndOfEpisode: () -> Unit,
    onExtend5Min: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp)
        ) {
            Text(
                text = stringResource(R.string.player_sleep_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )

            if (sleepTimer.isActive) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(18.dp)
                    ) {
                        Text(
                            text = stringResource(
                                when {
                                    sleepTimer.isFadingOut -> R.string.player_sleep_fading
                                    sleepTimer.mode == SleepTimerMode.END_OF_EPISODE -> R.string.player_sleep_end_of_ep_status
                                    else -> R.string.player_sleep_pausing_in
                                }
                            ),
                            style = MaterialTheme.typography.labelLarge
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (sleepTimer.remainingMs == Long.MAX_VALUE) {
                                stringResource(R.string.player_sleep_end_of_ep)
                            } else {
                                TimeFormatters.formatTimestamp(sleepTimer.remainingMs)
                            },
                            style = MaterialTheme.typography.displaySmall,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(onClick = onExtend5Min) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(stringResource(R.string.player_sleep_plus_5))
                            }
                            OutlinedButton(onClick = onCancel) {
                                Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(stringResource(R.string.player_sleep_turn_off))
                            }
                        }
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                listOf(15, 30, 45, 60).forEach { mins ->
                    FilledTonalButton(
                        onClick = { onSelectMinutes(mins) },
                        contentPadding = PaddingValues(vertical = 12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("${mins}m", fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            FilledTonalButton(
                onClick = onSelectEndOfEpisode,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.Bedtime, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.player_sleep_end_of_ep))
            }

            Text(
                text = stringResource(R.string.player_sleep_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShowNotesSheet(
    episodeTitle: String,
    descriptionHtml: String,
    onTimestampClick: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    val parsed = remember(descriptionHtml) { ShowNotesFormatter.parse(descriptionHtml) }
    val linkColor = MaterialTheme.colorScheme.primary
    val timestampColor = MaterialTheme.colorScheme.tertiary
    val annotated = remember(parsed, linkColor, timestampColor) {
        ShowNotesFormatter.toAnnotatedString(
            parsed = parsed,
            linkColor = linkColor,
            timestampColor = timestampColor,
            onTimestampClick = onTimestampClick
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp)
        ) {
            Text(
                text = stringResource(R.string.player_show_notes_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = episodeTitle,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(14.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                if (annotated.isEmpty()) {
                    Text(
                        text = stringResource(R.string.player_no_show_notes),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text(
                        text = annotated,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

private fun formatSpeedLabel(speed: Float): String {
    val rounded = (speed * 10f).roundToInt() / 10f
    return if (rounded % 1.0f == 0f) {
        String.format(Locale.US, "%.1fx", rounded)
    } else {
        String.format(Locale.US, "%.1fx", rounded)
    }
}

private fun formatSleepPill(state: SleepTimerState, endLabel: String): String = when {
    state.mode == SleepTimerMode.END_OF_EPISODE && state.remainingMs == Long.MAX_VALUE -> endLabel
    else -> TimeFormatters.formatTimestamp(state.remainingMs)
}
