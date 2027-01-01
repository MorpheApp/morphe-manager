/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.IntOffset
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.ui.NavDisplay
import androidx.navigationevent.NavigationEvent
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.ui.screen.shared.Animations
import app.morphe.manager.ui.screen.shared.Defaults

// Less than a page takes to open, as what a gesture or a press leaves to play runs at an even pace
private const val BACK_DURATION = 150

/**
 * Shows the last of [entries], or as many of them as one of the [strategies] sets on screen together.
 *
 * A screen opened pushes the one before it aside, and back brings that one in again, along with the
 * finger under a gesture.
 */
@Composable
internal fun ScreenDisplay(
    entries: List<NavEntry<Screen>>,
    onBack: () -> Unit,
    strategies: List<SceneStrategy<Screen>> = emptyList()
) {
    NavDisplay(
        entries = entries,
        // Beside the main screen the pages are not to slide over it
        modifier = Modifier.clipToBounds(),
        sceneStrategies = strategies,
        transitionSpec = { push(SlideDirection.Start) },
        popTransitionSpec = { push(SlideDirection.End, BACK_DURATION) },
        predictivePopTransitionSpec = { edge ->
            val towards = when (edge) {
                NavigationEvent.EDGE_LEFT -> SlideDirection.Right
                NavigationEvent.EDGE_RIGHT -> SlideDirection.Left
                else -> SlideDirection.End
            }
            // Evenly, for the page to stay under the finger
            push(towards, BACK_DURATION, LinearEasing)
        },
        onBack = onBack
    )
}

/**
 * Has the page coming in push the other one out [towards] a side. Pages have no background of their own
 * and are kept side by side, as one over the other would show through.
 */
private fun AnimatedContentTransitionScope<*>.push(
    towards: SlideDirection,
    duration: Int = Defaults.ANIMATION_DURATION,
    easing: Easing = LinearOutSlowInEasing
): ContentTransform {
    val move = Animations.defaultTween<IntOffset>(duration, easing)
    return slideIntoContainer(towards, move) togetherWith slideOutOfContainer(towards, move)
}
