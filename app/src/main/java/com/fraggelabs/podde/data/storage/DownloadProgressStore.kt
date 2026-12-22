package com.fraggelabs.podde.data.storage

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/**
 * In-memory reactive store for active episode download progress (0f..1f).
 * Intentionally kept outside Room so 250ms progress ticks never trigger SQLite
 * Flow invalidations across unrelated lists.
 */
@Singleton
class DownloadProgressStore @Inject constructor() {
    private val _progressByEpisodeId = MutableStateFlow<Map<Long, Float>>(emptyMap())
    val progressByEpisodeId: StateFlow<Map<Long, Float>> = _progressByEpisodeId.asStateFlow()

    fun updateProgress(episodeId: Long, progress: Float) {
        val clamped = progress.coerceIn(0f, 1f)
        _progressByEpisodeId.update { current -> current + (episodeId to clamped) }
    }

    fun clearProgress(episodeId: Long) {
        _progressByEpisodeId.update { current ->
            if (episodeId in current) current - episodeId else current
        }
    }
}
