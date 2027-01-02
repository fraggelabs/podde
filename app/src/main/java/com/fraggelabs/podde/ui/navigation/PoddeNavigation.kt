package com.fraggelabs.podde.ui.navigation

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.outlined.AutoAwesomeMotion
import androidx.compose.material.icons.outlined.Podcasts
import androidx.compose.material.icons.rounded.AutoAwesomeMotion
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.fraggelabs.podde.R
import com.fraggelabs.podde.ui.player.NowPlayingScreen
import com.fraggelabs.podde.ui.player.PersistentMiniPlayer
import com.fraggelabs.podde.ui.player.PlayerViewModel
import com.fraggelabs.podde.ui.playlists.FiltersScreen
import com.fraggelabs.podde.ui.podcasts.PodcastDetailScreen
import com.fraggelabs.podde.ui.podcasts.PodcastPreviewScreen
import com.fraggelabs.podde.ui.podcasts.PodcastsScreen
import com.fraggelabs.podde.ui.queue.QueueScreen
import com.fraggelabs.podde.ui.settings.SettingsScreen
import kotlinx.serialization.Serializable

@Serializable
data object FiltersRoute

@Serializable
data object QueueRoute

@Serializable
data object PodcastsRoute

@Serializable
data class PodcastDetailRoute(val podcastId: Long)

@Serializable
data class PodcastPreviewRoute(
    val feedUrl: String,
    val title: String,
    val author: String,
    val artworkUrl: String
)

@Serializable
data object SettingsRoute

