package com.mymv.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import com.mymv.app.data.ServerConfigStore
import com.mymv.app.network.ApiClient
import com.mymv.app.network.VideoItem
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.floor
import kotlin.random.Random

internal data class PreviewSegment(val startSeconds: Int, val durationSeconds: Int)

internal fun buildPreviewSegments(
    video: VideoItem,
    slots: Int,
    seconds: Int,
    preferHotspots: Boolean,
    random: Random = Random.Default,
): List<PreviewSegment> {
    val duration = video.duration.coerceAtLeast(0.0)
    val lastStart = floor((duration - seconds).coerceAtLeast(0.0)).toInt()

    val hotspotStarts = (if (preferHotspots) video.hotspots else emptyList())
        .map { it.timestampSec.toInt().coerceIn(0, lastStart) }
        .distinct()
        .sorted()

    // 随机抽取精彩点，再按时间排序。
    val picked = hotspotStarts.toMutableList()
    if (picked.size > slots) {
        for (i in 0 until slots) {
            val j = i + random.nextInt(picked.size - i)
            val tmp = picked[i]
            picked[i] = picked[j]
            picked[j] = tmp
        }
        while (picked.size > slots) picked.removeAt(picked.size - 1)
        picked.sort()
    }

    // 不足时随机补齐，尽量避免重叠。
    val randomStarts = mutableListOf<Int>()
    while (picked.size + randomStarts.size < slots) {
        var start = 0
        for (attempt in 0 until 20) {
            start = if (lastStart > 0) random.nextInt(lastStart + 1) else 0
            if (hotspotStarts.all { abs(it - start) >= maxOf(6, seconds) } && randomStarts.all { abs(it - start) >= maxOf(8, seconds) }) break
        }
        randomStarts += start
    }

    return (picked + randomStarts).map { PreviewSegment(it, seconds) }
}

@Composable
internal fun CardPreview(video: VideoItem, api: ApiClient) {
    val context = LocalContext.current
    // Read once per preview. Opening the settings dialog closes the active card.
    val segments = remember(video.id) {
        val store = ServerConfigStore(context)
        buildPreviewSegments(video, store.previewCount, store.previewSeconds, store.preferHotspots)
    }
    val totalSeconds = segments.sumOf { it.durationSeconds }
    val player = remember(video.id) {
        val buffer = DefaultLoadControl.Builder()
            .setBufferDurationsMs(2000, 6000, 500, 1000)
            .setBackBuffer(8000, true)
            .setPrioritizeTimeOverSizeThresholds(true).build()
        ExoPlayer.Builder(context).setMediaSourceFactory(api.mediaSourceFactory()).setLoadControl(buffer).build()
    }
    var status by remember(video.id) { mutableStateOf("正在加载预览") }
    var fallbackIndex by remember(video.id) { mutableIntStateOf(-1) }

    // Only one transcode may be active. Switch the lease at each clip boundary.
    LaunchedEffect(player, fallbackIndex) {
        if (fallbackIndex < 0) return@LaunchedEffect
        val segment = segments[fallbackIndex]
        val request = api.hlsSessions.open(video.id, "480p", segment.startSeconds) { result ->
            result.onSuccess { url ->
                player.setMediaItem(MediaItem.fromUri(url))
                player.prepare()
                player.play()
            }.onFailure { status = "预览加载失败" }
        }
        try {
            while (true) {
                delay(100)
                if (player.currentPosition >= segment.durationSeconds * 1000L ||
                    player.playbackState == Player.STATE_ENDED
                ) {
                    val next = (fallbackIndex + 1) % segments.size
                    if (segments.all { it == segment }) {
                        player.seekTo(0L)
                        player.play()
                    } else {
                        player.stop()
                        player.clearMediaItems()
                        fallbackIndex = next
                        break
                    }
                }
            }
        } finally {
            api.hlsSessions.release(request)
        }
    }

    DisposableEffect(player, video.id) {
        var directPlayback = true

        fun clipItem(uri: String, segment: PreviewSegment): MediaItem {
            val startMs = segment.startSeconds * 1000L
            return MediaItem.Builder()
                .setUri(uri)
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(startMs)
                        .setEndPositionMs(startMs + segment.durationSeconds * 1000L)
                        .build()
                )
                .build()
        }

        fun playDirect() {
            directPlayback = true
            status = "正在加载预览"
            player.repeatMode = Player.REPEAT_MODE_ALL
            player.setMediaItems(segments.map { clipItem(api.streamUrl(video.id), it) }, 0, 0L)
            player.prepare()
            player.play()
        }

        fun playFallbackHls() {
            directPlayback = false
            status = "正在加载 480P 预览"
            player.stop()
            player.clearMediaItems()
            player.repeatMode = Player.REPEAT_MODE_OFF
            fallbackIndex = 0
        }

        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                status = if (directPlayback) "静音预览 · ${totalSeconds}s 循环" else "480P 预览"
            }

            override fun onPlayerError(error: PlaybackException) {
                if (directPlayback) playFallbackHls() else status = "预览加载失败"
            }
        }

        player.volume = 0f
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
        player.addListener(listener)
        playDirect()

        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }

    Box(Modifier.fillMaxSize()) {
        VideoSurface(player, Modifier.fillMaxSize())
        Text(
            status,
            color = Color.White,
            modifier = Modifier.align(Alignment.BottomStart)
                .background(Color.Black.copy(alpha = .7f))
                .padding(horizontal = 5.dp),
        )
    }
}
