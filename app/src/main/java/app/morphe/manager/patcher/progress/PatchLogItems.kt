/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.patcher.progress

import app.morphe.manager.patcher.logger.LogLevel
import app.morphe.manager.patcher.logger.logField
import app.morphe.manager.patcher.patch.PatchSourceRef
import app.morphe.manager.patcher.runtime.ResourceMonitor.LOG_HEAP_LIMIT_PREFIX
import app.morphe.manager.patcher.runtime.ResourceMonitor.LOG_MEMORY_FIELD_AVERAGE
import app.morphe.manager.patcher.runtime.ResourceMonitor.LOG_MEMORY_FIELD_MAX
import app.morphe.manager.patcher.runtime.ResourceMonitor.LOG_MEMORY_PREFIX_DONE
import app.morphe.manager.patcher.runtime.ResourceMonitor.LOG_USAGE_FIELD_IO_PEAK
import app.morphe.manager.patcher.runtime.ResourceMonitor.LOG_USAGE_PREFIX_DONE
import app.morphe.manager.patcher.worker.PatcherWorker.Companion.LOG_WORKER_FIELD_ANDROID
import app.morphe.manager.patcher.worker.PatcherWorker.Companion.LOG_WORKER_FIELD_API
import app.morphe.manager.patcher.worker.PatcherWorker.Companion.LOG_WORKER_FIELD_DEVICE
import app.morphe.manager.patcher.worker.PatcherWorker.Companion.LOG_WORKER_FIELD_ELAPSED
import app.morphe.manager.patcher.worker.PatcherWorker.Companion.LOG_WORKER_FIELD_MANAGER
import app.morphe.manager.patcher.worker.PatcherWorker.Companion.LOG_WORKER_FIELD_MEMORY_LIMIT
import app.morphe.manager.patcher.worker.PatcherWorker.Companion.LOG_WORKER_FIELD_MODEL
import app.morphe.manager.patcher.worker.PatcherWorker.Companion.LOG_WORKER_FIELD_NAME
import app.morphe.manager.patcher.worker.PatcherWorker.Companion.LOG_WORKER_FIELD_NATIVE_LIBS
import app.morphe.manager.patcher.worker.PatcherWorker.Companion.LOG_WORKER_FIELD_PACKAGE
import app.morphe.manager.patcher.worker.PatcherWorker.Companion.LOG_WORKER_FIELD_PATCHER
import app.morphe.manager.patcher.worker.PatcherWorker.Companion.LOG_WORKER_FIELD_PATCHES
import app.morphe.manager.patcher.worker.PatcherWorker.Companion.LOG_WORKER_FIELD_RAM_AVAIL
import app.morphe.manager.patcher.worker.PatcherWorker.Companion.LOG_WORKER_FIELD_RAM_TOTAL
import app.morphe.manager.patcher.worker.PatcherWorker.Companion.LOG_WORKER_FIELD_SIZE
import app.morphe.manager.patcher.worker.PatcherWorker.Companion.LOG_WORKER_FIELD_SPLIT
import app.morphe.manager.patcher.worker.PatcherWorker.Companion.LOG_WORKER_FIELD_STORAGE_AVAIL
import app.morphe.manager.patcher.worker.PatcherWorker.Companion.LOG_WORKER_FIELD_STORAGE_TOTAL
import app.morphe.manager.patcher.worker.PatcherWorker.Companion.LOG_WORKER_FIELD_VERSION
import app.morphe.manager.patcher.worker.PatcherWorker.Companion.LOG_WORKER_PREFIX_BUILD
import app.morphe.manager.patcher.worker.PatcherWorker.Companion.LOG_WORKER_PREFIX_DEVICE
import app.morphe.manager.patcher.worker.PatcherWorker.Companion.LOG_WORKER_PREFIX_RUNTIME
import app.morphe.manager.patcher.worker.PatcherWorker.Companion.LOG_WORKER_PREFIX_SOURCE
import app.morphe.manager.patcher.worker.PatcherWorker.Companion.LOG_WORKER_PREFIX_STARTED
import app.morphe.manager.patcher.worker.PatcherWorker.Companion.LOG_WORKER_PREFIX_SUCCEEDED
import app.morphe.manager.util.formatBytesForReport

/** An entry of the log panel: a line as it was logged, or a card gathering what several lines say. */
sealed interface LogItem {
    /**
     * Structured card shown at the start of patching.
     * Aggregates data from "Patching started at …", "Runtime: …" and "Device: …" log lines.
     */
    data class StartBanner(
        val packageName: String,
        val version: String,
        val sources: List<PatchSourceRef>,
        val managerVersion: String?,
        val patcherVersion: String?,
        val stripsNativeLibs: Boolean?,
        val apkSize: String,
        val patchCount: Int,
        val isSplit: Boolean,
        // null until the runtime line arrives
        val runtimeName: String?,
        val runtimeMemoryLimitMb: String?,
        // device environment
        val androidVersion: String?,
        val ramAvailable: String?,
        val ramTotal: String?,
        val storageAvailable: String?,
        val storageTotal: String?,
        val deviceManufacturer: String?,
        val deviceModel: String?,
    ) : LogItem

