/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.patcher

import androidx.compose.runtime.*
import app.morphe.manager.util.isSlowPatchingDevice
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

/** What a run does to the background of the app, which is drawn under every screen rather than on the patcher. */
@Stable
class PatchingBackground {
    /** How fast the background moves, where 1 is its normal speed and 0 stops it. */
    var speed by mutableFloatStateOf(1f)

    /** Whether the run on screen came out well, which the background celebrates once. */
    var completed by mutableStateOf(false)
}

/**
 * Ramps [background] up with [progress] while [active], and settles it back at normal speed once
 * the run ends or the screen goes. A slow device has no CPU time to spare for it while
 * patching, so there the background stands still instead, see [isSlowPatchingDevice].
 *
 * @param progress Reads the progress the speed follows, polled four times a second.
 * @param run Identifies the run, so a queue that moves on to the next app ramps up from rest again.
 */
@Composable
fun PatchingBackgroundSpeedEffect(
    background: PatchingBackground,
    active: Boolean,
    progress: () -> Float,
    run: Any? = null
) {
    val currentProgress by rememberUpdatedState(progress)

    // Drive background speed: ramps 1x→3x during patching, resets on completion/failure.
    // Uses a coroutine loop so speed tracks displayProgress in real time without recomposition churn
    LaunchedEffect(background, active, run) {
        if (!active) {
            background.speed = 1f
            return@LaunchedEffect
        }
        if (isSlowPatchingDevice) {
            background.speed = 0f
            return@LaunchedEffect
        }
        // Exponential moving average to smooths sudden progress jumps
        var movingAverage = 0.0f
        // Lower factor has more abrupt animation changes
        val smoothingFactor = 0.25f
        // Patching in progress - poll displayProgress every 250ms (same cadence as progress loop)
        while (true) {
            movingAverage = (1 - smoothingFactor) * movingAverage +
                    smoothingFactor * currentProgress()
            background.speed = 1 + movingAverage
            delay(250.milliseconds)
        }
    }

    // Restore speed when leaving the screen
    DisposableEffect(background) {
        onDispose { background.speed = 1f }
    }
}
