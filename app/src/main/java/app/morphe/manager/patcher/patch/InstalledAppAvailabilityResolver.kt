/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.patcher.patch

import app.morphe.patcher.patch.FormFactor

/** What the enabled patch sources offer for an app installed on the device. */
enum class InstalledAppPatchStatus {
    /** At least one enabled source stands behind this exact app version. */
    SUPPORTED,
    /** Patches exist for this version, but only sources with experimental versions switched on. */
    EXPERIMENTAL,
    /** The sources know the app, only at other versions. */
    VERSION_MISMATCH,
    /** Only universal patches apply. */
    UNIVERSAL_ONLY,
    /** No enabled source names the app. */
    NONE
}

/** A summary for one installed app, safe to compute off the main thread. */
data class InstalledAppPatchAvailability(
    val status: InstalledAppPatchStatus,
    val patchCount: Int,
    val sourceCount: Int
)

/**
 * Answers "are there patches for this installed app?" from the bundles already on the device.
 *
 * Nothing leaves the device: this only reads the same [PatchBundleInfo.Global] metadata the home
 * screen and patch selection already use, and makes no network call. An app no enabled bundle
 * names reads as [InstalledAppPatchStatus.NONE].
 */
class InstalledAppAvailabilityResolver {
    fun resolve(
        bundles: Map<Int, PatchBundleInfo.Global>,
        packageName: String,
        version: String?,
        versionCode: Long? = null,
        formFactor: FormFactor? = null,
        experimentalEnabledUids: Set<String> = emptySet()
    ): InstalledAppPatchAvailability {
        val scoped = bundles.values
            .filter { it.enabled }
            .map { it.forPackage(packageName, version, versionCode, formFactor) }

        val compatible = scoped.filter { it.compatible.isNotEmpty() }
        val universal = scoped.filter { it.universal.isNotEmpty() }
        val sources = (compatible + universal).toSet()

        val status = when {
            compatible.any { it.offersVersion(experimentalEnabledUids) } -> InstalledAppPatchStatus.SUPPORTED
            compatible.isNotEmpty() -> InstalledAppPatchStatus.EXPERIMENTAL
            universal.isNotEmpty() -> InstalledAppPatchStatus.UNIVERSAL_ONLY
            scoped.any { it.incompatible.isNotEmpty() } -> InstalledAppPatchStatus.VERSION_MISMATCH
            else -> InstalledAppPatchStatus.NONE
        }

        return InstalledAppPatchAvailability(
            status = status,
            patchCount = sources.sumOf { it.compatible.size + it.universal.size },
            sourceCount = sources.size
        )
    }
}