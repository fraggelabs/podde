package com.fraggelabs.podde.core.designsystem.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.fraggelabs.podde.core.common.TimeFormatters
import kotlin.math.PI
import kotlin.math.sin

/**
 * Material 3 Expressive wavy audio seek bar.
 * Gently animates a fluid sine wave along the played track while playing,
 * and flattens smoothly into a calm line when paused or while scrubbing.
 */
@Composable
fun WavySeekBar(
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    onSeekFinished: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }

    val liveFraction = if (durationMs > 0L) {
        (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val displayedFraction = if (isScrubbing) scrubFraction else liveFraction
    val displayedPositionMs = if (isScrubbing && durationMs > 0L) {
        (scrubFraction * durationMs).toLong()
    } else {
        positionMs
    }
    val remainingMs = (durationMs - displayedPositionMs).coerceAtLeast(0L)

    val waveAmplitudeFactor by animateFloatAsState(
        targetValue = if (isPlaying && !isScrubbing) 1f else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "waveAmplitude"
    )
    val thumbHeight by animateDpAsState(
        targetValue = if (isScrubbing) 28.dp else 22.dp,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "thumbHeight"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "wavySeekPhase")
    val wavePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wavePhase"
    )

    val activeColor = MaterialTheme.colorScheme.primary
    val inactiveColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val thumbColor = MaterialTheme.colorScheme.primary

    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(36.dp)
                .pointerInput(durationMs) {
                    if (durationMs <= 0L) return@pointerInput
                    detectTapGestures { offset ->
                        val fraction = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        onSeekFinished((fraction * durationMs).toLong())
                    }
                }
                .pointerInput(durationMs) {
                    if (durationMs <= 0L) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            isScrubbing = true
                            scrubFraction = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            scrubFraction = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                        },
                        onDragEnd = {
                            val target = (scrubFraction * durationMs).toLong()
                            isScrubbing = false
                            onSeekFinished(target)
                        },
                        onDragCancel = {
                            isScrubbing = false
                        }
                    )
                }
        ) {
            val centerY = size.height / 2f
            val strokePx = 4.dp.toPx()
            val thumbWidthPx = 4.5.dp.toPx()
            val thumbHeightPx = thumbHeight.toPx()
            val thumbGapPx = 8.dp.toPx()
            val horizontalPadding = thumbWidthPx / 2f
            val trackWidth = (size.width - horizontalPadding * 2f).coerceAtLeast(1f)
            val thumbX = horizontalPadding + trackWidth * displayedFraction

            // 1. Inactive track to the right of the thumb
            val inactiveStart = (thumbX + thumbGapPx).coerceAtMost(size.width - horizontalPadding)
            if (inactiveStart < size.width - horizontalPadding) {
                drawLine(
                    color = inactiveColor,
                    start = Offset(inactiveStart, centerY),
                    end = Offset(size.width - horizontalPadding, centerY),
                    strokeWidth = strokePx,
                    cap = StrokeCap.Round
                )
            }

            // 2. Active expressive wavy track to the left of the thumb
            val activeEnd = (thumbX - thumbGapPx).coerceAtLeast(horizontalPadding)
            if (activeEnd > horizontalPadding) {
                val maxAmpPx = 3.5.dp.toPx() * waveAmplitudeFactor
                val wavelengthPx = 28.dp.toPx()
                val path = Path()
                val stepPx = 2.dp.toPx()
                var x = horizontalPadding
                var first = true
                while (x <= activeEnd) {
                    val angle = ((x - horizontalPadding) / wavelengthPx) * (2.0 * PI).toFloat() - wavePhase
                    // Smoothly taper amplitude near start and thumb edges for a crisp connection
                    val edgeTaper = ((activeEnd - x) / 14.dp.toPx()).coerceIn(0f, 1f)
                    val y = centerY + sin(angle) * maxAmpPx * edgeTaper
                    if (first) {
                        path.moveTo(x, y)
                        first = false
                    } else {
                        path.lineTo(x, y)
                    }
                    x += stepPx
                }
                path.lineTo(activeEnd, centerY)
                drawPath(
                    path = path,
                    color = activeColor,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
            }

            // 3. Expressive vertical pill thumb
            drawRoundRect(
                color = thumbColor,
                topLeft = Offset(thumbX - thumbWidthPx / 2f, centerY - thumbHeightPx / 2f),
                size = Size(thumbWidthPx, thumbHeightPx),
                cornerRadius = CornerRadius(thumbWidthPx / 2f, thumbWidthPx / 2f)
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = TimeFormatters.formatTimestamp(displayedPositionMs),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = if (durationMs > 0L) "-${TimeFormatters.formatTimestamp(remainingMs)}" else "--:--",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
