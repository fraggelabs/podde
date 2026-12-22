package com.fraggelabs.podde.ui.player

import androidx.lifecycle.ViewModel
import com.fraggelabs.podde.playback.PlaybackController
import com.fraggelabs.podde.playback.PlaybackUiState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

@HiltViewModel
class PlayerViewModel @Inject constructor(
    private val playbackController: PlaybackController
) : ViewModel() {

    val uiState: StateFlow<PlaybackUiState> = playbackController.uiState

    fun playEpisode(episodeId: Long) = playbackController.playEpisode(episodeId)
    fun togglePlayPause() = playbackController.togglePlayPause()
    fun seekTo(positionMs: Long) = playbackController.seekTo(positionMs)
    fun skipBack() = playbackController.skipBack()
    fun skipForward() = playbackController.skipForward()
    fun setPlaybackSpeed(speed: Float) = playbackController.setPlaybackSpeed(speed)
    fun startSleepTimer(minutes: Int) = playbackController.startSleepTimer(minutes)
    fun startSleepTimerEndOfEpisode() = playbackController.startSleepTimerEndOfEpisode()
    fun extendSleepTimer(minutes: Int = 5) = playbackController.extendSleepTimer(minutes)
    fun cancelSleepTimer() = playbackController.cancelSleepTimer()
}
