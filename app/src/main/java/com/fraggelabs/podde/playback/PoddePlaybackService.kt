package com.fraggelabs.podde.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import com.fraggelabs.podde.MainActivity
import com.fraggelabs.podde.R
import com.fraggelabs.podde.core.database.dao.EpisodeDao
import com.fraggelabs.podde.core.database.dao.QueueDao
import com.fraggelabs.podde.core.database.model.EpisodeWithPodcast
import com.fraggelabs.podde.core.database.model.QueueEpisodeItem
import com.fraggelabs.podde.data.datastore.AutoDeleteMode
import com.fraggelabs.podde.data.datastore.UserPreferencesDataStore
import com.fraggelabs.podde.playback.MediaItemMapper.toMediaItem
import com.fraggelabs.podde.worker.WorkScheduler
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Inject

@OptIn(UnstableApi::class)
@AndroidEntryPoint
class PoddePlaybackService : MediaLibraryService() {

    @Inject lateinit var okHttpClient: OkHttpClient
    @Inject lateinit var episodeDao: EpisodeDao
    @Inject lateinit var queueDao: QueueDao
    @Inject lateinit var preferencesDataStore: UserPreferencesDataStore
    @Inject lateinit var sleepTimerController: SleepTimerController
    @Inject lateinit var workScheduler: WorkScheduler

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var mediaLibrarySession: MediaLibrarySession? = null
    private lateinit var exoPlayer: ExoPlayer
    private var progressSyncJob: Job? = null

    @Volatile private var skipBackMs: Long = 15_000L
    @Volatile private var skipForwardMs: Long = 30_000L

    override fun onCreate() {
        super.onCreate()

        val notificationProvider = DefaultMediaNotificationProvider.Builder(this)
            .build()
            .apply {
                setSmallIcon(R.drawable.ic_notification_podde)
            }
        setMediaNotificationProvider(notificationProvider)

        val httpDataSourceFactory = OkHttpDataSource.Factory(okHttpClient)
        val dataSourceFactory = DefaultDataSource.Factory(this, httpDataSourceFactory)

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()

        exoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(skipBackMs)
            .setSeekForwardIncrementMs(skipForwardMs)
            .build()

        // ForwardingPlayer ensures dynamic skip intervals from Settings apply everywhere
        // (notification, lock screen, headphone buttons, and in-app controls).
        val poddePlayer = object : ForwardingPlayer(exoPlayer) {
            override fun getSeekBackIncrement(): Long = skipBackMs
            override fun getSeekForwardIncrement(): Long = skipForwardMs
            override fun seekBack() {
                seekTo((currentPosition - skipBackMs).coerceAtLeast(0L))
            }
            override fun seekForward() {
                val dur = duration.takeIf { it != C.TIME_UNSET } ?: Long.MAX_VALUE
                seekTo((currentPosition + skipForwardMs).coerceAtMost(dur))
            }
        }

        val sessionActivityIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        mediaLibrarySession = MediaLibrarySession.Builder(
            this,
            poddePlayer,
            object : MediaLibrarySession.Callback {
                override fun onConnect(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo
                ): MediaSession.ConnectionResult {
                    // Podde's own UI controller gets full player & library commands
                    if (controller.packageName == packageName) {
                        return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                            .setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS)
                            .setAvailablePlayerCommands(MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS)
                            .build()
                    }
                    // External controllers (SystemUI lock screen, Bluetooth/headsets, Android Auto)
                    // keep full transport controls (play/pause/seek/skip/speed) but cannot inject arbitrary media URIs.
                    val safePlayerCommands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS
                        .buildUpon()
                        .remove(Player.COMMAND_SET_MEDIA_ITEM)
                        .remove(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                        .remove(Player.COMMAND_SET_PLAYLIST_METADATA)
                        .build()
                    return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                        .setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS)
                        .setAvailablePlayerCommands(safePlayerCommands)
                        .build()
                }
            }
        )
            .setSessionActivity(sessionActivityIntent)
            .build()

        exoPlayer.addListener(playerListener)

        sleepTimerController.attach(
            scope = serviceScope,
            hooks = object : SleepTimerPlayerHooks {
                override fun isPlaying(): Boolean = exoPlayer.isPlaying
                override fun currentPositionMs(): Long = exoPlayer.currentPosition.coerceAtLeast(0L)
                override fun durationMs(): Long = exoPlayer.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: 0L
                override fun playbackSpeed(): Float = exoPlayer.playbackParameters.speed
                override fun setVolume(volume: Float) {
                    exoPlayer.volume = volume.coerceIn(0f, 1f)
                }
                override fun pauseAndRewind(rewindMs: Long) {
                    exoPlayer.pause()
                    if (rewindMs > 0L) {
                        val target = (exoPlayer.currentPosition - rewindMs).coerceAtLeast(0L)
                        exoPlayer.seekTo(target)
                    }
                    persistCurrentProgress(checkCompletion = false)
                }
            }
        )

