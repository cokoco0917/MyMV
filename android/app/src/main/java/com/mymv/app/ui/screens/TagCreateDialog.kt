package com.mymv.app.ui.screens

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

internal val tagColorChoices = listOf(
    "#6366f1", "#3b82f6", "#0ea5e9", "#10b981", "#84cc16",
    "#f59e0b", "#ef4444", "#ec4899", "#8b5cf6", "#64748b",
)

/**
 * 新建全局标签。创建成功后由调用方决定是否立即绑定到当前视频。
 * [onCreate] 返回 null 表示成功，返回字符串表示错误提示（同名标签、网络异常等）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TagCreateDialog(
    onDismiss: () -> Unit,
    onCreate: suspend (name: String, color: String) -> String?,
) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var color by remember { mutableStateOf(tagColorChoices.first()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("新建标签") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it.take(50)
                        error = null
                    },
                    label = { Text("标签名称") },
                    placeholder = { Text("例如：纪录片 / 4K / 待看") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("标签颜色", style = MaterialTheme.typography.labelMedium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    tagColorChoices.forEach { value ->
                        val selected = value == color
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(parseHexColor(value))
                                .then(
                                    if (selected) Modifier.border(3.dp, Color.White, CircleShape)
                                    else Modifier
                                )
                                .clickable { color = value },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (selected) Text("✓", color = Color.White)
                        }
                    }
                }
                error?.let {
                    Text(
                        text = it,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && !busy,
                onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        val message = onCreate(name.trim(), color)
                        if (message == null) {
                            onDismiss()
                        } else {
                            error = message
                            busy = false
                        }
                    }
                },
            ) {
                Text(if (busy) "创建中…" else "创建")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") }
        },
    )
}
