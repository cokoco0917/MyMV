package com.mymv.app.ui.screens

import android.graphics.ColorFilter
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter

/**
 * Player colour settings, expressed the same way the Web client does
 * (percent values). They are applied as a view-layer [RenderEffect] on the
 * video surface instead of a Media3 effect chain: changing Media3 effects after
 * prepare() rebuilds the render pipeline and stops playback (see the 2026-12-10
 * logcat report). The view layer updates in place and never touches the player.
 */
data class ColorAdjustments(
    val brightnessPercent: Float = 100f,
    val contrastPercent: Float = 100f,
    val saturationPercent: Float = 100f,
    val hueDegrees: Float = 0f,
) {
    val isDefault: Boolean
        get() = brightnessPercent == 100f &&
            contrastPercent == 100f &&
            saturationPercent == 100f &&
            hueDegrees == 0f

    /**
     * Same order as the Web CSS filter chain:
     * brightness() → contrast() → saturate() → hue-rotate().
     * Returns null for the neutral state so the video surface can skip the
     * RenderEffect entirely.
     */
    fun toColorFilter(): ColorFilter? {
        if (isDefault) return null

        val matrix = ColorMatrix()

        val brightness = brightnessPercent / 100f
        matrix.postConcat(
            ColorMatrix(
                floatArrayOf(
                    brightness, 0f, 0f, 0f, 0f,
                    0f, brightness, 0f, 0f, 0f,
                    0f, 0f, brightness, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f,
                )
            )
        )

        val contrast = contrastPercent / 100f
        val contrastOffset = 128f * (1f - contrast)
        matrix.postConcat(
            ColorMatrix(
                floatArrayOf(
                    contrast, 0f, 0f, 0f, contrastOffset,
                    0f, contrast, 0f, 0f, contrastOffset,
                    0f, 0f, contrast, 0f, contrastOffset,
                    0f, 0f, 0f, 1f, 0f,
                )
            )
        )

        matrix.postConcat(ColorMatrix().apply { setSaturation(saturationPercent / 100f) })

        if (hueDegrees != 0f) {
            val hue = ColorMatrix()
            hue.setRotate(0, hueDegrees)
            hue.setRotate(1, hueDegrees)
            hue.setRotate(2, hueDegrees)
            matrix.postConcat(hue)
        }

        return ColorMatrixColorFilter(matrix)
    }
}
