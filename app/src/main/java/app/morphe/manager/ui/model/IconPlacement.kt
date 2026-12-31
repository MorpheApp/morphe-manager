/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAndroidRectF
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toSize
import app.morphe.manager.domain.branding.AdaptiveIcon

/** Measures of an adaptive icon and of the notification icon, with how far a picture on them scales. */
object IconMeasures {
    // Transform constraints
    const val MIN_SCALE = 0.5f
    const val MAX_SCALE = 2.5f
    // How far past its starting size a picture can still be zoomed in
    const val ZOOM_HEADROOM = 1.5f

    // A launcher shows the middle 72 dp of the 108 dp layer, and every icon shape keeps a
    // 66 dp circle, so the picture starts fitted into that circle
    const val VISIBLE_FRACTION = 72f / 108f
    const val SAFE_ZONE_FRACTION = 66f / 108f

    // A notification icon keeps its glyph to the middle 20 dp of its 24 dp canvas
    const val NOTIFICATION_LIVE_FRACTION = 20f / 24f
    // Notification icon must not exceed the status bar slot boundary
    const val MAX_NOTIFICATION_SCALE = 1f / NOTIFICATION_LIVE_FRACTION
}

/** A square in the middle of a square [side] across, spanning [fraction] of it. */
fun centeredSquare(side: Float, fraction: Float): Rect {
    val inset = side * (1f - fraction) / 2
    return Rect(inset, inset, side - inset, side - inset)
}

/** Bounds of a [picture] on an icon layer [side] across, the whole of it fitted into the safe zone. */
fun ImageTransform.placeOnLayer(side: Float, picture: IntSize): Rect = place(
    frame = Size(side, side),
    box = centeredSquare(side, IconMeasures.SAFE_ZONE_FRACTION),
    size = picture,
    fitted = Rect(Offset.Zero, picture.toSize())
)

/** Bounds of a [picture] on a notification icon [side] across, its [content] kept to the live area. */
fun notificationBounds(side: Float, picture: IntSize, content: Rect, scale: Float): Rect =
    ImageTransform(scale = scale).place(
        frame = Size(side, side),
        box = centeredSquare(side, IconMeasures.NOTIFICATION_LIVE_FRACTION),
        size = picture,
        fitted = content
    )

/** The icon to write for this picture, placed as the previews show it. */
fun PickedImage.toIcon(background: Color, transform: ImageTransform, notificationScale: Float) = AdaptiveIcon(
    picture = bitmap,
    backgroundColor = background.toArgb(),
    layerBounds = { side -> transform.placeOnLayer(side.toFloat(), size).toAndroidRectF() },
    notificationBounds = if (isOpaque) {
        null
    } else {
        { side -> notificationBounds(side.toFloat(), size, content, notificationScale).toAndroidRectF() }
    }
)

/** An opaque picture starts covering the whole layer, so the background never shows around it. */
fun PickedImage.startingTransform(): ImageTransform = if (isOpaque) {
    val aspect = maxOf(size.width, size.height).toFloat() / minOf(size.width, size.height)
    ImageTransform(scale = aspect / IconMeasures.SAFE_ZONE_FRACTION)
} else {
    ImageTransform()
}

/** How far the picture zooms, with room past where it starts. */
fun PickedImage.maxIconScale(): Float =
    maxOf(IconMeasures.MAX_SCALE, startingTransform().scale * IconMeasures.ZOOM_HEADROOM)
