/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.data.platform

import android.app.Application
import app.morphe.manager.BuildConfig
import app.morphe.manager.util.AppCoroutineScope
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The version marker [Filesystem.invalidatePatcherWorkspaceOnUpgrade] settles on each launch. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class FilesystemTest {

    private val app: Application = RuntimeEnvironment.getApplication()
    private val marker: File = app.noBackupFilesDir.resolve(".manager_version")
    private val frameworkDir: File = app.cacheDir.resolve("framework")
    private val patcherDir: File = app.cacheDir.resolve("patcher")

    @Before
    fun reset() {
        listOf(frameworkDir, patcherDir).forEach { dir ->
            dir.setWritable(true)
            dir.walkTopDown().forEach { it.setWritable(true) }
            dir.deleteRecursively()
        }
        marker.delete()
    }

    private fun markAsPreviousVersion() {
        marker.parentFile?.mkdirs()
        marker.writeText((BuildConfig.VERSION_CODE - 1).toString())
    }

    private fun markedVersion() = marker.readText().trim().toInt()

    private fun leaveStaleFile(dir: File) {
        dir.mkdirs()
        File(dir, "stale").writeText("x")
    }

    @Test
    fun `a successful wipe advances the version marker`() {
        markAsPreviousVersion()
        leaveStaleFile(frameworkDir)
        leaveStaleFile(patcherDir)

        Filesystem(app, AppCoroutineScope())

        assertEquals(BuildConfig.VERSION_CODE, markedVersion())
        assertFalse(frameworkDir.exists())
        assertFalse(patcherDir.exists())
    }

    @Test
    fun `a failed wipe keeps the old marker so the next launch retries`() {
        // A read-only directory refuses to give up its children, which is how a locked or
        // half-deletable workspace fails on Linux; Windows reports deletes differently
        assumeFalse(System.getProperty("os.name").orEmpty().startsWith("Windows"))

        try {
            markAsPreviousVersion()
            leaveStaleFile(frameworkDir)
            frameworkDir.setReadOnly()

            Filesystem(app, AppCoroutineScope())

            assertEquals(BuildConfig.VERSION_CODE - 1, markedVersion())
            assertTrue(frameworkDir.exists())
        } finally {
            frameworkDir.setWritable(true)
        }
    }
}
