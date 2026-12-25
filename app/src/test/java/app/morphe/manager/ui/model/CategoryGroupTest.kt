/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import app.morphe.manager.domain.manager.Category
import app.morphe.manager.domain.manager.CategoryState
import kotlin.test.Test
import kotlin.test.assertEquals

class CategoryGroupTest {
    private val video = Category("v", "Video", collapsed = true)
    private val empty = Category("e", "Empty")
    private val state = CategoryState(listOf(video, empty), mapOf("a" to "v", "c" to "v"), uncategorizedCollapsed = true)

    @Test
    fun `items keep their order within the categories, uncategorized last`() {
        assertEquals(
            listOf(
                CategoryGroup(video, listOf("c", "a"), collapsed = true),
                CategoryGroup(empty, emptyList(), collapsed = false),
                CategoryGroup(null, listOf("b"), collapsed = true)
            ),
            listOf("c", "b", "a").groupedByCategory(state, expandAll = false) { it }
        )
    }

    @Test
    fun `a search opens every category and drops the empty ones`() {
        assertEquals(
            listOf(CategoryGroup(video, listOf("a"), collapsed = false)),
            listOf("a").groupedByCategory(state, expandAll = true) { it }
        )
    }
}
