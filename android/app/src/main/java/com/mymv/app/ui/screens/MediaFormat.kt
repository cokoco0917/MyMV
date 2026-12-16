package com.mymv.app.ui.screens

import androidx.compose.ui.graphics.Color

internal fun formatHms(sec: Double): String {
    val s = sec.toInt().coerceAtLeast(0)
    return "%02d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60)
}

internal fun formatTime(sec: Double): String {
    val s = sec.toInt().coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val rem = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, rem) else "%02d:%02d".format(m, rem)
}

internal fun resolutionBadge(width: Int, height: Int): String {
    val shortSide = minOf(width, height)
    return when {
        shortSide >= 2000 -> "2160p"
        shortSide >= 1000 -> "1080p"
        shortSide >= 700 -> "720p"
        shortSide >= 400 -> "480p"
        else -> "360p"
    }
}

internal fun parseHexColor(hex: String): Color {
    return try {
        Color(android.graphics.Color.parseColor(hex))
    } catch (_: Exception) {
        Color(0xFF3B82F6)
    }
}
