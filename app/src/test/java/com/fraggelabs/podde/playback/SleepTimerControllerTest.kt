package com.fraggelabs.podde.playback

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SleepTimerControllerTest {

    private class FakePlayerHooks(
        var playing: Boolean = true,
        var positionMs: Long = 0L,
        var durationMs: Long = 600_000L,
        var speed: Float = 1.0f
    ) : SleepTimerPlayerHooks {
        val volumeHistory = mutableListOf<Float>()
        var currentVolume: Float = 1f
            private set
        var pauseCount: Int = 0
            private set
        var lastRewindMs: Long = -1L
            private set

        override fun isPlaying(): Boolean = playing
        override fun currentPositionMs(): Long = positionMs
        override fun durationMs(): Long = durationMs
        override fun playbackSpeed(): Float = speed
        override fun setVolume(volume: Float) {
            currentVolume = volume
            volumeHistory += volume
        }

        override fun pauseAndRewind(rewindMs: Long) {
            playing = false
            pauseCount++
            lastRewindMs = rewindMs
        }
    }

    @Test
    fun computeFadeVolume_followsSmoothQuadraticCurveOverFinalTenSeconds() {
        assertEquals(1.0f, SleepTimerController.computeFadeVolume(15_000L), 0.001f)
        assertEquals(1.0f, SleepTimerController.computeFadeVolume(10_000L), 0.001f)
        assertEquals(0.25f, SleepTimerController.computeFadeVolume(5_000L), 0.001f)
        assertEquals(0.01f, SleepTimerController.computeFadeVolume(1_000L), 0.001f)
        assertEquals(0.0f, SleepTimerController.computeFadeVolume(0L), 0.001f)
    }

    @Test
    fun countdownTimer_fadesOutFinal10Seconds_pausesRewindsAndRestoresVolume() = runTest {
        val hooks = FakePlayerHooks(playing = true)
        val controller = SleepTimerController()
        controller.attach(
            scope = this,
            hooks = hooks,
            nowMsProvider = { testScheduler.currentTime }
        )

        controller.startCountdownMs(15_000L)
        runCurrent()

        assertTrue(controller.state.value.isActive)
        assertFalse(controller.state.value.isFadingOut)
        assertEquals(1f, hooks.currentVolume, 0.001f)

        // Advance into the final 10-second fade window (7s elapsed -> 8s remaining)
        advanceTimeBy(7_000L)
        runCurrent()
        assertTrue(controller.state.value.isFadingOut)
        assertTrue(hooks.currentVolume in 0.01f..0.99f)

        // Advance past timer completion
        advanceTimeBy(10_000L)
        runCurrent()

        assertFalse(controller.state.value.isActive)
        assertEquals(1, hooks.pauseCount)
        assertEquals(SleepTimerController.RESUME_REWIND_MS, hooks.lastRewindMs)
        // Volume must be restored to 1.0f after pausing for clean next playback
        assertEquals(1f, hooks.currentVolume, 0.001f)
    }

    @Test
    fun extendBy5MinutesMidFade_cancelsFadeAndRestoresFullVolume() = runTest {
        val hooks = FakePlayerHooks(playing = true)
        val controller = SleepTimerController()
        controller.attach(
            scope = this,
            hooks = hooks,
            nowMsProvider = { testScheduler.currentTime }
        )

        controller.startCountdownMs(8_000L)
        advanceTimeBy(3_000L)
        runCurrent()

        assertTrue(controller.state.value.isFadingOut)
        assertTrue(hooks.currentVolume < 0.5f)

        // User taps +5 min during fade-out
        controller.extendByMinutes(5)
        runCurrent()

        assertTrue(controller.state.value.isActive)
        assertFalse(controller.state.value.isFadingOut)
        assertEquals(1f, hooks.currentVolume, 0.001f)
        assertTrue(controller.state.value.remainingMs >= 300_000L)
        assertEquals(0, hooks.pauseCount)

        controller.cancel()
    }

    @Test
    fun endOfEpisodeMode_pausesOnAutoTransitionWithoutRewind() = runTest {
        val hooks = FakePlayerHooks(playing = true, positionMs = 10_000L, durationMs = 120_000L)
        val controller = SleepTimerController()
        controller.attach(
            scope = this,
            hooks = hooks,
            nowMsProvider = { testScheduler.currentTime }
        )

        controller.startEndOfEpisode()
        runCurrent()
        assertEquals(SleepTimerMode.END_OF_EPISODE, controller.state.value.mode)

        // Simulate Media3 auto-transitioning when episode finishes
        controller.onMediaItemTransition()
        runCurrent()

        assertFalse(controller.state.value.isActive)
        assertEquals(1, hooks.pauseCount)
        assertEquals(0L, hooks.lastRewindMs)
        assertEquals(1f, hooks.currentVolume, 0.001f)
    }
}
