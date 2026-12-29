/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.manager

import android.os.Build
import androidx.annotation.StringRes
import app.morphe.manager.R
import kotlinx.serialization.Serializable

/**
 * How headers, bars and panels treat what scrolls under them, plainest first.
 *
 * @param minSdk The first Android version that can draw the style.
 */
@Serializable
enum class GlassStyle(@param:StringRes val titleRes: Int, @param:StringRes val descriptionRes: Int, private val minSdk: Int) {
    SOLID(
        R.string.settings_appearance_glass_solid,
        R.string.settings_appearance_glass_solid_description,
        minSdk = 0
    ),

    // Android 12 has blur effects too, but keeps drawing an old one while the content under it scrolls
    FROSTED(
        R.string.settings_appearance_glass_frosted,
        R.string.settings_appearance_blur_description,
        minSdk = Build.VERSION_CODES.S_V2
    ),

    // Drawn by a shader
    LIQUID(
        R.string.settings_appearance_glass_liquid,
        R.string.settings_appearance_glass_liquid_description,
        minSdk = Build.VERSION_CODES.TIRAMISU
    );

    /** This style, or the richest plainer one Android [sdk] can draw. */
    fun supportedOn(sdk: Int = Build.VERSION.SDK_INT): GlassStyle =
        entries.last { it <= this && it.minSdk <= sdk }

    companion object {
        /** The styles Android [sdk] can draw. */
        fun availableOn(sdk: Int = Build.VERSION.SDK_INT): List<GlassStyle> = entries.filter { it.minSdk <= sdk }
    }
}
