package com.fraggelabs.podde.playback

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.fraggelabs.podde.core.database.dao.EpisodeDao
import com.fraggelabs.podde.core.database.dao.QueueDao
import com.fraggelabs.podde.core.database.model.EpisodeWithPodcast
import com.fraggelabs.podde.data.datastore.UserPreferencesDataStore
import com.fraggelabs.podde.playback.MediaItemMapper.toMediaItem
import com.google.common.util.concurrent.ListenableFuture
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class PlaybackUiState(
    val currentEpisode: EpisodeWithPodcast? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val skipBackSeconds: Int = 15,
    val skipForwardSeconds: Int = 30,
    val sleepTimer: SleepTimerState = SleepTimerState()
) {
    val hasActiveMedia: Boolean get() = currentEpisode != null
    val progressFraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
}

@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class PlaybackController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val episodeDao: EpisodeDao,
    private val queueDao: QueueDao,
    private val preferencesDataStore: UserPreferencesDataStore,
    private val sleepTimerController: SleepTimerController
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null
    private var positionTickerJob: Job? = null

    private val activeEpisodeId = MutableStateFlow<Long?>(null)
    private val isPlaying = MutableStateFlow(false)
    private val isBuffering = MutableStateFlow(false)
    private val positionMs = MutableStateFlow(0L)
    private val durationMs = MutableStateFlow(0L)

    private val currentEpisodeFlow = activeEpisodeId.flatMapLatest { id ->
        if (id == null) flowOf(null) else episodeDao.observeById(id)
    }

    private data class CorePlayerState(
        val episode: EpisodeWithPodcast?,
        val playing: Boolean,
        val buffering: Boolean,
        val position: Long,
        val duration: Long
    )

    private val corePlayerState = combine(
        currentEpisodeFlow,
        isPlaying,
        isBuffering,
        positionMs,
        durationMs
    ) { episode, playing, buffering, pos, dur ->
        val resolvedDuration = when {
            dur > 0L -> dur
            episode != null && episode.episode.durationMs > 0L -> episode.episode.durationMs
            else -> 0L
        }
        CorePlayerState(episode, playing, buffering, pos, resolvedDuration)
    }

    val uiState: StateFlow<PlaybackUiState> = combine(
        corePlayerState,
        preferencesDataStore.settings,
        sleepTimerController.state
    ) { core, settings, sleepTimer ->
        PlaybackUiState(
            currentEpisode = core.episode,
            isPlaying = core.playing,
            isBuffering = core.buffering,
            positionMs = core.position,
            durationMs = core.duration,
            playbackSpeed = settings.playbackSpeed,
            skipBackSeconds = settings.skipBackSeconds,
            skipForwardSeconds = settings.skipForwardSeconds,
            sleepTimer = sleepTimer
        )
    }.stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = PlaybackUiState()
    )

    init {
        scope.launch {
            runCatching { ensureController() }
        }
    }

    private suspend fun ensureController(): MediaController {
        mediaController?.let { if (it.isConnected) return it }

        val sessionToken = SessionToken(context, ComponentName(context, PoddePlaybackService::class.java))
        val future = controllerFuture ?: MediaController.Builder(context, sessionToken).buildAsync().also {
            controllerFuture = it
        }

        val controller = suspendCancellableCoroutine<MediaController> { cont ->
            future.addListener(
                {
                    try {
                        cont.resume(future.get())
                    } catch (t: Throwable) {
                        cont.resumeWithException(t)
                    }
                },
                ContextCompat.getMainExecutor(context)
            )
        }

        if (mediaController !== controller) {
            mediaController = controller
            controller.addListener(controllerListener)
            syncStateFromController(controller)
        }
        return controller
    }

    private val controllerListener = object : Player.Listener {
        override fun onIsPlayingChanged(playing: Boolean) {
            isPlaying.value = playing
            if (playing) startPositionTicker() else stopPositionTicker()
            mediaController?.let { syncPosition(it) }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            isBuffering.value = playbackState == Player.STATE_BUFFERING
            mediaController?.let { syncPosition(it) }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            activeEpisodeId.value = mediaItem?.mediaId?.toLongOrNull()
            mediaController?.let { syncPosition(it) }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            mediaController?.let { syncPosition(it) }
        }
    }

    private fun syncStateFromController(controller: MediaController) {
        activeEpisodeId.value = controller.currentMediaItem?.mediaId?.toLongOrNull()
        isPlaying.value = controller.isPlaying
        isBuffering.value = controller.playbackState == Player.STATE_BUFFERING
        syncPosition(controller)
        if (controller.isPlaying) startPositionTicker()
    }

    private fun syncPosition(controller: MediaController) {
        positionMs.value = controller.currentPosition.coerceAtLeast(0L)
        val dur = controller.duration
        durationMs.value = if (dur != C.TIME_UNSET && dur > 0L) dur else 0L
    }

    private fun startPositionTicker() {
        if (positionTickerJob?.isActive == true) return
        positionTickerJob = scope.launch {
            while (isActive) {
                mediaController?.let { syncPosition(it) }
                delay(250L)
            }
        }
    }

    private fun stopPositionTicker() {
        positionTickerJob?.cancel()
        positionTickerJob = null
    }

    /**
     * Plays [episodeId] immediately (resuming from saved progress if uncompleted),
     * followed by the remaining episodes in the Up Next queue.
     */
    fun playEpisode(episodeId: Long) {
        scope.launch {
            val controller = runCatching { ensureController() }.getOrNull() ?: return@launch

            // If this episode is already loaded, simply toggle/resume
            if (controller.currentMediaItem?.mediaId == episodeId.toString() &&
                controller.playbackState != Player.STATE_IDLE &&
                controller.playbackState != Player.STATE_ENDED
            ) {
                if (controller.isPlaying) controller.pause() else controller.play()
                return@launch
            }

            val target = episodeDao.observeById(episodeId).first() ?: return@launch
            // Queue shows newest at top and oldest at bottom; play bottom-up (oldest first)
            val queueItems = queueDao.observeQueue().first()
                .asReversed()
                .filterNot { it.episode.id == episodeId }
                .map {
                    EpisodeWithPodcast(
                        episode = it.episode,
                        podcastTitle = it.podcastTitle,
                        podcastArtworkUrl = it.podcastArtworkUrl
                    )
                }

            val speed = preferencesDataStore.settings.first().playbackSpeed
            val startPos = if (target.episode.isCompleted) 0L else target.episode.playbackPositionMs.coerceAtLeast(0L)

            val mediaItems = buildList {
                add(target.toMediaItem())
                queueItems.forEach { add(it.toMediaItem()) }
            }

            // If replaying a previously completed episode, reset completion flag cleanly
            if (target.episode.isCompleted) {
                episodeDao.setCompleted(episodeId, completed = false, completedAt = null)
            }

            activeEpisodeId.value = episodeId
            positionMs.value = startPos
            durationMs.value = target.episode.durationMs

            controller.setMediaItems(mediaItems, 0, startPos)
            controller.playbackParameters = PlaybackParameters(speed)
            controller.prepare()
            controller.play()
        }
    }

    fun togglePlayPause() {
        scope.launch {
            val controller = runCatching { ensureController() }.getOrNull() ?: return@launch
            if (controller.isPlaying) {
                controller.pause()
            } else {
                if (controller.playbackState == Player.STATE_ENDED) {
                    controller.seekTo(0L)
                }
                controller.play()
            }
        }
    }

    fun seekTo(targetMs: Long) {
        val clamped = targetMs.coerceAtLeast(0L)
        positionMs.value = clamped
        mediaController?.seekTo(clamped)
    }

    fun skipBack() {
        mediaController?.seekBack()
    }

    fun skipForward() {
        mediaController?.seekForward()
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 3.0f)
        mediaController?.playbackParameters = PlaybackParameters(clamped)
        scope.launch {
            preferencesDataStore.setPlaybackSpeed(clamped)
        }
    }

    fun startSleepTimer(minutes: Int) {
        sleepTimerController.startCountdown(minutes)
    }

    fun startSleepTimerEndOfEpisode() {
        sleepTimerController.startEndOfEpisode()
    }

    fun extendSleepTimer(minutes: Int = 5) {
        sleepTimerController.extendByMinutes(minutes)
    }

    fun cancelSleepTimer() {
        sleepTimerController.cancel()
    }
}
