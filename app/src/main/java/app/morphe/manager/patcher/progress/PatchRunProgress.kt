/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.patcher.progress

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Immutable
import app.morphe.manager.R
import app.morphe.manager.patcher.logger.LogLevel
import app.morphe.manager.patcher.logger.Logger
import app.morphe.manager.patcher.logger.logField
import app.morphe.manager.patcher.runtime.ResourceMonitor.LOG_HEAP_LIMIT_PREFIX
import app.morphe.manager.patcher.runtime.ResourceMonitor.LOG_MEMORY_PREFIX_CURRENT
import app.morphe.manager.patcher.runtime.ResourceMonitor.LOG_USAGE_FIELD_CPU
import app.morphe.manager.patcher.runtime.ResourceMonitor.LOG_USAGE_FIELD_IO_READ
import app.morphe.manager.patcher.runtime.ResourceMonitor.LOG_USAGE_FIELD_IO_WRITE
import app.morphe.manager.patcher.runtime.ResourceMonitor.LOG_USAGE_PREFIX_CURRENT
import app.morphe.manager.util.PATCHER_LOG_TAG
import app.morphe.manager.util.isSlowPatchingDevice
import app.morphe.patcher.PatcherTask
import app.morphe.patcher.apk.SplitArchive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.max
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/**
 * What a patcher run leaves to read once its live state is gone: a patch that cannot do its work
 * on the app it is given says so in a warning and still succeeds, so the outcome alone hides it.
 *
 * @param warnings The warnings among [log], but for those of an attempt the run abandoned and
 *   started over from, which the attempt that counted gave again.
 * @param log Every entry the run logged, as its log panel listed them.
 */
@Immutable
data class PatchRunReport(
    val warnings: List<String>,
    val log: List<Pair<LogLevel, String>>
)

/** Log entries as plain text, for the clipboard. */
fun List<Pair<LogLevel, String>>.toLogText(): String =
    joinToString(separator = "\n") { (level, message) -> "[${level.name}] $message" }

/**
 * Live state of one patcher run, as consumed by the patching screens. Usage and log are apart from
 * [state], so the one that changes leaves what shows the others alone.
 */
interface PatchProgressSource {
    val state: StateFlow<PatchRunState>

    val usage: StateFlow<PatchRunUsage>

    /** The log as its panel lists it, down to the last [PatchRunProgress.DISPLAYED_LOG_ITEMS_LIMIT] items. */
    val logItems: StateFlow<List<LogItem>>

    /** Whether this run printed a log that is no longer available to show. */
    val logsLost: Boolean
}

/**
 * Step, log and progress bookkeeping for a single patcher run. The worker reports from its own
 * threads, so every change is made on the state as a whole.
 *
 * Both the single-app flow and the batch queue drive one of these, which is what lets them
 * share the same patching screens: the screens only ever read from [PatchProgressSource].
 *
 * @param restoredSteps Steps handed back after process death, null for a fresh run.
 */
