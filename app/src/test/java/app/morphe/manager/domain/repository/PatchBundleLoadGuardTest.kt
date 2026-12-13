/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.repository

import android.app.Application
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The strike ledger of [PatchBundleLoadGuard], settled across instances the way launches settle it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PatchBundleLoadGuardTest {

    private val app: Application = RuntimeEnvironment.getApplication()
    private val bundlesDir: File = Files.createTempDirectory("load-guard-test").toFile()
    private val patchesJar: File = bundlesDir.resolve("patches.jar").apply {
        writeBytes(byteArrayOf(1, 2, 3, 4))
        setLastModified(1_700_000_000_000L)
    }

    private fun guard() = PatchBundleLoadGuard(app, bundlesDir).also { it.prepare() }

    /** Leaves the marker of a read of [patchesJar] that was being run when the process died. */
    private fun dieMidRead(stamp: String) {
        bundlesDir.resolve("reading-$UID").writeText(stamp)
    }

    private fun assertHeldBack() {
        var loaded = false
        assertFailsWith<PatchBundleHeldBackException> {
            guard().read(UID, patchesJar) { loaded = true }
        }
        assertFalse(loaded)
    }

    @Test
    fun `a bundle that dies twice with a legible stamp is held back`() {
        val stamp = guard().stampOf(patchesJar)

        dieMidRead(stamp)
        guard()
        dieMidRead(stamp)
        guard()

        assertHeldBack()
    }

    @Test
    fun `a half-written stamp extends the previous strike instead of resetting it`() {
        val stamp = guard().stampOf(patchesJar)

        dieMidRead(stamp)
        guard()
        // The second death interrupts the marker write itself, leaving only part of the stamp
        dieMidRead(stamp.substringBefore('-'))
        guard()

        assertHeldBack()
    }

    @Test
    fun `an unattributed death holds the bundle it cannot be told apart from back`() {
        dieMidRead("")
        guard()
        dieMidRead("")
        guard()

        assertHeldBack()
    }

    @Test
    fun `a read whose marker cannot be written is counted towards being held back`() {
        // A bundles dir that is a plain file accepts neither markers nor the ledger
        val notADirectory = Files.createTempFile("load-guard", ".jar").toFile()
        try {
            val unmarked = PatchBundleLoadGuard(app, notADirectory)
            var loads = 0

            // The process dies inside the read, so only the strike recorded for the missing
            // marker can ever hold this bundle back
            assertFailsWith<RuntimeException> {
                unmarked.read(UID, patchesJar) {
                    loads++
                    throw RuntimeException("simulated death")
                }
            }
            assertFailsWith<PatchBundleHeldBackException> {
                unmarked.read(UID, patchesJar) { loads++ }
            }
            assertEquals(1, loads)
        } finally {
            notADirectory.delete()
        }
    }

    @Test
    fun `a replaced bundle is not held back by the old file's strikes`() {
        val stamp = guard().stampOf(patchesJar)
        dieMidRead(stamp)
        guard()
        dieMidRead(stamp)
        val settled = guard()

        val replaced = bundlesDir.resolve("replaced.jar").apply {
            writeBytes(byteArrayOf(1, 2))
            setLastModified(1_800_000_000_000L)
        }

        assertTrue(settled.read(UID, replaced) { true })
    }

    private companion object {
        const val UID = 7
    }
}
