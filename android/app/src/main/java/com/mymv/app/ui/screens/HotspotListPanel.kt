package com.mymv.app.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mymv.app.network.HotspotItem

/**
 * Right-side fullscreen drawer: a narrow "<" handle opens a panel about 35%
 * wide and 60% tall, listing highlights one per line.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HotspotDrawer(
    hotspots: List<HotspotItem>,
    onClose: () -> Unit,
    onSeek: (HotspotItem) -> Unit,
    onDelete: (HotspotItem) -> Unit,
    onEditTime: (HotspotItem, Double) -> Unit,
    modifier: Modifier = Modifier,
) {
    var editing by remember { mutableStateOf<HotspotItem?>(null) }

    Box(modifier) {
        Surface(
            Modifier.fillMaxSize(),
            color = Color.Black.copy(alpha = .90f),
            shape = RoundedCornerShape(topStart = 10.dp, bottomStart = 10.dp),
            border = androidx.compose.foundation.BorderStroke(
                1.dp,
                Color.White.copy(alpha = .12f)
            )
        ) {
            Column(
                Modifier.padding(start = 30.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    "精彩时间点 (${hotspots.size})",
                    color = Color.White,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (hotspots.isEmpty()) {
                    Text(
                        "暂无精彩点\n播放时点「打点」添加",
                        color = Color.White.copy(alpha = .55f),
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                } else {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        hotspots.sortedBy { it.timestampSec }.forEach { hs ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .combinedClickable(
                                        onClick = { onSeek(hs) },
                                        onLongClick = { editing = hs }
                                    )
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    formatHms(hs.timestampSec),
                                    color = Color(0xFFFBBF24),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp
                                )
                                Text(
                                    hs.label,
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(start = 6.dp)
                                )
                                IconButton(
                                    onClick = { onDelete(hs) },
                                    modifier = Modifier.size(26.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "删除精彩点",
                                        tint = Color.White.copy(alpha = .65f),
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 嵌在抽屉左边缘的收起把手（">"）。
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .size(width = 24.dp, height = 48.dp)
                .clip(RoundedCornerShape(topStart = 8.dp, bottomStart = 8.dp))
                .background(Color.Black.copy(alpha = .72f))
                .border(
                    1.dp,
                    Color.White.copy(alpha = .16f),
                    RoundedCornerShape(topStart = 8.dp, bottomStart = 8.dp)
                )
                .clickable(onClick = onClose),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Default.KeyboardArrowRight,
                contentDescription = "收起精彩点",
                tint = Color.White
            )
        }
    }

    editing?.let { target ->
        TimeInputDialog(
            title = "修改精彩点时间",
            initialSeconds = target.timestampSec,
            onDismiss = { editing = null },
            onConfirm = { value ->
                onEditTime(target, value)
                editing = null
            }
        )
    }
}
