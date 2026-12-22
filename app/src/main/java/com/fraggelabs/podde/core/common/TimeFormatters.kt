package com.fraggelabs.podde.core.common

import android.content.Context
import com.fraggelabs.podde.R
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

object TimeFormatters {

    fun formatDurationHuman(durationMs: Long): String {
        if (durationMs <= 0L) return ""
        val totalMinutes = (durationMs / 60_000L).coerceAtLeast(1L)
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        return when {
            hours > 0L && minutes > 0L -> "${hours}h ${minutes}m"
            hours > 0L -> "${hours}h"
            else -> "${minutes}m"
        }
    }

    fun formatTimestamp(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val totalSeconds = clamped / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    fun formatRemainingHuman(
        context: Context,
        durationMs: Long,
        positionMs: Long
    ): String {
        if (durationMs <= 0L) return ""
        val remaining = (durationMs - positionMs).coerceAtLeast(0L)
        if (remaining <= 0L) return context.getString(R.string.duration_played)
        val formatted = formatDurationHuman(remaining)
        return if (positionMs >= 5_000L) {
            context.getString(R.string.duration_left, formatted)
        } else {
            formatted
        }
    }

    fun formatPublishedDate(
        context: Context,
        epochMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        if (epochMs <= 0L) return ""
        val locale = context.resources.configuration.locales[0] ?: Locale.getDefault()
        val zone = ZoneId.systemDefault()
        val pubDate = Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val daysBetween = ChronoUnit.DAYS.between(pubDate, today)
        return when {
            daysBetween == 0L -> context.getString(R.string.date_today)
            daysBetween == 1L -> context.getString(R.string.date_yesterday)
            daysBetween in 2L..6L -> context.getString(R.string.date_days_ago, daysBetween)
            pubDate.year == today.year -> pubDate.format(DateTimeFormatter.ofPattern("MMM d", locale))
            else -> pubDate.format(DateTimeFormatter.ofPattern("MMM d, yyyy", locale))
        }
    }

    fun stripHtml(html: String): String {
        if (html.isBlank()) return ""
        return html
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("</p>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]+>"), "")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&nbsp;", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
