package com.mymv.app.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mymv.app.data.ServerConfigStore
import com.mymv.app.network.ApiClient
import com.mymv.app.network.SeriesDetail
import com.mymv.app.network.SeriesEpisode
import com.mymv.app.network.TagItem
import com.mymv.app.network.VideoItem
import kotlinx.coroutines.launch

/**
 * 系列分集列表。与 Web 共用 /api/series 接口，集序由后端统一给出；
 * 点分集走与原单集完全相同的详情播放页，进度和高光因此天然一致。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SeriesDetailScreen(
    seriesId: Int,
    apiClient: ApiClient,
    store: ServerConfigStore,
    onBack: () -> Unit,
    onOpenVideo: (Int) -> Unit,
    onContinue: (Int) -> Unit,
    onUnauthorized: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var detail by remember { mutableStateOf<SeriesDetail?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var previewId by remember { mutableStateOf<Int?>(null) }
    var columns by remember { mutableIntStateOf(store.gridColumns) }
    var selectedTagIds by remember {
        mutableStateOf(
            store.seriesTagIds.split(",").mapNotNull { it.toIntOrNull() }.toSet()
        )
    }
    var matchMode by remember { mutableStateOf(store.seriesMatchMode) }
    var untaggedOnly by remember { mutableStateOf(store.seriesUntagged) }
    var sortKey by remember { mutableStateOf(store.seriesSortKey) }
    var sortDirection by remember { mutableStateOf(store.seriesSortDirection) }
    var sortSeed by remember { mutableIntStateOf(store.seriesSortSeed) }
    val grid = rememberLazyGridState()

    LaunchedEffect(selectedTagIds, matchMode, untaggedOnly, sortKey, sortDirection, sortSeed) {
        grid.scrollToItem(0)
    }

    fun persistFilters() {
        store.seriesTagIds = selectedTagIds.sorted().joinToString(",")
        store.seriesMatchMode = matchMode
        store.seriesUntagged = untaggedOnly
        store.seriesSortKey = sortKey
        store.seriesSortDirection = sortDirection
        store.seriesSortSeed = sortSeed
    }

    fun visibleEpisodes(episodes: List<SeriesEpisode>): List<SeriesEpisode> {
        val filtered = episodes.filter { ep ->
            val ids = ep.tags.map { it.id }.toSet()
            when {
                untaggedOnly -> ids.isEmpty()
                selectedTagIds.isEmpty() -> true
                matchMode == "or" -> selectedTagIds.any { it in ids }
                else -> selectedTagIds.all { it in ids }
            }
        }
        val desc = sortDirection == "desc"
        return when (sortKey) {
            "random" -> filtered.sortedBy { "${sortSeed}:${it.id}".hashCode() }
            "title" -> filtered.sortedWith { a, b ->
                val av = a.sortPinyin ?: a.sortInitials ?: a.title
                val bv = b.sortPinyin ?: b.sortInitials ?: b.title
                if (desc) bv.compareTo(av) else av.compareTo(bv)
            }
            "release_date" -> {
                val dated = filtered.filter { !it.releaseDate.isNullOrBlank() }
                    .sortedBy { it.releaseDate }
                val undated = filtered.filter { it.releaseDate.isNullOrBlank() }
                (if (desc) dated.reversed() else dated) + undated
            }
            else -> filtered.sortedBy { it.lastWatchedAt ?: "" }.let {
                if (desc) it.reversed() else it
            }
        }
    }

    suspend fun load() {
        loading = true
        error = null
        try {
            detail = apiClient.getApi().getSeries(seriesId)
        } catch (e: retrofit2.HttpException) {
            if (e.code() == 401) {
                onUnauthorized()
            } else {
                error = "系列加载失败（HTTP ${e.code()}）"
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            error = "无法连接服务器，请检查网络和地址"
        } finally {
            loading = false
        }
    }

    LaunchedEffect(seriesId) { load() }

    // 从分集播放页返回时刷新进度：首次 ON_RESUME 已由 LaunchedEffect 加载，之后每次回到本页才重读。
    var resumedOnce by remember { mutableStateOf(false) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (resumedOnce) scope.launch { load() } else resumedOnce = true
            } else if (event == Lifecycle.Event.ON_PAUSE) {
                previewId = null
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(detail?.name ?: "系列", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        detail?.let {
                            Text(
                                "共 ${it.episodeCount} 集 · 已点播 ${it.watchedCount} 集",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    detail?.let { data ->
                        val randomEpisode = visibleEpisodes(data.episodes).randomOrNull()
                        if (randomEpisode != null) {
                            IconButton(onClick = { onOpenVideo(randomEpisode.id) }) {
                                Icon(Icons.Default.Casino, contentDescription = "随机分集")
                            }
                        }
                    }
                    IconButton(onClick = { scope.launch { load() } }) {
                        Icon(Icons.Default.Refresh, contentDescription = "刷新")
                    }
                }
            )
        }
    ) { padding ->
        when {
            loading && detail == null -> Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center
            ) { CircularProgressIndicator() }

            detail == null -> Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(error ?: "系列不存在")
                TextButton(onClick = { scope.launch { load() } }) { Text("重新加载") }
            }

            else -> {
                val data = detail!!
                Column(modifier = Modifier.fillMaxSize().padding(padding)) {
                    if (data.episodeCount == 0) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("这个系列还没有分集")
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            data.continueEpisodeId?.let { id ->
                                Button(
                                    onClick = { onContinue(id) },
                                    contentPadding = PaddingValues(horizontal = 14.dp)
                                ) {
                                    val ep = data.episodes.firstOrNull { it.id == id }
                                    val position = ep?.watchProgress ?: 0.0
                                    val number = ep?.episodeNumber?.let { "第 $it 集 " }.orEmpty()
                                    Text(if (position > 0) "继续 · $number${formatTime(position)}" else "开始观看")
                                }
                            }
                            Spacer(Modifier.weight(1f))
                            AssistChip(
                                onClick = {
                                    columns = if (columns == 2) 1 else 2
                                    store.gridColumns = columns
                                },
                                label = { Text(if (columns == 2) "双列" else "单列", fontSize = 12.sp) }
                            )
                            if (grid.firstVisibleItemIndex > 0) {
                                TextButton(onClick = {
                                    scope.launch { grid.scrollToItem(0) }
                                }) { Text("顶部") }
                            }
                        }

                        val episodes = visibleEpisodes(data.episodes)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listOf(
                                "recent" to "最近",
                                "title" to "标题",
                                "release_date" to "日期",
                                "random" to "乱序",
                            ).forEach { (key, label) ->
                                FilterChip(
                                    selected = sortKey == key,
                                    onClick = {
                                        sortKey = key
                                        if (key == "title") sortDirection = "asc"
                                        if (key == "random") sortSeed = (0..1_000_000).random()
                                        persistFilters()
                                    },
                                    label = { Text(label, fontSize = 11.sp) }
                                )
                            }
                            if (sortKey != "random") {
                                AssistChip(
                                    onClick = {
                                        sortDirection = if (sortDirection == "asc") "desc" else "asc"
                                        persistFilters()
                                    },
                                    label = { Text(if (sortDirection == "asc") "↑" else "↓", fontSize = 12.sp) }
                                )
                            }
                            data.tags.forEach { tag: TagItem ->
                                FilterChip(
                                    selected = tag.id in selectedTagIds,
                                    onClick = {
                                        if (untaggedOnly) untaggedOnly = false
                                        selectedTagIds = if (tag.id in selectedTagIds) {
                                            selectedTagIds - tag.id
                                        } else {
                                            selectedTagIds + tag.id
                                        }
                                        persistFilters()
                                    },
                                    label = { Text(tag.name, fontSize = 11.sp) }
                                )
                            }
                            if (selectedTagIds.size > 1) {
                                AssistChip(
                                    onClick = {
                                        matchMode = if (matchMode == "and") "or" else "and"
                                        persistFilters()
                                    },
                                    label = { Text(if (matchMode == "and") "AND" else "OR", fontSize = 11.sp) }
                                )
                            }
                            FilterChip(
                                selected = untaggedOnly,
                                onClick = {
                                    untaggedOnly = !untaggedOnly
                                    if (untaggedOnly) selectedTagIds = emptySet()
                                    persistFilters()
                                },
                                label = { Text("未打标签", fontSize = 11.sp) }
                            )
                        }

                        if (episodes.isEmpty()) {
                            Box(
                                modifier = Modifier.fillMaxSize().padding(24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("没有符合当前标签筛选的分集")
                            }
                        } else {
                        LazyVerticalGrid(
                            state = grid,
                            columns = if (LocalConfiguration.current.screenWidthDp >= 600) {
                                GridCells.Adaptive(minSize = 165.dp)
                            } else {
                                GridCells.Fixed(columns)
                            },
                            contentPadding = PaddingValues(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(episodes, key = { it.id }) { ep ->
                                EpisodeCard(
                                    episode = ep,
                                    coverUrl = if (ep.hasCover) apiClient.coverUrl(ep.id) else null,
                                    api = apiClient,
                                    showBadges = store.showCardBadges,
                                    previewing = previewId == ep.id,
                                    onPreview = {
                                        if (store.cardPreviewEnabled) previewId = if (previewId == ep.id) null else ep.id
                                        else onOpenVideo(ep.id)
                                    },
                                    onOpen = { previewId = null; onOpenVideo(ep.id) }
                                )
                            }
                        }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EpisodeCard(
    episode: SeriesEpisode,
    coverUrl: String?,
    api: ApiClient,
    showBadges: Boolean,
    previewing: Boolean,
    onPreview: () -> Unit,
    onOpen: () -> Unit
) {
    val played = episode.played ?: (episode.watchProgress > 5)
    val previewVideo = remember(
        episode.id, episode.title, episode.duration, episode.watchProgress, episode.hasCover
    ) {
        VideoItem(
            id = episode.id,
            fingerprint = "",
            title = episode.title,
            duration = episode.duration,
            watchProgress = episode.watchProgress,
            hasCover = episode.hasCover,
            hotspots = emptyList(),
            tags = emptyList()
        )
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
        )
    ) {
        Box {
            Column {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    if (previewing) {
                        CardPreview(previewVideo, api)
                    } else if (coverUrl != null) {
                        CoverImage(
                            model = coverUrl,
                            contentDescription = episode.title,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Movie,
                            contentDescription = null,
                            tint = Color.DarkGray,
                            modifier = Modifier.size(34.dp)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(6.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.Black.copy(alpha = 0.72f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = if (episode.episodeNumber != null) "第 ${episode.episodeNumber} 集" else "特别篇",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White
                        )
                    }

                    if (showBadges && episode.duration > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color.Black.copy(alpha = 0.65f))
                                .padding(horizontal = 5.dp, vertical = 2.dp)
                        ) {
                            Text(
                                formatTime(episode.duration),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White
                            )
                        }
                    }

                    if (showBadges && episode.width > 0 && episode.height > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 6.dp, bottom = 8.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color.Black.copy(alpha = 0.65f))
                                .padding(horizontal = 5.dp, vertical = 2.dp)
                        ) {
                            Text(
                                resolutionBadge(episode.width, episode.height),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White
                            )
                        }
                    }

                    val progress = episode.watchProgress
                    val total = episode.duration
                    if (played && total > 0) {
                        val fraction = (progress / total).toFloat().coerceIn(0.01f, 1f)
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .height(3.dp)
                                .background(Color.Black.copy(alpha = 0.55f))
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(fraction)
                                    .fillMaxHeight()
                                    .background(MaterialTheme.colorScheme.primary)
                            )
                        }
                    }
                }

                Column(modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 10.dp)) {
                    Text(
                        text = episode.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (episode.tags.isNotEmpty()) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(top = 2.dp)
                        ) {
                            episode.tags.take(3).forEach { tag ->
                                Text(
                                    "#${tag.name}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = parseHexColor(tag.color),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (episode.tags.size > 3) {
                                Text(
                                    "+${episode.tags.size - 3}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = if (played) "已看 ${formatTime(episode.watchProgress)}" else "未看",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Box(
                Modifier
                    .matchParentSize()
                    .combinedClickable(
                        onClickLabel = "切换预览",
                        onClick = onPreview,
                        onDoubleClick = onOpen
                    )
                    .semantics {
                        contentDescription = "${episode.title}，单击预览，双击播放"
                    }
            )
            if (previewing) {
                IconButton(
                    onClick = onOpen,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .background(Color.Black.copy(alpha = .65f))
                ) {
                    Icon(Icons.Default.Fullscreen, "全屏播放正片", tint = Color.White)
                }
            }
        }
    }
}
