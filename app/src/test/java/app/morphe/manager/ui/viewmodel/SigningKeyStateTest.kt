/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import app.morphe.manager.domain.apk.SignedInstall
import app.morphe.manager.domain.manager.SigningKeyInfo
import kotlin.test.Test
import kotlin.test.assertEquals

class SigningKeyStateTest {
    private val installs = listOf(install("video", "aa"), install("Music", "bb"), install("Chat", "cc", "aa"))

    private fun install(name: String, vararg certificates: String) =
        SignedInstall(packageName = "app.$name", name = name, isTracked = true, certificates = certificates.toSet())

    private fun List<SignedInstall>.names() = map { it.name }

    @Test
    fun `apps are told apart by the key and listed by name`() {
        val key = SigningKeyInfo(alias = "Morphe", sha256 = "aa", createdAt = null, copiedAt = null)
        val state = SigningKeyState.of(key, installs)

        assertEquals(listOf("Chat", "video"), state.apps.names())
        assertEquals(listOf("Music"), state.otherApps.names())
    }

    @Test
    fun `without a key every app is signed with another one`() {
        val state = SigningKeyState.of(key = null, installs)

        assertEquals(emptyList(), state.apps.names())
        assertEquals(listOf("Chat", "Music", "video"), state.otherApps.names())
    }
}
