/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import app.morphe.manager.patcher.patch.CompatiblePackage
import app.morphe.manager.patcher.patch.PatchInfo
import kotlinx.collections.immutable.persistentListOf
import kotlin.test.Test
import kotlin.test.assertEquals

/** The order the sources of an app stand in as tabs of its patches dialog. */
class AppPatchSourceTest {
    private fun patch(name: String, universal: Boolean = false) = PatchInfo(
        name = name,
        description = null,
        include = false,
        compatiblePackages = if (universal) {
            null
        } else {
            persistentListOf(CompatiblePackage(packageName = "com.example", versions = null))
        },
        options = null
    )

    private fun source(uid: Int, name: String, specific: Int, universal: Int = 0) = AppPatchSource(
        uid = uid,
        name = name,
        patches = List(specific) { patch("Patch $it") } + List(universal) { patch("Universal $it", universal = true) }
    )

    private fun order(vararg sources: AppPatchSource, patchedFrom: Set<Int> = emptySet()) =
        sources.toList().inTabOrder(patchedFrom).map { it.name }

    @Test
    fun `sources with more patches for the app come first`() {
        assertEquals(
            listOf("Many", "Few", "Universal only"),
            order(source(1, "Universal only", specific = 0, universal = 9), source(2, "Few", 1), source(3, "Many", 5))
        )
    }

    @Test
    fun `a source the app is patched from leads the ones with more patches`() {
        assertEquals(
            listOf("Used", "Many"),
            order(source(1, "Many", 5), source(2, "Used", specific = 0, universal = 1), patchedFrom = setOf(2))
        )
    }

    @Test
    fun `sources alike in both go by name`() {
        assertEquals(listOf("A", "B"), order(source(1, "B", 2), source(2, "A", 2)))
    }

    @Test
    fun `patches of a source go by name`() {
        val source = AppPatchSource(uid = 1, name = "Source", patches = listOf(patch("B"), patch("A")))
        assertEquals(listOf("A", "B"), listOf(source).inTabOrder(emptySet()).single().patches.map { it.name })
    }
}
