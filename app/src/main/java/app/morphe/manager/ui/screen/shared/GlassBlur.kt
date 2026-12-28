/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.os.Build
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.morphe.manager.ui.theme.ThemeTraitsDefaults
import kotlin.math.ceil

private val GlassBlurRadius = 20.dp

// The blur hides the lost detail, and the content is drawn again at a quarter of its pixels
private const val GlassBlurScale = 0.5f

/** How much of its color a glass surface keeps over what it blurs. */
private const val GlassTintAlpha = 0.55f

/** [GlassTintAlpha] of a surface whose small text opens over the content, such as a menu. */
const val DenseGlassTintAlpha = 0.7f

// Android 12 has blur effects too, but keeps drawing an old one while the content under it scrolls
@ChecksSdkIntAtLeast(api = Build.VERSION_CODES.S_V2)
internal val canBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2

/**
 * Content marked with [backdropSource] for the glass floating over it to blur, see [glassFill].
 * Recorded only while there is such glass. Without a [layer] nothing blurs and the glass is solid.
 */
@Stable
class GlassBackdrop internal constructor(internal val layer: GraphicsLayer?) {
    internal var glassCount by mutableIntStateOf(0)
    internal var isRecorded by mutableStateOf(false)

    // The same object after every move, so each one set has to count as a change
    internal var coordinates by mutableStateOf<LayoutCoordinates?>(null, neverEqualPolicy())
}

@Composable
fun rememberGlassBackdrop(): GlassBackdrop {
    val layer = if (canBlur && ThemeTraitsDefaults.blur()) rememberGraphicsLayer() else null
    return remember(layer) { GlassBackdrop(layer) }
}

/**
 * What the headers, bars, panels and buttons floating over a screen or a [ListDialog] blur,
 * handed down from the content they float over. Null where nothing is, which leaves them solid.
 *
 * Provided only to what floats over the content marked as its source, never inside that content,
 * where a surface would blur the layer it is drawn into. A dialog or sheet resets it to null, as
 * it stands over the content it was opened from rather than in it.
 */
val LocalGlassBackdrop = staticCompositionLocalOf<GlassBackdrop?> { null }

/**
 * The whole app, for what opens in a window of its own over it, such as a menu. Never for a surface
 * drawn within the app, which would blur itself.
 */
val LocalAppBackdrop = staticCompositionLocalOf<GlassBackdrop?> { null }

/** Marks the content that glass on [backdrop] floats over and blurs. */
fun Modifier.backdropSource(backdrop: GlassBackdrop): Modifier {
    val layer = backdrop.layer ?: return this
    return onGloballyPositioned { backdrop.coordinates = it }
        // Redrawn on its own, not each time something beside it is
        .graphicsLayer()
        .drawWithContent {
            val record = backdrop.glassCount > 0
            if (record) {
                layer.record { this@drawWithContent.drawContent() }
                drawLayer(layer)
            } else {
                drawContent()
            }
            backdrop.isRecorded = record
        }
}

/**
 * Fills a floating surface with what scrolls under it blurred under its [glass] tint, thin enough
 * to hint at what passes beneath. Where there is no [backdrop], the platform cannot blur or the
 * appearance settings turn it off, the fill is solid, so the content stays hidden either way.
 */
@Composable
fun Modifier.glassFill(
    glass: Color,
    shape: Shape,
    backdrop: GlassBackdrop? = LocalGlassBackdrop.current,
    tintAlpha: Float = GlassTintAlpha
): Modifier {
    val page = MaterialTheme.colorScheme.background
    val tint = glass.compositeOver(page)
    val content = backdrop?.layer ?: return background(tint, shape)

    DisposableEffect(backdrop) {
        backdrop.glassCount++
        onDispose { backdrop.glassCount-- }
    }
    val radius = with(LocalDensity.current) { GlassBlurRadius.toPx() } * GlassBlurScale
    val blur = rememberGraphicsLayer()
    val effect = remember(radius) { BlurEffect(radius, radius) }
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null, neverEqualPolicy()) }

    return onGloballyPositioned { coordinates = it }
        .clip(shape)
        .drawBehind {
            blur.renderEffect = effect
            blur.record(size = IntSize(ceil(size.width * GlassBlurScale).toInt(), ceil(size.height * GlassBlurScale).toInt())) {
                drawRect(page)
                val origin = coordinates?.originOf(backdrop.coordinates)
                if (backdrop.isRecorded && origin != null) {
                    scale(GlassBlurScale, pivot = Offset.Zero) {
                        translate(origin.x, origin.y) { drawLayer(content) }
                    }
                }
            }
            scale(1 / GlassBlurScale, pivot = Offset.Zero) { drawLayer(blur) }
            drawRect(tint, alpha = tintAlpha)
        }
}

/** Where [other] starts in these coordinates, across windows too, or null while either is gone. */
private fun LayoutCoordinates.originOf(other: LayoutCoordinates?): Offset? = when {
    other == null || !other.isAttached || !isAttached -> null
    findRootCoordinates() == other.findRootCoordinates() -> localPositionOf(other, Offset.Zero)
    else -> other.positionOnScreen() - positionOnScreen()
}
