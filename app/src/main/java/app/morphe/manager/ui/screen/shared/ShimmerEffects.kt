/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

/** How long what marks a load holds back, longer than a load read from disk. */
private val LOADING_MARK_DELAY = 300.milliseconds

/** Whether a load has gone on long enough to be marked, so one that finishes at once flashes nothing. */
@Composable
fun rememberLoadLasts(): Boolean = produceState(initialValue = false) {
    delay(LOADING_MARK_DELAY)
    value = true
}.value

/** Shows a placeholder only once its load lasts, see [rememberLoadLasts], keeping its room until then. */
@Composable
fun Modifier.shownOnceLoadLasts(): Modifier {
    val alpha by animateFloatAsState(
        targetValue = if (rememberLoadLasts()) 1f else 0f,
        animationSpec = Animations.defaultTween(),
        label = "placeholder_alpha"
    )
    return graphicsLayer { this.alpha = alpha }
}

/**
 * How what was read takes the place of its placeholder. It fades in where the placeholder had come
 * up, see [rememberLoadLasts]. Before that it is there at once, as a page that has only just opened
 * would otherwise go on filling in after it has come to rest.
 */
@Composable
fun rememberLoadedTransition(): AnimatedContentTransitionScope<*>.() -> ContentTransform =
    if (rememberLoadLasts()) Animations.fadeCrossfade() else Animations.swapAtOnce

/**
 * [FoldingVisibility] for what depends on something the page reads, such as the actions for it. As
 * the page opens it comes and goes at once, see [rememberLoadedTransition].
 */
@Composable
fun LoadedVisibility(visible: Boolean, content: @Composable AnimatedVisibilityScope.() -> Unit) =
    FoldingVisibility(visible = visible, eased = rememberLoadLasts(), content = content)

// progress in [0, 1]: 0 = band fully off top-left, 1 = band fully off bottom-right
internal fun DrawScope.drawDiagonalShimmer(progress: Float, color: Color) {
    val totalDiag = size.width + size.height
    val bandWidth = totalDiag * 0.4f
    val cCenter = progress * (totalDiag + bandWidth * 2f) - bandWidth
    val cStart = cCenter - bandWidth
    val cEnd = cCenter + bandWidth
    drawRect(
        brush = Brush.linearGradient(
            colors = listOf(Color.Transparent, color, Color.Transparent),
            start = Offset(cStart / 2f, cStart / 2f),
            end = Offset(cEnd / 2f, cEnd / 2f)
        )
    )
}

/**
 * Base shimmer box with animated gradient effect.
 * Reusable component for any loading state.
 */
@Composable
fun ShimmerBox(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(Defaults.CornerSmall),
    baseColor: Color = Color.Unspecified
) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    val surface = MaterialTheme.colorScheme.surface
    val resolvedBaseColor = if (baseColor == Color.Unspecified) onSurface else baseColor
    // The shimmer band must be lighter than the base. In dark theme onSurface is light so it works
    // directly; in light theme surface is lighter, so use it instead to produce a bright glint
    val shimmerColor = if (surface.luminance() > onSurface.luminance()) surface.copy(alpha = 0.7f)
    else onSurface.copy(alpha = 0.35f)

    val infiniteTransition = rememberInfiniteTransition(label = "shimmer")

    // State<Float> (not `by`) so .value in drawBehind is a draw-phase observation - only the draw
    // lambda re-runs per frame. initialValue=0.5 keeps the band on-screen from frame 1
    val shimmerProgressState: State<Float> = infiniteTransition.animateFloat(
        initialValue = 0.5f,
        targetValue = 1.5f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmer_progress"
    )
    val pulseAlphaState: State<Float> = infiniteTransition.animateFloat(
        initialValue = 0.2f,
        targetValue = 0.3f,
        animationSpec = infiniteRepeatable(
            animation = tween(1000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_alpha"
    )

    Box(
        modifier = modifier
            .clip(shape)
            .drawBehind {
                val progress = shimmerProgressState.value % 1f
                val alpha = pulseAlphaState.value
                drawRect(color = resolvedBaseColor.copy(alpha = alpha))
                drawDiagonalShimmer(progress, shimmerColor)
            }
    )
}

/**
 * Simple shimmer element for text-like loading states.
 */
@Composable
fun ShimmerText(
    modifier: Modifier = Modifier,
    widthFraction: Float = 0.6f,
    height: Dp = 16.dp
) {
    ShimmerBox(
        modifier = modifier
            .fillMaxWidth(widthFraction)
            .height(height),
        shape = RoundedCornerShape(Defaults.CornerExtraSmall)
    )
}

/**
 * Shimmer loading placeholder for APK item.
 */
@Composable
fun ShimmerApkItem() {
    SectionCard(modifier = Modifier.shownOnceLoadLasts()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Defaults.SpaceLarge),
            horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceMedium),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ShimmerBox(
                modifier = Modifier.size(48.dp),
                shape = RoundedCornerShape(Defaults.CornerMedium)
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(Defaults.SpaceExtraSmall)
            ) {
                ShimmerText(widthFraction = 0.6f, height = 18.dp)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    ShimmerText(widthFraction = 0.8f, height = 14.dp)
                    ShimmerText(widthFraction = 0.4f, height = 14.dp)
                    ShimmerText(widthFraction = 0.25f, height = 14.dp)
                }
            }
        }
    }
}

