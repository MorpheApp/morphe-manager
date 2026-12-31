/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import android.graphics.Bitmap
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toSize
import androidx.core.graphics.scale
import kotlin.math.abs

// Offsets are shares of the frame, so a picture can at most center on its edge
private const val MAX_OFFSET = 0.5f
private const val SNAP_THRESHOLD = 0.02f

// Alpha above which a pixel counts as part of the picture rather than its faint margin
private const val CONTENT_ALPHA_THRESHOLD = 32

/** The point in the middle of a box, where pictures meet the box they are fitted into by default. */
val CenterAnchor = Offset(0.5f, 0.5f)

/** A picture picked for a creator, with what the creators need to know about it, worked out once. */
class PickedImage(val bitmap: Bitmap) {
    val image: ImageBitmap = bitmap.asImageBitmap()
    val size = IntSize(bitmap.width, bitmap.height)
    val bounds = Rect(Offset.Zero, size.toSize())
    val isOpaque = !bitmap.hasTransparentPixels()

    /** The visible part, so margins baked into the file do not shrink a picture fitted by it. */
    val content: Rect = if (isOpaque) bounds else bitmap.contentBounds() ?: bounds
}

/** Where a creator places a picture: its scale, and its offsets as shares of the frame it is drawn in. */
@Immutable
data class ImageTransform(
    val scale: Float = 1f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f
) {
    /**
     * Bounds of a [size] picture in a [frame]. At scale 1 its [fitted] part fills [box] as far as its
     * proportions allow, the two meeting at [anchor], a point given as shares of each.
     */
    fun place(frame: Size, box: Rect, size: IntSize, fitted: Rect, anchor: Offset = CenterAnchor): Rect {
        val factor = scale * minOf(box.width / fitted.width, box.height / fitted.height)
        val target = box.pointAt(anchor) + Offset(offsetX * frame.width, offsetY * frame.height)
        return Rect(target - fitted.pointAt(anchor) * factor, size.toSize() * factor)
    }

    /** This transform zoomed by [zoom] within [scaleRange] and moved to [offset], snapping near its anchor. */
    fun movedTo(offset: Offset, zoom: Float, scaleRange: ClosedFloatingPointRange<Float>): ImageTransform {
        val kept = withinFrame(offset)
        return ImageTransform(
            scale = (scale * zoom).coerceIn(scaleRange),
            offsetX = kept.x.snapped(),
            offsetY = kept.y.snapped()
        )
    }

    companion object {
        /** [offset] kept to where the picture is at most centered on the edge of its frame. */
        fun withinFrame(offset: Offset) =
            Offset(offset.x.coerceIn(-MAX_OFFSET, MAX_OFFSET), offset.y.coerceIn(-MAX_OFFSET, MAX_OFFSET))
    }
}

/** The point of this rectangle at [anchor], given as shares of its size. */
fun Rect.pointAt(anchor: Offset) = Offset(left + width * anchor.x, top + height * anchor.y)

private fun Float.snapped() = if (abs(this) < SNAP_THRESHOLD) 0f else this

/** Bounds of the pixels that are not close to transparent, or null when there are none. */
private fun Bitmap.contentBounds(): Rect? {
    val row = IntArray(width)
    var left = width
    var top = -1
    var right = -1
    var bottom = -1
    for (y in 0 until height) {
        getPixels(row, 0, width, 0, y, width, 1)
        for (x in 0 until width) {
            if (android.graphics.Color.alpha(row[x]) > CONTENT_ALPHA_THRESHOLD) {
                left = minOf(left, x)
                right = maxOf(right, x)
                if (top < 0) top = y
                bottom = y
            }
        }
    }
    return if (top < 0) null else Rect(left.toFloat(), top.toFloat(), right + 1f, bottom + 1f)
}

// Checks a scaled-down sample of the bitmap to determine if any pixel has transparency
private fun Bitmap.hasTransparentPixels(): Boolean {
    if (!hasAlpha()) return false
    val sampleWidth = minOf(width, 64)
    val sampleHeight = minOf(height, 64)
    val scaled = this.scale(sampleWidth, sampleHeight, false)
    val pixels = IntArray(sampleWidth * sampleHeight)
    scaled.getPixels(pixels, 0, sampleWidth, 0, 0, sampleWidth, sampleHeight)
    if (scaled !== this) scaled.recycle()
    return pixels.any { android.graphics.Color.alpha(it) < 255 }
}
