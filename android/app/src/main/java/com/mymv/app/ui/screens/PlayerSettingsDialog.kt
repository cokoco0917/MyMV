package com.mymv.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mymv.app.data.ServerConfigStore
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlayerSettingsDialog(
    store: ServerConfigStore,
    onDismiss: () -> Unit,
) {
    var defaultQuality by remember { mutableStateOf(store.defaultQuality) }
    var defaultSpeed by remember { mutableFloatStateOf(store.defaultSpeed) }
    var longPressSpeed by remember { mutableFloatStateOf(store.longPressSpeed) }
    var hideSeconds by remember { mutableIntStateOf(store.controlsHideSeconds) }
    var background by remember { mutableStateOf(store.backgroundPlayback) }
    var parameters by remember { mutableStateOf(store.rememberParameters) }
    var swipes by remember { mutableStateOf(store.swipeControls) }
    var rememberPosition by remember { mutableStateOf(store.rememberPosition) }
    var autoPlayNext by remember { mutableStateOf(store.autoPlayNext) }
    var showPause by remember { mutableStateOf(store.showPauseIndicator) }
    var showStats by remember { mutableStateOf(store.showPlaybackStats) }
    var showBuffering by remember { mutableStateOf(store.showBuffering) }
    var showBadges by remember { mutableStateOf(store.showCardBadges) }
    var previewCount by remember { mutableIntStateOf(store.previewCount) }
    var previewSeconds by remember { mutableIntStateOf(store.previewSeconds) }
    var cardPreviewEnabled by remember { mutableStateOf(store.cardPreviewEnabled) }
    var preferHotspots by remember { mutableStateOf(store.preferHotspots) }
    var showThumbnails by remember { mutableStateOf(store.showThumbnails) }
    var pageSize by remember { mutableIntStateOf(store.pageSize) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("播放器设置") },
        text = {
            Column(
                Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "仅保存在本机。退出播放页会停止播放。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Text("默认播放画质", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ServerConfigStore.defaultQualities.forEach { option ->
                        FilterChip(
                            selected = defaultQuality == option,
                            onClick = {
                                defaultQuality = option
                                store.defaultQuality = option
                            },
                            label = { Text(qualityLabels.getValue(option)) },
                        )
                    }
                }
                Text(
                    "4K（2160p）需要服务器转码。所选画质高于片源或分辨率未知时按原画播放。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text("默认倍速 ${defaultSpeed}×", style = MaterialTheme.typography.labelLarge)
                Slider(
                    value = defaultSpeed,
                    onValueChange = {
                        defaultSpeed = it
                        store.defaultSpeed = it
                    },
                    valueRange = 0.5f..3f,
                    steps = 9,
                )

                Text("长按倍速 ${longPressSpeed}×", style = MaterialTheme.typography.labelLarge)
                Slider(
                    value = longPressSpeed,
                    onValueChange = {
                        longPressSpeed = it
                        store.longPressSpeed = it
                    },
                    valueRange = 1.5f..4f,
                    steps = 4,
                )

                Text("控制条自动收起 ${hideSeconds}s", style = MaterialTheme.typography.labelLarge)
                Slider(
                    value = hideSeconds.toFloat(),
                    onValueChange = {
                        hideSeconds = it.toInt()
                        store.controlsHideSeconds = it.toInt()
                    },
                    valueRange = 3f..15f,
                    steps = 11,
                )

                HorizontalDivider()

                SettingSwitch("进度条显示缩略图", showThumbnails) {
                    showThumbnails = it
                    store.showThumbnails = it
                }
                SettingSwitch("后台及熄屏播放", background) {
                    background = it
                    store.backgroundPlayback = it
                }
                Text("开启后，切到后台或锁屏仍可听声音，通知栏可暂停和继续。", style = MaterialTheme.typography.bodySmall)
                SettingSwitch("记住上次画质、倍速和比例", parameters) {
                    parameters = it
                    store.rememberParameters = it
                }
                SettingSwitch("滑动控制进度、亮度和音量", swipes) {
                    swipes = it
                    store.swipeControls = it
                }
                Text("横滑快进快退，左侧竖滑调亮度，右侧调媒体音量。", style = MaterialTheme.typography.bodySmall)
                SettingSwitch("记忆播放位置", rememberPosition) {
                    rememberPosition = it
                    store.rememberPosition = it
                }
                SettingSwitch("播完自动下一集", autoPlayNext) {
                    autoPlayNext = it
                    store.autoPlayNext = it
                }
                SettingSwitch("暂停时显示中央播放按钮", showPause) {
                    showPause = it
                    store.showPauseIndicator = it
                }
                SettingSwitch("默认显示播放调试信息", showStats) {
                    showStats = it
                    store.showPlaybackStats = it
                }
                SettingSwitch("缓冲时显示中央提示", showBuffering) {
                    showBuffering = it
                    store.showBuffering = it
                }
                SettingSwitch("海报墙显示时长/分辨率角标", showBadges) {
                    showBadges = it
                    store.showCardBadges = it
                }

                HorizontalDivider()
                SettingSwitch("卡片静音预览", cardPreviewEnabled) {
                    cardPreviewEnabled = it
                    store.cardPreviewEnabled = it
                }
                if (cardPreviewEnabled) {
                    Text("预览片段数量  ${previewCount} 段", style = MaterialTheme.typography.labelLarge)
                    Slider(
                        value = previewCount.toFloat(),
                        onValueChange = { previewCount = it.roundToInt(); store.previewCount = previewCount },
                        valueRange = 1f..6f,
                        steps = 4,
                    )
                    Text("每段预览时长  ${previewSeconds} 秒", style = MaterialTheme.typography.labelLarge)
                    Slider(
                        value = previewSeconds.toFloat(),
                        onValueChange = { previewSeconds = it.roundToInt(); store.previewSeconds = previewSeconds },
                        valueRange = 2f..10f,
                        steps = 7,
                    )
                    Text("每轮 ${previewCount * previewSeconds} 秒", style = MaterialTheme.typography.bodySmall)
                    SettingSwitch("优先预览精彩点", preferHotspots) {
                        preferHotspots = it
                        store.preferHotspots = it
                    }
                } else {
                    Text("单击卡片直接播放", style = MaterialTheme.typography.bodySmall)
                }
                HorizontalDivider()
                Text("每页显示 ${pageSize} 部/篇", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(20, 30, 40, 50).forEach { size ->
                        FilterChip(
                            selected = pageSize == size,
                            onClick = {
                                pageSize = size
                                store.pageSize = size
                            },
                            label = { Text("$size", style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }

                HorizontalDivider()
                ImageCacheControl()
                TextButton(onClick = {
                    store.resetPlayerSettings()
                    background = store.backgroundPlayback
                    parameters = store.rememberParameters
                    swipes = store.swipeControls
                    defaultQuality = store.defaultQuality
                    defaultSpeed = store.defaultSpeed
                    longPressSpeed = store.longPressSpeed
                    hideSeconds = store.controlsHideSeconds
                    rememberPosition = store.rememberPosition
                    autoPlayNext = store.autoPlayNext
                    showPause = store.showPauseIndicator
                    showStats = store.showPlaybackStats
                    showBuffering = store.showBuffering
                    previewCount = store.previewCount
                    previewSeconds = store.previewSeconds
                    cardPreviewEnabled = store.cardPreviewEnabled
                    preferHotspots = store.preferHotspots
                    showThumbnails = store.showThumbnails
                    showBadges = store.showCardBadges
                }) { Text("恢复默认") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
    )
}

@Composable
private fun SettingSwitch(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, modifier = Modifier.weight(1f).padding(end = 8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
