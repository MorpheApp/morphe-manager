/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.graphics.Canvas
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import app.morphe.manager.R
import app.morphe.manager.ui.theme.MorpheBrandBlue
import app.morphe.manager.ui.theme.MorpheBrandTeal
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The Morphe launcher logo in its own colors, for the white circle Morphe itself is shown in: the
 * source it ships with, and its own update. Scaled up past the foreground's safe zone to fill it.
 */
@Composable
fun MorpheLauncherLogo(modifier: Modifier = Modifier) {
    Image(
        painter = rememberPlatformPainter(R.drawable.ic_launcher_foreground),
        contentDescription = null,
        contentScale = ContentScale.Fit,
        modifier = modifier.graphicsLayer {
            scaleX = 1.5f
            scaleY = 1.5f
        }
    )
}

/**
 * What the Morphe wordmark wears, such as a hat for a holiday.
 *
 * @param drawable Drawn over the mark, in the mark's viewport grown by [WORDMARK_BLEED] on every
 *   side. It reaches past the mark without taking any room.
 * @param anchor Where it rests on the mark, in the mark's own bounds. A touch tosses it up from
 *   there and swings it about that point.
 */
enum class WordmarkDecoration(@param:DrawableRes val drawable: Int, val anchor: TransformOrigin) {
    // The middle of the brim, which the drawable's group turns the hat about
    SANTA_HAT(R.drawable.ic_morphe_wordmark_santa_hat, TransformOrigin(0.196f, 0.104f))
}

/**
 * The Morphe wordmark: the logo's M in its own colors, then the rest of the name in [textColor],
 * so it reads on whatever the theme lays under it. Touched, it sends a wave out from under the
 * finger that runs the M's colors through the name, and tosses what it wears.
 *
 * @param decoration What the mark wears, see [WordmarkDecoration].
 */
@Composable
fun MorpheWordmark(
    modifier: Modifier = Modifier,
    textColor: Color = MaterialTheme.colorScheme.onSurface,
    decoration: WordmarkDecoration? = null
) {
    val touch = remember { WordmarkTouch() }
    val scope = rememberCoroutineScope()
    // Both halves share one viewport, so laid over each other they line up as the one mark
    Box(
        modifier = modifier
            .aspectRatio(WORDMARK_ASPECT_RATIO)
            // A touch gesture alone, so neither a remote nor a screen reader stops on the mark
            .pointerInput(touch) {
                detectTapGestures { scope.launch { touch.play(origin = it.x / size.width) } }
            }
    ) {
        Image(
            painter = rememberPlatformPainter(R.drawable.ic_morphe_wordmark_letter),
            contentDescription = null,
            modifier = Modifier
                .matchParentSize()
                .touchWave(touch) { LetterSheen }
        )
        Image(
            painter = rememberPlatformPainter(R.drawable.ic_morphe_wordmark_text),
            contentDescription = null,
            colorFilter = ColorFilter.tint(textColor),
            modifier = Modifier
                .matchParentSize()
                .touchWave(touch, ::textWaveColor)
        )
        if (decoration != null) {
            Image(
                painter = rememberPlatformPainter(decoration.drawable),
                contentDescription = null,
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        transformOrigin = decoration.anchor
                        translationY = touch.toss.value * size.height
                        rotationZ = touch.swing.value
                    }
                    .layout { measurable, constraints ->
                        val bleed = (constraints.maxHeight * WORDMARK_BLEED).roundToInt()
                        val placeable = measurable.measure(
                            Constraints.fixed(constraints.maxWidth + 2 * bleed, constraints.maxHeight + 2 * bleed)
                        )
                        layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(-bleed, -bleed) }
                    }
            )
        }
    }
}

/** Width over height of the wordmark's viewport, cut to the edges of the letters. */
private const val WORDMARK_ASPECT_RATIO = 428f / 106f

/** How far a decoration's viewport reaches past the wordmark's on every side, as a share of its height. */
private const val WORDMARK_BLEED = 0.5f

/** How much of the wordmark's width its M takes, where the rest of the name starts. */
private const val WORDMARK_LETTER_SHARE = 0.23f

/**
 * The wordmark's answer to a touch: a wave spreading from where it landed, and the toss of what the
 * mark wears. A touch during one starts it over from the new place.
 */
@Stable
private class WordmarkTouch {
    /** How far the wave has spread, from 0 under the finger to 1 once it has left the mark. */
    private val wave = Animatable(1f)

    /** Where along the mark's width the wave spreads from, as a share of it. */
    private var origin by mutableFloatStateOf(0f)

    /** How far up what the mark wears has been tossed, in heights of the mark, negative being up. */
    val toss = Animatable(0f)

    /** How far what the mark wears has swung, in degrees. */
    val swing = Animatable(0f)

