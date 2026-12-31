/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.batch

import android.app.Application
import app.morphe.manager.domain.apk.ApkExportData
import app.morphe.manager.patcher.logger.LogLevel
import app.morphe.manager.patcher.patch.PatchSourceRef
import app.morphe.manager.patcher.progress.PatchRunReport
import kotlinx.serialization.json.Json
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// A run knows its progress, which needs Android to be set up
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class BatchRunStoreTest {
    private val dir = Files.createTempDirectory("morphe-batch-run").toFile()
    private val file = dir.resolve("run").resolve("batch-run.json")
    private val store = BatchRunStore(file, Json { encodeDefaults = true; ignoreUnknownKeys = true })

    private fun read() = store.read(readPackage = { null })

    @AfterTest
    fun cleanUp() {
        dir.deleteRecursively()
    }

    /** What the process after the one that kept [run] reads. */
    private fun nextProcessAfter(run: BatchRunState): BatchRunState? {
        store.write(run.savedRun)
        return read()
    }

    private fun item(packageName: String, state: BatchItemState) = BatchPatchItem(
        target = BatchTarget(packageName, repatchedPackageName = "$packageName.copy"),
        appName = "App $packageName",
        source = BatchApkSource.SavedOriginal(dir.resolve("$packageName.apk"), "1.0", 10),
        selection = mapOf(1 to setOf("Theme", "Rename")),
        bundles = listOf(BatchBundleRef(1, "Source", "2.0", setOf("Theme", "Rename", "Ads"), setOf("Rename"))),
        state = state
    )

    private fun build(name: String) = PatchedBuild(
        file = dir.resolve(name).apply { writeText("apk") },
        exportData = ApkExportData("Copy", "app.copy", "1.0", listOf(PatchSourceRef("Source", "2.0")), isClone = true),
        kept = true
    )

    private fun run(phase: BatchPhase, vararg items: BatchPatchItem) =
        BatchRunState(items.toList(), phase, BatchInstallPolicy.INSTALL_AFTER)

    @Test
    fun `a finished run is read back as its summary showed it`() {
        val patched = item("app.one", BatchItemState.SUCCEEDED).copy(
            patchedBuild = build("one.apk"),
            report = PatchRunReport(listOf("No target"), listOf(LogLevel.WARN to "No target")),
            installOutcome = BatchInstallOutcome.INSTALLED,
            installedPackageName = "app.copy"
        )
        val failed = item("app.two", BatchItemState.FAILED).copy(message = "Out of memory", failedPatch = "Theme")
        val finished = run(BatchPhase.FINISHED, patched, failed).copy(autoInstallStarted = true)

        val read = assertNotNull(nextProcessAfter(finished))

        assertEquals(finished, read)
        assertEquals(1, read.warned)
        assertTrue(read.items.first().producesCloneAs("app.copy"))
    }

    @Test
    fun `a run its process ended with is read back as stopped`() {
        val going = run(
            BatchPhase.RUNNING,
            item("app.one", BatchItemState.SUCCEEDED),
            item("app.two", BatchItemState.RUNNING),
            item("app.three", BatchItemState.READY),
            item("app.four", BatchItemState.EXCLUDED)
        ).copy(activeIndex = 1)

        val read = assertNotNull(nextProcessAfter(going))

        assertEquals(BatchPhase.FINISHED, read.phase)
        assertNull(read.activeIndex)
        assertEquals(
            listOf(BatchItemState.SUCCEEDED, BatchItemState.CANCELLED, BatchItemState.CANCELLED, BatchItemState.EXCLUDED),
            read.items.map { it.state }
        )
    }

    @Test
    fun `a build deleted since is not offered again`() {
        val lost = build("lost.apk")
        val finished = run(
            BatchPhase.FINISHED,
            item("app.one", BatchItemState.SUCCEEDED).copy(patchedBuild = lost),
            item("app.two", BatchItemState.SUCCEEDED).copy(patchedBuild = build("left.apk"))
        )
        store.write(finished)
        lost.file.delete()

        val read = assertNotNull(read())

        assertEquals(listOf("app.two"), read.patchedItems.map { it.packageName })
        assertEquals(2, read.succeeded)
    }

    @Test
    fun `an edit is not taken for whole without its option values`() {
        val edited = item("app.one", BatchItemState.FAILED).copy(
            options = mapOf(1 to mapOf("Theme" to mapOf("color" to "red"))),
            selectionEdited = true
        )

        val read = assertNotNull(nextProcessAfter(run(BatchPhase.FINISHED, edited))).items.single()

        assertEquals(emptyMap(), read.options)
        assertEquals(false, read.selectionEdited)
    }

    @Test
    fun `nothing is kept of a queue that has not started or was cleared`() {
        assertNotNull(nextProcessAfter(run(BatchPhase.FINISHED, item("app.one", BatchItemState.FAILED))))
        assertNull(nextProcessAfter(run(BatchPhase.PREFLIGHT, item("app.one", BatchItemState.READY))))
        assertEquals(false, file.exists())
    }

    @Test
    fun `a file that cannot be read is no run`() {
        file.parentFile?.mkdirs()
        file.writeText("{\"items\":[{}]}")

        assertNull(read())
    }
}
