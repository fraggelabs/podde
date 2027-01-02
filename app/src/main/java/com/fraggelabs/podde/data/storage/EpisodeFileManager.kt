package com.fraggelabs.podde.data.storage

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class EpisodeFileManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    val episodesRootDir: File
        get() = File(context.filesDir, "episodes").apply { mkdirs() }

    fun targetFile(podcastId: Long, episodeId: Long, mimeType: String, audioUrl: String): File {
        val dir = File(episodesRootDir, podcastId.toString()).apply { mkdirs() }
        val ext = resolveExtension(mimeType, audioUrl)
        return File(dir, "$episodeId.$ext")
    }

    fun tempFile(target: File): File = File(target.parentFile, "${target.name}.tmp")

    fun deleteFile(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        val rootCanonical = runCatching { episodesRootDir.canonicalPath }.getOrNull() ?: return false
        val file = File(path)
        val fileCanonical = runCatching { file.canonicalPath }.getOrNull() ?: return false
        // Strictly confine deletions inside private episodesRootDir (path-traversal defense)
        if (!fileCanonical.startsWith(rootCanonical + File.separator)) {
            return false
        }
        val tmp = tempFile(file)
        if (tmp.exists()) tmp.delete()
        return if (file.exists()) file.delete() else false
    }

    fun deletePodcastFiles(podcastId: Long) {
        val dir = File(episodesRootDir, podcastId.toString())
        if (dir.exists()) {
            dir.deleteRecursively()
        }
    }

    /**
     * Deletes both finished and partial `.tmp` files for a specific episode,
     * even if `localFilePath` was not yet persisted in Room.
     */
    fun deleteEpisodeFiles(podcastId: Long, episodeId: Long) {
        val dir = File(episodesRootDir, podcastId.toString())
        if (!dir.exists()) return
        val prefix = "$episodeId."
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.startsWith(prefix)) {
                file.delete()
            }
        }
    }

    fun deleteAllDownloads() {
        if (episodesRootDir.exists()) {
            episodesRootDir.listFiles()?.forEach { it.deleteRecursively() }
        }
    }

    fun calculateTotalDownloadedBytes(): Long {
        if (!episodesRootDir.exists()) return 0L
        return episodesRootDir.walkTopDown()
            .filter { it.isFile && !it.name.endsWith(".tmp") }
            .sumOf { it.length() }
    }

    /**
     * Removes stray files not tracked by any DOWNLOADED episode row, plus stale .tmp files.
     */
    fun sweepOrphanFiles(validPaths: Set<String>, nowMs: Long = System.currentTimeMillis()): Int {
        if (!episodesRootDir.exists()) return 0
        var removed = 0
        val staleTmpCutoff = nowMs - STALE_TMP_AGE_MS

        episodesRootDir.walkBottomUp().forEach { file ->
            if (file == episodesRootDir) return@forEach
            if (file.isDirectory) {
                if (file.listFiles().isNullOrEmpty()) {
                    file.delete()
                }
            } else if (file.name.endsWith(".tmp")) {
                if (file.lastModified() < staleTmpCutoff && file.delete()) {
                    removed++
                }
            } else if (file.absolutePath !in validPaths) {
                if (file.delete()) removed++
            }
        }
        return removed
    }

    companion object {
        private const val STALE_TMP_AGE_MS = 60L * 60L * 1000L // 1 hour

        fun resolveExtension(mimeType: String, audioUrl: String): String {
            val lowerMime = mimeType.lowercase(Locale.US)
            return when {
                lowerMime.contains("mp4") || lowerMime.contains("m4a") || lowerMime.contains("aac") -> "m4a"
                lowerMime.contains("ogg") -> "ogg"
                lowerMime.contains("opus") -> "opus"
                lowerMime.contains("wav") -> "wav"
                else -> {
                    val path = audioUrl.substringBefore('?').lowercase(Locale.US)
                    when {
                        path.endsWith(".m4a") || path.endsWith(".mp4") -> "m4a"
                        path.endsWith(".ogg") -> "ogg"
                        path.endsWith(".opus") -> "opus"
                        path.endsWith(".aac") -> "aac"
                        else -> "mp3"
                    }
                }
            }
        }

        fun formatBytes(bytes: Long): String {
            if (bytes <= 0L) return "0 MB"
            val mb = bytes / (1024.0 * 1024.0)
            return if (mb >= 1024.0) {
                String.format(Locale.US, "%.2f GB", mb / 1024.0)
            } else if (mb >= 10.0) {
                String.format(Locale.US, "%.0f MB", mb)
            } else {
                String.format(Locale.US, "%.1f MB", mb)
            }
        }
    }
}