/**
 * Placeholder for one collapsed source card, for the moment between the page opening and the
 * bundle store having read the database.
 */
@Composable
fun ShimmerBundleRow() {
    val cardStyle = glassCardStyle()
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(cardStyle.cardRadius),
        color = cardStyle.flatFill(null),
        border = CardBorder.of(cardStyle.flatEdgeColor)
    ) {
        // Laid out as the card's header, so the real one takes its place without a jump
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(cardStyle.cardHeight)
                .padding(horizontal = cardStyle.contentPadding),
            horizontalArrangement = Arrangement.spacedBy(cardStyle.contentSpacing),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ShimmerBox(
                modifier = Modifier
                    .size(cardStyle.iconSize)
                    .wrapContentSize()
                    .fillMaxSize(AppIconContentFraction),
                shape = CircleShape
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(cardStyle.textSpacing)
            ) {
                ShimmerLine(
                    height = with(LocalDensity.current) { cardStyle.titleStyle.lineHeight.toDp() },
                    widthFraction = 0.55f
                )
                ShimmerLine(height = statusBadgeHeight, widthFraction = 0.4f)
            }
        }
    }
}

/** Placeholder of a [CompactListCard] while its list is read, with as many [descriptionLines] as its rows. */
@Composable
fun ShimmerCompactListCard(descriptionLines: Int = 1) {
    CompactListCard(onClick = null, modifier = Modifier.shownOnceLoadLasts()) {
        ShimmerBox(
            modifier = Modifier.size(CompactCardIconSize),
            shape = RoundedCornerShape(Defaults.CornerMedium)
        )
        // Laid out on the lines of the text it stands in for, see [CardHeadingText], so the card
        // keeps its height at any font scale once the real row replaces it
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(Defaults.SpaceExtraSmall)
        ) {
            val density = LocalDensity.current
            ShimmerLine(
                height = with(density) { MaterialTheme.typography.titleSmall.lineHeight.toDp() },
                widthFraction = 0.55f
            )
            Column {
                repeat(descriptionLines) { line ->
                    ShimmerLine(
                        height = with(density) { MaterialTheme.typography.bodySmall.lineHeight.toDp() },
                        widthFraction = if (line == 0) 0.35f else 0.25f
                    )
                }
            }
        }
    }
}

/**
 * A bar on a line of [height], the height of the text or badge it stands in for, so the row keeps
 * its height when the real content replaces it.
 */
@Composable
fun ShimmerLine(
    height: Dp,
    widthFraction: Float,
    baseColor: Color = Color.Unspecified
) {
    Box(modifier = Modifier.height(height), contentAlignment = Alignment.CenterStart) {
        ShimmerBox(
            modifier = Modifier
                .fillMaxWidth(widthFraction)
                .height(height * 0.7f),
            shape = RoundedCornerShape(Defaults.CornerExtraSmall),
            baseColor = baseColor
        )
    }
}