    /**
     * Structured card shown after patching succeeds.
     * Aggregates data from "Patching succeeded: …" and "Heap after patching: …" log lines.
     */
    data class SuccessSummary(
        val outputSize: String,
        val elapsedSec: String,
        // null when the run reported no heap
        val processHeapAverageMb: String?,
        val processHeapMaxMb: String?,
        // null on devices that expose no I/O counters to sample
        val ioPeakKbPerSec: Int?,
    ) : LogItem

    /** Standard single-line log entry. */
    data class Entry(val level: LogLevel, val message: String) : LogItem
}

/** Reads a byte count out of a log line, formatted the way the rest of the app shows sizes. */
private fun String.logBytes(field: String): String =
    formatBytesForReport(logField(field)?.toLongOrNull() ?: 0L)

private fun formatElapsed(ms: Long?): String {
    if (ms == null || ms < 0) return "?"
    val totalSec = ms / 1000
    val minutes = totalSec / 60
    val seconds = totalSec % 60
    return if (minutes > 0) "${minutes}m ${seconds}s" else "${seconds}s"
}

/**
 * Incremental state machine that converts raw log lines into display [LogItem]s.
 *
 * Consumes auxiliary metadata lines for [LogItem.StartBanner] and [LogItem.SuccessSummary],
 * updating banners in-place when metadata arrives before or after the banner marker.
 */
