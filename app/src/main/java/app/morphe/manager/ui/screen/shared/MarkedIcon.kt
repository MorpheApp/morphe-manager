/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.morphe.manager.ui.theme.contrastingContent

/** The most a mark hangs past the corner of its icon, room a caller may need to leave for it. */
val IconMarkOverhang = 6.dp

/** Size of the icon over the outcome of something done to one app or source, such as a patching run. */
val ResultIconSize = 112.dp

/** Width of the gap cut out of the icon around a mark. */
private val IconMarkGap = 3.dp

/**
 * [content] in a square of [iconSize] with [mark] cut into its bottom end corner, on a disc of
 * [markColor] and left out while null. The mark grows in and out as it comes and goes.
 *
 * @param markSize Diameter of the mark's disc, the gap around it aside.
 * @param markContentColor Color of the mark's own icon on its disc.
 * @param contentFraction Share of the square the icon covers, as [AppIconContentFraction] for an
 *   app's icon, so the mark hangs off the icon's own edge rather than the square's empty corner.
 */
@Composable
fun MarkedIcon(
    mark: ImageVector?,
    markColor: Color,
    iconSize: Dp,
    modifier: Modifier = Modifier,
    markSize: Dp = iconSize * 0.4f - IconMarkGap * 2,
    markContentColor: Color = markColor.contrastingContent(),
    contentFraction: Float = 1f,
    content: @Composable () -> Unit
) {
    val cutSize = markSize + IconMarkGap * 2
    val overhang = IconMarkOverhang - iconSize * (1f - contentFraction) / 2f
    val transition = updateTransition(mark, label = "icon_mark")
    // Read while drawing, so the mark grows without recomposing the icon under it
    val presence = transition.animateFloat(label = "icon_mark_presence") {
        if (it != null) 1f else 0f
    }
    // The mark on its way out is the one it was until then
    val shown = transition.targetState ?: transition.currentState

    Box(modifier = modifier.size(iconSize)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                // The gap is cleared from the icon rather than painted over it, so it shows
                // whatever lies behind. Composited apart only while there is a gap to clear
                .graphicsLayer {
                    compositingStrategy =
                        if (presence.value > 0f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                }
                .drawWithContent {
                    drawContent()
                    val cutRadius = cutSize.toPx() / 2f
                    val inset = cutRadius - overhang.toPx()
                    // The end corner is the left one in RTL
                    val endX = endEdgeX(size.width, layoutDirection.isRtl, inset)
                    clearMarkGap(presence.value, cutRadius, Offset(endX, size.height - inset))
                }
        ) {
            content()
        }
        shown?.let {
            IconMark(
                icon = it,
                color = markColor,
                contentColor = markContentColor,
                size = markSize,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = overhang, y = overhang)
                    .markPresence(presence)
                    .padding(IconMarkGap)
            )
        }
    }
}

/** Scales the mark to how far it has grown in, around its own center where its gap is cut. */
private fun Modifier.markPresence(presence: State<Float>): Modifier = graphicsLayer {
    scaleX = presence.value
    scaleY = presence.value
}

/** Clears the gap around the mark centered at [center], grown in as far as [scale]. */
private fun DrawScope.clearMarkGap(scale: Float, radius: Float, center: Offset) {
    if (scale <= 0f) return
    drawCircle(
        color = Color.Black,
        radius = radius * scale,
        center = center,
        blendMode = BlendMode.Clear
    )
}

/** [icon] on a disc of [color] and [size], the mark [MarkedIcon] cuts into an icon's corner. */
@Composable
private fun IconMark(
    icon: ImageVector,
    color: Color,
    size: Dp,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .background(color, CircleShape)
    ) {
        // A mark swapped for another stays grown in, so only its glyph changes
        Crossfade(targetState = icon, label = "icon_mark_glyph") {
            Icon(
                imageVector = it,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(size * 0.75f)
            )
        }
    }
}

/**
 * [icon] on a disc filling its slot, for something with no picture of its own. A [picture] covers it
 * once it loads.
 */
@Composable
fun IconDisc(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    picture: @Composable () -> Unit = {}
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxSize()
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.fillMaxSize(0.45f)
        )
        picture()
    }
}
