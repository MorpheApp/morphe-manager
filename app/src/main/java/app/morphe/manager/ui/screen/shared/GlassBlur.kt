/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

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
import androidx.compose.ui.graphics.drawscope.DrawScope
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
import app.morphe.manager.domain.manager.GlassStyle
import app.morphe.manager.ui.theme.ThemeTraitsDefaults
import kotlin.math.ceil

internal val GlassBlurRadius = 20.dp

// The blur hides the lost detail, and the content is drawn again at a quarter of its pixels
private const val GlassBlurScale = 0.5f

/**
 * How much a glass surface hides of the content under it, by what stands on it.
 *
 * @param frostedTint How much of its color the surface keeps over what it blurs.
 * @param liquidTint The same on clear liquid glass, which only tints this little to stay clear.
 * @param overControls Whether the glass lies over the text rather than under it, which it then leaves
 *   as sharp and as bright as it is.
 */
enum class GlassDensity(
    internal val frostedTint: Float,
    internal val liquidTint: Float,
    internal val overControls: Boolean = false
) {
    /** A bar or a button, of icons and labels. */
    CONTROL(0.55f, 0.17f),

    /** A control that is picked or stands out, which its color has to show. */
    ACCENT(0.55f, 0.42f),

    /** A header or a panel, of text and controls. */
    PANEL(0.55f, 0.4f),

    /** Small text that opens over the content, such as a menu. */
    OVERLAY(0.7f, 0.5f),

    /** A message, whose color is the inverse of the page's and has to stand out from it. */
    MESSAGE(0.85f, 0.7f),

    /** A lens held over controls. */
    LENS(0.55f, 0f, overControls = true)
}

/** An edge of the screen a surface stands at. */
enum class ScreenEdge { TOP, BOTTOM }

/**
 * Content marked with [backdropSource] for the glass floating over it to blur, see [glassFill].
 * Recorded only while there is such glass. Without a [layer] nothing blurs and the glass is solid.
 *
 * @param behind What shows around and through this content, for content that floats itself.
 */
@Stable
class GlassBackdrop internal constructor(internal val layer: GraphicsLayer?, internal val behind: GlassBackdrop?) {
    internal var glassCount by mutableIntStateOf(0)
    internal var isRecorded by mutableStateOf(false)

    // The same object after every move, so each one set has to count as a change
    internal var coordinates by mutableStateOf<LayoutCoordinates?>(null, neverEqualPolicy())
}

@Composable
fun rememberGlassBackdrop(behind: GlassBackdrop? = null): GlassBackdrop {
    val layer = if (ThemeTraitsDefaults.glassStyle() != GlassStyle.SOLID) rememberGraphicsLayer() else null
    return remember(layer, behind) { GlassBackdrop(layer, behind) }
}

/**
 * What the headers, bars, panels and buttons floating over a page blur, handed down from the
 * content they float over. Null where nothing is, which leaves them solid.
 *
 * Provided only to what floats over the content marked as its source, never inside that content,
 * where a surface would blur the layer it is drawn into. A dialog resets it to null, as it
 * stands over the content it was opened from rather than in it.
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
 * Fills a floating surface with what scrolls under it, blurred or bent as the glass style has it,
 * under its [glass] tint, thin enough to hint at what passes beneath. Where there is no [backdrop],
 * the platform cannot draw glass or the style is solid, the fill hides the content.
 *
 * @param docked The edge of the screen the surface runs up to, over its whole width.
 * @param litEdge Whether light catches on the edge of liquid glass, in place of its [glassBorder].
 */
@Composable
fun Modifier.glassFill(
    glass: Color,
    shape: Shape,
    backdrop: GlassBackdrop? = LocalGlassBackdrop.current,
    density: GlassDensity = GlassDensity.CONTROL,
    docked: ScreenEdge? = null,
    litEdge: Boolean = ThemeTraitsDefaults.hasOutlines()
): Modifier {
    val page = MaterialTheme.colorScheme.background
    val tint = glass.compositeOver(page)
    if (backdrop?.layer == null) return background(tint, shape)
    if (isLiquidGlass(backdrop)) return liquidGlassFill(tint, shape, backdrop, density, docked, litEdge)

    KeepRecorded(backdrop)
    val radius = with(LocalDensity.current) { GlassBlurRadius.toPx() } * GlassBlurScale
    val blur = rememberGraphicsLayer()
    val effect = remember(radius) { BlurEffect(radius, radius) }
    val place = remember(backdrop) { GlassPlace(backdrop) }

    return onGloballyPositioned { place.coordinates = it }
        .clip(shape)
        .drawBehind {
            blur.renderEffect = effect
            blur.record(size = IntSize(ceil(size.width * GlassBlurScale).toInt(), ceil(size.height * GlassBlurScale).toInt())) {
                drawRect(page)
                scale(GlassBlurScale, pivot = Offset.Zero) { drawBackdrop(place) }
            }
            scale(1 / GlassBlurScale, pivot = Offset.Zero) { drawLayer(blur) }
            drawRect(tint, alpha = density.frostedTint)
        }
}

/** Has [backdrop] recorded for as long as the glass calling this is on screen. */
@Composable
internal fun KeepRecorded(backdrop: GlassBackdrop) = DisposableEffect(backdrop) {
    backdrop.glassCount++
    onDispose { backdrop.glassCount-- }
}

/**
 * Where a piece of glass lies over [backdrop] and what is behind it. That stays the same while they all
 * move together, as with a page sliding in, which then does not have the glass blurred anew every frame.
 */
@Stable
internal class GlassPlace(backdrop: GlassBackdrop) {
    // The same object after every move, so each one set has to count as a change
    var coordinates by mutableStateOf<LayoutCoordinates?>(null, neverEqualPolicy())

    // The farthest behind first, as they are drawn
    private val backdrops = generateSequence(backdrop) { it.behind }.toList().asReversed()

    /** What the glass covers and where each of it starts, seen from the glass. */
    val covered by derivedStateOf { backdrops.map { it to coordinates?.originOf(it.coordinates) } }
}

/** Draws what the glass at [place] covers. */
internal fun DrawScope.drawBackdrop(place: GlassPlace) = place.covered.forEach { [backdrop, origin] ->
    val content = backdrop.layer
    if (origin != null && content != null && backdrop.isRecorded) {
        translate(origin.x, origin.y) { drawLayer(content) }
    }
}

/** Where [other] starts in these coordinates, across windows too, or null while either is gone. */
private fun LayoutCoordinates.originOf(other: LayoutCoordinates?): Offset? = when {
    other == null || !other.isAttached || !isAttached -> null
    findRootCoordinates() == other.findRootCoordinates() -> localPositionOf(other, Offset.Zero)
    else -> other.positionOnScreen() - positionOnScreen()
}
