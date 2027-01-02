/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import app.morphe.manager.domain.installer.InstallerManager.Availability
import app.morphe.manager.domain.installer.InstallerManager.Entry
import app.morphe.manager.domain.installer.InstallerManager.Token
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InstallerChoiceStateTest {
    private fun entry(token: Token, available: Boolean = true) =
        Entry(token, label = "", description = null, availability = Availability(available), iconPackageName = null)

    @Test
    fun `the installer picked stays picked while it is offered`() {
        val state = InstallerChoiceState.of(listOf(entry(Token.Internal), entry(Token.Root)), Token.Root)
        assertEquals(Token.Root, state.picked)
        assertTrue(state.isUsable)
    }

    @Test
    fun `one that cannot be used stays picked and says so`() {
        val state = InstallerChoiceState.of(listOf(entry(Token.Internal), entry(Token.Root, available = false)), Token.Root)
        assertEquals(Token.Root, state.picked)
        assertFalse(state.isUsable)
    }

    @Test
    fun `the first one of use takes the place of one no longer offered`() {
        val state = InstallerChoiceState.of(
            listOf(entry(Token.Root, available = false), entry(Token.Internal)),
            Token.Shizuku
        )
        assertEquals(Token.Internal, state.picked)
        assertTrue(state.isUsable)
    }

    @Test
    fun `the Play Store mode stays with the installer it was picked for`() {
        val state = InstallerChoiceState.of(
            listOf(entry(Token.Internal), entry(Token.Shizuku), entry(Token.ShizukuPlayStore, available = false)),
            Token.ShizukuPlayStore
        )
        assertEquals(Token.ShizukuPlayStore, state.picked)
        assertFalse(state.isUsable)
    }
}
