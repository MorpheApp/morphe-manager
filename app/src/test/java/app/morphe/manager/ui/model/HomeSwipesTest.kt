/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import app.morphe.manager.domain.manager.HomeSwipeAction
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HomeSwipesTest {
    private val swipes = HomeSwipes(
        towardStart = HomeSwipeAction.HIDE,
        towardEnd = HomeSwipeAction.PATCHES,
        withChangelog = setOf("app.clone")
    )

    private fun availableFor(item: HomeAppItem) =
        HomeSwipeAction.entries.filterTo(mutableSetOf()) { swipes.isAvailable(it, item) }

    private val always = setOf(
        HomeSwipeAction.PATCHES,
        HomeSwipeAction.PATCH,
        HomeSwipeAction.QUEUE,
        HomeSwipeAction.SOURCES,
        HomeSwipeAction.HIDE
    )

    @Test
    fun `an app that is neither patched nor installed only offers what needs no install`() {
        assertEquals(always, availableFor(homeAppItem()))
    }

    @Test
    fun `an app installed without patches can also be opened`() {
        assertEquals(always + HomeSwipeAction.OPEN, availableFor(homeAppItem().copy(isInstalledOnDevice = true)))
    }

    @Test
    fun `a patched app can be deleted, and reinstalled only once it is gone with its build saved`() {
        val installed = patchedAppItem().copy(savedApkFile = File("saved.apk"))
        assertEquals(always + HomeSwipeAction.OPEN + HomeSwipeAction.DELETE, availableFor(installed))

        val uninstalled = installed.copy(isInstalledOnDevice = false)
        assertEquals(always + HomeSwipeAction.REINSTALL + HomeSwipeAction.DELETE, availableFor(uninstalled))
        assertFalse(swipes.isAvailable(HomeSwipeAction.REINSTALL, uninstalled.copy(savedApkFile = null)))
    }

    @Test
    fun `patch notes are told by the package a clone is installed under`() {
        assertTrue(swipes.isAvailable(HomeSwipeAction.WHATS_NEW, patchedAppItem("app.clone", isClone = true)))
        assertFalse(swipes.isAvailable(HomeSwipeAction.WHATS_NEW, patchedAppItem()))
    }
}
