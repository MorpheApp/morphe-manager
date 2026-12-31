/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.installer

import app.morphe.manager.domain.installer.HiddenMountCause.BIND_MOUNT_MISSING
import app.morphe.manager.domain.installer.HiddenMountCause.NO_MOUNT_EXCLUSION
import kotlin.test.Test
import kotlin.test.assertEquals

class HiddenMountCheckerTest {
    @Test
    fun `excluded UIDs are read from the list NoMount prints`() {
        assertEquals(setOf(10219, 10220), parseExcludedUids(listOf("[", "  10219,", "  10220", "]")))
        assertEquals(emptySet(), parseExcludedUids(listOf("[", "", "]")))
        assertEquals(emptySet(), parseExcludedUids(emptyList()))
    }

    @Test
    fun `an app that is closed says nothing about its bind mount`() {
        assertEquals(
            mapOf("app.visible" to null, "app.hidden" to BIND_MOUNT_MISSING),
            parseBindMountStates(listOf("app.visible visible", "app.hidden hidden", "app.closed closed", ""))
        )
    }

    @Test
    fun `a known cause stays until a check finds the mount visible`() {
        val known = mapOf("app.example" to BIND_MOUNT_MISSING)
        val apps = listOf("app.example")

        assertEquals(known, known.updatedWith(emptyMap(), apps))
        assertEquals(emptyMap(), known.updatedWith(mapOf("app.example" to null), apps))
        assertEquals(
            mapOf("app.example" to NO_MOUNT_EXCLUSION),
            known.updatedWith(mapOf("app.example" to NO_MOUNT_EXCLUSION), apps)
        )
    }

    @Test
    fun `an app that is no longer mounted loses its cause`() {
        assertEquals(emptyMap(), mapOf("app.example" to BIND_MOUNT_MISSING).updatedWith(emptyMap(), emptyList()))
    }
}
