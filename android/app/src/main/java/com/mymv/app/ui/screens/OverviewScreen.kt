package com.mymv.app.ui.screens

import com.mymv.app.network.SeriesOption
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mymv.app.R
import com.mymv.app.data.ServerConfigStore
import com.mymv.app.network.ApiClient
import com.mymv.app.network.BatchTagRequest
import com.mymv.app.network.SeriesAssignRequest
import com.mymv.app.network.SeriesItem
import com.mymv.app.network.SeriesUpdateRequest
import com.mymv.app.network.TagCreateRequest
import com.mymv.app.network.TagItem
import com.mymv.app.network.VideoItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun OverviewScreen(
    apiClient: ApiClient,
    store: ServerConfigStore,
    onOpenVideo: (Int, Boolean) -> Unit,
    onOpenSeries: (Int) -> Unit,
    onOpenServerSettings: () -> Unit,
    onUnauthorized: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var videos by remember { mutableStateOf<List<VideoItem>>(emptyList()) }
    var tags by remember { mutableStateOf<List<TagItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    var loadError by remember { mutableStateOf<String?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedTagIds by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var matchMode by remember { mutableStateOf("and") }
    var untaggedOnly by remember { mutableStateOf(false) }
    var tagsExpanded by rememberSaveable { mutableStateOf(false) }

    // 批量整理：勾选多部视频后统一添加/移除标签，与 WebUI 的批量打标对齐。
    var batchMode by remember { mutableStateOf(false) }
    var batchExpanded by rememberSaveable { mutableStateOf(false) }
    var selectedVideoIds by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var batchTagId by remember { mutableStateOf<Int?>(null) }
    var showCreateTag by remember { mutableStateOf(false) }
    var showPlayerSettings by remember { mutableStateOf(false) }
    var showBadges by remember { mutableStateOf(store.showCardBadges) }
    var actionMessage by remember { mutableStateOf<String?>(null) }

    // 系列视图：与 Web 共用 /api/series，单集仍是默认视图。
    var viewMode by remember { mutableStateOf(store.viewMode) }
    var seriesList by remember { mutableStateOf<List<SeriesOption>>(emptyList()) }
    var pagedSeries by remember { mutableStateOf<List<SeriesItem>>(emptyList()) }
    var playedSeries by remember { mutableStateOf<Int?>(null) }
    var activeTotal by remember { mutableIntStateOf(0) }
    var pageRequest by remember { mutableIntStateOf(0) }
    var batchSeriesId by remember { mutableStateOf<Int?>(null) }
    var batchSeriesName by remember { mutableStateOf("") }
    var seriesMessage by remember { mutableStateOf<String?>(null) }
    var seriesMessageOk by remember { mutableStateOf(true) }
    var seriesActionTarget by remember { mutableStateOf<SeriesItem?>(null) }
    var seriesRenameTarget by remember { mutableStateOf<SeriesItem?>(null) }
    var seriesDeleteTarget by remember { mutableStateOf<SeriesItem?>(null) }
    var seriesRenameDraft by remember { mutableStateOf("") }
    var seriesRenameError by remember { mutableStateOf<String?>(null) }

    // 排序与手机列数：与本机偏好一致，切换不改变滚动位置以外的状态。
    var sortKey by remember { mutableStateOf(store.sortKey) }
    var sortDirection by remember { mutableStateOf(store.sortDirection) }
    var sortSeed by remember { mutableIntStateOf((0..1_000_000).random()) }
    var columns by remember { mutableIntStateOf(store.gridColumns) }
    val pageSize = store.pageSize
    val filters = listOf(searchQuery, selectedTagIds, matchMode, untaggedOnly)
    var currentPage by remember(filters, sortKey, sortDirection, sortSeed, viewMode, pageSize) { mutableIntStateOf(1) }

    fun rememberSeriesFilters() {
        store.seriesTagIds = selectedTagIds.sorted().joinToString(",")
        store.seriesMatchMode = matchMode
        store.seriesUntagged = untaggedOnly
        store.seriesSortKey = sortKey
        store.seriesSortDirection = sortDirection
        store.seriesSortSeed = sortSeed
    }

    val totalPages = maxOf(1, (activeTotal + pageSize - 1) / pageSize)
    val gridContentPadding = PaddingValues(
        start = 12.dp,
        top = 12.dp,
        end = 12.dp,
        bottom = if (totalPages > 1 && !batchMode) 76.dp else 12.dp
    )

    var previewId by remember { mutableStateOf<Int?>(null) }
    val grid = rememberLazyGridState()
    val seriesGrid = rememberLazyGridState()
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) previewId = null
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(previewId, grid) {
        val id = previewId ?: return@LaunchedEffect
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.any { it.key == id } }
            .collect { visible -> if (!visible) previewId = null }
    }

    suspend fun loadPage() {
        val request = ++pageRequest
        loading = true
        loadError = null
        try {
            val api = apiClient.getApi()
            val tagParam = if (selectedTagIds.isEmpty()) null else selectedTagIds.joinToString(",")
            val offset = (currentPage - 1) * pageSize
            if (viewMode == "series") {
                val res = api.listSeries(searchQuery, tagParam, matchMode, untaggedOnly, pageSize, offset)
                if (request != pageRequest) return
                pagedSeries = res.items
                playedSeries = res.playedSeriesCount
                activeTotal = res.total
            } else {
                val res = api.listVideos(searchQuery, tagParam, matchMode, untaggedOnly, sortKey,
                    sortDirection, "initials", sortSeed, pageSize, offset)
                if (request != pageRequest) return
                videos = res.items
                activeTotal = res.total
            }
            val lastPage = maxOf(1, (activeTotal + pageSize - 1) / pageSize)
            if (currentPage > lastPage) currentPage = lastPage
        } catch (e: retrofit2.HttpException) {
            if (request == pageRequest) {
                if (e.code() == 401) onUnauthorized() else loadError = "影视库加载失败（HTTP ${e.code()}）"
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            if (request == pageRequest) loadError = "无法连接服务器，请检查网络和地址"
        } finally {
            if (request == pageRequest) loading = false
        }
    }

    suspend fun refreshTags() {
        try {
            tags = apiClient.getApi().listTags().items
        } catch (e: retrofit2.HttpException) {
            if (e.code() == 401) onUnauthorized()
        } catch (_: Exception) {
        }
    }

    suspend fun refreshSeries() {
        try {
            seriesList = apiClient.getApi().seriesOptions().items
        } catch (e: retrofit2.HttpException) {
            if (e.code() == 401) onUnauthorized()
        } catch (_: Exception) {
        }
    }

    fun applySeriesAssign() {
        val ids = selectedVideoIds.toList()
        if (ids.isEmpty()) return
        val name = batchSeriesName.trim()
        val seriesId = batchSeriesId
        if (seriesId == null && name.isEmpty()) return
        scope.launch {
            seriesMessage = null
            try {
                // 新名称优先，避免下拉选中与输入同时存在时归错系列。
                val res = apiClient.getApi().assignSeries(
                    SeriesAssignRequest(
                        videoIds = ids,
                        seriesId = if (name.isEmpty()) seriesId else null,
                        name = name.ifEmpty { null }
                    )
                )
                seriesMessage = "已加入《${res.seriesName ?: name}》，共 ${res.affected} 集"
                seriesMessageOk = true
                batchSeriesName = ""
                batchSeriesId = res.seriesId
                loadPage()
                refreshSeries()
            } catch (e: retrofit2.HttpException) {
                if (e.code() == 401) onUnauthorized() else {
                    seriesMessage = "加入系列失败（HTTP ${e.code()}）"
                    seriesMessageOk = false
                }
            } catch (_: Exception) {
                seriesMessage = "加入系列失败，请检查网络"
                seriesMessageOk = false
            }
        }
    }

    fun applySeriesDetach() {
        val ids = selectedVideoIds.toList()
        if (ids.isEmpty()) return
        scope.launch {
            seriesMessage = null
            try {
                val res = apiClient.getApi().assignSeries(
                    SeriesAssignRequest(videoIds = ids, action = "detach")
                )
                seriesMessage = "已移出 ${res.affected} 部"
                seriesMessageOk = true
                loadPage()
                refreshSeries()
            } catch (e: retrofit2.HttpException) {
                if (e.code() == 401) onUnauthorized() else {
                    seriesMessage = "移出系列失败（HTTP ${e.code()}）"
                    seriesMessageOk = false
                }
            } catch (_: Exception) {
                seriesMessage = "移出系列失败，请检查网络"
                seriesMessageOk = false
            }
        }
    }

    fun toggleBatchMode() {
        batchMode = !batchMode
        batchExpanded = false
        selectedVideoIds = emptySet()
        previewId = null
        actionMessage = null
    }

    fun applyBatchTag(action: String) {
        val tag = tags.firstOrNull { it.id == batchTagId } ?: return
        val ids = selectedVideoIds.toList()
        if (ids.isEmpty()) return
        scope.launch {
            actionMessage = null
            try {
                apiClient.getApi().batchTags(BatchTagRequest(ids, listOf(tag.id), action))
                loadPage()
                refreshTags()
            } catch (e: retrofit2.HttpException) {
                if (e.code() == 401) {
                    onUnauthorized()
                } else {
                    actionMessage = "批量打标失败（HTTP ${e.code()}）"
                }
            } catch (_: Exception) {
                actionMessage = "批量打标失败，请检查网络"
            }
        }
    }

    LaunchedEffect(Unit) {
        refreshTags()
        refreshSeries()
    }
    LaunchedEffect(tags) {
        if (batchTagId == null || tags.none { it.id == batchTagId }) {
            batchTagId = tags.firstOrNull()?.id
        }
    }

    LaunchedEffect(filters, sortKey, sortDirection, sortSeed, viewMode) {
        selectedVideoIds = emptySet()
    }
    LaunchedEffect(filters, sortKey, sortDirection, sortSeed, viewMode, pageSize, currentPage) {
        previewId = null
        delay(150)
        loadPage()
        grid.scrollToItem(0)
        seriesGrid.scrollToItem(0)
    }


    Box(Modifier.fillMaxSize()) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (batchMode) {
                        Text("已选 ${selectedVideoIds.size} 部", maxLines = 1)
                    }
                },
                actions = {
                    val actionOffset = Modifier.offset(y = 5.dp)
                    IconButton(modifier = actionOffset, onClick = {
                        scope.launch {
                            try {
                                val tagParam = selectedTagIds.joinToString(",").ifEmpty { null }
                                if (viewMode == "series") {
                                    if (activeTotal > 0) {
                                        val picked = apiClient.getApi().listSeries(searchQuery, tagParam, matchMode,
                                            untaggedOnly, 1, (0 until activeTotal).random()).items.firstOrNull()
                                        if (picked != null) {
                                            rememberSeriesFilters()
                                            onOpenSeries(picked.id)
                                        }
                                    }
                                    return@launch
                                }
                                val v = apiClient.getApi().randomVideo(
                                    q = searchQuery,
                                    tagIds = tagParam,
                                    matchMode = matchMode,
                                    untagged = untaggedOnly
                                )
                                onOpenVideo(v.id, false)
                            } catch (_: Exception) {
                            }
                        }
                    }) {
                        Icon(Icons.Default.Casino, contentDescription = "随机推荐")
                    }
                    if (viewMode == "videos") {
                        IconButton(modifier = actionOffset, onClick = ::toggleBatchMode) {
                            Icon(
                                if (batchMode) Icons.Default.Close else Icons.Default.Checklist,
                                contentDescription = if (batchMode) "退出批量整理" else "批量整理"
                            )
                        }
                    }
                    IconButton(modifier = actionOffset, onClick = {
                        scope.launch {
                            try {
                                apiClient.getApi().triggerScan()
                                delay(1000)
                                loadPage()
                            } catch (_: Exception) {
                            }
                        }
                    }) {
                        Icon(Icons.Default.Refresh, contentDescription = "扫描刷新")
                    }
                    IconButton(modifier = actionOffset, onClick = { previewId = null; showPlayerSettings = true }) {
                        Icon(Icons.Default.Settings, contentDescription = "设置")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // 搜索框
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("搜索视频名称...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            )

            // 视图组：单集/系列 + 右侧单双列图标
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "视图",
                    modifier = Modifier.width(44.dp),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = viewMode == "videos",
                        onClick = {
                            if (viewMode != "videos") {
                                viewMode = "videos"
                                store.viewMode = "videos"
                                batchMode = false
                                selectedVideoIds = emptySet()
                            }
                        },
                        label = { Text("单集", fontSize = 12.sp) }
                    )
                    FilterChip(
                        selected = viewMode == "series",
                        onClick = {
                            if (viewMode != "series") {
                                viewMode = "series"
                                store.viewMode = "series"
                                batchMode = false
                                selectedVideoIds = emptySet()
                                previewId = null
                                scope.launch { refreshSeries() }
                            }
                        },
                        label = {
                            Text(
                                if (seriesList.isEmpty()) "系列" else "系列 ${seriesList.size}",
                                fontSize = 12.sp
                            )
                        }
                    )
                }
                IconButton(
                    onClick = {
                        columns = if (columns == 2) 1 else 2
                        store.gridColumns = columns
                    },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        if (columns == 2) Icons.Default.GridView else Icons.Default.ViewAgenda,
                        contentDescription = if (columns == 2) "切换为单列" else "切换为双列",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // 排序组：方向箭头固定在右侧
            if (viewMode == "videos") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "排序",
                        modifier = Modifier.width(44.dp),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf(
                            "recent" to "最近",
                            "title" to "标题",
                            "release_date" to "日期",
                            "random" to "乱序"
                        ).forEach { (key, label) ->
                            FilterChip(
                                selected = sortKey == key,
                                onClick = {
                                    if (sortKey != key) {
                                        sortKey = key
                                        sortDirection = if (key == "title") "asc" else "desc"
                                        if (key == "random") sortSeed = (0..1_000_000).random()
                                        store.sortKey = sortKey
                                        store.sortDirection = sortDirection
                                    }
                                },
                                label = { Text(label, fontSize = 12.sp) }
                            )
                        }
                    }
                    if (sortKey != "random") {
                        IconButton(
                            onClick = {
                                sortDirection = if (sortDirection == "asc") "desc" else "asc"
                                store.sortDirection = sortDirection
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                if (sortDirection == "asc") Icons.Default.ArrowUpward else Icons.Default.ArrowDownward,
                                contentDescription = if (sortDirection == "asc") "升序，点击降序" else "降序，点击升序",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        IconButton(
                            onClick = { sortSeed = (0..1_000_000).random() },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                Icons.Default.Refresh,
                                contentDescription = "重新打乱",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // 标签组：默认折叠，只显示已选数量；展开后才出现自建标签
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "标签",
                    modifier = Modifier.width(44.dp),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!tagsExpanded) {
                    val summary = when {
                        untaggedOnly -> "未打标签"
                        selectedTagIds.isNotEmpty() -> "已选 ${selectedTagIds.size} 个"
                        else -> "选择标签"
                    }
                    TextButton(
                        onClick = { tagsExpanded = true },
                        contentPadding = PaddingValues(horizontal = 4.dp)
                    ) {
                        Text("$summary ▾", fontSize = 12.sp)
                    }
                    Spacer(Modifier.weight(1f))
                } else {
                    Row(
                        modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = untaggedOnly,
                            onClick = {
                                untaggedOnly = !untaggedOnly
                                if (untaggedOnly) selectedTagIds = emptySet()
                            },
                            label = { Text("未打标签", fontSize = 12.sp) }
                        )
                        AssistChip(
                            onClick = { showCreateTag = true },
                            label = { Text("+ 新建标签", fontSize = 12.sp) }
                        )
                        if (selectedTagIds.size > 1) {
                            AssistChip(
                                onClick = { matchMode = if (matchMode == "and") "or" else "and" },
                                label = { Text(if (matchMode == "and") "AND" else "OR", fontSize = 12.sp) }
                            )
                        }
                        tags.sortedBy { it.sortOrder }.forEach { tag ->
                            val isSelected = selectedTagIds.contains(tag.id)
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    untaggedOnly = false
                                    selectedTagIds = if (isSelected) {
                                        selectedTagIds - tag.id
                                    } else {
                                        selectedTagIds + tag.id
                                    }
                                },
                                label = { Text(tag.name, fontSize = 12.sp) }
                            )
                        }
                    }
                    IconButton(
                        onClick = { tagsExpanded = false },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Default.ExpandLess, contentDescription = "收起标签")
                    }
                }
            }

            // 批量整理工具条
            if (batchMode) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shadowElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { batchExpanded = !batchExpanded }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "批量整理 · 已选 ${selectedVideoIds.size} 部",
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                if (batchExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = if (batchExpanded) "收起批量操作" else "展开批量操作"
                            )
                        }
                        AnimatedVisibility(visible = batchExpanded) {
                            Column(
                                modifier = Modifier
                                    .padding(horizontal = 12.dp)
                                    .padding(bottom = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        "已选 ${selectedVideoIds.size} 部",
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(onClick = {
                                        scope.launch {
                                            val selectedFilter = listOf(searchQuery, selectedTagIds, matchMode, untaggedOnly)
                                            try {
                                                val ids = apiClient.getApi().videoIds(searchQuery,
                                                    selectedTagIds.joinToString(",").ifEmpty { null }, matchMode, untaggedOnly)
                                                if (batchMode && selectedFilter == listOf(searchQuery, selectedTagIds, matchMode, untaggedOnly))
                                                    selectedVideoIds = ids.toSet()
                                            } catch (e: retrofit2.HttpException) {
                                                if (e.code() == 401) onUnauthorized() else actionMessage = "全选失败，请重试"
                                            } catch (_: java.io.IOException) {
                                                actionMessage = "全选失败，请检查网络"
                                            }
                                        }
                                    }) {
                                        Text("全选")
                                    }
                                    TextButton(onClick = { selectedVideoIds = emptySet() }) { Text("清空") }
                                }

                                if (tags.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                tags.forEach { tag ->
                                    FilterChip(
                                        selected = batchTagId == tag.id,
                                        onClick = { batchTagId = tag.id },
                                        label = { Text(tag.name) }
                                    )
                                }
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { applyBatchTag("add") },
                                enabled = selectedVideoIds.isNotEmpty() && batchTagId != null,
                                contentPadding = PaddingValues(horizontal = 14.dp)
                            ) { Text("批量添加") }
                            OutlinedButton(
                                onClick = { applyBatchTag("remove") },
                                enabled = selectedVideoIds.isNotEmpty() && batchTagId != null,
                                contentPadding = PaddingValues(horizontal = 14.dp)
                            ) { Text("批量移除") }
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { showCreateTag = true }) { Text("+ 新建标签") }
                        }

                        // 系列：加入已有系列或输入新名称，只改归属不动文件。
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("系列", style = MaterialTheme.typography.labelMedium)
                            seriesList.forEach { s ->
                                FilterChip(
                                    selected = batchSeriesId == s.id,
                                    onClick = {
                                        batchSeriesId = s.id
                                        batchSeriesName = ""
                                    },
                                    label = { Text("${s.name}（${s.episodeCount}）", fontSize = 12.sp) }
                                )
                            }
                            if (seriesList.isEmpty()) {
                                Text(
                                    "还没有系列，可直接输入新名称",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = batchSeriesName,
                                onValueChange = {
                                    batchSeriesName = it
                                    if (it.isNotEmpty()) batchSeriesId = null
                                },
                                placeholder = { Text("或输入新系列名称", fontSize = 12.sp) },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            Button(
                                onClick = { applySeriesAssign() },
                                enabled = selectedVideoIds.isNotEmpty() &&
                                    (batchSeriesId != null || batchSeriesName.isNotBlank()),
                                contentPadding = PaddingValues(horizontal = 14.dp)
                            ) { Text("加入系列") }
                            OutlinedButton(
                                onClick = { applySeriesDetach() },
                                enabled = selectedVideoIds.isNotEmpty(),
                                contentPadding = PaddingValues(horizontal = 14.dp)
                            ) { Text("移出") }
                        }

                        seriesMessage?.let {
                            Text(
                                it,
                                color = if (seriesMessageOk) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.error
                                },
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        actionMessage?.let {
                            Text(
                                it,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                            }
                        }
                    }
                }
            }

            if (viewMode == "series") {
                playedSeries?.let {
                    Text("共 $activeTotal 个系列 · 已点播 $it 个", style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp))
                }
                if (pagedSeries.isEmpty()) {
                    Column(
                        Modifier.fillMaxWidth().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(if (seriesList.isEmpty()) "还没有系列" else "没有符合标签筛选的系列")
                        Text(
                            if (seriesList.isEmpty()) {
                                "切到「单集」→ 批量整理 → 选中多集 → 输入系列名加入"
                            } else {
                                "调整上方标签筛选，或切回「单集」查看全部"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyVerticalGrid(
                        state = seriesGrid,
                        columns = if (LocalConfiguration.current.screenWidthDp >= 600) {
                            GridCells.Adaptive(minSize = 165.dp)
                        } else {
                            GridCells.Fixed(columns)
                        },
                        contentPadding = gridContentPadding,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(pagedSeries, key = { "series-${it.id}" }) { s ->
                            SeriesGridCard(
                                series = s,
                                coverUrl = if (s.hasCover) apiClient.seriesCoverUrl(s.id) else null,
                                onClick = {
                                    rememberSeriesFilters()
                                    onOpenSeries(s.id)
                                },
                                onLongClick = { seriesActionTarget = s }
                            )
                        }
                    }
                }
            } else if (loading && videos.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else if (loadError != null || videos.isEmpty()) {
                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(loadError ?: "没有符合条件的视频")
                    if (loadError != null) TextButton(onClick = { scope.launch { loadPage() } }) { Text("重新加载") }
                }
            } else {
                LazyVerticalGrid(
                    state = grid,
                    columns = if (LocalConfiguration.current.screenWidthDp >= 600) {
                        GridCells.Adaptive(minSize = 165.dp)
                    } else {
                        GridCells.Fixed(columns)
                    },
                    contentPadding = gridContentPadding,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize().pointerInput(Unit) {
                        detectTapGestures { previewId = null }
                    }
                ) {
                    items(videos, key = { it.id }) { video ->
                        VideoGridCard(
                            video = video,
                            coverUrl = if (video.hasCover) apiClient.coverUrl(video.id) else null,
                            api = apiClient,
                            previewing = !batchMode && previewId == video.id,
                            batchMode = batchMode,
                            showBadges = showBadges,
                            selected = selectedVideoIds.contains(video.id),
                            onToggleSelect = {
                                selectedVideoIds = if (selectedVideoIds.contains(video.id)) {
                                    selectedVideoIds - video.id
                                } else {
                                    selectedVideoIds + video.id
                                }
                            },
                            onPreview = {
                                if (!batchMode) {
                                    if (store.cardPreviewEnabled) previewId = if (previewId == video.id) null else video.id
                                    else onOpenVideo(video.id, false)
                                }
                            },
                            onOpen = { full ->
                                if (!batchMode) {
                                    previewId = null
                                    onOpenVideo(video.id, full)
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    if (!batchMode) {
        Image(
            painter = painterResource(R.drawable.mymv_logo),
            contentDescription = "MyMV，点击调整服务器连接",
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(start = 16.dp, top = 19.dp)
                .requiredWidth(155.dp)
                .height(49.dp)
                .clickable { onOpenServerSettings() }
        )
    }
    if (totalPages > 1 && !batchMode) {
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.96f))
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            TextButton(
                onClick = { currentPage = (currentPage - 1).coerceAtLeast(1) },
                enabled = currentPage > 1
            ) { Text("上一页") }
            Text(
                "第 $currentPage/$totalPages 页 · 共 $activeTotal 项",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            TextButton(
                onClick = { currentPage = (currentPage + 1).coerceAtMost(totalPages) },
                enabled = currentPage < totalPages
            ) { Text("下一页") }
        }
    }
    }

    if (showCreateTag) {
        TagCreateDialog(
            onDismiss = { showCreateTag = false },
            onCreate = { name, color ->
                try {
                    val created = apiClient.getApi().createTag(TagCreateRequest(name, color))
                    tags = (tags + created).sortedBy { it.sortOrder }
                    batchTagId = created.id
                    actionMessage = null
                    null
                } catch (e: retrofit2.HttpException) {
                    if (e.code() == 409) {
                        "已存在同名标签"
                    } else if (e.code() == 401) {
                        onUnauthorized()
                        "登录已失效"
                    } else {
                        "创建失败（HTTP ${e.code()}）"
                    }
                } catch (_: Exception) {
                    "创建失败，请检查网络"
                }
            }
        )
    }

    if (showPlayerSettings) {
        PlayerSettingsDialog(
            store = store,
            onDismiss = {
                showPlayerSettings = false
                showBadges = store.showCardBadges
            }
        )
    }

    seriesActionTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { seriesActionTarget = null },
            title = { Text(target.name) },
            text = {
                Column {
                    TextButton(onClick = {
                        seriesRenameTarget = target
                        seriesRenameDraft = target.name
                        seriesRenameError = null
                        seriesActionTarget = null
                    }) { Text("重命名系列") }
                    TextButton(onClick = {
                        seriesDeleteTarget = target
                        seriesActionTarget = null
                    }) { Text("删除系列", color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(onClick = { seriesActionTarget = null }) { Text("取消") }
            }
        )
    }

    seriesRenameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { seriesRenameTarget = null },
            title = { Text("重命名系列") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = seriesRenameDraft,
                        onValueChange = {
                            seriesRenameDraft = it.take(80)
                            seriesRenameError = null
                        },
                        label = { Text("系列名称") },
                        singleLine = true
                    )
                    seriesRenameError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = seriesRenameDraft.isNotBlank(),
                    onClick = {
                        val name = seriesRenameDraft.trim()
                        scope.launch {
                            try {
                                apiClient.getApi().updateSeries(target.id, SeriesUpdateRequest(name))
                                refreshSeries()
                                loadPage()
                                seriesRenameTarget = null
                            } catch (e: retrofit2.HttpException) {
                                seriesRenameError = if (e.code() == 409) {
                                    "已存在同名系列"
                                } else {
                                    "重命名失败（HTTP ${e.code()}）"
                                }
                            } catch (_: Exception) {
                                seriesRenameError = "重命名失败，请检查网络"
                            }
                        }
                    }
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { seriesRenameTarget = null }) { Text("取消") }
            }
        )
    }

    seriesDeleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { seriesDeleteTarget = null },
            title = { Text("删除系列") },
            text = { Text("删除系列「${target.name}」？只会解除归属，不会删除任何影片文件。") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        try {
                            val res = apiClient.getApi().deleteSeries(target.id)
                            refreshSeries()
                            loadPage()
                            seriesMessage = "已删除系列《${target.name}》，解除 ${res.detached} 集"
                            seriesMessageOk = true
                        } catch (e: retrofit2.HttpException) {
                            seriesMessage = "删除系列失败（HTTP ${e.code()}）"
                            seriesMessageOk = false
                        } catch (_: Exception) {
                            seriesMessage = "删除系列失败，请检查网络"
                            seriesMessageOk = false
                        }
                        seriesDeleteTarget = null
                    }
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { seriesDeleteTarget = null }) { Text("取消") }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun VideoGridCard(
    video: VideoItem,
    coverUrl: String?,
    api: ApiClient,
    previewing: Boolean,
    batchMode: Boolean,
    showBadges: Boolean,
    selected: Boolean,
    onToggleSelect: () -> Unit,
    onPreview: () -> Unit,
    onOpen: (Boolean) -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (selected) {
                    Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp))
                } else {
                    Modifier
                }
            ),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
            }
        )
    ) {
        Box {
            Column {
                // 1. 上层：纯净无遮挡封面
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    if (previewing) {
                        CardPreview(video, api)
                    } else if (coverUrl != null) {
                        CoverImage(
                            model = coverUrl,
                            contentDescription = video.title,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Movie,
                            contentDescription = null,
                            tint = Color.DarkGray,
                            modifier = Modifier.size(36.dp)
                        )
                    }

                    if (batchMode) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(6.dp)
                                .size(24.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primary
                                    else Color.Black.copy(alpha = 0.62f)
                                )
                                .border(1.dp, Color.White.copy(alpha = 0.7f), RoundedCornerShape(6.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            if (selected) {
                                Icon(Icons.Default.Check, contentDescription = null, tint = Color.White,
                                    modifier = Modifier.size(16.dp))
                            }
                        }
                    }

                    if (showBadges && video.duration > 0) {
                        CoverBadge(
                            text = formatTime(video.duration),
                            modifier = Modifier.align(Alignment.TopEnd)
                        )
                    }
                    if (showBadges && video.width > 0 && video.height > 0) {
                        CoverBadge(
                            text = resolutionBadge(video.width, video.height),
                            modifier = Modifier.align(Alignment.BottomEnd)
                        )
                    }
                }

                // 2. 中层：视频标题
                Text(
                    text = video.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 4.dp)
                )

                // 3. 下层：彩色标签胶囊
                FlowRow(
                    modifier = Modifier.padding(start = 10.dp, end = 10.dp, bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (video.tags.isEmpty()) {
                        Text(
                            text = "未打标签",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        video.tags.forEach { tag ->
                            val bg = parseHexColor(tag.color)
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(bg)
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = tag.name,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White
                                )
                            }
                        }
                    }
                }
            }
            Box(
                Modifier
                    .matchParentSize()
                    .combinedClickable(
                        onClickLabel = if (batchMode) "选择视频" else "切换预览",
                        onClick = { if (batchMode) onToggleSelect() else onPreview() },
                        onDoubleClick = if (batchMode) null else ({ onOpen(false) })
                    )
                    .semantics {
                        contentDescription = if (batchMode) {
                            "${video.title}，${if (selected) "已选择" else "未选择"}，点击切换选择"
                        } else {
                            "${video.title}，单击预览，双击播放"
                        }
                    }
            )
            if (previewing) {
                IconButton(
                    onClick = { onOpen(true) },
                    modifier = Modifier.align(Alignment.TopStart)
                        .background(Color.Black.copy(alpha = .65f))
                ) {
                    Icon(Icons.Default.Fullscreen, "全屏播放正片", tint = Color.White)
                }
            }
        }
    }
}

@Composable
private fun CoverBadge(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .padding(6.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(Color.Black.copy(alpha = 0.62f))
            .padding(horizontal = 5.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            color = Color.White,
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SeriesGridCard(
    series: SeriesItem,
    coverUrl: String?,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
        )
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                if (coverUrl != null) {
                    CoverImage(
                        model = coverUrl,
                        contentDescription = series.name,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.Movie,
                        contentDescription = null,
                        tint = Color.DarkGray,
                        modifier = Modifier.size(36.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        "共 ${series.episodeCount} 集",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White
                    )
                }
            }
            Text(
                text = series.name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 8.dp)
            )
            if (series.tags.isNotEmpty()) {
                Row(
                    Modifier.padding(start = 10.dp, end = 10.dp, top = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    series.tags.take(3).forEach { tag ->
                        Text(
                            "#${tag.name}",
                            style = MaterialTheme.typography.labelSmall,
                            color = parseHexColor(tag.color),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (series.tags.size > 3) {
                        Text("+${series.tags.size - 3}", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            Text(
                text = "已点播 ${series.watchedCount}/${series.episodeCount}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 2.dp, bottom = 10.dp)
            )
        }
    }
}
