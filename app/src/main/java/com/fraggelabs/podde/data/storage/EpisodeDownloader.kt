package com.fraggelabs.podde.data.storage

import com.fraggelabs.podde.core.database.dao.EpisodeDao
import com.fraggelabs.podde.core.database.entity.DownloadStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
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
    private val activeCalls = ConcurrentHashMap<Long, Call>()
    private val activeEpisodeIds: MutableSet<Long> = ConcurrentHashMap.newKeySet()
    private val cancelledByUserIds: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    fun isActivelyDownloading(episodeId: Long): Boolean = episodeId in activeEpisodeIds

    fun cancelDownload(episodeId: Long) {
        cancelledByUserIds.add(episodeId)
        activeCalls.remove(episodeId)?.cancel()
        progressStore.clearProgress(episodeId)
    }

    fun cancelAllDownloads() {
        val ids = activeEpisodeIds.toList()
        ids.forEach { cancelledByUserIds.add(it) }
        activeCalls.values.forEach { it.cancel() }
        activeCalls.clear()
        ids.forEach { progressStore.clearProgress(it) }
    }

    /**
     * Downloads an episode to private app storage with HTTP Range resume support,
     * instant cancellation, HTTP 416 recovery, integrity validation, and NonCancellable
     * Room cleanup so episodes never get stuck in DOWNLOADING.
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
            File(existingPath).let { it.exists() && it.length() > 0L }
        ) {
            return@withContext true
        }

        // Avoid duplicate concurrent downloads for the same episode
        if (!activeEpisodeIds.add(episodeId)) {
            return@withContext false
        }
        cancelledByUserIds.remove(episodeId)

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
            streamToTempFile(
                episodeId = episodeId,
                episodeTitle = episode.title,
                audioUrl = episode.audioUrl,
                fallbackAudioSizeBytes = episode.audioSizeBytes,
                tempFile = tempFile,
                allowRangeResume = true,
                onProgressNotification = onProgressNotification
            )

            if (episodeId in cancelledByUserIds) {
                tempFile.delete()
                resetStatusNonCancellable(episodeId, DownloadStatus.NOT_DOWNLOADED)
                return@withContext false
            }

            if (targetFile.exists()) targetFile.delete()
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }

            progressStore.clearProgress(episodeId)
            withContext(NonCancellable) {
                episodeDao.updateDownloadState(
                    episodeId = episodeId,
                    status = DownloadStatus.DOWNLOADED,
                    localFilePath = targetFile.absolutePath,
                    downloadedAt = System.currentTimeMillis()
                )
            }
            true
        } catch (ce: CancellationException) {
            progressStore.clearProgress(episodeId)
            resetStatusNonCancellable(episodeId, DownloadStatus.NOT_DOWNLOADED)
            throw ce
        } catch (_: Exception) {
            progressStore.clearProgress(episodeId)
            val coroutineCancelled = !coroutineContext.isActive
            val userCancelled = cancelledByUserIds.remove(episodeId)
            if (coroutineCancelled || userCancelled) {
                if (userCancelled) tempFile.delete()
                resetStatusNonCancellable(episodeId, DownloadStatus.NOT_DOWNLOADED)
                if (coroutineCancelled) {
                    throw CancellationException("Download cancelled")
                }
            } else {
                resetStatusNonCancellable(episodeId, DownloadStatus.FAILED)
            }
            false
        } finally {
            activeCalls.remove(episodeId)
            activeEpisodeIds.remove(episodeId)
            cancelledByUserIds.remove(episodeId)
        }
    }

    private suspend fun streamToTempFile(
        episodeId: Long,
        episodeTitle: String,
        audioUrl: String,
        fallbackAudioSizeBytes: Long,
        tempFile: File,
        allowRangeResume: Boolean,
        onProgressNotification: (suspend (episodeTitle: String, progress: Float) -> Unit)?
    ) {
        val existingPartialBytes = if (allowRangeResume && tempFile.exists()) tempFile.length() else 0L
        val requestBuilder = Request.Builder().url(audioUrl)
        if (existingPartialBytes > 0L) {
            requestBuilder.header("Range", "bytes=$existingPartialBytes-")
        }

        val call = okHttpClient.newCall(requestBuilder.build())
        activeCalls[episodeId] = call
        val cancelHandle = coroutineContext.job.invokeOnCompletion { cause ->
            if (cause != null) call.cancel()
        }

        try {
            if (episodeId in cancelledByUserIds) {
                call.cancel()
                throw IOException("Download cancelled by user")
            }

            val shouldRetryFromZero = call.execute().use { response ->
                // Recover cleanly from HTTP 416 (stale/oversized partial file or dynamic ad-injected CDN)
                if (response.code == 416 && allowRangeResume && existingPartialBytes > 0L) {
                    tempFile.delete()
                    return@use true
                }
                if (!response.isSuccessful && response.code != 206) {
                    throw IOException("HTTP ${response.code} downloading $audioUrl")
                }

                val isResumed = response.code == 206 && existingPartialBytes > 0L
                val startOffset = if (isResumed) existingPartialBytes else 0L
                val body = response.body
                val responseContentLength = body.contentLength()
                val totalBytes = when {
                    responseContentLength > 0L -> startOffset + responseContentLength
                    fallbackAudioSizeBytes > 0L -> fallbackAudioSizeBytes
                    else -> -1L
                }

                var bytesReadThisResponse = 0L
                var downloadedBytes = startOffset
                var lastEmitTimeMs = 0L

                body.byteStream().use { input ->
                    FileOutputStream(tempFile, isResumed).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            if (episodeId in cancelledByUserIds) {
                                throw IOException("Download cancelled by user")
                            }
                            val read = input.read(buffer)
                            if (read == -1) break
                            bytesReadThisResponse += read
                            downloadedBytes += read
                            if (downloadedBytes > MAX_DOWNLOAD_BYTES) {
                                throw IOException("Audio download exceeded maximum allowed size ($MAX_DOWNLOAD_BYTES bytes)")
                            }
                            output.write(buffer, 0, read)

                            val now = System.currentTimeMillis()
                            if (totalBytes > 0L && (now - lastEmitTimeMs) >= PROGRESS_EMIT_INTERVAL_MS) {
                                val fraction = (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                                progressStore.updateProgress(episodeId, fraction)
                                onProgressNotification?.invoke(episodeTitle, fraction)
                                lastEmitTimeMs = now
                            }
                        }
                        output.flush()
                    }
                }

                if (downloadedBytes <= 0L) {
                    throw IOException("Downloaded empty audio file from $audioUrl")
                }
                if (responseContentLength > 0L && bytesReadThisResponse < responseContentLength) {
                    throw IOException(
                        "Incomplete download: received $bytesReadThisResponse of $responseContentLength bytes"
                    )
                }
                false
            }

            if (shouldRetryFromZero) {
                streamToTempFile(
                    episodeId = episodeId,
                    episodeTitle = episodeTitle,
                    audioUrl = audioUrl,
                    fallbackAudioSizeBytes = fallbackAudioSizeBytes,
                    tempFile = tempFile,
                    allowRangeResume = false,
                    onProgressNotification = onProgressNotification
                )
            }
        } finally {
            cancelHandle.dispose()
            activeCalls.remove(episodeId, call)
        }
    }

    private suspend fun resetStatusNonCancellable(episodeId: Long, status: DownloadStatus) {
        withContext(NonCancellable) {
            val current = episodeDao.getById(episodeId)
            if (current != null && current.downloadStatus != DownloadStatus.DOWNLOADED) {
                episodeDao.updateDownloadState(
                    episodeId = episodeId,
                    status = status,
                    localFilePath = null,
                    downloadedAt = null
                )
            }
        }
    }

    companion object {
        private const val PROGRESS_EMIT_INTERVAL_MS = 200L
        private const val MAX_DOWNLOAD_BYTES = 1024L * 1024L * 1024L // 1 GB safety cap
    }
}