        observeUserPreferences()
        observeQueueChanges()
    }

    private fun observeQueueChanges() {
        serviceScope.launch {
            queueDao.observeQueue().collect { queueItems ->
                syncUpcomingTimeline(queueItems)
            }
        }
    }

    /**
     * Keeps ExoPlayer's upcoming items seamlessly aligned with Room's Up Next queue
     * without ever interrupting the currently playing episode.
     */
    private fun syncUpcomingTimeline(queueItems: List<QueueEpisodeItem>) {
        if (exoPlayer.mediaItemCount == 0) return
        val currentIdx = exoPlayer.currentMediaItemIndex
        val currentId = exoPlayer.currentMediaItem?.mediaId?.toLongOrNull() ?: return

        // Queue shows newest at top and oldest at bottom; play bottom-up (oldest first)
        val desiredUpcoming = queueItems.asReversed().filterNot { it.episode.id == currentId }
        val desiredIds = desiredUpcoming.map { it.episode.id }

        val existingUpcomingIds = ((currentIdx + 1) until exoPlayer.mediaItemCount)
            .mapNotNull { idx -> exoPlayer.getMediaItemAt(idx).mediaId.toLongOrNull() }

        if (existingUpcomingIds == desiredIds) return

        // Replace only the tail after the currently playing index
        val tailStart = currentIdx + 1
        if (tailStart < exoPlayer.mediaItemCount) {
            exoPlayer.removeMediaItems(tailStart, exoPlayer.mediaItemCount)
        }
        if (desiredUpcoming.isNotEmpty()) {
            val mediaItems = desiredUpcoming.map { item ->
                EpisodeWithPodcast(
                    episode = item.episode,
                    podcastTitle = item.podcastTitle,
                    podcastArtworkUrl = item.podcastArtworkUrl
                ).toMediaItem()
            }
            exoPlayer.addMediaItems(tailStart, mediaItems)
        }
    }

    private fun observeUserPreferences() {
        serviceScope.launch {
            preferencesDataStore.settings
                .map { Triple(it.skipBackSeconds, it.skipForwardSeconds, it.playbackSpeed) }
                .distinctUntilChanged()
                .collect { (backSec, fwdSec, speed) ->
                    skipBackMs = backSec * 1_000L
                    skipForwardMs = fwdSec * 1_000L
                    if (exoPlayer.playbackParameters.speed != speed) {
                        exoPlayer.playbackParameters = PlaybackParameters(speed)
                    }
                }
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                startProgressLoop()
            } else {
                stopProgressLoop()
                persistCurrentProgress(checkCompletion = true, triggerSync = true)
            }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            val oldEpisodeId = oldPosition.mediaItem?.mediaId?.toLongOrNull()
            if (oldEpisodeId != null && oldPosition.mediaItem?.mediaId != newPosition.mediaItem?.mediaId) {
                if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                    markEpisodeCompleted(oldEpisodeId)
                } else {
                    persistProgressFor(oldEpisodeId, oldPosition.positionMs, 0L)
                }
            } else {
                persistCurrentProgress(checkCompletion = false)
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                sleepTimerController.onMediaItemTransition()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                val episodeId = exoPlayer.currentMediaItem?.mediaId?.toLongOrNull() ?: return
                markEpisodeCompleted(episodeId)
            } else if (playbackState == Player.STATE_READY) {
                persistCurrentProgress(checkCompletion = false)
            }
        }
    }

    private fun startProgressLoop() {
        if (progressSyncJob?.isActive == true) return
        progressSyncJob = serviceScope.launch {
            while (isActive) {
                delay(PROGRESS_SYNC_INTERVAL_MS)
                persistCurrentProgress(checkCompletion = true)
            }
        }
    }

    private fun stopProgressLoop() {
        progressSyncJob?.cancel()
        progressSyncJob = null
    }

    private fun persistCurrentProgress(checkCompletion: Boolean, triggerSync: Boolean = false) {
        val episodeId = exoPlayer.currentMediaItem?.mediaId?.toLongOrNull() ?: return
        val positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
        val durationMs = exoPlayer.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: 0L

        if (checkCompletion && durationMs > COMPLETION_THRESHOLD_MS && (durationMs - positionMs) <= COMPLETION_THRESHOLD_MS) {
            markEpisodeCompleted(episodeId)
        } else {
            persistProgressFor(episodeId, positionMs, durationMs, triggerSync)
        }
    }

    private fun persistProgressFor(
        episodeId: Long,
        positionMs: Long,
        durationMs: Long,
        triggerSync: Boolean = false
    ) {
        val now = System.currentTimeMillis()
        serviceScope.launch(Dispatchers.IO) {
            episodeDao.updatePlaybackProgress(
                episodeId = episodeId,
                positionMs = positionMs.coerceAtLeast(0L),
                lastPlayedAt = now,
                durationMs = durationMs.coerceAtLeast(0L)
            )
            if (triggerSync) {
                workScheduler.enqueueSyncIfEnabled()
            }
        }
    }

    private fun markEpisodeCompleted(episodeId: Long) {
        val now = System.currentTimeMillis()
        serviceScope.launch(Dispatchers.IO) {
            episodeDao.setCompleted(
                episodeId = episodeId,
                completed = true,
                completedAt = now,
                updatedAt = now
            )
            queueDao.removeAndCompact(episodeId)
            preferencesDataStore.setQueueUpdatedAt(now)
            workScheduler.enqueueSyncIfEnabled()

            val autoDeleteMode = preferencesDataStore.settings.first().autoDeleteMode
            when (autoDeleteMode) {
                AutoDeleteMode.IMMEDIATE -> workScheduler.enqueueStorageCleanup(delayMs = 0L)
                AutoDeleteMode.AFTER_24_HOURS -> workScheduler.enqueueStorageCleanup(
                    delayMs = TimeUnit.HOURS.toMillis(24)
                )
                AutoDeleteMode.OFF -> Unit
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? =
        mediaLibrarySession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaLibrarySession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        stopProgressLoop()
        persistCurrentProgress(checkCompletion = false)
        sleepTimerController.detach()
        mediaLibrarySession?.run {
            player.release()
            release()
        }
        mediaLibrarySession = null
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val PROGRESS_SYNC_INTERVAL_MS = 5_000L
        private const val COMPLETION_THRESHOLD_MS = 15_000L
    }
}