class PatchRunProgress(
    context: Context,
    private val scope: CoroutineScope,
    totalPatches: Int,
    splitStepActive: Boolean = false,
    restoredSteps: List<Step>? = null,
    restoredCompletedPatches: Int = 0,
    restoredFailedPatch: String? = null
) : PatchProgressSource {

    private val appContext: Context = context.applicationContext

    private val _state = MutableStateFlow(
        PatchRunState(
            steps = restoredSteps ?: generatePatchSteps(context, splitStepActive),
            totalPatches = totalPatches,
            completedPatches = restoredCompletedPatches,
            failedPatch = restoredFailedPatch
        )
    )
    override val state: StateFlow<PatchRunState> = _state.asStateFlow()

    private val _usage = MutableStateFlow(PatchRunUsage())
    override val usage: StateFlow<PatchRunUsage> = _usage.asStateFlow()

    private val _logItems = MutableStateFlow<List<LogItem>>(emptyList())
    override val logItems: StateFlow<List<LogItem>> = _logItems.asStateFlow()

    /** Every entry the run logged, kept intact for [report], and the lock on what is made of it. */
    private val recordedLog = ArrayList<Pair<LogLevel, String>>()
    private val accumulator = LogItemAccumulator(maxItems = DISPLAYED_LOG_ITEMS_LIMIT)

    /** Where in [recordedLog] the attempt that counts starts, past any the run abandoned. */
    private var attemptStart = 0

    /**
     * The log of a run that was interrupted by process death is gone: it only ever lived in
     * memory, and the steps came back from the saved state without it.
     */
    override val logsLost = restoredSteps != null

    private var stallWatchJob: Job? = null

    private val _showLongStepWarning = MutableStateFlow(false)

    /** True once the current step has been running for over a minute without progress. */
    val showLongStepWarning: StateFlow<Boolean> = _showLongStepWarning.asStateFlow()

    /**
     * The last progress of each task that is not taken over yet, and the last of all of them. The patcher
     * reports its tasks in hundreds of small steps, and showing each of them would keep the main thread
     * busy for nothing, so they are taken over at most once every [TASK_PROGRESS_INTERVAL].
     */
    private val pendingTaskProgress = HashMap<PatcherTask, TaskStatus>()
    private var lastTaskProgress: TaskStatus? = null
    private var taskProgressScheduled = false

    /** What the run logged so far, see [PatchRunReport]. */
    fun report(): PatchRunReport = synchronized(recordedLog) {
        PatchRunReport(
            warnings = recordedLog.drop(attemptStart).filter { it.first == LogLevel.WARN }.map { it.second },
            log = recordedLog.toList()
        )
    }

    /** Logger handed to the patcher worker. */
    val logger = object : Logger() {
        override fun log(level: LogLevel, message: String) = record(level, message)
    }

    /** Takes over how many patches the run applies once some of the picked ones turn out to be gone. */
    fun setTotalPatches(count: Int) = _state.update { it.copy(totalPatches = count) }

    /**
     * Takes over what the worker says about its current step, null for what stays as it is, and
     * moves on to the next one once it is completed.
     */
    fun onProgress(name: String?, state: State?, message: String?) = _state.update { run ->
        val updated = run.withStep(run.currentStepIndex) {
            it.copy(name = name ?: it.name, state = state ?: it.state, message = message ?: it.message)
        }
        if (state == State.COMPLETED) updated.withNextStep() else updated
    }

    fun onTaskProgress(task: PatcherTask, done: Long, total: Long) {
        val status = TaskStatus(task, done, total)
        synchronized(pendingTaskProgress) {
            pendingTaskProgress[task] = status
            lastTaskProgress = status
            if (taskProgressScheduled) return
            taskProgressScheduled = true
        }

        scope.launch {
            delay(TASK_PROGRESS_INTERVAL)
            // Under the lock to the end, so a restart cannot come between and have these put back
            synchronized(pendingTaskProgress) {
                taskProgressScheduled = false
                val last = lastTaskProgress ?: return@launch
                val fractions = pendingTaskProgress.mapValues { (_, status) ->
                    if (status.total > 0) status.done.toFloat() / status.total else 0f
                }
                _state.update { run ->
                    run.copy(
                        taskFractions = run.taskFractions + fractions.mapValues { (task, fraction) ->
                            max(run.taskFractions[task] ?: 0f, fraction)
                        },
                        runningTask = last.takeIf { it.done < it.total }
                    )
                }
                dropPendingTaskProgress()
            }
        }
    }

    private fun dropPendingTaskProgress() {
        pendingTaskProgress.clear()
        lastTaskProgress = null
    }

    fun onPatchCompleted() = _state.update { it.copy(completedPatches = it.completedPatches + 1) }

    fun onPatchFailed(patchName: String) = _state.update { it.copy(failedPatch = patchName) }

    /**
     * Drops everything the abandoned attempt reported and puts the pipeline back at its first
     * step, so the retry that follows counts from zero instead of on top of it.
     *
     * The log survives: it is the only record of why the run started over. Whether the input is
     * a split archive is a property of the input rather than of the attempt, so that is kept too.
     */
    fun onRestart() {
        synchronized(recordedLog) { attemptStart = recordedLog.size }
        synchronized(pendingTaskProgress) {
            dropPendingTaskProgress()
            _state.update { run ->
                PatchRunState(
                    steps = generatePatchSteps(
                        context = appContext,
                        splitStepActive = run.steps.any { it.id == StepId.PREPARE_SPLIT_APK }
                    ),
                    totalPatches = run.totalPatches
                )
            }
        }
        // A fallback to ART reports a heap limit of its own
        _usage.value = PatchRunUsage()
        _showLongStepWarning.value = false
    }

    /**
     * Adds or removes the split preparation step as the worker learns what the input
     * actually is. [merged] marks the step as done once the archive has been merged.
     */
    fun updateSplitRequirement(
        file: File?,
        needsSplitOverride: Boolean? = null,
        merged: Boolean = false
    ) {
        val needsSplit = needsSplitOverride
            ?: merged
            || file?.let(SplitArchive::isSplitArchive) == true

        _state.update { run ->
            when {
                !needsSplit -> run.withoutSplitStep()
                merged -> run.withSplitStep(buildSplitStep(appContext)).withSplitMerged()
                else -> run.withSplitStep(buildSplitStep(appContext))
            }
        }
    }

    /**
     * Starts watching for a stalled step. The warning clears whenever real progress moves
     * again, so a slow but advancing run never triggers it.
     */
    fun startStallWatch() {
        stallWatchJob?.cancel()
        stallWatchJob = scope.launch {
            // Cancels the wait on every move of the progress, and starts it over
            state.map { it.progress }.distinctUntilChanged().collectLatest {
                _showLongStepWarning.value = false
                delay(STALL_THRESHOLD)
                _showLongStepWarning.value = true
            }
        }
    }

    /**
     * Holds back the display of a run that is waiting on an answer before it starts, so the
     * screen behind the dialog shows neither progress nor a warning about a slow step.
     */
    fun holdBeforeStart() {
        stopStallWatch()
        setOpeningStepState(State.WAITING)
    }

    /** Puts back what [holdBeforeStart] held, once the run is free to start. */
    fun resumeBeforeStart() {
        setOpeningStepState(State.RUNNING)
        startStallWatch()
    }

    /** Moves the opening step between waiting and running, leaving one past that point alone. */
    private fun setOpeningStepState(state: State) = _state.update { run ->
        run.withStep(0) {
            if (it.state == State.WAITING || it.state == State.RUNNING) it.copy(state = state) else it
        }
    }

    /** Ends the watch for a stalled step, which would outlive the run it is about. */
    fun stopStallWatch() {
        stallWatchJob?.cancel()
        stallWatchJob = null
        _showLongStepWarning.value = false
    }

    private fun record(level: LogLevel, message: String) {
        level.androidLog(message)

        if (message.startsWith(LOG_HEAP_LIMIT_PREFIX)) {
            val mb = message.removePrefix(LOG_HEAP_LIMIT_PREFIX)
                .substringBefore("MB").trim().toIntOrNull()
            if (mb != null) _usage.update { it.copy(heapLimitMb = mb) }
            // Still passed through to the log panel
        }

        if (message.startsWith(LOG_MEMORY_PREFIX_CURRENT)) {
            val mb = message.removePrefix(LOG_MEMORY_PREFIX_CURRENT)
                .substringBefore("MB").toIntOrNull()
            if (mb != null) _usage.update { it.copy(heapSamples = it.heapSamples.plusSample(mb)) }
            return // Raw heap polls would drown out the log panel
        }

        if (message.startsWith(LOG_USAGE_PREFIX_CURRENT)) {
            val coreLoads = message.logField(LOG_USAGE_FIELD_CPU)
                ?.split(',')
                ?.mapNotNull(String::toIntOrNull)
            val read = message.logField(LOG_USAGE_FIELD_IO_READ)?.toIntOrNull()
            val write = message.logField(LOG_USAGE_FIELD_IO_WRITE)?.toIntOrNull()

            _usage.update { usage ->
                usage.copy(
                    cpuCoreLoads = coreLoads?.ifEmpty { null } ?: usage.cpuCoreLoads,
                    ioSamples = if (read != null && write != null) {
                        usage.ioSamples.plusSample(IoSample(read, write))
                    } else {
                        usage.ioSamples
                    }
                )
            }
            return // Raw usage polls would drown out the log panel
        }

        if (level == LogLevel.TRACE) return

        synchronized(recordedLog) {
            recordedLog.add(level to message)
            _logItems.value = accumulator.append(level, message)
        }
    }

    companion object {
        /** Items the log panel holds, the oldest of which make room for the latest. */
        const val DISPLAYED_LOG_ITEMS_LIMIT = 2000

        private const val SAMPLE_HISTORY_LIMIT = 60
        private val STALL_THRESHOLD = 1.minutes

        /** How often the progress of the patcher tasks is taken over, less often on a slow device. */
        private val TASK_PROGRESS_INTERVAL = if (isSlowPatchingDevice) 500.milliseconds else 250.milliseconds

        private fun <T> List<T>.plusSample(sample: T): List<T> = (this + sample).takeLast(SAMPLE_HISTORY_LIMIT)

        private fun LogLevel.androidLog(msg: String) = when (this) {
            LogLevel.TRACE -> Log.v(PATCHER_LOG_TAG, msg)
            LogLevel.INFO -> Log.i(PATCHER_LOG_TAG, msg)
            LogLevel.WARN -> Log.w(PATCHER_LOG_TAG, msg)
            LogLevel.ERROR -> Log.e(PATCHER_LOG_TAG, msg)
        }
    }
}

