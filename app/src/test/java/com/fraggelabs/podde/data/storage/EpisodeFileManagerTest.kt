package com.fraggelabs.podde.data.storage

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EpisodeFileManagerTest {

    @Test
    fun resolveExtensionAndFormatBytes_handleCommonAudioTypes() {
        assertEquals("m4a", EpisodeFileManager.resolveExtension("audio/mp4", "https://cdn.example.com/ep"))
        assertEquals("mp3", EpisodeFileManager.resolveExtension("audio/mpeg", "https://cdn.example.com/ep"))
        assertEquals("opus", EpisodeFileManager.resolveExtension("", "https://cdn.example.com/ep.opus?token=1"))
        assertEquals("0 MB", EpisodeFileManager.formatBytes(0L))
        assertEquals("1.5 MB", EpisodeFileManager.formatBytes((1.5 * 1024 * 1024).toLong()))
        assertEquals("1.50 GB", EpisodeFileManager.formatBytes((1.5 * 1024 * 1024 * 1024).toLong()))
    }

    @Test
    fun sweepOrphanFiles_removesUnreferencedAudioAndStalePartialsButKeepsValidDownloads() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = EpisodeFileManager(context)
        manager.deleteAllDownloads()

        val validFile = manager.targetFile(podcastId = 1L, episodeId = 10L, mimeType = "audio/mpeg", audioUrl = "a.mp3")
        validFile.writeBytes(ByteArray(2048))

        val orphanFile = manager.targetFile(podcastId = 2L, episodeId = 99L, mimeType = "audio/mpeg", audioUrl = "b.mp3")
        orphanFile.writeBytes(ByteArray(1024))

        val staleTmp = manager.tempFile(
            manager.targetFile(podcastId = 1L, episodeId = 11L, mimeType = "audio/mpeg", audioUrl = "c.mp3")
        )
        staleTmp.writeBytes(ByteArray(512))
        val now = 1_766_500_000_000L
        staleTmp.setLastModified(now - 2L * 60L * 60L * 1000L) // 2h old

        val activeTmp = manager.tempFile(
            manager.targetFile(podcastId = 1L, episodeId = 12L, mimeType = "audio/mpeg", audioUrl = "d.mp3")
        )
        activeTmp.writeBytes(ByteArray(512))
        activeTmp.setLastModified(now - 60_000L) // 1m old

        assertEquals(3072L, manager.calculateTotalDownloadedBytes())

        val removed = manager.sweepOrphanFiles(validPaths = setOf(validFile.absolutePath), nowMs = now)
        assertEquals(2, removed)
        assertTrue(validFile.exists())
        assertFalse(orphanFile.exists())
        assertFalse(staleTmp.exists())
        assertTrue(activeTmp.exists())
        assertEquals(2048L, manager.calculateTotalDownloadedBytes())
    }

    @Test
    fun deleteFile_refusesPathTraversalOutsideEpisodesRootDir() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = EpisodeFileManager(context)
        val outsideFile = File(context.filesDir, "sensitive_sibling.txt").apply {
            writeText("do not delete")
        }
        val traversalPath = File(manager.episodesRootDir, "../sensitive_sibling.txt").path

        assertFalse(manager.deleteFile(outsideFile.absolutePath))
        assertFalse(manager.deleteFile(traversalPath))
        assertTrue(outsideFile.exists())
        outsideFile.delete()
    }
}
