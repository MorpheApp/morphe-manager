/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import app.morphe.manager.patcher.patch.CompatiblePackage
import app.morphe.manager.patcher.patch.PatchBundleInfo
import app.morphe.manager.patcher.patch.PatchInfo
import kotlinx.collections.immutable.toPersistentList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** An app is left out only while every source that lists it is kept from it. */
class LeftOutAppsTest {
    private fun patch(vararg packageNames: String) = PatchInfo(
        name = "Patch",
        description = null,
        include = true,
        compatiblePackages = packageNames
            .map { CompatiblePackage(packageName = it, versions = null) }
            .toPersistentList(),
        options = null
    )

    private val universal = PatchInfo(
        name = "Universal",
        description = null,
        include = true,
        compatiblePackages = null,
        options = null
    )

    private fun bundle(uid: Int, vararg patches: PatchInfo) = uid to PatchBundleInfo.Global(
        name = "Bundle $uid",
        version = null,
        uid = uid,
        enabled = true,
        patches = patches.toList()
    )

    private fun leftOut(
        info: Map<Int, PatchBundleInfo>,
        keptFrom: Map<String, Set<Int>> = emptyMap(),
        onHome: Set<String> = emptySet()
    ) = leftOutApps(info, keptFrom, onHome) { packageName, sourceUids ->
        LeftOutApp(packageName, packageName, emptyList(), sourceUids, sourceUids.map { "Bundle $it" })
    }

    @Test
    fun `nothing is left out while every listed app is brought`() {
        assertTrue(leftOut(mapOf(bundle(1, patch("reddit", "youtube")))).isEmpty())
    }

    @Test
    fun `an app kept from its only source is left out with that source`() {
        val result = leftOut(mapOf(bundle(1, patch("reddit", "youtube"))), keptFrom = mapOf("reddit" to setOf(1)))

        assertEquals(listOf("reddit"), result.map { it.packageName })
        assertEquals(listOf(1), result.single().sourceUids)
    }

    @Test
    fun `an app another source still brings is not left out`() {
        val info = mapOf(bundle(1, patch("reddit")), bundle(2, patch("reddit")))

        assertTrue(leftOut(info, keptFrom = mapOf("reddit" to setOf(1))).isEmpty())
    }

    @Test
    fun `an app kept from every source names all of them`() {
        val info = mapOf(bundle(1, patch("reddit")), bundle(2, patch("reddit")))
        val result = leftOut(info, keptFrom = mapOf("reddit" to setOf(1, 2)))

        assertEquals(listOf(1, 2), result.single().sourceUids)
    }

    @Test
    fun `an app with a card of its own is not offered again`() {
        val result = leftOut(
            mapOf(bundle(1, patch("reddit"))),
            keptFrom = mapOf("reddit" to setOf(1)),
            onHome = setOf("reddit")
        )

        assertTrue(result.isEmpty())
    }

    @Test
    fun `universal patches list no app to leave out`() {
        assertTrue(leftOut(mapOf(bundle(1, universal)), keptFrom = mapOf("reddit" to setOf(1))).isEmpty())
    }

    @Test
    fun `the apps come out by name`() {
        val result = leftOut(
            mapOf(bundle(1, patch("youtube", "Reddit", "music"))),
            keptFrom = mapOf("youtube" to setOf(1), "Reddit" to setOf(1), "music" to setOf(1))
        )

        assertEquals(listOf("music", "Reddit", "youtube"), result.map { it.packageName })
    }
}
