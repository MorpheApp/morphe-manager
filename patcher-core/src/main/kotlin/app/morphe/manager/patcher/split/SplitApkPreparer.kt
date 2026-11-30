/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 *
 * Original hard forked code:
 * https://github.com/Jman-Github/Universal-ReVanced-Manager/blob/597b3173a004f5a9aae54326046dd7fd4c5b7777/app/src/main/java/app/revanced/manager/patcher/split/SplitApkPreparer.kt
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.manager.patcher.split

import app.morphe.manager.patcher.DeviceConfig
import app.morphe.manager.patcher.logger.Logger
import app.morphe.manager.patcher.logger.toPatcherLogger
import app.morphe.patcher.apk.ApkMerger
import app.morphe.patcher.apk.SplitArchive
import app.morphe.patcher.apk.TargetDevice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.Serializable
import java.io.File
import java.io.FileInputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@Serializable
sealed class SplitPreparationEvent {
    @Serializable
    data object Extracting : SplitPreparationEvent()

    @Serializable
    data class Merging(val apkName: String) : SplitPreparationEvent()

    @Serializable
    data object Writing : SplitPreparationEvent()

    @Serializable
    data object Finalizing : SplitPreparationEvent()
}

/**
 * Prepares split APK bundles (APKS/APKM/XAPK and plain ZIPs with embedded APKs) for patching
 * by extracting and merging all constituent modules into a single monolithic APK.
 */
object SplitApkPreparer {
    /**
     * Copies an installed app into [directory] as one file named after [packageName]: an APKS
     * archive of [baseApk] and its [splitApks] for a split install, the APK itself otherwise.
     * Throws when its files are gone from the device.
     */
    fun copyInstalledApp(packageName: String, baseApk: String, splitApks: List<String>, directory: File): File =
        if (splitApks.isNotEmpty()) {
            directory.resolve("${packageName}_installed.apks").also { writeApksArchive(baseApk, splitApks, it) }
        } else {
            directory.resolve("${packageName}_installed.apk").also { File(baseApk).copyTo(it, overwrite = true) }
        }

    /**
     * Packs [baseApk] and its [splitApks] into an APKS archive at [output], each under its own
     * file name so [prepareIfNeeded] can tell the base from the splits. APKs are compressed
     * already, so they are stored rather than deflated, which needs each CRC up front.
     */
    fun writeApksArchive(baseApk: String, splitApks: List<String>, output: File) {
        output.parentFile?.mkdirs()
        ZipOutputStream(output.outputStream().buffered()).use { zip ->
            (listOf(baseApk) + splitApks).map(::File).forEach { file ->
                val crc = CRC32()
                val buffer = ByteArray(65536)
                FileInputStream(file).use { input ->
                    var read: Int
                    while (input.read(buffer).also { read = it } >= 0) crc.update(buffer, 0, read)
                }
                zip.putNextEntry(
                    ZipEntry(file.name).apply {
                        method = ZipEntry.STORED
                        size = file.length()
                        compressedSize = file.length()
                        this.crc = crc.value
                    }
                )
                FileInputStream(file).use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    /**
     * If [source] is a split APK bundle, extracts all modules into [workspace], merges them into
     * a single APK and returns a [PreparationResult] pointing to the merged file.
     * If [source] is already a plain APK, returns a [PreparationResult] wrapping it unchanged.
     *
     * The caller is responsible for invoking [PreparationResult.cleanup] when the result is no
     * longer needed to remove temporary files.
     */
    suspend fun prepareIfNeeded(
        source: File,
        workspace: File,
        device: DeviceConfig,
        logger: Logger,
        skipUnneededSplits: Boolean = false,
        onEvent: ((SplitPreparationEvent) -> Unit)? = null
    ): PreparationResult {
        if (!SplitArchive.isSplitArchive(source)) {
            return PreparationResult(source, merged = false)
        }

        val workingDir = File(workspace, "split-${System.currentTimeMillis()}")
        return try {
            logger.info("Preparing split APK bundle from ${source.name} (size=${source.length()} bytes)")
            val merged = runInterruptible(Dispatchers.Default) {
                ApkMerger(logger.toPatcherLogger()).mergeBundle(
                    bundleFile = source,
                    workDir = workingDir,
                    device = device.takeIf { skipUnneededSplits }?.toTargetDevice(),
                    onStep = { step -> onEvent?.invoke(step.toEvent()) }
                )
            }
            if (merged.obbFiles.isNotEmpty()) {
                logger.info(
                    "Extracted ${merged.obbFiles.size} OBB files: " +
                            merged.obbFiles.entries.joinToString { (path, file) -> "$path=${file.length()} bytes" }
                )
            }

            onEvent?.invoke(SplitPreparationEvent.Finalizing)

            logger.info("Split APK merged to ${merged.apk.absolutePath} (mergedSize=${merged.apk.length()} bytes)")
            PreparationResult(
                file = merged.apk,
                merged = true,
                obbFiles = merged.obbFiles
            ) {
                workingDir.deleteRecursively()
            }
        } catch (error: Throwable) {
            workingDir.deleteRecursively()
            throw error
        }
    }

    private fun DeviceConfig.toTargetDevice() = TargetDevice(supportedAbis, localeTags, densityDpi)

    private fun ApkMerger.Step.toEvent() = when (this) {
        ApkMerger.Step.Extracting -> SplitPreparationEvent.Extracting
        is ApkMerger.Step.Merging -> SplitPreparationEvent.Merging(moduleName)
        ApkMerger.Step.Writing -> SplitPreparationEvent.Writing
    }

    /**
     * Result of [prepareIfNeeded].
     *
     * @param obbFiles The OBB files of the bundle, keyed by their path inside it. They are removed
     *                 by [cleanup], so they must not be used after it.
     */
    data class PreparationResult(
        val file: File,
        val merged: Boolean,
        val obbFiles: Map<String, File> = emptyMap(),
        val cleanup: () -> Unit = {}
    )
}
