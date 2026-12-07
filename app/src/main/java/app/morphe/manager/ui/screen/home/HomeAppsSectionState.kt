/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.runtime.*
import app.morphe.manager.domain.manager.HomeAppCategory
import app.morphe.manager.ui.model.HomeAppItem
import app.morphe.manager.ui.screen.shared.SelectionState
import app.morphe.manager.ui.screen.shared.rememberSelectionState

internal data class CategoryNameRequest(
    val category: HomeAppCategory?
)

/**
 * Everything the apps section keeps for itself: what is selected, which reorder or category
 * context is open, and which dialog is showing.
 *
 * Held in one object rather than as two dozen loose `remember`s so the list builders and the
 * action bar can take a single parameter instead of threading each flag through their own. The
 * modes are mutually exclusive by construction - entering one leaves the others - which is what
 * the footer slot expects, since it renders only one bar at a time.
 */
@Stable
internal class HomeAppsSectionState(
    val selectedPackages: SelectionState<String>,
    /** The app list's scroll, which the screen around the list follows too. */
    val listState: LazyListState,
    initialOrder: List<String>,
    initialSourceGroupOrder: List<Int>,
    initialCategoryOrder: List<String>,
    hasContent: Boolean,
) {
    // Selection
    var isMultiSelectMode by mutableStateOf(false)
    /** The card the latest pick selected, which the list keeps clear of the selection panel. */
    var selectedAppRequester by mutableStateOf<BringIntoViewRequester?>(null)
    /** Group the latest card was picked in, which decides the selection's group when an app sits in several. */
    var pickedGroupKey by mutableStateOf<String?>(null)

    // Reorder
    var isReorderMode by mutableStateOf(false)
    var localOrder by mutableStateOf(initialOrder)
    var reorderScopePackages by mutableStateOf<Set<String>?>(null)
    var reorderScopeSourceUid by mutableStateOf<Int?>(null)
    var scopedSourceOrder by mutableStateOf<List<String>?>(null)
    /**
     * Snapshot taken on drag start when the dragged card is part of a multi-selection. Only the
     * dragged card moves during the drag; on drop these followers teleport next to it so the
     * group lands consolidated.
     */
    var reorderGroupFollowers by mutableStateOf<List<String>?>(null)
    /**
     * Packages that were selected when entering reorder mode, used to scroll the reordered list
     * back to the card the user long-pressed.
     */
    var reorderFocusPackages by mutableStateOf<Set<String>>(emptySet())

    // Category context bar. Kept as two flags so the app multi-select and the category bar stay
    // mutually exclusive at the footer slot
    var activeCategoryId by mutableStateOf<String?>(null)
    var activeSourceUid by mutableStateOf<Int?>(null)
    var isCategoryReorderMode by mutableStateOf(false)

    // Group order being dragged. Updated in place and flushed to preferences on reorder exit, so
    // the reorderable list indices stay in sync with the rendered groups mid-drag
    var localSourceGroupOrder by mutableStateOf(initialSourceGroupOrder)
    var localCategoryOrder by mutableStateOf(initialCategoryOrder)

    /** The options the list is sorted, filtered and grouped by, docked under it while open. */
    var isListOptionsOpen by mutableStateOf(false)

    // Loading. hasEverLoaded latches so the shimmer never comes back on resume
    var hasEverLoaded by mutableStateOf(hasContent)
    var isLoading by mutableStateOf(!hasContent)

    // Dialogs
    var showHiddenAppsDialog by mutableStateOf(false)
    var showCommunityNotice by mutableStateOf(false)
    var showMoveCategoryDialog by mutableStateOf(false)
    var showPatchSourcesDialog by mutableStateOf(false)
    var showBatchUninstallConfirm by mutableStateOf(false)
    var categoryNameRequest by mutableStateOf<CategoryNameRequest?>(null)
    var pendingDeleteCategoryId by mutableStateOf<String?>(null)
    var pendingUninstallItems by mutableStateOf<List<HomeAppItem>>(emptyList())

    /** True while any bar owns the footer slot, which the list pads for. */
    val isFooterBarVisible: Boolean
        get() = isMultiSelectMode || isReorderMode || isCategoryBarVisible || isListOptionsOpen

    /** True while a selection or a reorder is under way, which the list options give way to. */
    val isEditing: Boolean
        get() = isMultiSelectMode || isReorderMode || isCategoryBarVisible

    /** True while cards or group headers are being dragged into a new order. */
    val isReordering: Boolean
        get() = isReorderMode || isCategoryReorderMode

    val isCategoryBarVisible: Boolean
        get() = activeCategoryId != null || activeSourceUid != null || isCategoryReorderMode

    /**
     * Brings the selection and the order in step with [ids], the apps the list holds now. An order
     * being dragged keeps what it has, with the apps that came meanwhile after it.
     */
    fun syncApps(ids: List<String>) {
        val current = ids.toSet()
        selectedPackages.retain { it in current }
        if (selectedPackages.isEmpty) isMultiSelectMode = false

        if (isReorderMode) {
            scopedSourceOrder = scopedSourceOrder?.filter { it in current }
            localOrder = localOrder.reconciledWith(ids)
        } else {
            localOrder = ids
        }
    }

    fun exitMultiSelect() {
        isMultiSelectMode = false
        selectedAppRequester = null
        selectedPackages.clear()
        pickedGroupKey = null
    }

    /** Leaves reorder mode and drops the scope it was entered with. [order] restores the list. */
    fun exitReorder(order: List<String>? = null) {
        isReorderMode = false
        reorderScopePackages = null
        reorderScopeSourceUid = null
        scopedSourceOrder = null
        reorderGroupFollowers = null
        selectedPackages.clear()
        pickedGroupKey = null
        if (order != null) localOrder = order
    }

    fun closeCategoryBar() {
        activeCategoryId = null
        activeSourceUid = null
        isCategoryReorderMode = false
    }

    /** Toggles a card, which [requester] brings out from under the selection panel once selected. */
    fun toggleSelection(packageName: String, requester: BringIntoViewRequester) {
        selectedAppRequester = requester.takeUnless { selectedPackages.contains(packageName) }
        selectedPackages.toggle(packageName)
    }

    /** Toggles a card in a grouped view, remembering the group it was picked in. */
    fun toggleInGroup(packageName: String, groupKey: String, requester: BringIntoViewRequester) {
        pickedGroupKey = groupKey
        toggleSelection(packageName, requester)
    }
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

@Composable
internal fun rememberHomeAppsSectionState(
    initialOrder: List<String>,
    initialSourceGroupOrder: List<Int>,
    initialCategoryOrder: List<String>,
    hasContent: Boolean,
): HomeAppsSectionState {
    val selectedPackages = rememberSelectionState<String>()
    val listState = rememberLazyListState()
    return remember(selectedPackages, listState) {
        HomeAppsSectionState(
            selectedPackages = selectedPackages,
            listState = listState,
            initialOrder = initialOrder,
            initialSourceGroupOrder = initialSourceGroupOrder,
            initialCategoryOrder = initialCategoryOrder,
            hasContent = hasContent,
        )
    }
}
