/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import app.morphe.manager.domain.manager.Category
import app.morphe.manager.domain.manager.CategoryState
import app.morphe.manager.domain.manager.HomeAppSortMode
import app.morphe.manager.patcher.patch.PatchBundleInfo
import app.morphe.manager.ui.model.homeAppItem
import app.morphe.manager.ui.viewmodel.HomeAppSourceGroup
import app.morphe.manager.ui.viewmodel.homeAppSourceGroups
import kotlin.test.Test
import kotlin.test.assertEquals

/** A search shows every group open, so folding one then would only show once the search is over. */
class HomeCategoryListTest {
    private val items = listOf(homeAppItem("app.one", "app.one"), homeAppItem("app.two", "app.two"))

    private fun categories(ignoreCollapsed: Boolean) = buildHomeCategoryGroups(
        items = items,
        categoryState = CategoryState(listOf(Category("a", "Video", collapsed = true)), mapOf("app.one" to "a")),
        uncategorizedTitle = "Uncategorized",
        ignoreCollapsed = ignoreCollapsed
    )

    private fun sources(ignoreCollapsed: Boolean) = buildHomeSourceGroups(
        items = items,
        sourceGroups = listOf(
            HomeAppSourceGroup(7, "Source", setOf("app.one"), emptyList(), collapsed = true, null, null)
        ),
        uncategorizedTitle = "Uncategorized",
        uncategorizedCollapsed = true,
        ignoreCollapsed = ignoreCollapsed
    )

    @Test
    fun `groups fold while the whole list is shown`() {
        assertEquals(listOf(true to true, false to true), categories(false).map { it.collapsed to it.collapsible })
        assertEquals(listOf(true to true, true to true), sources(false).map { it.collapsed to it.collapsible })
    }

    @Test
    fun `groups stay open while the list is searched`() {
        val open = listOf(false to false, false to false)
        assertEquals(open, categories(true).map { it.collapsed to it.collapsible })
        assertEquals(open, sources(true).map { it.collapsed to it.collapsible })
    }

    @Test
    fun `a copy under a package name of its own keeps the place it was given in a source`() {
        val cards = listOf(
            homeAppItem("app.one", "app.one"),
            homeAppItem("app.one.copy", "app.one"),
            homeAppItem("app.two", "app.two")
        )
        fun order(sortMode: HomeAppSortMode) = buildHomeSourceGroups(
            items = cards,
            sourceGroups = homeAppSourceGroups(
                enabledInfo = mapOf(7 to PatchBundleInfo.Global("Source", null, 7, true, emptyList())),
                appsBySource = mapOf(7 to setOf("app.one", "app.two")),
                sources = emptyMap(),
                sortMode = sortMode,
                sourceOrders = mapOf(7 to listOf("app.one.copy", "app.gone", "app.two", "app.one"))
            ),
            uncategorizedTitle = "Uncategorized",
            uncategorizedCollapsed = false,
            ignoreCollapsed = false
        ).single().items.map { it.id }

        assertEquals(listOf("app.one.copy", "app.two", "app.one"), order(HomeAppSortMode.MANUAL))
        assertEquals(cards.map { it.id }, order(HomeAppSortMode.NAME_ASC))
    }

    @Test
    fun `an app is scrolled to with its header while that is near`() {
        val groups = buildHomeCategoryGroups(
            items = (1..9).map { homeAppItem("app$it", "app$it") },
            categoryState = CategoryState(
                listOf(Category("folded", "Folded", collapsed = true), Category("open", "Open")),
                mapOf("app1" to "folded", "app2" to "open", "app3" to "open")
            ),
            uncategorizedTitle = "Uncategorized",
            ignoreCollapsed = false
        )

        assertEquals(0, groups.rowOf("category_folded", setOf("app1")))
        assertEquals(1, groups.rowOf("category_open", setOf("app3")))
        assertEquals(4, groups.rowOf("category_uncategorized", setOf("app6")))
        assertEquals(8, groups.rowOf("category_uncategorized", setOf("app9", "app7")))
        assertEquals(null, groups.rowOf("category_gone", setOf("app1")))
    }
}
