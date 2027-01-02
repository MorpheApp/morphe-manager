/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import app.morphe.manager.ui.model.HomeAppItem
import app.morphe.manager.ui.screen.shared.CategoryDialogsState
import app.morphe.manager.ui.screen.shared.SelectionState
import app.morphe.manager.ui.screen.shared.moved
import app.morphe.manager.ui.screen.shared.movedWithin
import app.morphe.manager.ui.screen.shared.reconciledWith
import app.morphe.manager.ui.screen.shared.rememberSelectionState

/**
 * Everything the apps section keeps for itself: what is selected, which reorder or category
 * context is open, and which dialog is showing.
 *
 * Held in one object rather than as two dozen loose `remember`s so the list builders and the
 * action bar can take a single parameter instead of threading each flag through their own. The
 * modes are mutually exclusive by construction - entering one leaves the others - which is what
 * the header and the footer slot expect, since each goes to one of them at a time.
 */
@Stable
internal class HomeAppsSectionState(
    val selectedPackages: SelectionState<String>,
    /** The app list's scroll, which the screen around the list follows too. */
    val listState: LazyListState,
    initialOrder: List<String>,
    hasContent: Boolean,
    pickedGroup: MutableState<String?>,
) {
    // Selection. It is ended by a reorder, which holds on to what was picked
    var isMultiSelectMode by selectedPackages::isActive
    /** Group the latest card was picked in, which decides the selection's group when an app sits in several. */
    var pickedGroupKey by pickedGroup

    // Reorder
    var isReorderMode by mutableStateOf(false)
        private set
    /** Every card by id, as the whole list is arranged. */
    var localOrder by mutableStateOf(initialOrder)
    /** The group whose cards alone are dragged, or null while all of them are. */
    var reorderScopeGroup by mutableStateOf<HomeCategoryGroup?>(null)
        private set
    private var reorderScope by mutableStateOf<Set<String>?>(null)
    /** The cards of a source in the order it keeps of its own, apart from that of the whole list. */
    private var sourceOrder by mutableStateOf<List<String>?>(null)
    /**
     * Snapshot taken on drag start when the dragged card is part of a multi-selection. Only the
     * dragged card moves during the drag; on drop these followers teleport next to it so the
     * group lands consolidated.
     */
    private var reorderFollowers: List<String> = emptyList()
    /** The cards picked when the reorder began, back to which a grouped list goes once it ends. */
    var reorderFocusPackages: Set<String> = emptySet()
        private set
    /** The groups by id, in the order they are dragged into, or null while they are not. */
    var groupOrder by mutableStateOf<List<String>?>(null)
        private set

    // Category context bar. Kept as two flags so the app multi-select and the category bar stay
    // mutually exclusive at the footer slot
    var activeCategoryId by mutableStateOf<String?>(null)
    var activeSourceUid by mutableStateOf<Int?>(null)

    /** The options the list is sorted, filtered and grouped by, docked under it while open. */
    var isListOptionsOpen by mutableStateOf(false)

    // Loading. hasEverLoaded latches so the shimmer never comes back on resume
    var hasEverLoaded by mutableStateOf(hasContent)
    var isLoading by mutableStateOf(!hasContent)

    // Dialogs
    var showCommunityNotice by mutableStateOf(false)
    val categoryDialogs = CategoryDialogsState()
    var pendingDeleteItems by mutableStateOf<List<HomeAppItem>?>(null)
    var pendingHideItem by mutableStateOf<HomeAppItem?>(null)

    /** True while the page's lower edge is taken or has to stay clear, which the navigation gives way to. */
    val isFooterBarVisible: Boolean
        get() = isEditing || isListOptionsOpen

    /** True while a selection or a reorder is under way, which the list options give way to. */
    val isEditing: Boolean
        get() = isMultiSelectMode || isReordering || isCategoryBarVisible

    /** True while cards or group headers are being dragged into a new order. */
    val isReordering: Boolean
        get() = isReorderMode || isGroupReorderMode

    val isGroupReorderMode: Boolean
        get() = groupOrder != null

    val isCategoryBarVisible: Boolean
        get() = activeCategoryId != null || activeSourceUid != null

    /** The cards being dragged, by id, in the order they are in so far. */
    val reorderedIds: List<String>
        get() = reorderScope?.let { scope -> editedOrder.filter { it in scope } } ?: editedOrder

    private var editedOrder: List<String>
        get() = sourceOrder ?: localOrder
        set(order) {
            if (sourceOrder != null) sourceOrder = order else localOrder = order
        }

    /**
     * Brings the selection and the order in step with [ids], the apps the list holds now. An order
     * being dragged keeps what it has, with the apps that came meanwhile after it.
     */
    fun syncApps(ids: List<String>) {
        val current = ids.toSet()
        selectedPackages.retain { it in current }

        if (isReorderMode) {
            sourceOrder = sourceOrder?.filter { it in current }
            localOrder = localOrder.reconciledWith(ids)
        } else {
            localOrder = ids
        }
    }

    /**
     * Leaves the selection for dragging the cards into a new order, those of [group] alone when it is
     * given, and takes the list to the first one picked.
     *
     * @param leadingItemCount Rows above the cards.
     */
    fun startReorder(group: HomeCategoryGroup?, leadingItemCount: Int) {
        val picked = selectedPackages.keys.toSet()
        reorderScopeGroup = group
        reorderScope = group?.items?.mapTo(HashSet()) { it.id }
        sourceOrder = group?.takeIf { it.sourceUid != null }?.items?.map { it.id }
        reorderFocusPackages = picked
        // A lone card is not a group, so keeping it highlighted only dims everything else for nothing
        if (picked.size == 1) selectedPackages.clear()
        isMultiSelectMode = false
        isReorderMode = true
        // In the pass that swaps the rows, which the list would otherwise follow by the keys it knows
        listState.requestScrollToItem(leadingItemCount + reorderedIds.indexOfFirst { it in picked }.coerceAtLeast(0))
    }

    /** Leaves reorder mode and drops the scope it was entered with. [order] restores the list. */
    fun exitReorder(order: List<String>? = null) {
        isReorderMode = false
        reorderScopeGroup = null
        reorderScope = null
        sourceOrder = null
        reorderFollowers = emptyList()
        selectedPackages.clear()
        if (order != null) localOrder = order
    }

    /** Moves the card standing [from] one place [to] another among those being dragged. */
    fun moveCard(from: Int, to: Int) {
        editedOrder = editedOrder.movedWithin(reorderScope, from, to)
    }

    /** Takes the rest of the selection along with the card [id], which is being dragged as a part of it. */
    fun startDrag(id: String) {
        val picked = selectedPackages.keys
        reorderFollowers = if (id in picked) editedOrder.filter { it in picked && it != id } else emptyList()
    }

    /** Lands what was picked along with the dragged card [id] right after it. */
    fun endDrag(id: String) {
        val followers = reorderFollowers
        reorderFollowers = emptyList()
        if (followers.isEmpty()) return
        val others = editedOrder - followers.toSet()
        val landed = others.indexOf(id) + 1
        if (landed > 0) editedOrder = others.take(landed) + followers + others.drop(landed)
    }

    /** Leaves the actions of a group for dragging all of them, by id and now in [order], into a new one. */
    fun startGroupReorder(order: List<String>) {
        closeCategoryBar()
        groupOrder = order
    }

    fun exitGroupReorder() {
        groupOrder = null
    }

    /** Moves the group [id] to where the group [target] stands. */
    fun moveGroup(id: String, target: String) {
        groupOrder = groupOrder?.let { it.moved(it.indexOf(id), it.indexOf(target)) }
    }

    fun closeCategoryBar() {
        activeCategoryId = null
        activeSourceUid = null
    }

    /** Toggles a card in a grouped view, remembering the group it was picked in. */
    fun toggleInGroup(packageName: String, groupKey: String) {
        pickedGroupKey = groupKey
        selectedPackages.toggle(packageName)
    }
}

@Composable
internal fun rememberHomeAppsSectionState(initialOrder: List<String>, hasContent: Boolean): HomeAppsSectionState {
    val selectedPackages = rememberSelectionState<String>()
    val listState = rememberLazyListState()
    val pickedGroup = rememberSaveable { mutableStateOf<String?>(null) }
    return remember(selectedPackages, listState, pickedGroup) {
        HomeAppsSectionState(
            selectedPackages = selectedPackages,
            listState = listState,
            initialOrder = initialOrder,
            hasContent = hasContent,
            pickedGroup = pickedGroup,
        )
    }
}
