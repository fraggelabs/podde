package com.fraggelabs.podde.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

enum class SleepTimerMode {
    OFF,
    COUNTDOWN,
    END_OF_EPISODE
}

data class SleepTimerState(
    val mode: SleepTimerMode = SleepTimerMode.OFF,
    val remainingMs: Long = 0L,
    val isFadingOut: Boolean = false
) {
    val isActive: Boolean get() = mode != SleepTimerMode.OFF
}

/**
 * Minimal player hooks used by [SleepTimerController] so the timer logic can run
 * inside [PoddePlaybackService] and be unit-tested deterministically without ExoPlayer.
 */
interface SleepTimerPlayerHooks {
    fun isPlaying(): Boolean
    fun currentPositionMs(): Long
    fun durationMs(): Long
    fun playbackSpeed(): Float
    fun setVolume(volume: Float)
    fun pauseAndRewind(rewindMs: Long)
}

@Singleton
class SleepTimerController @Inject constructor() {

    private val _state = MutableStateFlow(SleepTimerState())
    val state: StateFlow<SleepTimerState> = _state.asStateFlow()

    private var serviceScope: CoroutineScope? = null
    private var playerHooks: SleepTimerPlayerHooks? = null
    private var timerJob: Job? = null

    private var clockMs: () -> Long = { System.currentTimeMillis() }
    private var targetEndEpochMs: Long = 0L

    fun attach(
        scope: CoroutineScope,
        hooks: SleepTimerPlayerHooks,
        nowMsProvider: () -> Long = { System.currentTimeMillis() }
    ) {
        serviceScope = scope
        playerHooks = hooks
        clockMs = nowMsProvider

        // If a timer was requested before service finished binding, launch its loop now
        val current = _state.value
        if (current.isActive && timerJob?.isActive != true) {
            launchLoop(current.mode)
        }
    }

    fun detach() {
        timerJob?.cancel()
        timerJob = null
        playerHooks?.setVolume(1f)
        playerHooks = null
        serviceScope = null
    }

    fun startCountdown(minutes: Int) {
        val durationMs = minutes.coerceAtLeast(1) * 60_000L
        startCountdownMs(durationMs)
    }

    fun startCountdownMs(durationMs: Long) {
        val clamped = durationMs.coerceAtLeast(1_000L)
        timerJob?.cancel()
        playerHooks?.setVolume(1f)
        targetEndEpochMs = clockMs() + clamped
        _state.value = SleepTimerState(
            mode = SleepTimerMode.COUNTDOWN,
            remainingMs = clamped,
            isFadingOut = clamped <= FADE_DURATION_MS
        )
        launchLoop(SleepTimerMode.COUNTDOWN)
    }

    fun startEndOfEpisode() {
        timerJob?.cancel()
        playerHooks?.setVolume(1f)
        val remaining = estimateEpisodeRemainingWallMs()
        _state.value = SleepTimerState(
            mode = SleepTimerMode.END_OF_EPISODE,
            remainingMs = remaining,
            isFadingOut = false
        )
        launchLoop(SleepTimerMode.END_OF_EPISODE)
    }

    fun extendByMinutes(minutes: Int = 5) {
        val extraMs = minutes.coerceAtLeast(1) * 60_000L
        val current = _state.value
        when (current.mode) {
            SleepTimerMode.OFF -> startCountdownMs(extraMs)
            SleepTimerMode.COUNTDOWN -> {
                val base = maxOf(targetEndEpochMs, clockMs())
                targetEndEpochMs = base + extraMs
                val newRemaining = (targetEndEpochMs - clockMs()).coerceAtLeast(0L)
                // Immediately cancel any active fade-out and restore full volume
                playerHooks?.setVolume(1f)
                _state.value = SleepTimerState(
                    mode = SleepTimerMode.COUNTDOWN,
                    remainingMs = newRemaining,
                    isFadingOut = newRemaining <= FADE_DURATION_MS
                )
                if (timerJob?.isActive != true) {
                    launchLoop(SleepTimerMode.COUNTDOWN)
                }
            }
            SleepTimerMode.END_OF_EPISODE -> {
                // Convert to a fixed countdown of remaining episode + extension
                val baseRemaining = estimateEpisodeRemainingWallMs()
                startCountdownMs(baseRemaining + extraMs)
            }
        }
    }

    fun cancel() {
        timerJob?.cancel()
        timerJob = null
        targetEndEpochMs = 0L
        playerHooks?.setVolume(1f)
        _state.value = SleepTimerState()
    }

    /**
     * Called by [PoddePlaybackService] when the current track transitions naturally.
     * In END_OF_EPISODE mode, pauses immediately before the next episode plays.
     */
    fun onMediaItemTransition() {
        if (_state.value.mode == SleepTimerMode.END_OF_EPISODE) {
            finishTimer(rewindMs = 0L)
        }
    }

    private fun launchLoop(mode: SleepTimerMode) {
        val scope = serviceScope ?: return
        timerJob?.cancel()
        timerJob = scope.launch {
            while (isActive) {
                val remaining = when (mode) {
                    SleepTimerMode.COUNTDOWN -> (targetEndEpochMs - clockMs()).coerceAtLeast(0L)
                    SleepTimerMode.END_OF_EPISODE -> estimateEpisodeRemainingWallMs()
                    SleepTimerMode.OFF -> break
                }

                if (remaining <= 0L) {
                    finishTimer(rewindMs = if (mode == SleepTimerMode.COUNTDOWN) RESUME_REWIND_MS else 0L)
                    break
                }

                val fading = remaining <= FADE_DURATION_MS && (playerHooks?.isPlaying() != false)
                _state.value = SleepTimerState(
                    mode = mode,
                    remainingMs = remaining,
                    isFadingOut = fading
                )

                val volume = if (fading) computeFadeVolume(remaining) else 1f
                playerHooks?.setVolume(volume)

                delay(if (fading) FADE_TICK_MS else NORMAL_TICK_MS)
            }
        }
    }

    private fun finishTimer(rewindMs: Long) {
        timerJob?.cancel()
        timerJob = null
        targetEndEpochMs = 0L
        playerHooks?.let { hooks ->
            hooks.setVolume(0f)
            hooks.pauseAndRewind(rewindMs)
            hooks.setVolume(1f)
        }
        _state.value = SleepTimerState()
    }

    private fun estimateEpisodeRemainingWallMs(): Long {
        val hooks = playerHooks ?: return 0L
        val duration = hooks.durationMs()
        if (duration <= 0L) return Long.MAX_VALUE
        val remainingAudio = (duration - hooks.currentPositionMs()).coerceAtLeast(0L)
        val speed = hooks.playbackSpeed().coerceIn(0.5f, 3.0f)
        return (remainingAudio / speed).toLong()
    }

    companion object {
        const val FADE_DURATION_MS = 10_000L
        const val RESUME_REWIND_MS = 3_000L
        private const val FADE_TICK_MS = 100L
        private const val NORMAL_TICK_MS = 500L

        /**
         * Quadratic ease-out fade curve over the final 10 seconds (perceptually smoother than linear).
         */
        fun computeFadeVolume(remainingMs: Long, fadeDurationMs: Long = FADE_DURATION_MS): Float {
            if (fadeDurationMs <= 0L) return 0f
            if (remainingMs >= fadeDurationMs) return 1f
            if (remainingMs <= 0L) return 0f
            val ratio = (remainingMs.toFloat() / fadeDurationMs.toFloat()).coerceIn(0f, 1f)
            return ratio * ratio
        }
    }
}