private data class TopLevelDestination(
    val route: Any,
    @StringRes val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

private val topLevelDestinations = listOf(
    TopLevelDestination(
        route = FiltersRoute,
        labelRes = R.string.nav_listen,
        selectedIcon = Icons.Rounded.AutoAwesomeMotion,
        unselectedIcon = Icons.Outlined.AutoAwesomeMotion
    ),
    TopLevelDestination(
        route = QueueRoute,
        labelRes = R.string.nav_up_next,
        selectedIcon = Icons.AutoMirrored.Rounded.QueueMusic,
        unselectedIcon = Icons.AutoMirrored.Outlined.QueueMusic
    ),
    TopLevelDestination(
        route = PodcastsRoute,
        labelRes = R.string.nav_podcasts,
        selectedIcon = Icons.Rounded.Podcasts,
        unselectedIcon = Icons.Outlined.Podcasts
    )
)

private fun NavDestination?.isTopLevel(): Boolean =
    this == null ||
        hasRoute<FiltersRoute>() ||
        hasRoute<QueueRoute>() ||
        hasRoute<PodcastsRoute>()

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PoddeAppHost(
    playerViewModel: PlayerViewModel = hiltViewModel()
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination

    val playerState by playerViewModel.uiState.collectAsStateWithLifecycle()
    var isNowPlayingExpanded by rememberSaveable { mutableStateOf(false) }

    val showBottomBar = currentDestination.isTopLevel()
    val activeEpisodeId = playerState.currentEpisode?.episode?.id

    val motionScheme = MaterialTheme.motionScheme
    val spatialSpec = motionScheme.fastSpatialSpec<IntOffset>()
    val dpSpatialSpec = motionScheme.fastSpatialSpec<Dp>()
    val effectsSpec = motionScheme.fastEffectsSpec<Float>()

    val density = LocalDensity.current
    var navBarHeightPx by remember { mutableIntStateOf(0) }
    var miniPlayerHeightPx by remember { mutableIntStateOf(0) }

    val systemNavBarBottomDp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val navBarHeightDp = with(density) { navBarHeightPx.toDp() }
    val miniPlayerHeightDp = if (playerState.hasActiveMedia && !isNowPlayingExpanded) {
        with(density) { miniPlayerHeightPx.toDp() }
    } else {
        0.dp
    }
    val detailBottomPaddingDp = if (miniPlayerHeightDp > 0.dp) {
        miniPlayerHeightDp + systemNavBarBottomDp
    } else {
        0.dp
    }
    val miniPlayerBottomOffsetDp by animateDpAsState(
        targetValue = if (showBottomBar) navBarHeightDp else systemNavBarBottomDp,
        animationSpec = dpSpatialSpec,
        label = "miniPlayerBottomOffset"
    )

    fun navigateTopLevel(route: Any) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize()
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Full-size NavHost: padding is applied per-destination instead of resizing NavHost
            // when NavigationBar appears/disappears, eliminating any layout jump on back navigation.
            NavHost(
                navController = navController,
                startDestination = FiltersRoute,
                enterTransition = {
                    if (initialState.destination.isTopLevel() && targetState.destination.isTopLevel()) {
                        fadeIn(animationSpec = effectsSpec)
                    } else {
                        slideInHorizontally(
                            initialOffsetX = { (it * 0.14f).toInt() },
                            animationSpec = spatialSpec
                        ) + fadeIn(animationSpec = effectsSpec)
                    }
                },
                exitTransition = {
                    if (initialState.destination.isTopLevel() && targetState.destination.isTopLevel()) {
                        fadeOut(animationSpec = effectsSpec)
                    } else {
                        slideOutHorizontally(
                            targetOffsetX = { -(it * 0.06f).toInt() },
                            animationSpec = spatialSpec
                        ) + fadeOut(animationSpec = effectsSpec)
                    }
                },
                popEnterTransition = {
                    if (initialState.destination.isTopLevel() && targetState.destination.isTopLevel()) {
                        fadeIn(animationSpec = effectsSpec)
                    } else {
                        slideInHorizontally(
                            initialOffsetX = { -(it * 0.06f).toInt() },
                            animationSpec = spatialSpec
                        ) + fadeIn(animationSpec = effectsSpec)
                    }
                },
                popExitTransition = {
                    if (initialState.destination.isTopLevel() && targetState.destination.isTopLevel()) {
                        fadeOut(animationSpec = effectsSpec)
                    } else {
                        slideOutHorizontally(
                            targetOffsetX = { (it * 0.14f).toInt() },
                            animationSpec = spatialSpec
                        ) + fadeOut(animationSpec = effectsSpec)
                    }
                },
                // Override Navigation Compose 2.10's default scaleOut(0.7f) predictive back transition
                // so gesture-back never shows a shrinking screenshot artifact.
                predictivePopEnterTransition = { swipeEdge ->
                    if (initialState.destination.isTopLevel() && targetState.destination.isTopLevel()) {
                        fadeIn(animationSpec = effectsSpec)
                    } else {
                        val direction = if (swipeEdge == 1) 1 else -1
                        slideInHorizontally(
                            initialOffsetX = { (it * 0.06f * direction).toInt() },
                            animationSpec = spatialSpec
                        ) + fadeIn(animationSpec = effectsSpec)
                    }
                },
                predictivePopExitTransition = { swipeEdge ->
                    if (initialState.destination.isTopLevel() && targetState.destination.isTopLevel()) {
                        fadeOut(animationSpec = effectsSpec)
                    } else {
                        val direction = if (swipeEdge == 1) -1 else 1
                        slideOutHorizontally(
                            targetOffsetX = { (it * 0.18f * direction).toInt() },
                            animationSpec = spatialSpec
                        ) + fadeOut(animationSpec = effectsSpec)
                    }
                },
                sizeTransform = null,
                modifier = Modifier.fillMaxSize()
            ) {
                composable<FiltersRoute> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = navBarHeightDp + miniPlayerHeightDp)
                    ) {
                        FiltersScreen(
                            activeEpisodeId = activeEpisodeId,
                            isPlaying = playerState.isPlaying,
                            onPlayEpisode = playerViewModel::playEpisode,
                            onOpenSettings = { navController.navigate(SettingsRoute) }
                        )
                    }
                }
                composable<QueueRoute> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = navBarHeightDp + miniPlayerHeightDp)
                    ) {
                        QueueScreen(
                            activeEpisodeId = activeEpisodeId,
                            isPlaying = playerState.isPlaying,
                            onPlayEpisode = playerViewModel::playEpisode,
                            onOpenSettings = { navController.navigate(SettingsRoute) }
                        )
                    }
                }
                composable<PodcastsRoute> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = navBarHeightDp + miniPlayerHeightDp)
                    ) {
                        PodcastsScreen(
                            onOpenPodcast = { id -> navController.navigate(PodcastDetailRoute(id)) },
                            onPreviewPodcast = { result ->
                                navController.navigate(
                                    PodcastPreviewRoute(
                                        feedUrl = result.feedUrl,
                                        title = result.title,
                                        author = result.author,
                                        artworkUrl = result.artworkUrl
                                    )
                                )
                            },
                            onOpenSettings = { navController.navigate(SettingsRoute) }
                        )
                    }
                }
                composable<PodcastDetailRoute> {
                    Surface(
                        color = MaterialTheme.colorScheme.background,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = detailBottomPaddingDp)
                    ) {
                        PodcastDetailScreen(
                            activeEpisodeId = activeEpisodeId,
                            isPlaying = playerState.isPlaying,
                            onPlayEpisode = playerViewModel::playEpisode,
                            onBack = { navController.popBackStack() }
                        )
                    }
                }
                composable<PodcastPreviewRoute> {
                    Surface(
                        color = MaterialTheme.colorScheme.background,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = detailBottomPaddingDp)
                    ) {
                        PodcastPreviewScreen(
                            onBack = { navController.popBackStack() },
                            onOpenSubscribedPodcast = { podcastId ->
                                navController.navigate(PodcastDetailRoute(podcastId)) {
                                    popUpTo<PodcastPreviewRoute> { inclusive = true }
                                }
                            }
                        )
                    }
                }
                composable<SettingsRoute> {
                    Surface(
                        color = MaterialTheme.colorScheme.background,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = detailBottomPaddingDp)
                    ) {
                        SettingsScreen(
                            onBack = { navController.popBackStack() }
                        )
                    }
                }
            }

            // Expressive Bottom Navigation Bar (slides out cleanly without holding layout space)
            AnimatedVisibility(
                visible = showBottomBar,
                enter = slideInVertically(
                    initialOffsetY = { it },
                    animationSpec = spatialSpec
                ) + fadeIn(animationSpec = effectsSpec),
                exit = slideOutVertically(
                    targetOffsetY = { it },
                    animationSpec = spatialSpec
                ) + fadeOut(animationSpec = effectsSpec),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                NavigationBar(
                    modifier = Modifier.onSizeChanged { navBarHeightPx = it.height }
                ) {
                    topLevelDestinations.forEach { dest ->
                        val selected = currentDestination?.hasRoute(dest.route::class) == true
                        val label = stringResource(dest.labelRes)
                        NavigationBarItem(
                            selected = selected,
                            onClick = { navigateTopLevel(dest.route) },
                            icon = {
                                Icon(
                                    imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                    contentDescription = label
                                )
                            },
                            label = { Text(label) }
                        )
                    }
                }
            }

            // Docked Mini-Player glides smoothly in lockstep with NavigationBar
            AnimatedVisibility(
                visible = playerState.hasActiveMedia && !isNowPlayingExpanded,
                enter = slideInVertically(
                    initialOffsetY = { it },
                    animationSpec = spatialSpec
                ) + fadeIn(animationSpec = effectsSpec),
                exit = slideOutVertically(
                    targetOffsetY = { it },
                    animationSpec = spatialSpec
                ) + fadeOut(animationSpec = effectsSpec),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = miniPlayerBottomOffsetDp)
            ) {
                PersistentMiniPlayer(
                    state = playerState,
                    onExpand = { isNowPlayingExpanded = true },
                    onTogglePlayPause = playerViewModel::togglePlayPause,
                    onSkipForward = playerViewModel::skipForward,
                    modifier = Modifier.onSizeChanged { miniPlayerHeightPx = it.height }
                )
            }

            // Full-screen Now Playing sheet overlay
            AnimatedVisibility(
                visible = isNowPlayingExpanded && playerState.hasActiveMedia,
                enter = slideInVertically(
                    initialOffsetY = { it },
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                ) + fadeIn(animationSpec = effectsSpec),
                exit = slideOutVertically(
                    targetOffsetY = { it },
                    animationSpec = spatialSpec
                ) + fadeOut(animationSpec = effectsSpec)
            ) {
                NowPlayingScreen(
                    state = playerState,
                    onCollapse = { isNowPlayingExpanded = false },
                    onTogglePlayPause = playerViewModel::togglePlayPause,
                    onSeekTo = playerViewModel::seekTo,
                    onSkipBack = playerViewModel::skipBack,
                    onSkipForward = playerViewModel::skipForward,
                    onSpeedSelected = playerViewModel::setPlaybackSpeed,
                    onStartSleepTimer = playerViewModel::startSleepTimer,
                    onStartSleepTimerEndOfEpisode = playerViewModel::startSleepTimerEndOfEpisode,
                    onExtendSleepTimer = { playerViewModel.extendSleepTimer(5) },
                    onCancelSleepTimer = playerViewModel::cancelSleepTimer,
                    onOpenQueue = { navigateTopLevel(QueueRoute) }
                )
            }
        }
    }
}
