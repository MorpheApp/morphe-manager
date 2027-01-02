/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.patcher.progress

import android.app.Application
import app.morphe.patcher.PatcherTask
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PatchRunProgressTest {
    private val scope = CoroutineScope(Dispatchers.Default)

    private fun run(split: Boolean = false, restoredSteps: List<Step>? = null) = PatchRunProgress(
        context = RuntimeEnvironment.getApplication(),
        scope = scope,
        totalPatches = 4,
        splitStepActive = split,
        restoredSteps = restoredSteps
    )

    private val PatchRunProgress.now get() = state.value
    private val PatchRunState.stepStates get() = steps.map { it.id to it.state }

    private fun PatchRunProgress.completeSteps(count: Int) =
        repeat(count) { onProgress(null, State.COMPLETED, null) }

    private fun PatchRunProgress.awaitState(condition: (PatchRunState) -> Boolean) =
        runBlocking { withTimeout(10.seconds) { state.first(condition) } }

    @AfterTest
    fun cleanUp() = scope.cancel()

    @Test
    fun `completing a step starts the next one`() {
        val run = run()
        assertEquals(StepId.LOAD_PATCHES, run.now.runningStep?.id)

        run.completeSteps(1)

        assertEquals(State.COMPLETED, run.now.steps[0].state)
        assertEquals(StepId.READ_APK, run.now.runningStep?.id)
        assertEquals(0.04f, run.now.progress, 0.001f)
    }

    @Test
    fun `completing every step fills the progress`() {
        val run = run()
        run.completeSteps(run.now.steps.size)

        assertNull(run.now.runningStep)
        assertTrue(run.now.finished)
        assertEquals(1f, run.now.progress)
    }

    @Test
    fun `a failed step keeps its message and the progress it got to`() {
        val run = run()
        run.completeSteps(2)
        run.onPatchCompleted()
        run.onPatchFailed("Hide ads")
        val before = run.now.progress
        run.onProgress(null, State.FAILED, "stack trace")

        assertEquals("stack trace", run.now.steps.first { it.state == State.FAILED }.message)
        assertEquals("Hide ads", run.now.failedPatch)
        assertEquals(before, run.now.progress)
    }

    @Test
    fun `no patch is missed when they are reported from several threads`() {
        val run = run()
        List(8) { thread { repeat(500) { run.onPatchCompleted() } } }.forEach(Thread::join)

        assertEquals(4000, run.now.completedPatches)
    }

    @Test
    fun `the split step comes in ahead of the current one as done already`() {
        val run = run()
        run.completeSteps(1)
        run.updateSplitRequirement(file = null, needsSplitOverride = true)

        assertEquals(StepId.PREPARE_SPLIT_APK to State.COMPLETED, run.now.stepStates[1])
        assertEquals(StepId.READ_APK, run.now.runningStep?.id)

        // The worker goes on with the step it was at
        run.completeSteps(1)
        assertEquals(StepId.EXECUTE_PATCHES, run.now.runningStep?.id)
    }

    @Test
    fun `a merged split moves on to the next step`() {
        val run = run(split = true)
        run.completeSteps(1)
        assertEquals(StepId.PREPARE_SPLIT_APK, run.now.runningStep?.id)

        run.updateSplitRequirement(file = null, merged = true)

        assertEquals(State.COMPLETED, run.now.steps[1].state)
        assertEquals(StepId.READ_APK, run.now.runningStep?.id)
    }

    @Test
    fun `dropping the split step while it runs hands over to the one after it`() {
        val run = run(split = true)
        run.completeSteps(1)
        run.updateSplitRequirement(file = null, needsSplitOverride = false)

        assertTrue(run.now.steps.none { it.id == StepId.PREPARE_SPLIT_APK })
        assertEquals(StepId.READ_APK, run.now.runningStep?.id)
    }

    @Test
    fun `task progress is taken over and never goes back`() {
        val run = run()
        run.completeSteps(2)
        run.onTaskProgress(PatcherTask.INDEXING_CLASSES, 10, 100)
        run.onTaskProgress(PatcherTask.INDEXING_CLASSES, 80, 100)
        run.awaitState { it.runningTask?.done == 80L }
        assertEquals(0.8f, run.now.taskFractions[PatcherTask.INDEXING_CLASSES])

        run.onTaskProgress(PatcherTask.INDEXING_CLASSES, 20, 100)
        run.awaitState { it.runningTask?.done == 20L }
        assertEquals(0.8f, run.now.taskFractions[PatcherTask.INDEXING_CLASSES])

        run.onTaskProgress(PatcherTask.INDEXING_CLASSES, 100, 100)
        run.awaitState { it.runningTask == null }
        assertEquals(1f, run.now.taskFractions[PatcherTask.INDEXING_CLASSES])
    }

    @Test
    fun `a restart counts from zero and keeps the log and the split step`() {
        val run = run(split = true)
        run.completeSteps(3)
        run.onPatchCompleted()
        run.onPatchFailed("Hide ads")
        run.onTaskProgress(PatcherTask.INDEXING_CLASSES, 50, 100)
        run.logger.warn("Of the first attempt")
        run.logger.info("Heap limit: 512MB")
        run.onRestart()
        run.logger.warn("Of the second attempt")

        // Long enough for the task of the abandoned attempt to be put back, were it not dropped
        Thread.sleep(700)
        assertEquals(PatchRunState(steps = run(split = true).now.steps, totalPatches = 4), run.now)
        assertEquals(PatchRunUsage(), run.usage.value)
        assertEquals(3, run.report().log.size)
        assertEquals(listOf("Of the second attempt"), run.report().warnings)
        assertEquals("Of the first attempt", assertIs<LogItem.Entry>(run.logItems.value.first()).message)
    }

    @Test
    fun `usage polls feed the graphs and stay out of the log`() {
        val run = run()
        run.logger.info("Heap limit: 1024MB")
        repeat(70) { run.logger.info("Heap: current=${it}MB") }
        run.logger.info("Usage: cpu=10,90 ioRead=5 ioWrite=7")
        run.logger.info("Usage: cpu= ioRead=1")

        val usage = run.usage.value
        assertEquals(1024, usage.heapLimitMb)
        assertEquals((10..69).toList(), usage.heapSamples)
        // A poll that says nothing about the cores leaves the last loads standing
        assertEquals(listOf(10, 90), usage.cpuCoreLoads)
        assertEquals(listOf(IoSample(5, 7)), usage.ioSamples)
        assertEquals(1, run.report().log.size)
    }

    @Test
    fun `the log panel keeps the latest lines and the report every one`() {
        val run = run()
        val lines = PatchRunProgress.DISPLAYED_LOG_ITEMS_LIMIT + 500
        repeat(lines) { run.logger.info("Line $it") }

        assertEquals(PatchRunProgress.DISPLAYED_LOG_ITEMS_LIMIT, run.logItems.value.size)
        assertEquals("Line ${lines - 1}", assertIs<LogItem.Entry>(run.logItems.value.last()).message)
        assertEquals(lines, run.report().log.size)
    }

    @Test
    fun `a restored run goes on from its step without a log`() {
        val steps = run().apply { completeSteps(2) }.now.steps
        val restored = run(restoredSteps = steps)

        assertTrue(restored.logsLost)
        assertFalse(run().logsLost)
        restored.completeSteps(1)
        assertEquals(StepId.WRITE_PATCHED_APK, restored.now.runningStep?.id)
    }

    @Test
    fun `holding back the start only touches the opening step`() {
        val run = run()
        run.holdBeforeStart()
        assertNull(run.now.runningStep)
        assertFalse(run.now.finished)
        run.resumeBeforeStart()
        assertEquals(StepId.LOAD_PATCHES, run.now.runningStep?.id)
        run.stopStallWatch()

        run.completeSteps(1)
        run.holdBeforeStart()
        assertEquals(State.COMPLETED, run.now.steps[0].state)
    }
}
