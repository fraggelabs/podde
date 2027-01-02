package com.fraggelabs.podde.data.storage

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.fraggelabs.podde.core.database.PoddeDatabase
import com.fraggelabs.podde.core.database.entity.DownloadStatus
import com.fraggelabs.podde.core.database.entity.EpisodeEntity
import com.fraggelabs.podde.core.database.entity.PodcastEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EpisodeDownloaderTest {

    private lateinit var context: Context
    private lateinit var db: PoddeDatabase
    private lateinit var fileManager: EpisodeFileManager
    private lateinit var progressStore: DownloadProgressStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, PoddeDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        fileManager = EpisodeFileManager(context)
        fileManager.deleteAllDownloads()
        progressStore = DownloadProgressStore()
    }

    @After
    fun tearDown() {
        fileManager.deleteAllDownloads()
        db.close()
    }

    private suspend fun insertEpisode(guid: String = "ep-1"): Long {
        val podcastId = db.podcastDao().insert(
            PodcastEntity(
                feedUrl = "https://example.com/feed.xml",
                title = "Test Show",
                subscribedAt = 1_766_000_000_000L
            )
        )
        return db.episodeDao().upsertPreservingLocalState(
            listOf(
                EpisodeEntity(
                    podcastId = podcastId,
                    guid = guid,
                    title = "Test Episode",
                    audioUrl = "https://cdn.example.com/audio.mp3",
                    mimeType = "audio/mpeg",
                    publishedAt = 1_766_000_001_000L
                )
            )
        ).first()
    }

    @Test
    fun http416OnStalePartialFile_recoversCleanlyAndDownloadsFromZero() = runTest {
        val epId = insertEpisode("ep-416")
        val ep = db.episodeDao().getById(epId)!!
        val target = fileManager.targetFile(ep.podcastId, ep.id, ep.mimeType, ep.audioUrl)
        val tmp = fileManager.tempFile(target)
        tmp.writeBytes(ByteArray(128) { 0x55 })

        val calls = AtomicInteger(0)
        val payload = "REAL_AUDIO_PAYLOAD_1234567890".toByteArray()
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val attempt = calls.incrementAndGet()
                if (attempt == 1 && req.header("Range") != null) {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(416)
                        .message("Range Not Satisfiable")
                        .body(ByteArray(0).toResponseBody("text/plain".toMediaType()))
                        .build()
                } else {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("Content-Length", payload.size.toString())
                        .body(payload.toResponseBody("audio/mpeg".toMediaType()))
                        .build()
                }
            })
            .build()

        val downloader = EpisodeDownloader(client, db.episodeDao(), fileManager, progressStore)
        val ok = downloader.downloadEpisode(epId)

        assertTrue("Expected 416 recovery to succeed", ok)
        assertEquals(2, calls.get())
        val updated = db.episodeDao().getById(epId)!!
        assertEquals(DownloadStatus.DOWNLOADED, updated.downloadStatus)
        assertTrue(File(updated.localFilePath!!).readBytes().contentEquals(payload))
    }

    @Test
    fun coroutineCancellationMidDownload_resetsRoomStatusInsteadOfStuckDownloading() = runTest {
        val epId = insertEpisode("ep-cancel")
        val enteredStream = CompletableDeferred<Unit>()

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val slowSource = object : ForwardingSource(Buffer()) {
                    private var chunks = 0
                    override fun read(sink: Buffer, byteCount: Long): Long {
                        chunks++
                        if (chunks == 1) enteredStream.complete(Unit)
                        Thread.sleep(20L)
                        val chunk = ByteArray(16) { 1 }
                        sink.write(chunk)
                        return chunk.size.toLong()
                    }
                }.buffer()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(
                        object : okhttp3.ResponseBody() {
                            override fun contentType() = "audio/mpeg".toMediaType()
                            override fun contentLength() = 10_000L
                            override fun source(): BufferedSource = slowSource
                        }
                    )
                    .build()
            })
            .build()

        val downloader = EpisodeDownloader(client, db.episodeDao(), fileManager, progressStore)
        val job = launch {
            try {
                downloader.downloadEpisode(epId)
            } catch (_: CancellationException) {
                // Expected
            }
        }

        enteredStream.await()
        job.cancel()
        job.join()

        val afterCancel = db.episodeDao().getById(epId)!!
        assertEquals(
            "Cancelled download must reset to NOT_DOWNLOADED instead of staying stuck in DOWNLOADING",
            DownloadStatus.NOT_DOWNLOADED,
            afterCancel.downloadStatus
        )
        assertFalse(downloader.isActivelyDownloading(epId))
    }

    @Test
    fun truncatedResponse_marksFailedAndDoesNotSaveCorruptAudio() = runTest {
        val epId = insertEpisode("ep-trunc")
        val partialBytes = "SHORT".toByteArray()
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val buf = Buffer().write(partialBytes)
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(
                        object : okhttp3.ResponseBody() {
                            override fun contentType() = "audio/mpeg".toMediaType()
                            override fun contentLength() = 5000L // Claims 5000 bytes, sends only 5!
                            override fun source(): BufferedSource = buf
                        }
                    )
                    .build()
            })
            .build()

        val downloader = EpisodeDownloader(client, db.episodeDao(), fileManager, progressStore)
        val ok = downloader.downloadEpisode(epId)

        assertFalse(ok)
        val updated = db.episodeDao().getById(epId)!!
        assertEquals(DownloadStatus.FAILED, updated.downloadStatus)
    }
}
