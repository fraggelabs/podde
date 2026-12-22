package com.fraggelabs.podde.ui.navigation

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.outlined.AutoAwesomeMotion
import androidx.compose.material.icons.outlined.Podcasts
import androidx.compose.material.icons.rounded.AutoAwesomeMotion
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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

@Composable
fun PoddeAppHost(
    playerViewModel: PlayerViewModel = hiltViewModel()
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination

    val playerState by playerViewModel.uiState.collectAsStateWithLifecycle()
    var isNowPlayingExpanded by rememberSaveable { mutableStateOf(false) }

    val showBottomBar = currentDestination == null ||
        currentDestination.hasRoute<FiltersRoute>() ||
        currentDestination.hasRoute<QueueRoute>() ||
        currentDestination.hasRoute<PodcastsRoute>()

    val activeEpisodeId = playerState.currentEpisode?.episode?.id

    fun navigateTopLevel(route: Any) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            bottomBar = {
                Column {
                    AnimatedVisibility(
                        visible = playerState.hasActiveMedia && !isNowPlayingExpanded,
                        enter = slideInVertically(
                            initialOffsetY = { it },
                            animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                        ) + fadeIn(),
                        exit = slideOutVertically(targetOffsetY = { it }) + fadeOut()
                    ) {
                        PersistentMiniPlayer(
                            state = playerState,
                            onExpand = { isNowPlayingExpanded = true },
                            onTogglePlayPause = playerViewModel::togglePlayPause,
                            onSkipForward = playerViewModel::skipForward,
                            modifier = if (showBottomBar) Modifier else Modifier.navigationBarsPadding()
                        )
                    }

                    if (showBottomBar) {
                        NavigationBar {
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
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = innerPadding.calculateBottomPadding())
            ) {
                // Disable default 700ms crossfade so screen transitions stay instant and crisp
                // without overlapping the bottom navigation bar on back navigation.
                NavHost(
                    navController = navController,
                    startDestination = FiltersRoute,
                    enterTransition = { EnterTransition.None },
                    exitTransition = { ExitTransition.None },
                    popEnterTransition = { EnterTransition.None },
                    popExitTransition = { ExitTransition.None }
                ) {
                    composable<FiltersRoute> {
                        FiltersScreen(
                            activeEpisodeId = activeEpisodeId,
                            isPlaying = playerState.isPlaying,
                            onPlayEpisode = playerViewModel::playEpisode,
                            onOpenSettings = { navController.navigate(SettingsRoute) }
                        )
                    }
                    composable<QueueRoute> {
                        QueueScreen(
                            activeEpisodeId = activeEpisodeId,
                            isPlaying = playerState.isPlaying,
                            onPlayEpisode = playerViewModel::playEpisode,
                            onOpenSettings = { navController.navigate(SettingsRoute) }
                        )
                    }
                    composable<PodcastsRoute> {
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
                    composable<PodcastDetailRoute> {
                        PodcastDetailScreen(
                            activeEpisodeId = activeEpisodeId,
                            isPlaying = playerState.isPlaying,
                            onPlayEpisode = playerViewModel::playEpisode,
                            onBack = { navController.popBackStack() }
                        )
                    }
                    composable<PodcastPreviewRoute> {
                        PodcastPreviewScreen(
                            onBack = { navController.popBackStack() },
                            onOpenSubscribedPodcast = { podcastId ->
                                navController.navigate(PodcastDetailRoute(podcastId)) {
                                    popUpTo<PodcastPreviewRoute> { inclusive = true }
                                }
                            }
                        )
                    }
                    composable<SettingsRoute> {
                        SettingsScreen(
                            onBack = { navController.popBackStack() }
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = isNowPlayingExpanded && playerState.hasActiveMedia,
            enter = slideInVertically(
                initialOffsetY = { it },
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            ) + fadeIn(),
            exit = slideOutVertically(
                targetOffsetY = { it },
                animationSpec = spring(stiffness = Spring.StiffnessMedium)
            ) + fadeOut()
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
