/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.manager

import app.morphe.manager.R

/**
 * Types of animated backgrounds available in the app.
 */
enum class BackgroundType(val displayNameResId: Int) {
    CIRCLES(R.string.settings_appearance_background_circles),
    RINGS(R.string.settings_appearance_background_rings),
    MESH(R.string.settings_appearance_background_mesh),
    SPIDER_WEB(R.string.settings_appearance_background_spider_web),
    SPACE(R.string.settings_appearance_background_space),
    SHAPES(R.string.settings_appearance_background_shapes),
    SNOW(R.string.settings_appearance_background_snow),
    GRID(R.string.settings_appearance_background_grid),
    PARTICLES(R.string.settings_appearance_background_particles),
    LAVA(R.string.settings_appearance_background_lava),
    MATRIX(R.string.settings_appearance_background_matrix),
    HALLOWEEN(R.string.settings_appearance_background_halloween),
    FIREWORKS(R.string.settings_appearance_background_fireworks),
    NONE(R.string.settings_appearance_background_none),
    RANDOM(R.string.settings_appearance_background_random);

    companion object {
        val DEFAULT = CIRCLES

        /** Types the picker keeps out of sight until they are unlocked. */
        val HIDDEN: Set<BackgroundType> = setOf(MATRIX)

        /** Types worn only during their seasonal event, never picked by hand or by the shuffle. */
        val SEASONAL: Set<BackgroundType> = setOf(HALLOWEEN, FIREWORKS)

        /** All types that can be picked when RANDOM is active (excludes NONE and RANDOM itself). */
        val RANDOMIZABLE: List<BackgroundType> =
            entries.filter { it != NONE && it != RANDOM && it !in HIDDEN && it !in SEASONAL }

        /**
         * The pool RANDOM draws from. A hidden type joins it only once unlocked, otherwise the
         * shuffle would hand out a background the picker still refuses to show.
         */
        fun randomizable(includeHidden: Boolean): List<BackgroundType> =
            if (includeHidden) RANDOMIZABLE + HIDDEN else RANDOMIZABLE
    }
}
