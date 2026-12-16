package com.mymv.app.ui.screens

import android.os.SystemClock
import android.text.format.Formatter
import com.mymv.app.network.PlaybackTraffic
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.mymv.app.network.VideoItem
import kotlinx.coroutines.delay

@Composable
internal fun PlaybackHeader(
    title: String,
    quality: String,
    fullscreen: Boolean,
    showStats: Boolean,
    onToggleStats: () -> Unit,
    onInfo: () -> Unit,
    onLock: () -> Unit,
    onFullscreen: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().background(
            Brush.verticalGradient(listOf(Color.Black.copy(alpha = .84f), Color.Transparent))
        ).padding(start = 12.dp, end = 4.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title, modifier = Modifier.weight(1f), color = Color.White,
            style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        Text(
            quality, color = Color.White, fontSize = 11.sp, maxLines = 1,
            modifier = Modifier.padding(start = 8.dp)
                .background(Color.Black.copy(alpha = .5f), MaterialTheme.shapes.small)
                .padding(horizontal = 6.dp, vertical = 2.dp)
        )
        IconButton(onClick = onLock) { Icon(Icons.Default.LockOpen, "锁定播放控件", tint = Color.White) }
        IconToggleButton(checked = showStats, onCheckedChange = { onToggleStats() }) {
            Icon(Icons.Default.Equalizer, "播放调试信息", tint = if (showStats) Color(0xFF67E8F9) else Color.White)
        }
        IconButton(onClick = onInfo) { Icon(Icons.Default.Info, "视频详情", tint = Color.White) }
        IconButton(onClick = onFullscreen) {
            Icon(
                if (fullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                if (fullscreen) "退出全屏" else "全屏播放", tint = Color.White
            )
        }
    }
}

@Composable
internal fun PlaybackStats(player: ExoPlayer, quality: String, controls: Boolean, traffic: PlaybackTraffic) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val report by produceState("", player, lifecycle, traffic, quality) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var lastTime = SystemClock.elapsedRealtime()
            var lastBytes = traffic.bytes
            var first = true
            while (true) {
                val now = SystemClock.elapsedRealtime()
                val bytes = traffic.bytes
                val rate = (bytes - lastBytes) * 1000.0 / (now - lastTime).coerceAtLeast(1L)
                val network = when {
                    first -> "—"
                    rate >= 1_000_000 -> "%.2f MB/s".format(rate / 1_000_000)
                    else -> "%.1f KB/s".format(rate / 1000)
                }
                first = false
                lastBytes = bytes
                lastTime = now
                val size = player.videoSize
                val resolution = if (size.width > 0 && size.height > 0) "${size.width}×${size.height}" else "—"
                val dropped = player.videoDecoderCounters?.let {
                    it.ensureUpdated()
                    it.droppedBufferCount.toString()
                } ?: "—"
                val state = when {
                    player.playerError != null -> "错误"
                    player.playbackState == Player.STATE_ENDED -> "结束"
                    !player.playWhenReady -> "暂停"
                    player.isPlaying -> "播放"
                    else -> "加载"
                }
                val seconds = "%.1f".format(player.totalBufferedDuration / 1000.0)
                val memory = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val rss = runCatching {
                        java.io.File("/proc/self/status").useLines { lines ->
                            lines.firstOrNull { it.startsWith("VmRSS:") }?.substringAfter(":")
                                ?.trim()?.substringBefore(" ")?.toLongOrNull()
                        }
                    }.getOrNull()
                    if (rss != null) "内存 RSS ${rss / 1024} MiB" else Runtime.getRuntime().let {
                        "Java 堆 ${(it.totalMemory() - it.freeMemory()) / 1048576} MiB"
                    }
                }
                value = "$state  ${player.playbackParameters.speed}×\n$resolution  掉帧 $dropped\n缓冲 ${seconds}s\n网速 $network\n$memory"
                delay(1000)
            }
        }
    }
    Text(
        "$quality  $report", color = Color(0xFFCCFBF1), fontSize = 11.sp, lineHeight = 16.sp,
        modifier = Modifier.padding(start = 8.dp, top = if (controls) 50.dp else 8.dp)
            .background(Color.Black.copy(alpha = .74f), MaterialTheme.shapes.small)
            .padding(horizontal = 7.dp, vertical = 4.dp)
    )
}

@Composable
internal fun VideoInfoDialog(video: VideoItem, duration: Double, quality: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val path = video.videoPath?.takeIf { it.isNotBlank() }
    var copied by remember(path) { mutableStateOf(false) }
    val resolution = if (video.width > 0 && video.height > 0) "${video.width} × ${video.height}" else "—"
    val fileSize = if (video.fileSize > 0) Formatter.formatFileSize(context, video.fileSize) else "—"
    val rows = listOf(
        "当前画质" to quality,
        "时长" to if (duration > 0) formatTime(duration) else "—",
        "片源分辨率" to resolution,
        "视频编码" to video.videoCodec.orEmpty().ifBlank { "—" },
        "音频编码" to video.audioCodec.orEmpty().ifBlank { "—" },
        "文件大小" to fileSize,
        "发行日期" to video.releaseDate.orEmpty().ifBlank { "—" },
    )
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("视频详情") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(video.title, style = MaterialTheme.typography.titleMedium)
                HorizontalDivider()
                rows.forEach { (label, value) ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(value)
                    }
                }
                HorizontalDivider()
                Text("服务器文件路径", color = MaterialTheme.colorScheme.onSurfaceVariant)
                SelectionContainer { Text(path ?: "未提供", style = MaterialTheme.typography.bodySmall) }
            }
        },
        dismissButton = {
            if (path != null) TextButton(onClick = {
                clipboard.setText(AnnotatedString(path))
                copied = true
            }) { Text(if (copied) "已复制" else "复制路径") }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("关闭") } }
    )
}
