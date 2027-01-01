/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch

/**
 * Handles back with a say in what the gesture shows on the way: [onDrag] is given how far along it is,
 * from 0 to 1, and [onCancel] puts that back where the gesture is not gone through with.
 */
@Composable
fun BackGestureHandler(
    enabled: Boolean,
    onDrag: suspend (progress: Float) -> Unit,
    onCancel: suspend () -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val gesture = rememberNavigationEventState(NavigationEventInfo.None)
    val currentOnDrag by rememberUpdatedState(onDrag)
    LaunchedEffect(gesture) {
        snapshotFlow { gesture.transitionState }
            .filterIsInstance<NavigationEventTransitionState.InProgress>()
            .collect { currentOnDrag(it.latestEvent.progress) }
    }

    NavigationBackHandler(
        state = gesture,
        isBackEnabled = enabled,
        onBackCancelled = { scope.launch { onCancel() } },
        onBackCompleted = onBack
    )
}
