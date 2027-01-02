/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import app.morphe.manager.patcher.patch.CompatiblePackage
import app.morphe.manager.patcher.patch.PatchInfo
import kotlinx.collections.immutable.toPersistentList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** How the patches of a source are split into the blocks its page lists. */
class SourcePatchesTest {
    private val youtube = CompatiblePackage(packageName = "youtube", versions = null, displayName = "YouTube")
    private val reddit = CompatiblePackage(packageName = "reddit", versions = null, displayName = "reddit")

    private fun patch(name: String, vararg apps: CompatiblePackage) = PatchInfo(
        name = name,
        description = null,
        include = true,
        compatiblePackages = apps.toList().toPersistentList().takeIf { it.isNotEmpty() },
        options = null
    )

    private fun SourcePatches.blocks() = byApp.map { block -> block.app.packageName to block.patches.map { it.name } }

    @Test
    fun `apps and their patches go by name whatever the case`() {
        val patches = sourcePatches(listOf(patch("B", youtube), patch("A", youtube), patch("C", reddit)))

        assertEquals(listOf("reddit" to listOf("C"), "youtube" to listOf("A", "B")), patches.blocks())
    }

    @Test
    fun `a patch for several apps is listed for each and counted once`() {
        val patches = sourcePatches(listOf(patch("Shared", youtube, reddit)))

        assertEquals(listOf("reddit" to listOf("Shared"), "youtube" to listOf("Shared")), patches.blocks())
        assertEquals(1, patches.count)
    }

    @Test
    fun `universal patches stay out of the blocks of the apps`() {
        val patches = sourcePatches(listOf(patch("Universal"), patch("Own", reddit)))

        assertEquals(listOf("reddit" to listOf("Own")), patches.blocks())
        assertEquals(listOf("Universal"), patches.universal.map { it.name })
        assertEquals(2, patches.count)
    }

    @Test
    fun `a source without patches has no blocks`() {
        val patches = sourcePatches(emptyList())

        assertTrue(patches.byApp.isEmpty() && patches.universal.isEmpty())
        assertEquals(0, patches.count)
    }
}
