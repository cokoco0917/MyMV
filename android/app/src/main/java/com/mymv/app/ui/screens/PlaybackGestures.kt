package com.mymv.app.ui.screens

import android.media.AudioManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Full-screen gesture layer: tap toggles controls, double tap plays/pauses,
 * long press boosts, horizontal drag previews/seek and vertical drag changes
 * screen brightness or media volume. It owns transient gesture state so the viewport does not
 * need to.
 */
@Composable
internal fun PlayerGestureSurface(
    player: Player,
    offset: Double,
    duration: Double,
    brightness: Float,
    swipes: Boolean,
    onPreview: (Double?) -> Unit,
    onTap: () -> Unit,
    onDoubleTap: () -> Unit,
    onInteraction: () -> Unit,
    onSeek: (Double) -> Unit,
    onBrightness: (Float) -> Unit,
    onBoostStart: () -> Unit,
    onBoostEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val audio = LocalContext.current.getSystemService(AudioManager::class.java)
    val stream = AudioManager.STREAM_MUSIC
    var volume by remember { mutableStateOf<Float?>(null) }
    val previewNow by rememberUpdatedState(onPreview)
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var dragSeek by remember { mutableStateOf<Double?>(null) }
    var dragBrightness by remember { mutableStateOf<Float?>(null) }
    val durationNow by rememberUpdatedState(duration)
    val offsetNow by rememberUpdatedState(offset)
    val seekNow by rememberUpdatedState(onSeek)
    val brightnessValueNow by rememberUpdatedState(brightness)
    val brightnessChangeNow by rememberUpdatedState(onBrightness)
    val boostEndNow by rememberUpdatedState(onBoostEnd)

    Box(
        modifier
            .onSizeChanged { viewportSize = it }
            .pointerInput(player) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { onDoubleTap() },
                    onPress = {
                        coroutineScope {
                            var boosting = false
                            val boostJob = launch {
                                delay(viewConfiguration.longPressTimeoutMillis)
                                boosting = true
                                onBoostStart()
                            }
                            try { tryAwaitRelease() } finally {
                                boostJob.cancel()
                                if (boosting) boostEndNow()
                            }
                        }
                    }
                )
            }
            .pointerInput(player, swipes) {
                if (!swipes) return@pointerInput
                var mode = 0 // 横滑进度，左侧亮度，右侧音量
                var right = false
                var initialVolume = 0
                val maxVolume = audio.getStreamMaxVolume(stream).coerceAtLeast(1)
                var accumulatedX = 0f
                var accumulatedY = 0f
                var startPosition = 0.0
                var startBrightness = 0.5f
                fun clearPreview() {
                    previewNow(null)
                    volume = null
                    dragSeek = null
                    dragBrightness = null
                }
                detectDragGestures(
                    onDragStart = {
                        mode = 0
                        right = it.x >= viewportSize.width / 2f
                        initialVolume = audio.getStreamVolume(stream)
                        accumulatedX = 0f
                        accumulatedY = 0f
                        startPosition = offsetNow + player.currentPosition.coerceAtLeast(0L) / 1000.0
                        startBrightness = brightnessValueNow
                        boostEndNow()
                        onInteraction()
                    },
                    onDragEnd = {
                        if (mode == 1) dragSeek?.let { seekNow(it) }
                        clearPreview()
                    },
                    onDragCancel = ::clearPreview,
                    onDrag = { change, dragAmount ->
                        change.consume()
                        accumulatedX += dragAmount.x
                        accumulatedY += dragAmount.y
                        if (mode == 0 && (abs(accumulatedX) > 18f || abs(accumulatedY) > 18f)) {
                            mode = if (abs(accumulatedX) > abs(accumulatedY)) 1 else if (right) 3 else 2
                        }
                        if (mode == 1 && viewportSize.width > 0 && durationNow > 0) {
                            // 全屏一次横滑约 2 分钟，短片按片长收缩。
                            val range = minOf(maxOf(durationNow, 1.0), 120.0)
                            val target = (startPosition + accumulatedX / viewportSize.width * range)
                                .coerceIn(0.0, durationNow)
                            dragSeek = target
                            previewNow(target)
                        } else if (mode == 3 && viewportSize.height > 0) {
                            val level = (initialVolume - accumulatedY / viewportSize.height * maxVolume)
                                .coerceIn(0f, maxVolume.toFloat()).roundToInt()
                            if (!audio.isVolumeFixed && level != audio.getStreamVolume(stream)) {
                                try { audio.setStreamVolume(stream, level, 0) } catch (_: SecurityException) { }
                            }
                            volume = audio.getStreamVolume(stream).toFloat() / maxVolume
                        } else if (mode == 2 && viewportSize.height > 0) {
                            val next = (startBrightness - accumulatedY / viewportSize.height)
                                .coerceIn(0.05f, 1f)
                            dragBrightness = next
                            brightnessChangeNow(next)
                        }
                    }
                )
            }
            .semantics { contentDescription = "视频画面" }
    ) {
        dragSeek?.let { target ->
            val current = offsetNow + player.currentPosition.coerceAtLeast(0L) / 1000.0
            Row(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 18.dp)
                    .background(Color.Black.copy(alpha = .72f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    if (target >= current) Icons.Default.FastForward else Icons.Default.FastRewind,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    "${formatTime(target)} / ${formatTime(duration)}",
                    color = Color.White,
                    fontSize = 12.sp
                )
            }
        }
        (volume ?: dragBrightness)?.let { value ->
            Row(
                Modifier
                    .align(if (volume != null) Alignment.CenterEnd else Alignment.CenterStart)
                    .padding(horizontal = 16.dp)
                    .background(Color.Black.copy(alpha = .72f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    if (volume != null) Icons.AutoMirrored.Filled.VolumeUp else Icons.Default.BrightnessHigh,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
                Text("${(value * 100).toInt()}%", color = Color.White, fontSize = 12.sp)
            }
        }
    }
}
