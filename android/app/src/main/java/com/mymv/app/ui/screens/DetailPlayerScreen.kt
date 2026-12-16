package com.mymv.app.ui.screens

import androidx.activity.ComponentActivity
import com.mymv.app.BackgroundPlaybackService
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.PlaybackException
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.mymv.app.data.ServerConfigStore
import com.mymv.app.network.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request

internal fun VideoItem.playbackQuality(preferred: String): String {
    val source = if (needsRemux) "remux" else "direct"
    if (preferred !in ServerConfigStore.defaultQualities) return source
    val target = preferred.removeSuffix("p").toIntOrNull() ?: return source
    return if (target > minOf(width, height)) source else preferred
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun DetailPlayerScreen(
    videoId: Int,
    startFullscreen: Boolean,
    explicitResume: Boolean,
    activity: ComponentActivity,
    store: ServerConfigStore,
    apiClient: ApiClient,
    onBack: () -> Unit,
    onOpenVideo: (Int) -> Unit
) {
    val scope = rememberCoroutineScope()

    var video by remember { mutableStateOf<VideoItem?>(null) }
    var allTags by remember { mutableStateOf<List<TagItem>>(emptyList()) }
    var quality by remember { mutableStateOf("direct") }
    var playbackSpeed by remember { mutableFloatStateOf(store.playbackSpeed) }

    var aspect by remember { mutableStateOf(store.lastAspect) }
    var locked by remember { mutableStateOf(false) }
    var abPointA by remember { mutableStateOf<Double?>(null) }
    var abPointB by remember { mutableStateOf<Double?>(null) }
    var abLoopEnabled by remember { mutableStateOf(false) }

    var showHotspotDialog by remember { mutableStateOf(false) }
    var hotspotNote by remember { mutableStateOf("") }
    var hotspotTs by remember { mutableDoubleStateOf(0.0) }
    var editHotspotTarget by remember { mutableStateOf<HotspotItem?>(null) }
    var showCreateTag by remember { mutableStateOf(false) }
    var showTagManager by remember { mutableStateOf(false) }
    var deleteTagTarget by remember { mutableStateOf<TagItem?>(null) }
    var showDateDialog by remember { mutableStateOf(false) }
    var dateDraft by remember { mutableStateOf("") }
    var dateMessage by remember { mutableStateOf<String?>(null) }
    var colors by remember { mutableStateOf(ColorAdjustments()) }
    var showStats by remember(videoId) { mutableStateOf(store.showPlaybackStats) }
    var boosting by remember { mutableStateOf(false) }
    var brightness by remember { mutableFloatStateOf(currentScreenBrightness(activity)) }
    var thumbInfo by remember(videoId) { mutableStateOf<ThumbInfo?>(null) }
    var thumbBitmap by remember(videoId) { mutableStateOf<ImageBitmap?>(null) }
    var nextEpisodeId by remember(videoId) { mutableStateOf<Int?>(null) }

    suspend fun loadThumbnail() {
        var attempt = 0
        while (true) {
            try {
                val info = apiClient.getApi().getThumbInfo(videoId, schedule = attempt == 0)
                if (info.interval <= 0 || info.cols !in 1..10 || info.rows !in 1..100 ||
                    info.count !in 1..(info.rows * info.cols) || info.thumbWidth <= 0 || info.thumbHeight <= 0
                ) break
                // Older servers may still return a 1600 × 9000 sprite.
                val sample = when {
                    info.rows > 90 -> 4
                    info.rows > 40 -> 2
                    else -> 1
                }
                val bitmap = withContext(Dispatchers.IO) {
                    val request = Request.Builder().url(apiClient.thumbSpriteUrl(videoId)).build()
                    apiClient.okHttpClient.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) return@use null
                        val options = BitmapFactory.Options().apply {
                            inPreferredConfig = Bitmap.Config.RGB_565
                            inSampleSize = sample
                        }
                        BitmapFactory.decodeStream(response.body?.byteStream(), null, options)
                    }
                }
                if (bitmap != null && bitmap.width * sample == info.cols * info.thumbWidth &&
                    bitmap.height * sample == info.rows * info.thumbHeight
                ) {
                    thumbBitmap = bitmap.asImageBitmap()
                    thumbInfo = info
                    break
                }
            } catch (e: retrofit2.HttpException) {
                if (e.code() != 404) break
            } catch (_: java.io.IOException) {
                if (attempt >= 3) break
            }
            // The first request schedules work. Subsequent checks only read the cache.
            delay(when (attempt++) { 0 -> 5_000L; 1 -> 15_000L; 2 -> 30_000L; else -> 60_000L })
        }
    }

    if (store.showThumbnails) {
        LifecycleStartEffect(videoId) {
            val loading = scope.launch { loadThumbnail() }
            onStopOrDispose {
                loading.cancel()
                thumbInfo = null
                thumbBitmap = null
            }
        }
    }

    val playbackTraffic = remember { PlaybackTraffic() }
    val background = remember { store.backgroundPlayback }
    val exoPlayer = remember {
        ExoPlayer.Builder(activity.applicationContext)
            .setMediaSourceFactory(apiClient.mediaSourceFactory(playbackTraffic))
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(if (background) C.WAKE_MODE_LOCAL else C.WAKE_MODE_NONE)
            .build()
    }

    var errorMessage by remember { mutableStateOf<String?>(null) }
    var offset by remember { mutableDoubleStateOf(0.0) }
    var session by remember { mutableStateOf<HlsSessions.Request?>(null) }
    var fullscreen by remember { mutableStateOf(startFullscreen) }
    var directDuration by remember(videoId) { mutableDoubleStateOf(0.0) }
    val filmDuration = video?.duration?.takeIf { it > 0.0 } ?: directDuration
    var tries by remember { mutableIntStateOf(0) }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var leaveLandscapePlayer by remember(landscape) { mutableStateOf(false) }
    val immersive = fullscreen || (landscape && !leaveLandscapePlayer)
    fun changeFullscreen() {
        if (immersive) {
            leaveLandscapePlayer = true
            fullscreen = false
        } else {
            leaveLandscapePlayer = false
            fullscreen = true
        }
    }
    val owner = LocalLifecycleOwner.current
    if (fullscreen) {
        DisposableEffect(activity) {
            val previous = activity.requestedOrientation
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            onDispose { activity.requestedOrientation = previous }
        }
    }
    DisposableEffect(immersive) {
        val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        if (immersive) {
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { if (immersive) bars.show(WindowInsetsCompat.Type.systemBars()) }
    }
    BackHandler(enabled = immersive || locked) {
        if (locked) locked = false else changeFullscreen()
    }
    fun positionSec() = offset + exoPlayer.currentPosition.coerceAtLeast(0) / 1000.0

    fun applyColors(next: ColorAdjustments) {
        // Applied by PlaybackViewport as a view-layer RenderEffect; never touch the
        // player here, otherwise Media3 rebuilds its video pipeline and stops playback.
        colors = next
    }

    DisposableEffect(activity) {
        val original = activity.window.attributes.screenBrightness
        onDispose {
            val params = activity.window.attributes
            params.screenBrightness = original
            activity.window.attributes = params
        }
    }

    fun applyBrightness(value: Float) {
        brightness = value.coerceIn(0.05f, 1f)
        val params = activity.window.attributes
        params.screenBrightness = brightness
        activity.window.attributes = params
    }

    fun startBoost() {
        if (boosting) return
        boosting = true
        exoPlayer.setPlaybackSpeed(store.longPressSpeed)
    }

    fun endBoost() {
        if (!boosting) return
        boosting = false
        exoPlayer.setPlaybackSpeed(playbackSpeed)
    }

    // Serialize the last pause/exit write behind any in-flight heartbeat.
    val progressMutex = remember { Mutex() }
    val progressApi = remember { apiClient.getApi() }
    var started by remember { mutableStateOf(false) }
    var lastSent by remember { mutableDoubleStateOf(-1.0) }
    fun saveProgress() {
        if (!started || exoPlayer.currentMediaItem == null) return
        val position = positionSec()
        if (position <= 0 || position == lastSent) return
        lastSent = position
        activity.lifecycleScope.launch {
            progressMutex.withLock {
                // Drop obsolete heartbeats queued during a slow network request.
                if (lastSent != position) return@withLock
                try {
                    progressApi.updateProgress(videoId, ProgressUpdateRequest(position))
                } catch (_: java.io.IOException) {
                    if (lastSent == position) lastSent = -1.0
                } catch (_: retrofit2.HttpException) {
                    if (lastSent == position) lastSent = -1.0
                }
            }
        }
    }

    fun playQuality(selectedQuality: String, seekSec: Double, play: Boolean = true) {
        errorMessage = null
        val duration = filmDuration.takeIf { it > 0.0 } ?: (video?.duration ?: 0.0)
        val start = if (duration > 0) seekSec.coerceIn(0.0, (duration - 0.01).coerceAtLeast(0.0)) else seekSec.coerceAtLeast(0.0)
        saveProgress()
        started = false
        offset = if (selectedQuality == "direct") 0.0 else start.toInt().toDouble()
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        exoPlayer.playWhenReady = play && (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            || BackgroundPlaybackService.owns(exoPlayer))
        fun prepare(url: String) {
            exoPlayer.setMediaItem(MediaItem.fromUri(url), ((start - offset) * 1000).toLong())
            exoPlayer.setPlaybackSpeed(playbackSpeed)
            exoPlayer.prepare()
        }
        if (selectedQuality == "direct") {
            apiClient.hlsSessions.release(session)
            session = null
            prepare(apiClient.streamUrl(videoId))
        } else {
            session = apiClient.hlsSessions.open(videoId, selectedQuality, offset.toInt()) { result ->
                result.onSuccess(::prepare).onFailure {
                    errorMessage = if ((it as? retrofit2.HttpException)?.code() == 429)
                        "服务器转码繁忙，请切换原画或稍后重试" else "转码暂不可用，请重试"
                }
            }
        }
    }

    fun seekAbsolute(seconds: Double) {
        val target = if (filmDuration > 0) seconds.coerceIn(0.0, filmDuration) else seconds.coerceAtLeast(0.0)
        val relative = target - offset
        if (quality != "direct" && (relative < 0 || relative * 1000 >= exoPlayer.duration)) {
            playQuality(quality, target, exoPlayer.playWhenReady)
        } else {
            exoPlayer.seekTo((relative * 1000).toLong())
            if (!exoPlayer.playWhenReady) saveProgress()
        }
    }
    DisposableEffect(owner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                endBoost()
                if (!BackgroundPlaybackService.owns(exoPlayer)) exoPlayer.pause()
                saveProgress()
            }
        }
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    started = true
                    if (background && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
                        !BackgroundPlaybackService.connect(activity, exoPlayer, video?.title ?: "MyMV")) {
                        android.widget.Toast.makeText(activity, "后台播放不可用，退到后台会暂停", android.widget.Toast.LENGTH_SHORT).show()
                    }
                } else saveProgress()
            }

            override fun onEvents(player: Player, events: Player.Events) {
                if (quality == "direct" && player.duration > 0 && directDuration == 0.0)
                    directDuration = player.duration / 1000.0
            }
            override fun onPlayerError(error: PlaybackException) {
                BackgroundPlaybackService.disconnect(activity, exoPlayer)
                errorMessage = "播放失败（${error.errorCodeName}）"
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED && abLoopEnabled) {
                    abPointA?.let { seekAbsolute(it); exoPlayer.play() }
                } else if (playbackState == Player.STATE_ENDED) {
                    BackgroundPlaybackService.disconnect(activity, exoPlayer)
                    if (store.autoPlayNext) nextEpisodeId?.let(onOpenVideo)
                }
            }
        }
        owner.lifecycle.addObserver(observer)
        exoPlayer.addListener(listener)
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            exoPlayer.removeListener(listener)
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    fun toggleAbPlayback() {
        if (abLoopEnabled) {
            abLoopEnabled = false
            return
        }
        val start = abPointA ?: return
        if ((abPointB ?: return) <= start) return
        abLoopEnabled = true
        seekAbsolute(start)
        exoPlayer.play()
    }

    fun seekHotspot(hs: HotspotItem) {
        seekAbsolute(hs.timestampSec)
        exoPlayer.playWhenReady = true
    }

    fun deleteHotspot(hs: HotspotItem) {
        scope.launch {
            try {
                apiClient.getApi().deleteHotspot(hs.id)
                video?.let { current ->
                    video = current.copy(hotspots = current.hotspots.filterNot { it.id == hs.id })
                }
            } catch (_: Exception) {
            }
        }
    }

    fun editHotspotTime(hs: HotspotItem, value: Double) {
        scope.launch {
            try {
                val updated = apiClient.getApi().updateHotspot(
                    hs.id,
                    HotspotUpdateRequest(value, hs.label)
                )
                video?.let { current ->
                    video = current.copy(
                        hotspots = current.hotspots
                            .map { if (it.id == hs.id) updated else it }
                            .sortedBy { it.timestampSec }
                    )
                }
            } catch (_: Exception) {
            }
        }
    }

    LaunchedEffect(videoId, tries) {
        try {
            val api = apiClient.getApi()
            val v = api.getVideo(videoId)
            val t = api.listTags()
            video = v
            allTags = t.items
            val initialQ = v.playbackQuality(store.lastQuality)
            quality = initialQ
            val resumeAt = if ((explicitResume || store.rememberPosition) &&
                (v.duration <= 0 || v.watchProgress < v.duration)) v.watchProgress else 0.0
            playQuality(initialQ, resumeAt)
        } catch (e: Exception) {
            errorMessage = "影片加载失败，请检查服务器连接"
        }
    }

    // 自动连播：只在系列内找下一集，普通单集播完停在原地。
    LaunchedEffect(video?.seriesId, videoId) {
        nextEpisodeId = null
        val seriesId = video?.seriesId ?: return@LaunchedEffect
        try {
            val detail = apiClient.getApi().getSeries(seriesId)
            val index = detail.episodes.indexOfFirst { it.id == videoId }
            if (index >= 0) nextEpisodeId = detail.episodes.getOrNull(index + 1)?.id
        } catch (_: Exception) {
        }
    }

    // A-B 非法时自动关闭循环，避免显示绿灯却不工作。
    LaunchedEffect(abPointA, abPointB) {
        if (abLoopEnabled && (abPointA == null || abPointB == null || abPointB!! <= abPointA!!)) {
            abLoopEnabled = false
        }
    }

    // Keep the A-B loop independent of progress uploads.
    LaunchedEffect(exoPlayer) {
        var lastSyncMs = 0L
        while (true) {
            delay(400)
            val posSec = positionSec()
            val a = abPointA
            val b = abPointB
            if (abLoopEnabled && a != null && b != null && b > a && posSec >= b) {
                seekAbsolute(a)
            }

            val now = System.currentTimeMillis()
            if (exoPlayer.isPlaying && now - lastSyncMs > 5000 && posSec > 0) {
                lastSyncMs = now
                saveProgress()
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            saveProgress()
            BackgroundPlaybackService.disconnect(activity, exoPlayer)
            exoPlayer.release()
            apiClient.hlsSessions.release(session)
        }
    }

    val viewport: @Composable (Modifier) -> Unit = { modifier ->
        PlaybackViewport(
            player = exoPlayer,
            video = video,
            showStats = showStats,
            traffic = playbackTraffic,
            onToggleStats = { showStats = !showStats },
            offset = offset,
            duration = filmDuration,
            quality = quality,
            allowRemux = video?.needsRemux == true,
            speed = playbackSpeed,
            locked = locked,
            onLock = { locked = it },
            swipes = store.swipeControls,
            aspect = aspect,
            onAspect = { aspect = it; store.lastAspect = it },
            fullscreen = immersive,
            colors = colors,
            brightness = brightness,
            thumbInfo = thumbInfo,
            thumbBitmap = thumbBitmap,
            showPauseIndicator = store.showPauseIndicator,
            showBuffering = store.showBuffering,
            controlsHideSeconds = store.controlsHideSeconds,
            onColorsChange = ::applyColors,
            onBrightnessChange = ::applyBrightness,
            onFullscreen = ::changeFullscreen,
            onSeek = ::seekAbsolute,
            onQuality = { requested ->
                store.lastQuality = if (requested == "remux") "direct" else requested
                val selected = when (requested) {
                    "direct", "remux" -> requested
                    else -> video?.playbackQuality(requested) ?: "direct"
                }
                if (quality != selected) {
                    val position = positionSec()
                    quality = selected
                    playQuality(selected, position, exoPlayer.playWhenReady)
                }
            },
            onSpeed = { speed ->
                playbackSpeed = speed
                store.playbackSpeed = speed
                exoPlayer.setPlaybackSpeed(speed)
            },
            onHotspot = {
                hotspotTs = positionSec()
                hotspotNote = ""
                showHotspotDialog = true
            },
            hotspots = video?.hotspots ?: emptyList(),
            onSeekHotspot = ::seekHotspot,
            onDeleteHotspot = ::deleteHotspot,
            onEditHotspot = ::editHotspotTime,
            abPointA = abPointA,
            abPointB = abPointB,
            abLoopEnabled = abLoopEnabled,
            onSetA = { abPointA = it },
            onSetB = { abPointB = it },
            onToggleAb = ::toggleAbPlayback,
            onBoostStart = ::startBoost,
            onBoostEnd = ::endBoost,
            modifier = modifier
        )
    }
    // Everything below lives inside one Box so the hotspot / tag / date dialogs are
    // composed in fullscreen too. Previously the immersive branch returned early,
    // which made the hotspot button show a dialog that could never appear.
    Box(Modifier.fillMaxSize()) {
    if (immersive) {
        viewport(Modifier.fillMaxSize())
        errorMessage?.let {
            TextButton(onClick = { if (video == null) tries++ else playQuality(quality, positionSec()) },
                modifier = Modifier.align(Alignment.Center).background(Color.Black)) { Text("$it · 重试") }
        }
    } else {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(video?.title ?: "加载中...", maxLines = 1) },
                actions = { TextButton(onClick = ::changeFullscreen) { Text("全屏") } },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
        ) {
            viewport(Modifier.fillMaxWidth().aspectRatio(16f / 9f))

            // 竖屏 A-B：两个可编辑时间 + 取当前时间 + 循环播放开关。
            if (!locked) AbLoopPanel(
                a = abPointA,
                b = abPointB,
                enabled = abLoopEnabled,
                duration = filmDuration,
                currentPosition = ::positionSec,
                onSetA = { abPointA = it },
                onSetB = { abPointB = it },
                onToggle = ::toggleAbPlayback,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )

            errorMessage?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 12.dp))
                TextButton(onClick = { if (video == null) tries++ else playQuality(quality, positionSec()) }) { Text("重试") }
            }
            // A-B/步进/打点已在播放器控制条，详情页只保留高光时间点列表。
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // 精彩时间点（高光热点）
                Text("精彩时间点 (${video?.hotspots?.size ?: 0})", style = MaterialTheme.typography.titleSmall)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    video?.hotspots?.forEach { hs ->
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.combinedClickable(
                                onClick = { seekHotspot(hs) },
                                onLongClick = { editHotspotTarget = hs }
                            )
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(start = 12.dp, end = 2.dp, top = 2.dp, bottom = 2.dp)
                            ) {
                                Text("${formatHms(hs.timestampSec)}${if (hs.label.isNotEmpty()) " ${hs.label}" else ""}")
                                IconButton(
                                    onClick = { deleteHotspot(hs) },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "删除精彩点",
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider()

                // 发布日期：人工保存即锁定，NAS AI 批处理不会再覆盖
                Text("发布日期", style = MaterialTheme.typography.titleSmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        video?.releaseDate ?: if (video?.releaseDateSource == "unverified") "未知" else "未知（已核实无日期）",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    if (video?.releaseDateLocked == 1) {
                        AssistChip(onClick = {
                            scope.launch {
                                try {
                                    val res = apiClient.getApi().updateReleaseDate(
                                        videoId,
                                        ReleaseDateUpdateRequest(video?.releaseDate, video?.releaseDate, locked = false)
                                    )
                                    video = video?.copy(
                                        releaseDate = res.releaseDate,
                                        releaseDateSource = res.releaseDateSource,
                                        releaseDateLocked = if (res.releaseDateLocked) 1 else 0
                                    )
                                } catch (_: Exception) {
                                }
                            }
                        }, label = { Text("已锁定 · 解锁") })
                    }
                    TextButton(onClick = {
                        dateDraft = video?.releaseDate ?: ""
                        dateMessage = null
                        showDateDialog = true
                    }) { Text("编辑") }
                }

                HorizontalDivider()

                // 画面调节（与全屏共用同一状态与 Media3 效果链）
                ColorPanel(colors, ::applyColors)

                HorizontalDivider()

                // 标签管理
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "已绑定标签",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { showTagManager = true }) { Text("管理标签") }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val boundTags = video?.tags ?: emptyList()
                    if (boundTags.isEmpty()) {
                        Text(
                            "暂无标签，可在下方快捷添加或新建",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        boundTags.forEach { tag ->
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(parseHexColor(tag.color))
                                    .clickable {
                                        scope.launch {
                                            apiClient.getApi().detachTag(videoId, tag.id)
                                            video = video?.copy(tags = video!!.tags.filterNot { it.id == tag.id })
                                        }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text("${tag.name} ×", color = Color.White, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }

                val boundIds = (video?.tags ?: emptyList()).map { it.id }.toSet()
                val available = allTags.filterNot { boundIds.contains(it.id) }
                Text("快捷添加标签", style = MaterialTheme.typography.labelMedium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    available.forEach { tag ->
                        AssistChip(
                            onClick = {
                                scope.launch {
                                    apiClient.getApi().attachTag(videoId, tag.id)
                                    video = video?.copy(tags = video!!.tags + tag)
                                }
                            },
                            label = { Text("+ ${tag.name}") }
                        )
                    }
                    AssistChip(
                        onClick = { showCreateTag = true },
                        label = { Text("新建标签") },
                        leadingIcon = {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                    )
                }

            }
        }
    }
    }
    }

    if (showDateDialog) {
        AlertDialog(
            onDismissRequest = { showDateDialog = false },
            title = { Text("发布日期") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = dateDraft,
                        onValueChange = { dateDraft = it; dateMessage = null },
                        placeholder = { Text("YYYY-MM-DD，留空表示未知") },
                        singleLine = true
                    )
                    Text(
                        "保存后会标记为人工录入并锁定，AI 批处理不再覆盖。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    dateMessage?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val normalized = dateDraft.trim().ifEmpty { null }
                    try {
                        if (normalized != null) java.time.LocalDate.parse(normalized)
                    } catch (_: java.time.format.DateTimeParseException) {
                        dateMessage = "日期格式应为 YYYY-MM-DD"
                        return@TextButton
                    }
                    scope.launch {
                        try {
                            val res = apiClient.getApi().updateReleaseDate(
                                videoId,
                                ReleaseDateUpdateRequest(normalized, video?.releaseDate)
                            )
                            video = video?.copy(
                                releaseDate = res.releaseDate,
                                releaseDateSource = res.releaseDateSource,
                                releaseDateLocked = if (res.releaseDateLocked) 1 else 0
                            )
                            showDateDialog = false
                        } catch (e: retrofit2.HttpException) {
                            dateMessage = if (e.code() == 409) "日期已被修改，请返回后重新读取" else "保存失败（HTTP ${e.code()}）"
                        } catch (_: Exception) {
                            dateMessage = "保存失败，请检查网络"
                        }
                    }
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showDateDialog = false }) { Text("取消") }
            }
        )
    }

    if (showHotspotDialog) {
        AlertDialog(
            onDismissRequest = { showHotspotDialog = false },
            title = { Text("添加高光热点 (${formatTime(hotspotTs)})") },
            text = {
                OutlinedTextField(
                    value = hotspotNote,
                    onValueChange = { hotspotNote = it },
                    placeholder = { Text("输入备注（可选）") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showHotspotDialog = false
                    scope.launch {
                        try {
                            val created = apiClient.getApi().createHotspot(
                                videoId,
                                HotspotCreateRequest(hotspotTs, hotspotNote)
                            )
                            val updated = ((video?.hotspots ?: emptyList()) + created)
                                .sortedBy { it.timestampSec }
                            video = video?.copy(hotspots = updated)
                        } catch (_: Exception) {
                        }
                    }
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showHotspotDialog = false }) { Text("取消") }
            }
        )
    }

    if (showCreateTag) {
        TagCreateDialog(
            onDismiss = { showCreateTag = false },
            onCreate = { name, color ->
                try {
                    val api = apiClient.getApi()
                    val created = api.createTag(TagCreateRequest(name, color))
                    allTags = (allTags + created).sortedBy { it.sortOrder }
                    api.attachTag(videoId, created.id)
                    video = video?.copy(tags = (video?.tags ?: emptyList()) + created)
                    null
                } catch (e: retrofit2.HttpException) {
                    if (e.code() == 409) "已存在同名标签" else "创建失败（HTTP ${e.code()}）"
                } catch (_: Exception) {
                    "创建失败，请检查网络"
                }
            }
        )
    }

    if (showTagManager) {
        AlertDialog(
            onDismissRequest = { showTagManager = false },
            title = { Text("标签管理") },
            text = {
                Column(
                    Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    if (allTags.isEmpty()) {
                        Text("暂无标签，可先在详情页新建。")
                    }
                    allTags.forEach { tag ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier
                                    .size(10.dp)
                                    .background(parseHexColor(tag.color), RoundedCornerShape(50))
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(tag.name, modifier = Modifier.weight(1f))
                            IconButton(onClick = {
                                showTagManager = false
                                deleteTagTarget = tag
                            }) {
                                Icon(Icons.Default.Delete, contentDescription = "删除标签 ${tag.name}")
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showTagManager = false }) { Text("关闭") }
            }
        )
    }

    deleteTagTarget?.let { tag ->
        AlertDialog(
            onDismissRequest = { deleteTagTarget = null },
            title = { Text("删除标签") },
            text = { Text("删除标签「${tag.name}」？会从所有视频移除该标签，不会删除任何影片文件。") },
            confirmButton = {
                TextButton(onClick = {
                    deleteTagTarget = null
                    scope.launch {
                        try {
                            apiClient.getApi().deleteTag(tag.id)
                            allTags = allTags.filterNot { it.id == tag.id }
                            video?.let { current ->
                                video = current.copy(tags = current.tags.filterNot { it.id == tag.id })
                            }
                        } catch (_: Exception) {
                        }
                    }
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { deleteTagTarget = null }) { Text("取消") }
            }
        )
    }

    editHotspotTarget?.let { target ->
        TimeInputDialog(
            title = "修改精彩点时间",
            initialSeconds = target.timestampSec,
            onDismiss = { editHotspotTarget = null },
            onConfirm = { value ->
                editHotspotTime(target, value)
                editHotspotTarget = null
            }
        )
    }
}

private fun currentScreenBrightness(activity: ComponentActivity): Float {
    val current = activity.window.attributes.screenBrightness
    if (current >= 0f) return current
    return try {
        Settings.System.getInt(
            activity.contentResolver,
            Settings.System.SCREEN_BRIGHTNESS
        ).toFloat() / 255f
    } catch (_: Exception) {
        0.5f
    }
}
