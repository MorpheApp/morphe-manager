/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import app.morphe.manager.domain.apk.InstalledApkInfo
import app.morphe.manager.domain.apk.SavedApkInfo
import app.morphe.manager.domain.bundles.BundledAppTarget
import app.morphe.manager.patcher.patch.PatchBundleInfo
import app.morphe.patcher.patch.AppTarget

/** The APK a run needs: of which app and version, and what the device has of it already. */
interface ApkRequest {
    /** The app being patched, null for one no source names. */
    val packageName: String?
    val appName: String

    val recommendedVersion: AppTarget?
    val compatibleVersions: List<BundledAppTarget>

    /** The version an APK is looked for at, kept with its source, as sources share versions. */
    val selectedVersion: BundledAppTarget?

    /** The original kept from an earlier run. */
    val savedApk: SavedApkInfo?

    /** The installed app, where it can be patched from. */
    val installedApk: InstalledApkInfo?

    /** The unpatched version on the device, even where [installedApk] is no source to patch from. */
    val installedVersion: String?

    /** Whether the build is to be mounted over the app, which the device does not have. */
    val lacksMountTarget: Boolean

    /** Sources the app is kept from, whose versions are missing here. */
    val hiddenSources: Int

    /** Where the APK is downloaded from, the unfollowed search link until the redirect lands. */
    val downloadUrl: String?

    /** The version an APK is looked for at. */
    val requestedVersion: String? get() = (selectedVersion?.target ?: recommendedVersion)?.version
}

/**
 * Which of [choices] to patch [packageName] from, each with the patches it would apply.
 *
 * @param versions The versions the sources cover, which tell each source's recommended one.
 * @param picked The source picked before.
 */
class SourceQuestion(
    val packageName: String,
    val appName: String,
    val choices: List<Pair<PatchBundleInfo.Scoped, Set<String>>>,
    val versions: List<BundledAppTarget>,
    val picked: Int? = null
)