/**
 * Builds the step pipeline of a patcher run. The percentages are the share of time each step takes
 * in a typical run, relative to each other, so a split step that comes or goes keeps them adding up.
 */
fun generatePatchSteps(context: Context, splitStepActive: Boolean): List<Step> = listOfNotNull(
    Step(
        id = StepId.LOAD_PATCHES,
        name = context.getString(R.string.patcher_step_load_patches),
        category = StepCategory.PREPARING,
        state = State.RUNNING,
        progressPercentage = 0.04
    ),
    buildSplitStep(context).takeIf { splitStepActive },
    Step(
        id = StepId.READ_APK,
        name = context.getString(R.string.patcher_step_unpack),
        category = StepCategory.PREPARING,
        progressPercentage = 0.02
    ),
    Step(
        id = StepId.EXECUTE_PATCHES,
        name = context.getString(R.string.applying_patches),
        category = StepCategory.PATCHING,
        progressPercentage = 0.53
    ),
    Step(
        id = StepId.WRITE_PATCHED_APK,
        name = context.getString(R.string.patcher_step_write_patched),
        category = StepCategory.SAVING,
        progressPercentage = 0.4
    ),
    Step(
        id = StepId.SIGN_PATCHED_APK,
        name = context.getString(R.string.patcher_step_sign_apk),
        category = StepCategory.SAVING,
        progressPercentage = 0.01
    )
)

private fun buildSplitStep(context: Context) = Step(
    id = StepId.PREPARE_SPLIT_APK,
    name = context.getString(R.string.patcher_step_prepare_split_apk),
    category = StepCategory.PREPARING,
    progressPercentage = 0.1
)
