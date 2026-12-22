package com.fraggelabs.podde.playback

import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.fraggelabs.podde.core.database.entity.DownloadStatus
import com.fraggelabs.podde.core.database.model.EpisodeWithPodcast
import java.io.File

object MediaItemMapper {
    fun EpisodeWithPodcast.toMediaItem(): MediaItem {
        val localFile = episode.localFilePath
            ?.takeIf { episode.downloadStatus == DownloadStatus.DOWNLOADED }
            ?.let { File(it) }
            ?.takeIf { it.exists() && it.length() > 0L }

        val mediaUri: Uri = if (localFile != null) {
            Uri.fromFile(localFile)
        } else if (episode.audioUrl.startsWith("http://", ignoreCase = true) ||
            episode.audioUrl.startsWith("https://", ignoreCase = true)
        ) {
            episode.audioUrl.toUri()
        } else {
            Uri.EMPTY
        }

        val artworkUri = effectiveArtworkUrl
            .takeIf {
                it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
            }
            ?.toUri()
        val metadata = MediaMetadata.Builder()
            .setTitle(episode.title)
            .setArtist(podcastTitle)
            .setAlbumTitle(podcastTitle)
            .setArtworkUri(artworkUri)
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .build()

        return MediaItem.Builder()
            .setMediaId(episode.id.toString())
            .setUri(mediaUri)
            .setMediaMetadata(metadata)
            .build()
    }
}
