/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.sources

import app.morphe.manager.domain.bundles.LocalPatchBundle
import app.morphe.manager.domain.manager.Category
import app.morphe.manager.domain.manager.CategoryState
import app.morphe.manager.ui.viewmodel.SourceListState
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SourceRowsTest {
    private val sources = (1..4).map { uid ->
        LocalPatchBundle("Source $uid", uid, null, null, null, null, File("source_$uid"), enabled = true)
    }
    private val list = SourceListState(
        sources = sources,
        categoryState = CategoryState(
            categories = listOf(Category("a", "A", collapsed = true), Category("b", "B")),
            assignments = mapOf("1" to "a", "3" to "a", "2" to "b")
        )
    )

    private fun keys(isGrouped: Boolean = true, expandAll: Boolean = false, reorder: SourceReorder? = null) =
        list.rows(sources, isGrouped, expandAll, reorder).map { it.key }

    @Test
    fun `a folded category lists its header alone`() {
        assertEquals(listOf<Any>(1, 2, 3, 4), keys(isGrouped = false))
        assertEquals(listOf("category_a", "category_b", 2, "category_uncategorized", 4), keys())
        assertEquals(
            listOf("category_a", 1, 3, "category_b", 2, "category_uncategorized", 4),
            keys(expandAll = true)
        )
    }

    @Test
    fun `a reorder lists only what it moves`() {
        assertEquals(listOf<Any>("category_b", "category_a"), keys(reorder = SourceReorder.Categories(listOf("b", "a"))))
        assertEquals(listOf<Any>(1, 3), keys(reorder = SourceReorder.Sources(list.categoryHolding(setOf(3)))))
        assertEquals(listOf<Any>(1, 2, 3, 4), keys(isGrouped = false, reorder = SourceReorder.Sources(null)))
    }

    @Test
    fun `only a selection within one category has it`() {
        assertEquals("a", list.categoryHolding(setOf(1, 3))?.category?.id)
        assertNull(assertNotNull(list.categoryHolding(setOf(4))).category)
        assertNull(list.categoryHolding(setOf(1, 2)))
        assertNull(list.categoryHolding(emptySet()))
    }
}
