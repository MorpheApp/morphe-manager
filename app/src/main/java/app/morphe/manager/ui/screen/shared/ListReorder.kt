/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import app.morphe.manager.notification.UserMessages
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import kotlinx.coroutines.CoroutineScope
import org.koin.compose.koinInject
import sh.calvin.reorderable.ReorderableLazyListState
import sh.calvin.reorderable.rememberReorderableLazyListState

/**
 * A list being dragged into a new order, and the ways out of it: [onDone] keeps the new order,
 * [onReset] goes back to the default one, and [onCancel] drops the changes. A list with no order
 * of its own to go back to leaves [onReset] out, and one with nothing to drop [onCancel].
 * [groupTitle] names the group being dragged alone, whose own header the list then leaves out.
 *
 * Back leaves the reorder, dropping the changes where it can.
 */
@Immutable
internal class ListReorder(
    private val onDone: () -> Unit,
    private val onReset: (() -> Unit)? = null,
    private val onCancel: (() -> Unit)? = null,
    private val groupTitle: String? = null
) : HeaderTakeover {
    override val subtitle: String
        @Composable get() = listOfNotNull(groupTitle, stringResource(R.string.reorder_list_hint)).joinToString(" • ")

    @Composable
    override fun Actions() {
        val messages = koinInject<UserMessages>()
        val onDone = messages.confirming(stringResource(R.string.reorder_done), onDone)
        val onReset = onReset?.let { messages.confirming(stringResource(R.string.reset_order_done), it) }
        var confirmReset by rememberSaveable { mutableStateOf(false) }

        BackHandler(onBack = onCancel ?: onDone)

        // An order dragged by hand is lost to a stray tap, so going back to the default one is asked first
        if (confirmReset && onReset != null) {
            ConfirmDialog(
                title = stringResource(R.string.reset_order_confirm_title),
                message = stringResource(R.string.reset_order_confirm_message),
                primaryText = stringResource(R.string.reset_order),
                onConfirm = {
                    confirmReset = false
                    onReset()
                },
                onDismiss = { confirmReset = false }
            )
        }

        if (onReset != null) {
            TitleAction(
                icon = MaterialSymbols.Rounded.History,
                contentDescription = stringResource(R.string.reset_order),
                onClick = { confirmReset = true },
                style = TitleActionStyle.Destructive
            )
        }
        if (onCancel != null) {
            TitleAction(
                icon = MaterialSymbols.Rounded.Close,
                contentDescription = stringResource(android.R.string.cancel),
                onClick = onCancel,
                style = TitleActionStyle.Neutral
            )
        }
        TitleAction(
            icon = MaterialSymbols.Rounded.Check,
            contentDescription = stringResource(R.string.done),
            onClick = onDone,
            style = TitleActionStyle.Accent
        )
    }
}

/**
 * Reorder state for a list that runs on under its page's header and bars, [top] and [bottom] deep.
 * A drag scrolls the list once it nears their edges rather than the screen's, where the finger
 * would already be over them.
 */
@Composable
internal fun rememberPageReorderState(
    listState: LazyListState,
    top: Dp,
    bottom: Dp,
    onMove: suspend CoroutineScope.(from: LazyListItemInfo, to: LazyListItemInfo) -> Unit
): ReorderableLazyListState {
    val edges = remember(top, bottom) { PaddingValues(top = top, bottom = bottom) }
    return rememberReorderableLazyListState(listState, edges, onMove = onMove)
}

/** Calls [onEnd] once a reorder kept to [scope] is over, with what it was kept to, see [OnValueChange]. */
@Composable
internal fun <T : Any> ScopedReorderEnd(scope: T?, onEnd: (T) -> Unit) {
    OnValueChange(scope) { left ->
        if (left != null && scope == null) onEnd(left)
    }
}

/**
 * The handle a list item is dragged into a new order by, to be given the reorderable library's
 * `draggableHandle` through [modifier] so its state stays with the list.
 *
 * @param tint Color of the glyph, the card's own text color on one drawn in a color of its own.
 */
@Composable
internal fun DragHandle(
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant
) {
    Box(
        modifier = modifier.size(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = MaterialSymbols.Rounded.Drag_handle,
            contentDescription = stringResource(R.string.reorder_list),
            modifier = Modifier.size(24.dp),
            tint = tint
        )
    }
}

/** This list with the item at [from] moved to [to], or as it is when it has no such places. */
internal fun <T> List<T>.moved(from: Int, to: Int): List<T> {
    if (from !in indices || to !in indices || from == to) return this
    return toMutableList().apply { add(to, removeAt(from)) }
}

/**
 * This order with an item moved [from] one place [to] another among those of [scope] alone, the
 * rest staying where they are. All of it is the scope when that is null.
 */
internal fun <T> List<T>.movedWithin(scope: Set<T>?, from: Int, to: Int): List<T> {
    if (scope == null) return moved(from, to)
    val scoped = filter { it in scope }.moved(from, to).iterator()
    return map { if (it in scope) scoped.next() else it }
}

/** This order narrowed to what [current] still holds, with what it does not know yet after it. */
internal fun <T> List<T>.reconciledWith(current: List<T>): List<T> {
    val known = current.toSet()
    val kept = filter { it in known }
    val keptSet = kept.toSet()
    return kept + current.filter { it !in keptSet }
}

/**
 * These groups in [order] by their [key], with the ones it does not name, or that have no key,
 * after them as they came.
 */
internal fun <G, K : Any> List<G>.orderedBy(order: List<K>, key: (G) -> K?): List<G> {
    val byKey = mapNotNull { group -> key(group)?.let { it to group } }.toMap()
    val ordered = order.mapNotNull(byKey::get)
    val orderedKeys = ordered.mapNotNullTo(mutableSetOf(), key)
    return ordered + filter { group -> key(group).let { it == null || it !in orderedKeys } }
}
