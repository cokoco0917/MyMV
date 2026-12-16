package com.mymv.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mymv.app.network.ThumbInfo

/**
 * Floating sprite preview above the progress bar. The custom 0×0 layout keeps
 * the popup out of layout measurement, so dragging never pushes the control bar
 * upward.
 */
@Composable
internal fun ThumbnailPopup(
    bitmap: ImageBitmap,
    info: ThumbInfo,
    drag: Double,
    duration: Double,
    maxWidth: Dp,
) {
    val fraction = (drag / duration).coerceIn(0.0, 1.0).toFloat()
    val index = (drag / info.interval).toInt().coerceIn(0, info.count - 1)
    val col = index % info.cols
    val row = index / info.cols
    val popupWidth = 160.dp
    val offsetX = (maxWidth * fraction - popupWidth / 2)
        .coerceIn(0.dp, (maxWidth - popupWidth).coerceAtLeast(0.dp))

    Column(
        Modifier
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                layout(0, 0) {
                    placeable.place(
                        offsetX.roundToPx(),
                        (-104).dp.roundToPx()
                    )
                }
            }
            .width(popupWidth)
    ) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(90.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(Color.Black)
        ) {
            val left = col * bitmap.width / info.cols
            val top = row * bitmap.height / info.rows
            drawImage(
                image = bitmap,
                srcOffset = IntOffset(left, top),
                srcSize = IntSize(
                    (col + 1) * bitmap.width / info.cols - left,
                    (row + 1) * bitmap.height / info.rows - top,
                ),
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(size.width.toInt(), size.height.toInt())
            )
        }
        Text(
            formatTime(drag),
            color = Color.White,
            fontSize = 10.sp,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .background(Color.Black.copy(alpha = .75f))
                .padding(horizontal = 4.dp)
        )
    }
}