    val isWaveRunning get() = wave.value < 1f

    /**
     * How strongly the wave shows [at] a share of the mark's width, from 0 to 1. It is a band
     * running out to both sides of where it started, soft at either edge.
     */
    fun waveStrength(at: Float): Float {
        // The band is past the far end of the mark only once all its width has left it
        val reach = max(origin, 1f - origin) + WAVE_WIDTH
        val front = wave.value * reach
        val distance = abs(at - origin)
        return min(front - distance, distance - (front - WAVE_WIDTH)).div(WAVE_FEATHER).coerceIn(0f, 1f)
    }

    suspend fun play(origin: Float): Unit = coroutineScope {
        this@WordmarkTouch.origin = origin
        launch {
            wave.snapTo(0f)
            wave.animateTo(1f, tween(WAVE_DURATION, easing = LinearEasing))
        }
        launch {
            toss.snapTo(0f)
            toss.animateTo(
                targetValue = 0f,
                animationSpec = keyframes {
                    durationMillis = 520
                    // Slowing on the way up and gathering speed on the way down, as a thrown thing does.
                    // Bracketed, as a leading minus on its own line would negate the keyframe's
                    // result rather than its height
                    0f at 0 using LinearOutSlowInEasing
                    (-0.3f) at 150 using FastOutLinearInEasing
                    0f at 330 using LinearOutSlowInEasing
                    (-0.08f) at 430 using FastOutLinearInEasing
                }
            )
        }
        launch {
            swing.snapTo(0f)
            swing.animateTo(
                targetValue = 0f,
                animationSpec = keyframes {
                    durationMillis = 620
                    (-10f) at 150
                    8f at 300
                    (-5f) at 420
                    2f at 520
                }
            )
        }
    }
}

/**
 * Lays the wave of [touch] over the content, cut to its shape, in the color [colorAt] gives for
 * each share of the width.
 */
private fun Modifier.touchWave(touch: WordmarkTouch, colorAt: (Float) -> Color): Modifier = this
    .graphicsLayer {
        // The wave is blended against the content alone, which takes a layer of its own
        compositingStrategy =
            if (touch.isWaveRunning) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    }
    .drawWithContent {
        drawContent()
        if (!touch.isWaveRunning) return@drawWithContent

        val stops = Array(WAVE_SAMPLES + 1) { index ->
            val at = index / WAVE_SAMPLES.toFloat()
            val color = colorAt(at)
            at to color.copy(alpha = color.alpha * touch.waveStrength(at))
        }
        drawRect(brush = Brush.horizontalGradient(*stops), blendMode = BlendMode.SrcAtop)
    }

/** The wave over the M, which has the colors already: a sheen passing over them. */
private val LetterSheen = Color.White.copy(alpha = 0.45f)

/** The wave over the rest of the name: the M's colors carried on from where the M leaves them. */
private fun textWaveColor(at: Float): Color = lerp(
    MorpheBrandTeal,
    MorpheBrandBlue,
    ((at - WORDMARK_LETTER_SHARE) / (1f - WORDMARK_LETTER_SHARE)).coerceIn(0f, 1f)
)

/** How long the wave takes to leave the mark, in milliseconds. */
private const val WAVE_DURATION = 900

/** Width of the wave's band, and of the fade at each of its edges, as shares of the mark's width. */
private const val WAVE_WIDTH = 0.6f
private const val WAVE_FEATHER = 0.2f

/** How many steps the wave is drawn in across the mark, enough for its edges to read as soft. */
private const val WAVE_SAMPLES = 16

/**
 * Painter for a vector of the Morphe branding, loaded as a platform drawable since `painterResource` cannot
 * be trusted with them in release builds, see [rememberMorpheLogoBitmap].
 */
@Composable
private fun rememberPlatformPainter(@DrawableRes id: Int): Painter {
    val context = LocalContext.current
    return rememberDrawablePainter(drawable = remember(context, id) { ContextCompat.getDrawable(context, id) })
}

/**
 * Monochrome Morphe logo rasterized for use with a tinted [androidx.compose.material3.Icon].
 * Loaded as a platform drawable and drawn to a bitmap because `painterResource` crashes on this vector in release builds.
 */
@Composable
fun rememberMorpheLogoBitmap(): ImageBitmap? {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            val drawable = ContextCompat.getDrawable(context, R.drawable.ic_mpp) ?: return@runCatching null
            val size = 96
            // The path spans nearly the full viewport, so inset it to Material's 20dp live area
            val inset = size / 24
            val bmp = createBitmap(size, size)
            drawable.setBounds(inset, inset, size - inset, size - inset)
            drawable.draw(Canvas(bmp))
            bmp.asImageBitmap()
        }.getOrNull()
    }
}
