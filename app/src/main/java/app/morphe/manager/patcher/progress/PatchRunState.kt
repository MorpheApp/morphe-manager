/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.patcher.progress

import androidx.compose.runtime.Immutable
import app.morphe.patcher.PatcherTask
import kotlin.math.min

/** One storage throughput sample of the patcher run, in kilobytes per second. */
data class IoSample(val readKbPerSec: Int, val writeKbPerSec: Int) {
    val totalKbPerSec get() = readKbPerSec + writeKbPerSec
}

/** A patcher task with how far it got, as the patcher last reported it. */
@Immutable
data class TaskStatus(val task: PatcherTask, val done: Long, val total: Long)

/**
 * What the patcher process takes up while it patches.
 *
 * @param heapSamples Heap usage in megabytes, one sample a second.
 * @param heapLimitMb Heap limit of the runtime that patches, 0 until its log line gives it.
 * @param cpuCoreLoads Load of every CPU core in percent, empty while the device exposes no core counters.
 * @param ioSamples Storage throughput samples, collected alongside [heapSamples].
 */
@Immutable
data class PatchRunUsage(
    val heapSamples: List<Int> = emptyList(),
    val heapLimitMb: Int = 0,
    val cpuCoreLoads: List<Int> = emptyList(),
    val ioSamples: List<IoSample> = emptyList()
)

/**
 * How far a patcher run got.
 *
 * @param currentStepIndex The step the next report of the worker is about.
 * @param totalPatches Patches the run applies, fewer than picked when some left their source before it started.
 * @param failedPatch The patch the run failed on, null while none has.
 * @param taskFractions How far the patcher got through each of its tasks, never going back within a run.
 * @param runningTask The task the patcher is busy with besides executing patches, null while there is none.
 */
@Immutable
data class PatchRunState(
    val steps: List<Step>,
    val currentStepIndex: Int = steps.indexOfFirst { it.state == State.RUNNING }.coerceAtLeast(0),
    val totalPatches: Int,
    val completedPatches: Int = 0,
    val failedPatch: String? = null,
    val taskFractions: Map<PatcherTask, Float> = emptyMap(),
    val runningTask: TaskStatus? = null
) {
    val runningStep: Step? get() = steps.firstOrNull { it.state == State.RUNNING }

    /** Whether every step is through. A run that has yet to start has none running either. */
    val finished: Boolean get() = steps.all { it.state == State.COMPLETED }

    /**
     * [0, 1] progress across every step of the run. Each step fills its share as it completes,
     * and the steps made of patcher tasks fill theirs as the tasks and patches get through.
     */
    val progress: Float
        get() {
            var done = 0.0
            var total = 0.0
            steps.forEach { step ->
                total += step.progressPercentage
                done += step.progressPercentage * when (step.state) {
                    State.COMPLETED -> 1.0
                    State.RUNNING, State.FAILED -> stepFraction(step.id)
                    State.WAITING -> 0.0
                }
            }
            return if (total > 0) min(1.0, done / total).toFloat() else 0f
        }

    /** How far through its parts the step is, 0 for a step not made of any. */
    private fun stepFraction(step: StepId): Double {
        val parts = STEP_PARTS[step] ?: return 0.0
        return parts.entries.sumOf { [part, share] ->
            share * when (part) {
                StepPart.Patches -> completedPatches / totalPatches.coerceAtLeast(1).toDouble()
                is StepPart.Task -> taskFractions[part.task]?.toDouble() ?: 0.0
            }
        } / parts.values.sum()
    }

    internal fun withStep(index: Int, change: (Step) -> Step): PatchRunState =
        copy(steps = steps.mapIndexed { i, step -> if (i == index) change(step) else step })

    /** Moves on to the step after the current one, if there is any. */
    internal fun withNextStep(): PatchRunState {
        val next = currentStepIndex + 1
        if (next > steps.lastIndex) return this
        return copy(currentStepIndex = next).withStep(next) { it.copy(state = State.RUNNING) }
    }

    /** Puts [splitStep] in after the patches are loaded, done already where the run is past that point. */
    internal fun withSplitStep(splitStep: Step): PatchRunState {
        if (steps.any { it.id == StepId.PREPARE_SPLIT_APK }) return this

        val loadIndex = steps.indexOfFirst { it.id == StepId.LOAD_PATCHES }
        val insertIndex = when {
            loadIndex >= 0 -> loadIndex + 1
            else -> steps.indexOfFirst { it.id == StepId.READ_APK }.takeIf { it >= 0 } ?: steps.size
        }
        val passed = insertIndex <= currentStepIndex
        val step = splitStep.copy(state = if (passed) State.COMPLETED else State.WAITING)
        return copy(
            steps = steps.take(insertIndex) + step + steps.drop(insertIndex),
            currentStepIndex = if (passed) currentStepIndex + 1 else currentStepIndex
        )
    }

    internal fun withoutSplitStep(): PatchRunState {
        val index = steps.indexOfFirst { it.id == StepId.PREPARE_SPLIT_APK }
        if (index == -1) return this

        val remaining = steps.filterIndexed { i, _ -> i != index }
        return when {
            currentStepIndex > index -> copy(steps = remaining, currentStepIndex = currentStepIndex - 1)
            currentStepIndex < index -> copy(steps = remaining)
            // The step that takes its place takes over from it
            else -> copy(steps = remaining, currentStepIndex = index.coerceAtMost(remaining.lastIndex).coerceAtLeast(0)).run {
                withStep(currentStepIndex) { if (it.state == State.WAITING) it.copy(state = State.RUNNING) else it }
            }
        }
    }

    internal fun withSplitMerged(): PatchRunState {
        val index = steps.indexOfFirst { it.id == StepId.PREPARE_SPLIT_APK }
        if (index == -1) return this

        val merged = withStep(index) { it.copy(state = State.COMPLETED) }
        return if (currentStepIndex == index) merged.withNextStep() else merged
    }
}

/** Part of a step whose progress the patcher reports on its way. */
private sealed interface StepPart {
    data class Task(val task: PatcherTask) : StepPart

    data object Patches : StepPart
}

/**
 * What the steps that report progress on their way are made of, with the share of the step each
 * part takes in a typical run. A part a run skips leaves its share to be filled when the step completes.
 */
private val STEP_PARTS: Map<StepId, Map<StepPart, Double>> = mapOf(
    // Decoding happens when the first patches need it, so it runs among them
    StepId.EXECUTE_PATCHES to mapOf(
        StepPart.Task(PatcherTask.DECODING_DEX) to 0.06,
        StepPart.Task(PatcherTask.EXTRACTING_RESOURCES) to 0.04,
        StepPart.Task(PatcherTask.DECODING_RESOURCES) to 0.23,
        StepPart.Task(PatcherTask.INDEXING_CLASSES) to 0.1,
        StepPart.Patches to 0.57
    ),
    StepId.WRITE_PATCHED_APK to mapOf(
        StepPart.Task(PatcherTask.COMPILING_DEX) to 0.21,
        StepPart.Task(PatcherTask.COMPILING_RESOURCES) to 0.55,
        StepPart.Task(PatcherTask.WRITING_APK) to 0.24
    )
)
