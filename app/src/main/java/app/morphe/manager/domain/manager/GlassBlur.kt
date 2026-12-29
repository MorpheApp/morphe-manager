/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.manager

import kotlin.math.roundToInt

/** Liquid glass is clear until blur is asked for. */
const val GLASS_BLUR_DEFAULT = 0

/** Percent of the blur of frosted glass at which liquid glass blurs as much. */
const val GLASS_BLUR_MAX = 100

const val GLASS_BLUR_STEP = 5

/** Snaps a percentage onto the nearest one that can be picked. */
fun Float.toGlassBlur(): Int =
    (this / GLASS_BLUR_STEP).roundToInt().coerceIn(0, GLASS_BLUR_MAX / GLASS_BLUR_STEP) * GLASS_BLUR_STEP
