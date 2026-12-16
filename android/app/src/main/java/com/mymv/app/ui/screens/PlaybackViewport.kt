package com.mymv.app.ui.screens

import android.graphics.RenderEffect
import android.os.Build
import android.view.LayoutInflater
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import androidx.media3.exoplayer.ExoPlayer
import com.mymv.app.network.PlaybackTraffic
import com.mymv.app.network.VideoItem
import com.mymv.app.R
import com.mymv.app.network.HotspotItem
import com.mymv.app.network.ThumbInfo
import kotlinx.coroutines.delay

@Composable
internal fun VideoSurface(player: Player, modifier: Modifier = Modifier, aspect: String = "contain") {
    AndroidView(
        factory = { LayoutInflater.from(it).inflate(R.layout.video_surface, null) as PlayerView },
        update = {
            if (it.player !== player) it.player = player
            it.resizeMode = when (aspect) {
                "cover" -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                "contain" -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                else -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL
            }
        },
        onRelease = { it.player = null },
        modifier = modifier
    )
}

internal val qualityLabels = linkedMapOf(
    "direct" to "原画", "remux" to "重封装", "2160p" to "4K", "1080p" to "1080P", "720p" to "720P", "480p" to "480P"
)

@Composable
internal fun PlaybackViewport(
    player: ExoPlayer,
    video: VideoItem?,
    showStats: Boolean,
    traffic: PlaybackTraffic,
    onToggleStats: () -> Unit,
    offset: Double,
    duration: Double,
    quality: String,
    allowRemux: Boolean,
    speed: Float,
    locked: Boolean,
    onLock: (Boolean) -> Unit,
    swipes: Boolean,
    aspect: String,
    onAspect: (String) -> Unit,
    fullscreen: Boolean,
    colors: ColorAdjustments,
    brightness: Float,
    thumbInfo: ThumbInfo?,
    thumbBitmap: ImageBitmap?,
    showPauseIndicator: Boolean,
    showBuffering: Boolean,
    controlsHideSeconds: Int,
    onColorsChange: (ColorAdjustments) -> Unit,
    onBrightnessChange: (Float) -> Unit,
    onFullscreen: () -> Unit,
    onSeek: (Double) -> Unit,
    onQuality: (String) -> Unit,
    onSpeed: (Float) -> Unit,
    onHotspot: () -> Unit,
    hotspots: List<HotspotItem>,
    onSeekHotspot: (HotspotItem) -> Unit,
    onDeleteHotspot: (HotspotItem) -> Unit,
    onEditHotspot: (HotspotItem, Double) -> Unit,
    abPointA: Double?,
    abPointB: Double?,
    abLoopEnabled: Boolean,
    onSetA: (Double?) -> Unit,
    onSetB: (Double?) -> Unit,
    onToggleAb: () -> Unit,
    onBoostStart: () -> Unit,
    onBoostEnd: () -> Unit,
    modifier: Modifier = Modifier
) {
    val qualityLabel = qualityLabels.getValue(quality)
    val ui = remember(fullscreen) {
        PlayerUiState(
            initialPosition = offset,
            initialPlaying = player.playWhenReady && player.playbackState != Player.STATE_ENDED,
            initialBuffering = player.playbackState == Player.STATE_BUFFERING,
        )
    }
    fun togglePlayback() {
        if (player.playbackState == Player.STATE_ENDED) { onSeek(0.0); player.play() }
        else if (player.playWhenReady) player.pause() else player.play()
        ui.interaction++
    }
    DisposableEffect(player, ui) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                ui.playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED
                ui.buffering = player.playbackState == Player.STATE_BUFFERING
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    LaunchedEffect(ui, ui.controls, offset, ui.dragging != null) {
        while (ui.controls && ui.dragging == null) {
            ui.position = offset + player.currentPosition.coerceAtLeast(0L) / 1000.0
            delay(200)
        }
    }
    LaunchedEffect(ui.controls, ui.playing, ui.menu, ui.dragging != null, ui.interaction, ui.showColors, ui.showHotspots) {
        // Do not auto-hide while the colour panel is open, otherwise the sliders
        // disappear mid-drag.
        if (ui.controls && ui.playing && ui.menu == null && ui.dragging == null && !ui.showColors && !ui.showHotspots) {
            delay(controlsHideSeconds * 1000L)
            ui.controls = false
        }
    }
    Box(modifier.background(Color.Black)) {
        val colorFilter = remember(colors) { colors.toColorFilter() }
        val videoModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && colorFilter != null) {
            Modifier.graphicsLayer {
                renderEffect = RenderEffect.createColorFilterEffect(colorFilter).asComposeRenderEffect()
            }
        } else {
            Modifier
        }
        val modes = mapOf("contain" to "适应", "cover" to "铺满", "16:9" to "16:9", "4:3" to "4:3", "21:9" to "21:9")
        val ratio = when (aspect) {
            "16:9" -> 16f / 9
            "4:3" -> 4f / 3
            "21:9" -> 21f / 9
            else -> null
        }
        val frame = if (ratio == null) Modifier.fillMaxSize() else Modifier.aspectRatio(ratio)
        VideoSurface(player, frame.align(Alignment.Center).then(videoModifier), aspect)
        if (locked) {
            var reveal by remember { mutableStateOf(true) }
            LaunchedEffect(reveal) {
                if (reveal) { delay(3000); reveal = false }
            }
            Box(Modifier.matchParentSize().clickable { reveal = !reveal }) {
                if (reveal) IconButton(
                    onClick = { onLock(false); ui.controls = true; ui.touch() },
                    modifier = Modifier.align(Alignment.CenterEnd).navigationBarsPadding()
                        .padding(14.dp).background(Color.Black.copy(alpha = .7f), CircleShape)
                ) { Icon(Icons.Default.Lock, "解锁播放控件", tint = Color.White) }
            }
            return@Box
        }
        PlayerGestureSurface(
            player = player,
            offset = offset,
            duration = duration,
            brightness = brightness,
            swipes = swipes,
            onPreview = { target ->
                ui.dragging = target
                if (target != null) ui.controls = true
                ui.touch()
            },
            onTap = { ui.controls = !ui.controls },
            onDoubleTap = {
                togglePlayback()
                ui.controls = true
            },
            onInteraction = {
                ui.controls = true
                ui.interaction++
            },
            onSeek = onSeek,
            onBrightness = onBrightnessChange,
            onBoostStart = onBoostStart,
            onBoostEnd = onBoostEnd,
            modifier = Modifier.matchParentSize()
        )
        if (showBuffering && ui.buffering && ui.playing) {
            CircularProgressIndicator(
                color = Color.White.copy(alpha = 0.9f),
                modifier = Modifier.align(Alignment.Center).size(48.dp)
            )
        } else if (showPauseIndicator && !ui.playing && video != null) {
            // Keep the hit target above the slider on a short portrait viewport.
            IconButton(
                onClick = ::togglePlayback,
                modifier = Modifier.align(Alignment.Center)
                    .offset(y = if (ui.controls && !fullscreen) (-22).dp else 0.dp)
                    .size(if (fullscreen) 68.dp else 52.dp)
                    .background(Color.Black.copy(alpha = .58f), CircleShape)
            ) {
                Icon(
                    Icons.Default.PlayArrow,
                    if (player.playbackState == Player.STATE_ENDED) "重新播放" else "继续播放",
                    tint = Color.White, modifier = Modifier.size(if (fullscreen) 42.dp else 34.dp)
                )
            }
        }
        val safe = if (fullscreen) Modifier.displayCutoutPadding().navigationBarsPadding() else Modifier
        Box(Modifier.fillMaxSize().then(safe)) {
            if (ui.controls) {
                PlaybackHeader(
                    title = video?.title ?: "加载中…",
                    quality = qualityLabel,
                    fullscreen = fullscreen,
                    showStats = showStats,
                    onToggleStats = { onToggleStats(); ui.touch() },
                    onInfo = { if (video != null) ui.menu = "info" },
                    onLock = { ui.menu = null; ui.showColors = false; onLock(true) },
                    onFullscreen = onFullscreen,
                )
            }
            if (showStats) {
                PlaybackStats(player, qualityLabel, ui.controls, traffic)
            }
            if (ui.menu == "info" && video != null) {
                VideoInfoDialog(video, duration, qualityLabel) { ui.menu = null }
            }
            if (ui.controls) Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(Color.Black.copy(alpha = .76f)).padding(horizontal = 8.dp)
            ) {
                if (fullscreen && ui.showColors) {
                    ColorPanel(colors, onColorsChange)
                }
                val shown = ui.dragging ?: ui.position
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // Keep both labels the same width across 59:59 → 1:00:00.
                        val total = if (duration > 0) formatTime(duration) else "--:--"
                        val elapsed = formatTime(if (duration > 0) shown.coerceIn(0.0, duration) else shown)
                        val label = if (total.length > 5) {
                            (if (elapsed.length == 5) "0:$elapsed" else elapsed).padStart(total.length, '0')
                        } else elapsed
                        Text(label, color = Color.White, fontFamily = FontFamily.Monospace, maxLines = 1)
                        Slider(
                            value = if (duration > 0) (shown / duration).coerceIn(0.0, 1.0).toFloat() else 0f,
                            onValueChange = { ui.dragging = it * duration },
                            onValueChangeFinished = {
                                ui.dragging?.let { target ->
                                    ui.position = target
                                    onSeek(target)
                                }
                                ui.dragging = null
                                ui.interaction++
                            },
                            enabled = duration > 0,
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                                .semantics { contentDescription = "影片进度" }
                        )
                        Text(
                            total, color = Color.White, fontFamily = FontFamily.Monospace, maxLines = 1,
                            modifier = Modifier.semantics { contentDescription = "影片总时长" }
                        )
                    }
                    val drag = ui.dragging
                    val info = thumbInfo
                    val bitmap = thumbBitmap
                    if (drag != null && info != null && bitmap != null && info.count > 0 && duration > 0) {
                        ThumbnailPopup(
                            bitmap = bitmap,
                            info = info,
                            drag = drag,
                            duration = duration,
                            maxWidth = maxWidth,
                        )
                    }
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    // Reserve the right edge for A–B. Never scroll playback actions off screen.
                    val inlineLoop = fullscreen && maxWidth >= 550.dp
                    val loopWidth = if (inlineLoop) 310.dp else 0.dp
                    val room = maxWidth - loopWidth
                    val showMinute = room >= 308.dp
                    val expanded = room >= 480.dp
                    val hit = if (room < 336.dp) 44.dp else 48.dp
                    fun step(seconds: Int) {
                        onSeek(offset + player.currentPosition / 1000.0 + seconds)
                        ui.touch()
                    }
                    val loopControls: @Composable () -> Unit = {
                        AbLoopPanel(
                            compact = true,
                            onEditing = { ui.menu = if (it) "loop" else null; ui.touch() },
                            a = abPointA, b = abPointB, enabled = abLoopEnabled, duration = duration,
                            currentPosition = { offset + player.currentPosition / 1000.0 },
                            onSetA = { onSetA(it); ui.touch() },
                            onSetB = { onSetB(it); ui.touch() },
                            onToggle = { onToggleAb(); ui.touch() },
                        )
                    }
                    Column {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            if (showMinute) StepButton("−1m", Modifier.width(hit)) { step(-60) }
                            IconButton(onClick = { step(-10) }, modifier = Modifier.size(hit)) {
                                Icon(Icons.Default.Replay10, "后退十秒", tint = Color.White)
                            }
                            IconButton(
                                onClick = ::togglePlayback,
                                modifier = Modifier.size(hit).padding(3.dp).background(Color.White, CircleShape)
                            ) {
                                Icon(
                                    if (ui.playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    if (ui.playing) "暂停" else "播放", tint = Color.Black
                                )
                            }
                            IconButton(onClick = { step(10) }, modifier = Modifier.size(hit)) {
                                Icon(Icons.Default.Forward10, "快进十秒", tint = Color.White)
                            }
                            if (showMinute) StepButton("+1m", Modifier.width(hit)) { step(60) }
                            Spacer(Modifier.weight(1f))
                            IconButton(onClick = { onHotspot(); ui.touch() }, modifier = Modifier.size(hit)) {
                                Icon(Icons.Default.BookmarkAdd, "打点", tint = Color(0xFFFFCC67))
                            }
                            if (expanded) {
                                TextButton(
                                    onClick = { ui.menu = "quality" }, modifier = Modifier.width(70.dp),
                                    contentPadding = PaddingValues(0.dp)
                                ) { Text(qualityLabel, color = Color.White, fontSize = 13.sp, maxLines = 1) }
                                TextButton(
                                    onClick = { ui.menu = "speed" }, modifier = Modifier.width(64.dp),
                                    contentPadding = PaddingValues(0.dp)
                                ) { Text("${speed}×", color = Color.White, fontSize = 13.sp, maxLines = 1) }
                            }
                            Box {
                                IconButton(onClick = { ui.menu = "more" }, modifier = Modifier.size(hit)) {
                                    Icon(Icons.Default.MoreHoriz, "更多播放选项", tint = Color.White)
                                }
                                DropdownMenu(
                                    expanded = ui.menu in listOf("more", "speed", "quality", "aspect"),
                                    onDismissRequest = { ui.menu = null },
                                ) {
                                    when (ui.menu) {
                                        "quality" -> qualityLabels.filterKeys { it != "remux" || allowRemux }.forEach { (key, name) ->
                                            DropdownMenuItem(
                                                text = { Text(name) },
                                                trailingIcon = { if (key == quality) Icon(Icons.Default.Check, null) },
                                                onClick = { ui.menu = null; onQuality(key); ui.touch() }
                                            )
                                        }
                                        "speed" -> listOf(.75f, 1f, 1.25f, 1.5f, 2f, 3f).forEach { rate ->
                                            DropdownMenuItem(
                                                text = { Text("${rate}×") },
                                                trailingIcon = { if (rate == speed) Icon(Icons.Default.Check, null) },
                                                onClick = { ui.menu = null; onSpeed(rate); ui.touch() }
                                            )
                                        }
                                        "aspect" -> modes.forEach { (key, name) ->
                                            DropdownMenuItem(text = { Text(name) },
                                                trailingIcon = { if (key == aspect) Icon(Icons.Default.Check, null) },
                                                onClick = { ui.menu = null; onAspect(key); ui.touch() })
                                        }
                                        "more" -> {
                                            DropdownMenuItem(text = { Text("画面比例 · ${modes[aspect]}") }, onClick = { ui.menu = "aspect" })
                                            if (!expanded) DropdownMenuItem(text = { Text("画质 · $qualityLabel") }, onClick = { ui.menu = "quality" })
                                            if (!expanded) DropdownMenuItem(text = { Text("倍速 · ${speed}×") }, onClick = { ui.menu = "speed" })
                                            if (!showMinute) {
                                                DropdownMenuItem(text = { Text("后退 1 分钟") }, onClick = { ui.menu = null; step(-60) })
                                                DropdownMenuItem(text = { Text("快进 1 分钟") }, onClick = { ui.menu = null; step(60) })
                                            }
                                            if (fullscreen) DropdownMenuItem(
                                                text = { Text(if (ui.showColors) "收起画面调节" else "画面调节") },
                                                onClick = { ui.menu = null; ui.showColors = !ui.showColors; ui.touch() }
                                            )
                                        }
                                    }
                                }
                            }
                            if (inlineLoop) {
                                Spacer(Modifier.width(6.dp))
                                Box(Modifier.width(304.dp)) { loopControls() }
                            }
                        }
                        if (fullscreen && !inlineLoop) loopControls()
                    }
                }
            }

            if (fullscreen && ui.controls) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    // 横向长度约为屏幕的 23%，纵向高度 60%；在进度条上方区域垂直居中。
                    val panelHeight = maxHeight * 0.60f
                    val panelWidth = maxWidth * 0.233f
                    val panelTop = ((maxHeight * 0.82f - panelHeight) / 2f)
                        .coerceAtLeast(8.dp)
                    if (ui.showHotspots) {
                        HotspotDrawer(
                            hotspots = hotspots,
                            onClose = { ui.showHotspots = false },
                            onSeek = {
                                ui.showHotspots = false
                                onSeekHotspot(it)
                            },
                            onDelete = onDeleteHotspot,
                            onEditTime = onEditHotspot,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = panelTop, end = 6.dp)
                                .width(panelWidth)
                                .height(panelHeight)
                        )
                    } else {
                        Box(
                            Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = panelTop + panelHeight / 2 - 24.dp, end = 4.dp)
                                .size(width = 26.dp, height = 48.dp)
                                .clip(RoundedCornerShape(topStart = 8.dp, bottomStart = 8.dp))
                                .background(Color.Black.copy(alpha = .62f))
                                .clickable {
                                    ui.showHotspots = true
                                    ui.interaction++
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.KeyboardArrowLeft,
                                contentDescription = "精彩点",
                                tint = Color.White
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StepButton(label: String, modifier: Modifier, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = modifier, contentPadding = PaddingValues(0.dp)) {
        Text(label, color = Color.White, fontSize = 12.sp)
    }
}

/**
 * Shared by the fullscreen overlay and the detail page section, so both entry
 * points drive the same state and the same view-layer colour filter.
 */
@Composable
internal fun ColorPanel(
    colors: ColorAdjustments,
    onColorsChange: (ColorAdjustments) -> Unit,
    modifier: Modifier = Modifier
) {
    val supported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    Column(
        modifier.fillMaxWidth()
            .background(Color.Black.copy(alpha = .82f))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("画面调节", color = Color.White, style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.weight(1f))
            TextButton(
                onClick = { onColorsChange(ColorAdjustments()) },
                contentPadding = PaddingValues(horizontal = 6.dp),
                enabled = supported && !colors.isDefault
            ) { Text("重置", fontSize = 11.sp) }
        }
        if (!supported) {
            Text(
                "画面调节需要 Android 12 及以上",
                color = Color.White.copy(alpha = .7f),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ColorSlider("亮度", colors.brightnessPercent, 50f..150f, Modifier.weight(1f), supported) {
                onColorsChange(colors.copy(brightnessPercent = it))
            }
            ColorSlider("对比", colors.contrastPercent, 50f..150f, Modifier.weight(1f), supported) {
                onColorsChange(colors.copy(contrastPercent = it))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ColorSlider("饱和", colors.saturationPercent, 0f..200f, Modifier.weight(1f), supported) {
                onColorsChange(colors.copy(saturationPercent = it))
            }
            ColorSlider("色相", colors.hueDegrees, -180f..180f, Modifier.weight(1f), supported) {
                onColorsChange(colors.copy(hueDegrees = it))
            }
        }
    }
}

@Composable
private fun ColorSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onValueChange: (Float) -> Unit
) {
    Column(modifier) {
        Text(
            "$label ${value.toInt()}${if (label == "色相") "°" else "%"}",
            color = Color.White,
            style = MaterialTheme.typography.labelSmall
        )
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            enabled = enabled,
            modifier = Modifier.height(28.dp)
        )
    }
}
