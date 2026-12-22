package com.fraggelabs.podde.ui.player

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.palette.graphics.Palette
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Extracts a subtle dominant/muted accent color from the podcast artwork for
 * an atmospheric tonal wash behind the Now Playing screen.
 */
@Composable
fun rememberArtworkAccentColor(
    artworkUrl: String?,
    isDark: Boolean
): Color? {
    val context = LocalContext.current
    var extractedColor by remember(artworkUrl, isDark) { mutableStateOf<Color?>(null) }

    LaunchedEffect(artworkUrl, isDark) {
        if (artworkUrl.isNullOrBlank()) {
            extractedColor = null
            return@LaunchedEffect
        }
        extractedColor = extractSwatchColor(context, artworkUrl, isDark)
    }

    return extractedColor
}

private suspend fun extractSwatchColor(
    context: Context,
    url: String,
    isDark: Boolean
): Color? = withContext(Dispatchers.IO) {
    try {
        val loader = SingletonImageLoader.get(context)
        val request = ImageRequest.Builder(context)
            .data(url)
            .size(128, 128)
            .allowHardware(false)
            .build()
        val result = loader.execute(request) as? SuccessResult ?: return@withContext null
        val bitmap: Bitmap = result.image.toBitmap()
        val palette = Palette.from(bitmap).generate()
        val rgb = if (isDark) {
            palette.darkVibrantSwatch?.rgb
                ?: palette.vibrantSwatch?.rgb
                ?: palette.darkMutedSwatch?.rgb
                ?: palette.dominantSwatch?.rgb
        } else {
            palette.lightVibrantSwatch?.rgb
                ?: palette.vibrantSwatch?.rgb
                ?: palette.lightMutedSwatch?.rgb
                ?: palette.dominantSwatch?.rgb
        }
        rgb?.let { Color(it) }
    } catch (_: Exception) {
        null
    }
}
