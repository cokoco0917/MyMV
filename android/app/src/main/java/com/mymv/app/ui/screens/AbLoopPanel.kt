package com.mymv.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Shared A-B loop editor for the portrait detail page and fullscreen controls.
 * Time is edited as three digit boxes with fixed colons, so the user never has
 * to type ":" on a phone keyboard.
 */
@Composable
internal fun AbLoopPanel(
    a: Double?,
    b: Double?,
    enabled: Boolean,
    duration: Double,
    currentPosition: () -> Double,
    onSetA: (Double?) -> Unit,
    onSetB: (Double?) -> Unit,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    onEditing: (Boolean) -> Unit = {},
) {
    var editing by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val textColor = if (compact) Color.White else MaterialTheme.colorScheme.onSurface
    val background = if (compact) Color.White.copy(alpha = .09f) else MaterialTheme.colorScheme.surfaceVariant
    val valid = a != null && b != null && b > a

    fun apply(which: String, value: Double) {
        val time = if (duration > 0) value.coerceIn(0.0, duration) else value.coerceAtLeast(0.0)
        if (which == "A") onSetA(time) else onSetB(time)
    }

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val tight = compact || maxWidth < 338.dp
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (which in listOf("A", "B")) {
                val point = if (which == "A") a else b
                val time = formatHms(point ?: 0.0)
                Row(
                    Modifier.weight(1f).clip(RoundedCornerShape(9.dp)).background(background),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        Modifier.weight(1f).clickable { editing = which; onEditing(true) }
                            .semantics { contentDescription = "编辑 $which 点 $time" }
                            .padding(start = if (tight) 4.dp else 7.dp, top = 11.dp, bottom = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(which, color = if (compact) Color(0xFFB7BFFF) else MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelMedium)
                        Spacer(Modifier.width(4.dp))
                        Text(
                            time, color = textColor.copy(alpha = if (point == null) .58f else 1f),
                            fontFamily = FontFamily.Monospace, fontSize = if (tight) 11.sp else 13.sp,
                            maxLines = 1,
                        )
                    }
                    IconButton(onClick = { apply(which, currentPosition()) }, modifier = Modifier.size(if (tight) 32.dp else 36.dp)) {
                        Icon(Icons.Default.ContentPaste, "取 $which 当前位置", modifier = Modifier.size(17.dp),
                            tint = if (compact) Color(0xFFFBBF24) else MaterialTheme.colorScheme.primary)
                    }
                }
            }
            Row(
                modifier = Modifier
                    .size(width = if (tight) 54.dp else 64.dp, height = 42.dp)
                    .clip(CircleShape)
                    .background(background)
                    .toggleable(value = enabled, role = Role.Switch) {
                        if (valid || enabled) onToggle()
                        else Toast.makeText(context, "请先设置 A、B 时间，且 B 要晚于 A", Toast.LENGTH_SHORT).show()
                    },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(if (tight) 6.dp else 8.dp).background(
                    if (enabled) Color(0xFF4ADE80) else Color(0xFFEF4444), CircleShape
                ))
                Spacer(Modifier.width(if (tight) 4.dp else 6.dp))
                Text("循环", color = textColor, fontSize = if (tight) 12.sp else 14.sp, maxLines = 1)
            }
        }
    }

    editing?.let { which ->
        fun close() { editing = null; onEditing(false) }
        TimeInputDialog(
            title = "设置 $which 点时间",
            initialSeconds = (if (which == "A") a else b) ?: currentPosition(),
            onDismiss = { close() },
            onConfirm = { apply(which, it); close() },
        )
    }
}

@Composable
internal fun TimeInputDialog(
    title: String,
    initialSeconds: Double,
    onDismiss: () -> Unit,
    onConfirm: (Double) -> Unit,
) {
    val total = initialSeconds.toInt().coerceAtLeast(0)
    var hh by remember { mutableStateOf("%02d".format(total / 3600)) }
    var mm by remember { mutableStateOf("%02d".format((total % 3600) / 60)) }
    var ss by remember { mutableStateOf("%02d".format(total % 60)) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    DigitField(hh, "时") { hh = it }
                    Text(":", fontSize = 20.sp, fontFamily = FontFamily.Monospace)
                    DigitField(mm, "分") { mm = it }
                    Text(":", fontSize = 20.sp, fontFamily = FontFamily.Monospace)
                    DigitField(ss, "秒") { ss = it }
                }
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val h = hh.toIntOrNull() ?: 0
                val m = mm.toIntOrNull() ?: 0
                val s = ss.toIntOrNull() ?: 0
                if (m !in 0..59 || s !in 0..59) {
                    error = "分和秒需在 00–59 之间"
                } else {
                    onConfirm(h * 3600.0 + m * 60.0 + s)
                }
            }) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun DigitField(value: String, label: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.filter(Char::isDigit).take(2)) },
        singleLine = true,
        label = { Text(label, fontSize = 10.sp) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        textStyle = TextStyle(
            fontFamily = FontFamily.Monospace,
            textAlign = TextAlign.Center,
            fontSize = 18.sp,
        ),
        modifier = Modifier.width(62.dp),
    )
}
