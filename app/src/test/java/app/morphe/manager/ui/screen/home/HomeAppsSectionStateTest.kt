/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.mutableStateOf
import app.morphe.manager.ui.model.homeAppItem
import app.morphe.manager.ui.screen.shared.SelectionState
import app.morphe.manager.ui.viewmodel.HomeAppSourceGroup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The cards and the groups of the apps page, dragged into a new order. */
class HomeAppsSectionStateTest {
    private val state = HomeAppsSectionState(
        selectedPackages = SelectionState(),
        listState = LazyListState(),
        initialOrder = listOf("a", "b", "c", "d", "e"),
        hasContent = true,
        pickedGroup = mutableStateOf(null)
    )

    private fun group(vararg ids: String, source: HomeAppSourceGroup? = null) = HomeCategoryGroup(
        title = "Group",
        items = ids.map { homeAppItem(it, it) },
        collapsed = false,
        collapsible = false,
        source = source
    )

    private fun pick(vararg ids: String) = ids.forEach(state.selectedPackages::pick)

    @Test
    fun `the cards of a category move among themselves, the others staying in place`() {
        pick("d", "b")
        state.startReorder(group("b", "d", "e"), leadingItemCount = 1)
        assertEquals(listOf("b", "d", "e"), state.reorderedIds)

        state.moveCard(from = 0, to = 2)
        assertEquals(listOf("d", "e", "b"), state.reorderedIds)
        assertEquals(listOf("a", "d", "c", "e", "b"), state.localOrder)
    }

    @Test
    fun `the cards of a source are in an order of its own`() {
        pick("b")
        val source = HomeAppSourceGroup(7, "Source", setOf("d", "b"), emptyList(), collapsed = false, null, null)
        state.startReorder(group("d", "b", source = source), leadingItemCount = 0)
        state.moveCard(from = 0, to = 1)

        assertEquals(listOf("b", "d"), state.reorderedIds)
        assertEquals(listOf("a", "b", "c", "d", "e"), state.localOrder)
    }

    @Test
    fun `what was picked lands after the card of it that is dragged`() {
        pick("a", "b", "e")
        state.startReorder(group = null, leadingItemCount = 0)

        state.startDrag("b")
        state.moveCard(from = 1, to = 3)
        state.endDrag("b")
        assertEquals(listOf("c", "d", "b", "a", "e"), state.reorderedIds)

        state.startDrag("c")
        state.moveCard(from = 0, to = 1)
        state.endDrag("c")
        assertEquals(listOf("d", "c", "b", "a", "e"), state.reorderedIds)
    }

    @Test
    fun `a reorder takes over from the selection and goes to the first card of it`() {
        pick("e", "c")
        state.startReorder(group = null, leadingItemCount = 1)

        assertFalse(state.isMultiSelectMode)
        assertTrue(state.isReorderMode)
        assertEquals(setOf("c", "e"), state.selectedPackages.keys.toSet())
        assertEquals(setOf("c", "e"), state.reorderFocusPackages)
        assertEquals(3, state.listState.firstVisibleItemIndex)

        state.exitReorder(order = listOf("a", "b", "c", "d", "e"))
        assertFalse(state.isReordering)
        assertTrue(state.selectedPackages.isEmpty)
        assertNull(state.reorderScopeGroup)
    }

    @Test
    fun `a lone card picked is not set apart while the list is dragged`() {
        pick("c")
        state.startReorder(group = null, leadingItemCount = 0)

        assertTrue(state.selectedPackages.isEmpty)
        assertEquals(setOf("c"), state.reorderFocusPackages)
    }

    @Test
    fun `an app that comes while the list is dragged joins it at the end`() {
        pick("c")
        state.startReorder(group = null, leadingItemCount = 0)
        state.moveCard(from = 0, to = 1)
        state.syncApps(listOf("a", "b", "new", "d", "e"))

        assertEquals(listOf("b", "a", "d", "e", "new"), state.reorderedIds)
    }

    @Test
    fun `a group is dragged to the place of another`() {
        state.startGroupReorder(listOf("video", "unlisted", "music", "social"))
        state.moveGroup("video", target = "music")
        assertEquals(listOf("unlisted", "music", "video", "social"), state.groupOrder)

        state.exitGroupReorder()
        assertFalse(state.isReordering)
    }
}
