/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.patcher.patch

import android.os.Build
import app.morphe.manager.domain.apk.PM
import app.morphe.manager.domain.apk.SelectedApp
import app.morphe.manager.patcher.util.NativeLibs
import app.morphe.patcher.apk.Abi
import app.morphe.patcher.patch.ApkArchitecture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * The architecture patches are asked about, read out of the APK a run starts from.
 *
 * Exactly one ABI survives a run: a split archive is merged with the device's own ABI split, and
 * the native libraries of every other one are stripped from the output, so the patched app always
 * ends up built for the ABI the device prefers among those the input carries. An APK without any
 * native code is not built for an architecture at all and stays [ApkArchitecture.UNIVERSAL].
 */
object ApkArchitectureResolver {
    /** Architecture of the APK [selectedApp] will be patched from. */
    suspend fun resolve(selectedApp: SelectedApp, pm: PM): ApkArchitecture =
        withContext(Dispatchers.IO) {
            when (selectedApp) {
                is SelectedApp.Local -> resolve(selectedApp.file)
                is SelectedApp.Installed -> resolve(installedApks(selectedApp.packageName, pm))
            }
        }

    /** Architecture of a single APK or split archive. */
    suspend fun resolve(file: File): ApkArchitecture = resolve(listOf(file))

    /**
     * Architecture of an app spread over several files, such as the base APK and the config
     * splits of an installed app, whose native libraries live in a split of their own.
     */
    suspend fun resolve(files: List<File>): ApkArchitecture = withContext(Dispatchers.IO) {
        of(files.filter { it.exists() }.flatMap(NativeLibs::abisOf))
    }

    /** Architecture an APK carrying [abis] under lib/ is patched for on this device. */
    fun of(abis: Collection<String>): ApkArchitecture =
        of(abis, deviceAbis)

    internal fun of(abis: Collection<String>, deviceAbis: List<String>): ApkArchitecture {
        val present = abis.mapNotNullTo(mutableSetOf()) { abi ->
            abi.lowercase(Locale.ROOT).takeIf { Abi.architectureOf(it) != null }
        }
        if (present.isEmpty()) return ApkArchitecture.UNIVERSAL

        // Asked of NativeLibs rather than decided here, so the answer stays the ABI the run
        // actually keeps. An APK carrying nothing this device runs is still answered by what it
        // does carry, so patches see the file for what it is instead of where it was opened
        val abi = NativeLibs.preferredAbi(present, deviceAbis.map { it.lowercase(Locale.ROOT) })
            ?: Abi.NAMES.first { it in present }

        return Abi.architectureOf(abi) ?: ApkArchitecture.UNIVERSAL
    }

    /**
     * The ABIs [file] ships native code for when this device runs none of them, which leaves the
     * patched app nothing to install with here. Empty for an APK the device runs or one without
     * native code.
     */
    suspend fun abisForeignToDevice(file: File): List<String> = withContext(Dispatchers.IO) {
        abisForeignTo(NativeLibs.abisOf(file), deviceAbis)
    }

    internal fun abisForeignTo(abis: Collection<String>, deviceAbis: List<String>): List<String> {
        val present = abis.mapTo(mutableSetOf()) { it.lowercase(Locale.ROOT) }
        val device = deviceAbis.map { it.lowercase(Locale.ROOT) }
        // A device that names no ABI cannot be told apart from one running anything
        if (device.isEmpty()) return emptyList()
        return if (NativeLibs.preferredAbi(present, device) == null) present.sorted() else emptyList()
    }

    private val deviceAbis get() = Build.SUPPORTED_ABIS?.toList().orEmpty()

    private fun installedApks(packageName: String, pm: PM): List<File> {
        val info = pm.getPackageInfo(packageName)?.applicationInfo ?: return emptyList()
        return (listOf(info.sourceDir) + info.splitSourceDirs?.toList().orEmpty()).map(::File)
    }
}

/**
 * The ABI name Android gives [this] architecture, null for [ApkArchitecture.UNIVERSAL], which is no
 * build anyone can go and get.
 */
val ApkArchitecture.abiName: String?
    get() = Abi.NAMES.firstOrNull { Abi.architectureOf(it) == this }
