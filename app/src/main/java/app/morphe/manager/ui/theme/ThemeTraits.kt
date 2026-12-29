/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.morphe.manager.domain.manager.GLASS_BLUR_DEFAULT
import app.morphe.manager.domain.manager.GlassStyle

/**
 * How the appearance settings dress every screen beyond the color scheme itself. Components read
 * it through [ThemeTraitsDefaults] rather than from here directly.
 *
 * @param monochrome Whether the monochrome style flattens the app's accent-heavy visuals into neutral tokens.
 * @param colorAccents Whether apps and sources wear their own colors, or the theme's accent instead.
 * @param outlines Whether cards, panels and buttons draw a hairline edge around them.
 * @param glass How headers, bars and panels treat what scrolls under them.
 * @param glassBlur How much liquid glass blurs it, in percent of what frosted glass does.
 */
@Immutable
data class ThemeTraits(
    val monochrome: Boolean = false,
    val colorAccents: Boolean = true,
    val outlines: Boolean = true,
    val glass: GlassStyle = GlassStyle.FROSTED,
    val glassBlur: Int = GLASS_BLUR_DEFAULT
)

val LocalThemeTraits = staticCompositionLocalOf { ThemeTraits() }

/**
 * Adapters that turn [ThemeTraits] into what components draw with, passing the original values
 * through where no trait asks otherwise. Component code routes through here instead of branching
 * on [LocalThemeTraits] so that a new override lands in a single place.
 */
object ThemeTraitsDefaults {
    private val traits: ThemeTraits
        @Composable @ReadOnlyComposable get() = LocalThemeTraits.current

    /** The theme's accent where every app and source wears it, or null while they keep their own colors. */
    private val sharedAccent: Color?
        @Composable @ReadOnlyComposable get() =
            if (traits.monochrome || !traits.colorAccents) MaterialTheme.colorScheme.primary else null

    /**
     * [base], an app's or a source's own color, or the theme's accent in its place where monochrome
     * or the appearance settings leave apps and sources without colors of their own.
     */
    @Composable
    fun accentColor(base: Color): Color = sharedAccent ?: base

    /**
     * [accentColor] for an app or a source that may have no color. It wears the theme's accent along
     * with the rest, so null is left only where they keep their own colors and it has none.
     */
    @Composable
    fun accentColorOrNull(base: Color?): Color? = sharedAccent ?: base

    @Composable
    fun surfaceColor(base: Color, selected: Boolean = false): Color {
        if (!traits.monochrome) return base

        val colors = MaterialTheme.colorScheme
        return if (selected) colors.primaryContainer else colors.surfaceContainerHigh
    }

    /** Content paired with a fill [surfaceColor] tinted, or [neutral] where monochrome drops the tint. */
    @Composable
    fun contentColor(base: Color, neutral: Color): Color = if (traits.monochrome) neutral else base

    /** [base] for a translucent control, or a faint one where monochrome flattens the control. */
    @Composable
    fun borderColor(base: Color, selected: Boolean = false): Color {
        if (!traits.monochrome) return base

        val colors = MaterialTheme.colorScheme
        val edge = if (selected) colors.primary else colors.outlineVariant
        return edge.copy(alpha = if (isDarkTheme()) 0.42f else 0.34f)
    }

    /** Edge in [color], or none where the appearance settings take outlines off. */
    @Composable
    fun outline(color: Color, width: Dp): BorderStroke? =
        if (traits.outlines) BorderStroke(width, color) else null

    /** How a surface floating over content treats it, as far as the platform can draw the picked style. */
    @Composable
    fun glassStyle(): GlassStyle = traits.glass.supportedOn()

    /** Blur of liquid glass, for which frosted glass has [frosted]. */
    @Composable
    fun liquidBlur(frosted: Dp): Dp = frosted * (traits.glassBlur / 100f)

    /** Whether surfaces draw a decorative edge, for one that cannot take it from [outline]. */
    @Composable
    fun hasOutlines(): Boolean = traits.outlines

    @Composable
    fun cardElevation(base: Dp): Dp = if (traits.monochrome) 0.dp else base

    /**
     * Elevation of a panel that takes up most of the screen, whose tint would leave little of a
     * pure black theme black.
     */
    @Composable
    fun panelElevation(base: Dp): Dp = if (MaterialTheme.colorScheme.surface == Color.Black) 0.dp else base

    /** Divider between the rows of a card, tinted after the theme unless monochrome keeps it neutral. */
    @Composable
    fun dividerColor(): Color {
        val colors = MaterialTheme.colorScheme
        return if (traits.monochrome) {
            colors.outlineVariant.copy(alpha = 0.28f)
        } else {
            lerp(colors.outlineVariant, colors.surfaceTint, 0.18f).copy(alpha = 0.55f)
        }
    }

    /**
     * Text shadows read as noise on a flat monochrome palette, so drop them
     * when monochrome is active and pass them through otherwise.
     */
    @Composable
    fun textShadow(base: Shadow): Shadow? = if (traits.monochrome) null else base

    /**
     * Solid neutral fill in monochrome mode, gradient fill otherwise. Used by
     * decorative circular icons that would otherwise carry a colored gradient.
     */
    @Composable
    fun iconBackground(gradient: List<Color>): Brush =
        if (traits.monochrome) {
            SolidColor(MaterialTheme.colorScheme.primaryContainer)
        } else {
            Brush.linearGradient(gradient)
        }

    /**
     * Paired with [iconBackground], which fills these icons with the primary container. Primary
     * itself sits too close to that fill once a custom accent derives both from one color.
     */
    @Composable
    fun iconTint(base: Color): Color =
        if (traits.monochrome) MaterialTheme.colorScheme.onPrimaryContainer else base
}
