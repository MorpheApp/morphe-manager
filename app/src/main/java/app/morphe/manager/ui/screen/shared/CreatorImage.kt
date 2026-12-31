/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.morphe.manager.ui.model.ImageTransform
import app.morphe.manager.ui.model.PickedImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** [rememberImagePicker] whose picture is analyzed off the main thread before [onPicked] gets it. */
@Composable
fun rememberPickedImagePicker(onPicked: (PickedImage) -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    val currentOnPicked by rememberUpdatedState(onPicked)
    return rememberImagePicker { bitmap ->
        scope.launch { currentOnPicked(withContext(Dispatchers.Default) { PickedImage(bitmap) }) }
    }
}

/**
 * Drag moves and pinch zooms [transform] within [scaleRange]. The gesture follows the finger and only
 * what is shown snaps, so a picture snapped onto its anchor can still be pulled off it.
 * [onGestureChange] hears when a gesture starts and ends.
 */
@Composable
fun Modifier.imageTransformGestures(
    transform: ImageTransform,
    scaleRange: ClosedFloatingPointRange<Float>,
    onTransformChange: (ImageTransform) -> Unit,
    onGestureChange: (Boolean) -> Unit
): Modifier {
    val currentTransform by rememberUpdatedState(transform)
    val currentScaleRange by rememberUpdatedState(scaleRange)
    val currentOnTransformChange by rememberUpdatedState(onTransformChange)
    val currentOnGestureChange by rememberUpdatedState(onGestureChange)

    return pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            currentOnGestureChange(true)
            var offset = Offset(currentTransform.offsetX, currentTransform.offsetY)
            do {
                val event = awaitPointerEvent()
                val pan = event.calculatePan()
                val zoom = event.calculateZoom()
                if (pan != Offset.Zero || zoom != 1f) {
                    offset = ImageTransform.withinFrame(
                        Offset(offset.x + pan.x / size.width, offset.y + pan.y / size.height)
                    )
                    currentOnTransformChange(currentTransform.movedTo(offset, zoom, currentScaleRange))
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                }
            } while (event.changes.any { it.pressed })
            currentOnGestureChange(false)
        }
    }
}

/**
 * What an image editor answers to: [imageTransformGestures] once it holds an image, and before
 * that a tap within [shape] that picks one, announced as [selectLabel].
 */
@Composable
fun Modifier.imageEditorInput(
    hasImage: Boolean,
    transform: ImageTransform,
    scaleRange: ClosedFloatingPointRange<Float>,
    shape: Shape,
    selectLabel: String,
    onTransformChange: (ImageTransform) -> Unit,
    onGestureChange: (Boolean) -> Unit,
    onSelectImage: () -> Unit
): Modifier = if (hasImage) {
    imageTransformGestures(transform, scaleRange, onTransformChange, onGestureChange)
} else {
    clickable(
        interactionSource = null,
        indication = shapedIndication(shape),
        onClickLabel = selectLabel,
        onClick = onSelectImage
    )
}

/** Stroke of the dashed guides drawn over a creator's editor. */
fun Density.dashedGuideStroke() = Stroke(
    width = 1.5.dp.toPx(),
    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))
)

/** Lines through [anchor] along each axis [transform] sits snapped on. */
fun DrawScope.drawSnapGuides(transform: ImageTransform, anchor: Offset, color: Color, stroke: Stroke) {
    if (transform.offsetX == 0f) {
        drawLine(color, Offset(anchor.x, 0f), Offset(anchor.x, size.height), stroke.width, pathEffect = stroke.pathEffect)
    }
    if (transform.offsetY == 0f) {
        drawLine(color, Offset(0f, anchor.y), Offset(size.width, anchor.y), stroke.width, pathEffect = stroke.pathEffect)
    }
}

/** Draws [image] into [bounds], recolored to [tint] where it is not transparent. */
fun DrawScope.drawPicture(image: ImageBitmap, bounds: Rect, tint: Color? = null) {
    drawImage(
        image = image,
        dstOffset = IntOffset(bounds.left.roundToInt(), bounds.top.roundToInt()),
        dstSize = IntSize(bounds.width.roundToInt(), bounds.height.roundToInt()),
        colorFilter = tint?.let { ColorFilter.tint(it, BlendMode.SrcIn) }
    )
}
