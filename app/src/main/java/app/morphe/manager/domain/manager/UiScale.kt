/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.manager

import kotlin.math.roundToInt

/** Smallest display scale, below which touch targets stop meeting the minimum size. */
const val UI_SCALE_MIN = 0.75f

/** Largest display scale, above which dense screens start clipping their content. */
const val UI_SCALE_MAX = 1.25f

const val UI_SCALE_DEFAULT = 1f

/** Distance between selectable scales, matching the granularity of the system screen zoom. */
const val UI_SCALE_STEP = 0.05f

/** Snaps onto the nearest supported stop, so a stored value stays valid when the range changes. */
fun Float.coerceToUiScale(): Float {
    val clamped = coerceIn(UI_SCALE_MIN, UI_SCALE_MAX)
    return UI_SCALE_MIN + ((clamped - UI_SCALE_MIN) / UI_SCALE_STEP).roundToInt() * UI_SCALE_STEP
}

fun Float.toUiScalePercent(): Int = (this * 100).roundToInt()
