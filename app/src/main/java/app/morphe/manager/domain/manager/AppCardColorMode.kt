/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.manager

import app.morphe.manager.R
import kotlinx.serialization.Serializable

/** Where the home cards take their colors from. */
@Serializable
enum class AppCardColorMode(val labelResId: Int, val descriptionResId: Int) {
    DEFAULT(
        R.string.settings_appearance_app_card_colors_default,
        R.string.settings_appearance_app_card_colors_default_description
    ),
    ACCENT(
        R.string.settings_appearance_app_card_colors_accent,
        R.string.settings_appearance_app_card_colors_accent_description
    ),
    GRADIENT(
        R.string.settings_appearance_app_card_colors_gradient,
        R.string.settings_appearance_app_card_colors_gradient_description
    ),
    SOLID(
        R.string.settings_appearance_app_card_colors_solid,
        R.string.settings_appearance_app_card_colors_solid_description
    )
}
