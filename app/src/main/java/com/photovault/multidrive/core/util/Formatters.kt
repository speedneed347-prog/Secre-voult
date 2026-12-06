package com.photovault.multidrive.core.util

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow

object Formatters {
    fun formatBytes(bytes: Long?): String {
        if (bytes == null || bytes < 0L) return "Unknown"
        if (bytes < 1024L) return "$bytes B"
        val exp = (ln(bytes.toDouble()) / ln(1024.0)).toInt().coerceAtMost(4)
        val unit = "KMGT"[exp - 1]
        val value = bytes / 1024.0.pow(exp.toDouble())
        return String.format(Locale.US, "%.1f %sB", value, unit)
    }

    fun formatDuration(durationMs: Long?): String {
        if (durationMs == null || durationMs <= 0L) return ""
        val totalSeconds = durationMs / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    fun formatDateGroupHeader(timestampMs: Long, locale: Locale = Locale.getDefault()): String {
        val nowCal = Calendar.getInstance()
        val targetCal = Calendar.getInstance().apply { timeInMillis = timestampMs }
        val sameYear = nowCal.get(Calendar.YEAR) == targetCal.get(Calendar.YEAR)
        val dayDiff = nowCal.get(Calendar.DAY_OF_YEAR) - targetCal.get(Calendar.DAY_OF_YEAR)
        if (sameYear && dayDiff == 0) {
            return if (locale.language == "bn") "আজ" else "Today"
        }
        if (sameYear && dayDiff == 1) {
            return if (locale.language == "bn") "গতকাল" else "Yesterday"
        }
        val pattern = if (sameYear) "EEE, d MMM" else "d MMM yyyy"
        return SimpleDateFormat(pattern, locale).format(Date(timestampMs))
    }

    fun formatTimestamp(timestampMs: Long?, locale: Locale = Locale.getDefault()): String {
        if (timestampMs == null || timestampMs <= 0L) return "—"
        return SimpleDateFormat("d MMM yyyy, HH:mm", locale).format(Date(timestampMs))
    }

    fun shortSha256(hash: String): String {
        if (hash.length <= 16) return hash
        return "${hash.take(8)}…${hash.takeLast(8)}"
    }
}
