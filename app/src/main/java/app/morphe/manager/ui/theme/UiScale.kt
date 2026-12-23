/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.theme

import android.content.res.Configuration
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import app.morphe.manager.domain.manager.coerceToUiScale
import kotlin.math.roundToInt

/**
 * Scales [baseDensityDpi] into these context overrides the way the system screen zoom does, so
 * every window the activity opens later - dialogs, menus, sheets - resolves dp and sp against the
 * same density.
 *
 * Only the density is overridden. A full configuration would pin orientation and screen size to
 * their values at attach time, and this activity handles rotation without being recreated.
 */
fun Configuration.applyUiScale(baseDensityDpi: Int, scale: Float) {
    val scaledDensityDpi = (baseDensityDpi * scale.coerceToUiScale()).roundToInt()
    if (scaledDensityDpi != baseDensityDpi) densityDpi = scaledDensityDpi
}

/**
 * Scales this density by [scale], for drawing a sample of the interface at a scale the app has
 * not been switched to yet.
 */
fun Density.scaledBy(scale: Float): Density = ScaledDensity(this, scale)

/**
 * A [Density] scaled by [scale], leaving the system font scale to apply on top of it.
 *
 * Text is converted through [base] rather than by the plain `sp * fontScale` formula, so the
 * non-linear font scaling the platform applies from Android 14 on survives the scaling.
 */
private class ScaledDensity(private val base: Density, scale: Float) : Density {
    override val density = base.density * scale
    override val fontScale = base.fontScale
    override fun TextUnit.toDp(): Dp = with(base) { this@toDp.toDp() }
}
