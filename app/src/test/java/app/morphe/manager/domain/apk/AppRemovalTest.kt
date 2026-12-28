/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.apk

import app.morphe.manager.data.room.apps.installed.InstallType
import kotlin.test.Test
import kotlin.test.assertEquals

class AppRemovalTest {
    @Test
    fun `a patched build leaves the device first`() =
        assertEquals(AppRemoval.Uninstall, appRemoval(InstallType.DEFAULT, InstalledPatchState.Patched))

    @Test
    fun `an app already uninstalled is only forgotten`() =
        assertEquals(AppRemoval.Forget, appRemoval(InstallType.DEFAULT, patchState = null))

    @Test
    fun `a build Morphe cannot vouch for is left alone`() {
        assertEquals(AppRemoval.Keep, appRemoval(InstallType.DEFAULT, InstalledPatchState.NotPatched))
        assertEquals(AppRemoval.Keep, appRemoval(InstallType.SHIZUKU, InstalledPatchState.Unknown))
    }

    @Test
    fun `a saved-only app never takes the stock install under its name`() {
        assertEquals(AppRemoval.Forget, appRemoval(InstallType.SAVED, InstalledPatchState.NotPatched))
        assertEquals(AppRemoval.Forget, appRemoval(InstallType.SAVED, InstalledPatchState.Unknown))
    }

    @Test
    fun `a mount is lifted whatever is known about it`() =
        (InstalledPatchState.entries + null).forEach { state ->
            assertEquals(AppRemoval.Uninstall, appRemoval(InstallType.MOUNT, state))
        }
}
