package com.mymv.app.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage

/**
 * Cover loader with explicit placeholder/error painters. Passing valid Painters
 * avoids handing an invalid (-1) drawable resource to Resources when a cover
 * fails to load (seen as resource ID 0xffffffff on some OEM ROMs).
 */
@Composable
internal fun CoverImage(
    model: Any?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
) {
    val fallback = ColorPainter(Color(0xFF18181B))
    AsyncImage(
        model = model,
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        placeholder = fallback,
        error = fallback,
        fallback = fallback,
        modifier = modifier,
    )
}
