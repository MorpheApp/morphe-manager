/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.patcher.progress

import android.os.Build
import app.morphe.manager.BuildConfig
import app.morphe.manager.patcher.patch.PatchSourceRef
import app.morphe.manager.patcher.runtime.PatcherVm
import app.morphe.manager.util.DeviceStats
import app.morphe.manager.util.formatBytesForReport
import app.morphe.patcher.currentPatcherVersion
import app.morphe.patcher.patch.ApkArchitecture
import java.io.File
import kotlin.time.Duration

/**
 * The lines a run logs about itself, which [LogItemAccumulator] reads back to show them as cards.
 * They are also what a bug report carries, so each says what it is about in words.
 */
object PatchRunLog {
    /**
     * What this build of Morphe brings to the run. Every bug report needs the versions, and native
     * lib stripping silently changes what ends up in the output APK.
     */
    fun build(stripsNativeLibs: Boolean) = "$PREFIX_BUILD " +
            "$FIELD_MANAGER=${BuildConfig.VERSION_NAME} " +
            "$FIELD_PATCHER=${currentPatcherVersion.orEmpty()} " +
            "$FIELD_NATIVE_LIBS=$stripsNativeLibs"

    fun device(stats: DeviceStats?) = "$PREFIX_DEVICE " +
            "$FIELD_ANDROID=${Build.VERSION.RELEASE} " +
            "$FIELD_API=${Build.VERSION.SDK_INT} " +
            "$FIELD_RAM_AVAIL=\"${formatBytesForReport(stats?.ramAvailable ?: 0L)}\" " +
            "$FIELD_RAM_TOTAL=\"${formatBytesForReport(stats?.ramTotal ?: 0L)}\" " +
            "$FIELD_STORAGE_AVAIL=\"${formatBytesForReport(stats?.storageAvailable ?: 0L)}\" " +
            "$FIELD_STORAGE_TOTAL=\"${formatBytesForReport(stats?.storageTotal ?: 0L)}\""

    fun started(
        packageName: String,
        version: String?,
        input: File,
        isSplit: Boolean,
        architecture: ApkArchitecture,
        patchCount: Int
    ) = "$PREFIX_STARTED ${System.currentTimeMillis()} " +
            "$FIELD_PACKAGE=$packageName " +
            "$FIELD_VERSION=$version " +
            "$FIELD_INPUT=${input.absolutePath} " +
            "$FIELD_SIZE=${input.length()} " +
            "$FIELD_SPLIT=$isSplit " +
            "$FIELD_ARCH=$architecture " +
            "$FIELD_PATCHES=$patchCount " +
            "$FIELD_DEVICE=${Build.MANUFACTURER} " +
            "$FIELD_MODEL=${Build.MODEL}"

    /**
     * One line per source rather than a joined list, so a name and its version stay together no
     * matter how many sources contributed to this run.
     */
    fun source(source: PatchSourceRef) =
        "$PREFIX_SOURCE $FIELD_NAME=\"${source.name}\" $FIELD_VERSION=\"${source.version ?: "?"}\""

    fun runtime(vm: PatcherVm, heapLimitMb: Int): String {
        val name = when (vm) {
            PatcherVm.JVM -> RUNTIME_JVM
            PatcherVm.ART -> RUNTIME_ART
        }
        return "$PREFIX_RUNTIME $FIELD_NAME=$name $FIELD_MEMORY_LIMIT=$heapLimitMb"
    }

    fun succeeded(output: File, elapsed: Duration) = "$PREFIX_SUCCEEDED " +
            "$FIELD_OUTPUT=${output.path} " +
            "$FIELD_SIZE=${output.length()} " +
            "$FIELD_ELAPSED=${elapsed.inWholeMilliseconds}ms"

    const val RUNTIME_JVM = "jvm"
    const val RUNTIME_ART = "art"

    const val PREFIX_STARTED = "Patching started at"
    const val PREFIX_SUCCEEDED = "Patching succeeded:"
    const val PREFIX_DEVICE = "Device:"
    const val PREFIX_RUNTIME = "Runtime:"
    const val PREFIX_SOURCE = "Source:"
    const val PREFIX_BUILD = "Build:"

    const val FIELD_PACKAGE = "pkg"
    const val FIELD_INPUT = "input"
    const val FIELD_SPLIT = "split"
    const val FIELD_ARCH = "arch"
    const val FIELD_PATCHES = "patches"
    const val FIELD_DEVICE = "device"
    const val FIELD_MODEL = "model"
    const val FIELD_OUTPUT = "output"
    const val FIELD_NAME = "name"
    const val FIELD_VERSION = "version"
    const val FIELD_MANAGER = "manager"
    const val FIELD_PATCHER = "patcher"
    const val FIELD_NATIVE_LIBS = "nativeLibs"
    const val FIELD_SIZE = "size"
    const val FIELD_MEMORY_LIMIT = "memoryLimit"
    const val FIELD_ELAPSED = "elapsed"
    const val FIELD_ANDROID = "android"
    const val FIELD_API = "api"
    const val FIELD_RAM_AVAIL = "ramAvail"
    const val FIELD_RAM_TOTAL = "ramTotal"
    const val FIELD_STORAGE_AVAIL = "storageAvail"
    const val FIELD_STORAGE_TOTAL = "storageTotal"
}
