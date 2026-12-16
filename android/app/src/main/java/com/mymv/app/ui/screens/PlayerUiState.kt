package com.mymv.app.ui.screens

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * UI-only state for the player overlay. Keeping it in one @Stable holder makes
 * the composable easier to read and separates transient controls from playback
 * wiring (ExoPlayer, HLS, quality and progress sync).
 */
@Stable
internal class PlayerUiState(
    initialPosition: Double = 0.0,
    initialPlaying: Boolean = false,
    initialBuffering: Boolean = false,
) {
    var controls by mutableStateOf(true)
    var menu by mutableStateOf<String?>(null)
    var dragging by mutableStateOf<Double?>(null)
    var interaction by mutableIntStateOf(0)
    var showColors by mutableStateOf(false)
    var showHotspots by mutableStateOf(false)
    var playing by mutableStateOf(initialPlaying)
    var buffering by mutableStateOf(initialBuffering)
    var position by mutableDoubleStateOf(initialPosition)

    fun toggleControls() {
        controls = !controls
    }

    fun showControls() {
        controls = true
    }

    fun touch() {
        interaction++
    }
}
