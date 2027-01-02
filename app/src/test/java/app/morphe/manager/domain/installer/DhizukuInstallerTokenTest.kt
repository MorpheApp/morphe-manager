/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.installer

import app.morphe.manager.R
import app.morphe.manager.data.room.apps.installed.InstallType
import app.morphe.manager.domain.installer.InstallerManager.Availability
import app.morphe.manager.domain.installer.InstallerManager.InstallPlan
import app.morphe.manager.domain.installer.InstallerManager.Token
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DhizukuInstallerTokenTest {
    @Test
    fun `Dhizuku installs right after patching`() {
        assertTrue(Token.Dhizuku.supportsAutoInstall)
    }

    @Test
    fun `Dhizuku has no Play Store mode`() {
        assertNull(Token.Dhizuku.playStoreVariant)
        assertFalse(Token.Dhizuku.isPlayStoreVariant)
    }

    @Test
    fun `Dhizuku is not taken for Shizuku or root`() {
        assertFalse(Token.Dhizuku.usesShizuku)
        assertFalse(Token.Dhizuku.usesRoot)
    }

    @Test
    fun `Shizuku and Dhizuku both go through a privileged service`() {
        assertTrue(Token.Dhizuku.usesPrivilegedService)
        assertTrue(Token.Shizuku.usesPrivilegedService)
        assertTrue(Token.ShizukuPlayStore.usesPrivilegedService)
        assertFalse(Token.Root.usesPrivilegedService)
        assertFalse(Token.Internal.usesPrivilegedService)
    }

    @Test
    fun `an install through Dhizuku is recorded as one`() {
        assertEquals(Token.Dhizuku, InstallPlan.Dhizuku.token)
        assertEquals(InstallType.DHIZUKU, InstallPlan.Dhizuku.installType)
    }

    @Test
    fun `the first thing missing is the one reported`() {
        assertEquals(
            Availability(false, R.string.installer_status_dhizuku_not_installed),
            dhizukuAvailability(installed = false, active = false, permissionGranted = false)
        )
        assertEquals(
            Availability(false, R.string.installer_status_dhizuku_not_active),
            dhizukuAvailability(installed = true, active = false, permissionGranted = false)
        )
        assertEquals(
            Availability(false, R.string.installer_status_dhizuku_permission),
            dhizukuAvailability(installed = true, active = true, permissionGranted = false)
        )
        assertEquals(
            Availability(true),
            dhizukuAvailability(installed = true, active = true, permissionGranted = true)
        )
    }
}
