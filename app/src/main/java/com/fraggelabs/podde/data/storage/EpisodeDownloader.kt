package com.fraggelabs.podde.data.storage

import com.fraggelabs.podde.core.database.dao.EpisodeDao
import com.fraggelabs.podde.core.database.entity.DownloadStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.FileOutputStream
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

@Singleton
class EpisodeDownloader @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val episodeDao: EpisodeDao,
    private val fileManager: EpisodeFileManager,
    private val progressStore: DownloadProgressStore
) {
    /**
     * Downloads an episode to private app storage with HTTP Range resume support.
     * Persists only state transitions in Room while emitting live progress via [DownloadProgressStore].
     */
    suspend fun downloadEpisode(
        episodeId: Long,
        onProgressNotification: (suspend (episodeTitle: String, progress: Float) -> Unit)? = null
    ): Boolean = withContext(Dispatchers.IO) {
        val episode = episodeDao.getById(episodeId) ?: return@withContext false
        if (!episode.audioUrl.startsWith("http://", ignoreCase = true) &&
            !episode.audioUrl.startsWith("https://", ignoreCase = true)
        ) {
            return@withContext false
        }

        // Skip if already downloaded and file is intact
        val existingPath = episode.localFilePath
        if (episode.downloadStatus == DownloadStatus.DOWNLOADED &&
            !existingPath.isNullOrBlank() &&
            java.io.File(existingPath).let { it.exists() && it.length() > 0L }
        ) {
            return@withContext true
        }

        val targetFile = fileManager.targetFile(
            podcastId = episode.podcastId,
            episodeId = episode.id,
            mimeType = episode.mimeType,
            audioUrl = episode.audioUrl
        )
        val tempFile = fileManager.tempFile(targetFile)

        episodeDao.updateDownloadState(
            episodeId = episodeId,
            status = DownloadStatus.DOWNLOADING,
            localFilePath = null,
            downloadedAt = null
        )
        progressStore.updateProgress(episodeId, 0f)

        try {
            val existingPartialBytes = if (tempFile.exists()) tempFile.length() else 0L
            val requestBuilder = Request.Builder().url(episode.audioUrl)
            if (existingPartialBytes > 0L) {
                requestBuilder.header("Range", "bytes=$existingPartialBytes-")
            }

            okHttpClient.newCall(requestBuilder.build()).execute().use { response ->
                if (!response.isSuccessful && response.code != 206) {
                    throw IOException("HTTP ${response.code} downloading ${episode.audioUrl}")
                }

                val isResumed = response.code == 206 && existingPartialBytes > 0L
                val startOffset = if (isResumed) existingPartialBytes else 0L
                val body = response.body
                val contentLength = body.contentLength()
                val totalBytes = when {
                    contentLength > 0L -> startOffset + contentLength
                    episode.audioSizeBytes > 0L -> episode.audioSizeBytes
                    else -> -1L
                }

                body.byteStream().use { input ->
                    FileOutputStream(tempFile, isResumed).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var downloadedBytes = startOffset
                        var lastEmitTimeMs = 0L

                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            downloadedBytes += read
                            if (downloadedBytes > MAX_DOWNLOAD_BYTES) {
                                throw IOException("Audio download exceeded maximum allowed size ($MAX_DOWNLOAD_BYTES bytes)")
                            }
                            output.write(buffer, 0, read)

                            val now = System.currentTimeMillis()
                            if (totalBytes > 0L && (now - lastEmitTimeMs) >= PROGRESS_EMIT_INTERVAL_MS) {
                                val fraction = (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                                progressStore.updateProgress(episodeId, fraction)
                                onProgressNotification?.invoke(episode.title, fraction)
                                lastEmitTimeMs = now
                            }
                        }
                        output.flush()
                    }
                }
            }

            if (targetFile.exists()) targetFile.delete()
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }

            progressStore.clearProgress(episodeId)
            episodeDao.updateDownloadState(
                episodeId = episodeId,
                status = DownloadStatus.DOWNLOADED,
                localFilePath = targetFile.absolutePath,
                downloadedAt = System.currentTimeMillis()
            )
            true
        } catch (e: Exception) {
            progressStore.clearProgress(episodeId)
            episodeDao.updateDownloadState(
                episodeId = episodeId,
                status = DownloadStatus.FAILED,
                localFilePath = null,
                downloadedAt = null
            )
            if (e is kotlinx.coroutines.CancellationException) throw e
            false
        }
    }

    companion object {
        private const val PROGRESS_EMIT_INTERVAL_MS = 200L
        private const val MAX_DOWNLOAD_BYTES = 1024L * 1024L * 1024L // 1 GB safety cap
    }
}
