package com.mymv.app.ui.screens

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import coil.imageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(coil.annotation.ExperimentalCoilApi::class)
@Composable
internal fun ImageCacheControl() {
    val context = LocalContext.current
    var label by remember { mutableStateOf("正在统计…") }
    var clearing by remember { mutableStateOf(false) }
    LaunchedEffect(clearing) {
        val loader = context.imageLoader
        val clear = clearing
        try {
            val bytes = withContext(Dispatchers.IO) {
                if (clear) {
                    loader.memoryCache?.clear()
                    loader.diskCache?.clear()
                }
                (loader.memoryCache?.size ?: 0).toLong() to (loader.diskCache?.size ?: 0L)
            }
            label = "内存 ${Formatter.formatFileSize(context, bytes.first)} · 磁盘 ${Formatter.formatFileSize(context, bytes.second)}"
        } catch (_: java.io.IOException) {
            label = "缓存暂不可用"
        } finally {
            clearing = false
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("本机图片缓存")
            Text(label, style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onClick = { clearing = true }, enabled = !clearing) { Text("清理缓存") }
    }
}
