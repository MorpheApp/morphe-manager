/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.installer

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private const val LABEL = "Other installer"

/** An install handed to another app, one poll of the wait standing for a second. */
class HandedOffInstallTest {
    private var seconds = 0

    private fun await(
        answer: () -> InstallScreenAnswer? = { null },
        installed: () -> Boolean = { false },
        installing: () -> Boolean = { false },
        inFront: () -> Boolean = { true }
    ) = runBlocking {
        awaitHandedOffInstall(
            LABEL, answer, { installed() }, { installing() }, inFront,
            poll = { check(++seconds < 1000) { "Still waiting" } }
        )
    }

    @Test
    fun `a closed screen no install follows is a canceled install within seconds`() {
        assertFailsWith<InstallCancelledException> { await(answer = { InstallScreenAnswer.Dismissed }) }
        assertTrue(seconds <= 5, "Took $seconds s")
    }

    @Test
    fun `an install going on after its screen closed is waited for`() {
        val result = await(
            answer = { InstallScreenAnswer.Dismissed },
            installed = { seconds >= 90 },
            installing = { seconds in 1..89 }
        )
        assertEquals(InstallResult.Success, result)
    }

    @Test
    fun `a failure the installer reports ends the wait at once`() {
        val failure = InstallResult.Failure("INSTALL_FAILED (-4)")
        assertEquals(failure, await(answer = { InstallScreenAnswer.Reported(failure) }))
        assertEquals(0, seconds)
    }

    @Test
    fun `a reported success counts once the package is there`() {
        val result = await(
            answer = { InstallScreenAnswer.Reported(InstallResult.Success) },
            installed = { seconds >= 10 }
        )
        assertEquals(InstallResult.Success, result)
        assertEquals(10, seconds)
    }

    @Test
    fun `a success the package never backs up ends unconfirmed`() {
        val success = InstallScreenAnswer.Reported(InstallResult.Success)
        assertEquals(InstallResult.Unconfirmed(LABEL), await(answer = { success }))
        assertEquals(60, seconds)
    }

    @Test
    fun `time with the installer on screen does not count`() {
        assertEquals(InstallResult.Success, await(installed = { seconds >= 300 }, inFront = { false }))
    }
}
