/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.util

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.ui.graphics.Color
import androidx.core.graphics.scale

/** Side of the thumbnail an accent is read from: enough for a logo's colors, cheap to walk. */
private const val ACCENT_SAMPLE_SIZE = 24

/** Hue bands pixels are sorted into, so shades of one color pool rather than compete. */
private const val ACCENT_HUE_BUCKETS = 24

// Below these a pixel is gray or near black, which carries no hue worth taking on
private const val ACCENT_MIN_SATURATION = 0.25f
private const val ACCENT_MIN_VALUE = 0.2f

/**
 * The color a picture reads as: the hue most of its vivid pixels share, averaged over them. Null
 * for a picture with no color to speak of, such as a black or white logo.
 */
fun Bitmap.accentColor(): Color? {
    val sample = scale(ACCENT_SAMPLE_SIZE, ACCENT_SAMPLE_SIZE)
    val pixels = IntArray(ACCENT_SAMPLE_SIZE * ACCENT_SAMPLE_SIZE)
    sample.getPixels(pixels, 0, ACCENT_SAMPLE_SIZE, 0, 0, ACCENT_SAMPLE_SIZE, ACCENT_SAMPLE_SIZE)
    // A picture already that small comes back as itself, which may be the cached one
    if (sample !== this) sample.recycle()

    // Weighted by how vivid a pixel is, so a logo's color outweighs its shading
    val weights = FloatArray(ACCENT_HUE_BUCKETS)
    val reds = FloatArray(ACCENT_HUE_BUCKETS)
    val greens = FloatArray(ACCENT_HUE_BUCKETS)
    val blues = FloatArray(ACCENT_HUE_BUCKETS)
    val hsv = FloatArray(3)
    for (pixel in pixels) {
        if (AndroidColor.alpha(pixel) < 128) continue
        AndroidColor.colorToHSV(pixel, hsv)
        if (hsv[1] < ACCENT_MIN_SATURATION || hsv[2] < ACCENT_MIN_VALUE) continue

        val bucket = (hsv[0] / 360f * ACCENT_HUE_BUCKETS).toInt().coerceAtMost(ACCENT_HUE_BUCKETS - 1)
        val weight = hsv[1] * hsv[2]
        weights[bucket] += weight
        reds[bucket] += AndroidColor.red(pixel) * weight
        greens[bucket] += AndroidColor.green(pixel) * weight
        blues[bucket] += AndroidColor.blue(pixel) * weight
    }

    val bucket = weights.indices.maxBy { weights[it] }
    val weight = weights[bucket].takeIf { it > 0f } ?: return null
    return Color(
        red = reds[bucket] / weight / 255f,
        green = greens[bucket] / weight / 255f,
        blue = blues[bucket] / weight / 255f
    )
}