internal class LogItemAccumulator(
    private val targetList: MutableList<LogItem> = mutableListOf(),
    private val maxItems: Int = Int.MAX_VALUE
) {
    val items: List<LogItem> get() = targetList

    private var startBannerIndex = -1
    private var successSummaryIndex = -1

    // Metadata for StartBanner
    private var managerVersion: String? = null
    private var patcherVersion: String? = null
    private var stripsNativeLibs: Boolean? = null
    private val sources = mutableListOf<PatchSourceRef>()
    private var runtimeName: String? = null
    private var runtimeMemoryLimitMb: String? = null
    private var androidVersion: String? = null
    private var ramAvailable: String? = null
    private var ramTotal: String? = null
    private var storageAvailable: String? = null
    private var storageTotal: String? = null
    private var startPackage: String? = null
    private var startVersion: String? = null
    private var startApkSize: String? = null
    private var startPatchCount: Int = 0
    private var startIsSplit: Boolean = false
    private var deviceManufacturer: String? = null
    private var deviceModel: String? = null

    // Metadata for SuccessSummary
    private var successOutputSize: String? = null
    private var successElapsedSec: String? = null
    private var processHeapAverageMb: String? = null
    private var processHeapMaxMb: String? = null
    private var ioPeakKbPerSec: Int? = null

    fun append(level: LogLevel, message: String): List<LogItem> {
        when {
            message.startsWith(LOG_WORKER_PREFIX_BUILD) -> {
                managerVersion = message.logField(LOG_WORKER_FIELD_MANAGER)
                patcherVersion = message.logField(LOG_WORKER_FIELD_PATCHER)
                stripsNativeLibs = message.logField(LOG_WORKER_FIELD_NATIVE_LIBS)?.toBooleanStrictOrNull()
                updateStartBanner()
            }
            message.startsWith(LOG_WORKER_PREFIX_SOURCE) -> {
                message.logField(LOG_WORKER_FIELD_NAME)?.let { name ->
                    sources += PatchSourceRef(
                        name = name,
                        version = message.logField(LOG_WORKER_FIELD_VERSION)?.takeIf { it != "?" }
                    )
                    updateStartBanner()
                }
            }
            message.startsWith(LOG_WORKER_PREFIX_RUNTIME) -> {
                runtimeName = message.logField(LOG_WORKER_FIELD_NAME)
                runtimeMemoryLimitMb = message.logField(LOG_WORKER_FIELD_MEMORY_LIMIT)?.let { "${it}MB" }
                updateStartBanner()
            }
            message.startsWith(LOG_WORKER_PREFIX_DEVICE) -> {
                androidVersion = message.logField(LOG_WORKER_FIELD_ANDROID)?.let { v ->
                    message.logField(LOG_WORKER_FIELD_API)?.let { "$v (API $it)" } ?: v
                }
                ramAvailable = message.logField(LOG_WORKER_FIELD_RAM_AVAIL)
                ramTotal     = message.logField(LOG_WORKER_FIELD_RAM_TOTAL)
                storageAvailable = message.logField(LOG_WORKER_FIELD_STORAGE_AVAIL)
                storageTotal     = message.logField(LOG_WORKER_FIELD_STORAGE_TOTAL)
                updateStartBanner()
            }
            message.startsWith(LOG_MEMORY_PREFIX_DONE) -> {
                processHeapAverageMb = message.logField(LOG_MEMORY_FIELD_AVERAGE)
                processHeapMaxMb = message.logField(LOG_MEMORY_FIELD_MAX)
                updateSuccessSummary()
            }
            message.startsWith(LOG_USAGE_PREFIX_DONE) -> {
                ioPeakKbPerSec = message.logField(LOG_USAGE_FIELD_IO_PEAK)?.toIntOrNull()
                updateSuccessSummary()
            }
            message.startsWith(LOG_HEAP_LIMIT_PREFIX) -> {
                // Auxiliary lines consumed without emitting a LogItem
            }
            message.startsWith(LOG_WORKER_PREFIX_STARTED) -> {
                val pkg = message.logField(LOG_WORKER_FIELD_PACKAGE)
                deviceManufacturer = message.logField(LOG_WORKER_FIELD_DEVICE)
                deviceModel = message.logField(LOG_WORKER_FIELD_MODEL)
                if (pkg != null) {
                    startPackage = pkg
                    startVersion = message.logField(LOG_WORKER_FIELD_VERSION) ?: "?"
                    startApkSize = message.logBytes(LOG_WORKER_FIELD_SIZE)
                    startPatchCount = message.logField(LOG_WORKER_FIELD_PATCHES)?.toIntOrNull() ?: 0
                    startIsSplit = message.logField(LOG_WORKER_FIELD_SPLIT) == "true"
                    startBannerIndex = targetList.size
                    addItem(buildStartBanner())
                } else {
                    addItem(LogItem.Entry(level, message))
                }
            }
            message.startsWith(LOG_WORKER_PREFIX_SUCCEEDED) -> {
                successOutputSize = message.logBytes(LOG_WORKER_FIELD_SIZE)
                successElapsedSec = formatElapsed(
                    message.logField(LOG_WORKER_FIELD_ELAPSED)?.filter { it.isDigit() }?.toLongOrNull()
                )
                successSummaryIndex = targetList.size
                addItem(buildSuccessSummary())
            }
            else -> {
                addItem(LogItem.Entry(level, message))
            }
        }
        return targetList
    }

    fun appendAll(entries: List<Pair<LogLevel, String>>): List<LogItem> {
        for ((level, message) in entries) {
            append(level, message)
        }
        return targetList
    }

    fun reset() {
        targetList.clear()
        startBannerIndex = -1
        successSummaryIndex = -1
        managerVersion = null
        patcherVersion = null
        stripsNativeLibs = null
        sources.clear()
        runtimeName = null
        runtimeMemoryLimitMb = null
        androidVersion = null
        ramAvailable = null
        ramTotal = null
        storageAvailable = null
        storageTotal = null
        startPackage = null
        startVersion = null
        startApkSize = null
        startPatchCount = 0
        startIsSplit = false
        deviceManufacturer = null
        deviceModel = null
        successOutputSize = null
        successElapsedSec = null
        processHeapAverageMb = null
        processHeapMaxMb = null
        ioPeakKbPerSec = null
    }

    private fun addItem(item: LogItem) {
        if (targetList.size >= maxItems) {
            val removeIndex = if (startBannerIndex == 0) 1 else 0
            if (removeIndex < targetList.size) {
                targetList.removeAt(removeIndex)
                if (successSummaryIndex > removeIndex) {
                    successSummaryIndex--
                }
            }
        }
        targetList.add(item)
    }

    private fun updateStartBanner() {
        if (startBannerIndex in targetList.indices) {
            targetList[startBannerIndex] = buildStartBanner()
        }
    }

    private fun buildStartBanner(): LogItem.StartBanner = LogItem.StartBanner(
        packageName = startPackage.orEmpty(),
        version = startVersion ?: "?",
        sources = sources.toList(),
        managerVersion = managerVersion,
        patcherVersion = patcherVersion,
        stripsNativeLibs = stripsNativeLibs,
        apkSize = startApkSize.orEmpty(),
        patchCount = startPatchCount,
        isSplit = startIsSplit,
        runtimeName = runtimeName,
        runtimeMemoryLimitMb = runtimeMemoryLimitMb,
        androidVersion = androidVersion,
        ramAvailable = ramAvailable,
        ramTotal = ramTotal,
        storageAvailable = storageAvailable,
        storageTotal = storageTotal,
        deviceManufacturer = deviceManufacturer,
        deviceModel = deviceModel,
    )

    private fun updateSuccessSummary() {
        if (successSummaryIndex in targetList.indices) {
            targetList[successSummaryIndex] = buildSuccessSummary()
        }
    }

    private fun buildSuccessSummary(): LogItem.SuccessSummary = LogItem.SuccessSummary(
        outputSize = successOutputSize.orEmpty(),
        elapsedSec = successElapsedSec ?: "?",
        processHeapAverageMb = processHeapAverageMb,
        processHeapMaxMb = processHeapMaxMb,
        ioPeakKbPerSec = ioPeakKbPerSec,
    )
}
