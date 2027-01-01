/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.bundles

import android.os.Build
import app.morphe.manager.domain.apk.InstalledApkInfo
import app.morphe.manager.domain.apk.SavedApkInfo
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.domain.repository.PatchBundleRepository
import app.morphe.manager.domain.repository.SourceMuteRepository
import app.morphe.manager.patcher.patch.PatchBundleInfo
import app.morphe.manager.patcher.patch.splitsBuildsOf
import app.morphe.manager.util.AppCoroutineScope
import app.morphe.patcher.apk.Abi
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.FormFactor
import app.morphe.patcher.patch.SupportedAbi
import app.morphe.patcher.patch.compareVersions
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * An [AppTarget] annotated with the bundle it originates from.
 * Used to group versions by bundle where the one to patch is picked.
 */
data class BundledAppTarget(
    val target: AppTarget,
    val bundleUid: Int,
    val bundleName: String,
    /**
     * Device form factor of the build this version is for. Null when the bundle does not say,
     * which covers every build, as does a version the bundle names for several builds.
     */
    val formFactor: FormFactor? = null,
    /** Whether the source tells builds of the app apart, see [splitsBuildsOf]. */
    val splitsBuilds: Boolean = false,
    /** Whether the source this version comes from is set to use experimental app versions. */
    val experimentalEnabled: Boolean = false,
    /** How many patches the source has for this app, universal ones aside. */
    val patchCount: Int = 0
) {
    /** Allowed build codes for this version, sourced from the patch bundle. Null means no constraint. */
    val buildCodes: Set<Int>? get() = target.versionCodes?.values?.toSet()?.ifEmpty { null }

    /** Build code of this version for each ABI, as the patch bundle declares it. Null when it declares none. */
    val abiBuildCodes: Map<SupportedAbi, Int>? get() = target.versionCodes?.ifEmpty { null }

    /**
     * The build of this version for the most preferred of [abis] the bundle declares one for, or
     * null when it declares none. A device whose first ABI has no declared build still gets the
     * one it would fall back to.
     */
    fun abiBuild(abis: Array<String>): AbiBuild? {
        val codes = abiBuildCodes ?: return null
        return abis.firstNotNullOfOrNull { abi ->
            Abi.supportedAbiOf(abi)?.let(codes::get)?.let { AbiBuild(abi, it) }
        }
    }
}

/** A build code of an app version and the ABI it is declared for, as Android names that ABI. */
data class AbiBuild(val abi: String, val versionCode: Int)

/**
 * Whether an APK of [version] is something these targets can be patched at, down to the build
 * code wherever a target names one.
 *
 * An empty list, or a target carrying no version, is what a universal patch produces: nothing
 * is being asked of the APK, so anything passes.
 */
fun List<BundledAppTarget>.patchableAt(version: String, versionCode: Long?): Boolean =
    isEmpty() || any { it.target.supports(version, versionCode) }

/**
 * The installed APK as a source these targets accept, or null when they do not: the version it
 * carries has to be one the patches name. Asked here rather than at each call site so the
 * installed app cannot be offered by one flow and withheld by another.
 */
fun InstalledApkInfo?.patchableBy(targets: List<BundledAppTarget>): InstalledApkInfo? =
    this?.takeIf { targets.patchableAt(it.version, it.versionCode) }

/**
 * Whether the saved copy is the version [picked] names, in a build it takes. A target carrying no
 * version is matched by nothing, since the user may be after a newer APK than the one kept.
 */
fun SavedApkInfo.isCopyOf(picked: BundledAppTarget?): Boolean {
    val target = picked?.target ?: return false
    return target.version == version && target.supports(version, versionCode)
}

/**
 * Whether [version] is newer than every version these targets name, which is how far behind the
 * app the patches have fallen. A target carrying no version takes any, so nothing is past it.
 */
fun List<BundledAppTarget>.isPastEveryTarget(version: String): Boolean =
    isNotEmpty() && all { entry ->
        entry.target.version?.let { compareVersions(version, it) > 0 } == true
    }

/**
 * The versions worth putting in front of the user, out of everything the sources cover.
 *
 * Experimental versions survive only for the sources switched into experimental mode: leaving
 * that off says they are not wanted at all, not merely that another one is suggested. A source
 * carrying nothing but experimental versions still shows them, because filtering it down to
 * nothing would leave the user with no version to pick.
 */
fun List<BundledAppTarget>.offered(): List<BundledAppTarget> =
    filter { !it.target.isExperimental || it.experimentalEnabled }.ifEmpty { this }

/** Whether this device meets the minimum SDK the version declares. */
fun BundledAppTarget.installableOnDevice(): Boolean =
    target.minSdk.let { it == null || Build.VERSION.SDK_INT >= it }

/**
 * Versions the device can install, out of targets that arrive newest first. Dropping them all
 * would leave the UI with nothing to show, so in that case they are kept.
 */
fun List<BundledAppTarget>.installable(): List<BundledAppTarget> =
    filter { it.installableOnDevice() }.ifEmpty { this }

/**
 * The version to suggest out of these targets: the newest one the device can install, once the
 * versions the user does not want to see are out of the way.
 */
fun List<BundledAppTarget>.recommended(): AppTarget? = recommendedEntry()?.target

/**
 * The versions an install of [build] patched from [patchedFrom] is measured against: what those
 * sources support for that build, since a rebuild goes back to them. Once none of them names a
 * version anymore, every source counts, as a rebuild would then be patched from the others.
 */
fun List<BundledAppTarget>.targetsFor(build: FormFactor?, patchedFrom: Set<Int>): List<BundledAppTarget> {
    val targets = forBuild(build)
    return targets.filter { it.bundleUid in patchedFrom }.ifEmpty { targets }
}

/** The version [targetsFor] suggests, which an install falls behind once the sources move on. */
fun List<BundledAppTarget>.supportedFor(build: FormFactor?, patchedFrom: Set<Int>): AppTarget? =
    targetsFor(build, patchedFrom).recommended()

/**
 * The targets an APK built for [formFactor] is measured against, kept the way patches are narrowed
 * to a build. Null, for an APK that was not read or could not be, keeps them all.
 */
fun List<BundledAppTarget>.forBuild(formFactor: FormFactor?): List<BundledAppTarget> =
    if (formFactor == null) this else filter { !it.splitsBuilds || formFactor.isCoveredBy(it.formFactor) }

/** [recommended] together with the source suggesting it, for a pick that has to name one. */
fun List<BundledAppTarget>.recommendedEntry(): BundledAppTarget? =
    offered().installable().firstOrNull()

/**
 * Where an install stands against the newest version the sources support: either behind it, with
 * a rebuild available, or past everything they cover, which is where an app that updated itself
 * outside the manager ends up. An install at that version has no status, so the absence of one
 * is what "nothing to report" looks like at every call site.
 */
data class AppVersionStatus(
    val installedVersion: String,
    val supportedVersion: String,
    val isBehind: Boolean
)

/**
 * Where [installedVersion] stands against [supported], or null when the two are the same version,
 * when either side is unknown, or when the patches name no version at all, which is what applying
 * universal patches leaves behind.
 *
 * [ignoredVersion] is the version the user turned down. It answers the offer to move up to that
 * one and nothing else, so an install that has run past the sources is still described.
 */
fun versionStatus(
    installedVersion: String?,
    supported: AppTarget?,
    ignoredVersion: String? = null
): AppVersionStatus? {
    val installed = installedVersion?.takeIf { it.isNotBlank() } ?: return null
    val newest = supported?.version?.takeIf { it.isNotBlank() } ?: return null

    val comparison = compareVersions(installed, newest)
    if (comparison == 0) return null
    if (comparison < 0 && newest == ignoredVersion) return null

    return AppVersionStatus(
        installedVersion = installed,
        supportedVersion = newest,
        isBehind = comparison < 0
    )
}

/**
 * Which app versions the enabled patch sources can work with, and which one to suggest.
 *
 * Both the single-app flow and the batch queue send users to download a specific version, so
 * the answer to "which version" is derived once here rather than in each of them.
 */
class AppVersionCatalog(
    patchBundleRepository: PatchBundleRepository,
    sourceMuteRepository: SourceMuteRepository,
    prefs: PreferencesManager,
    scope: AppCoroutineScope
) {
    /**
     * [compatibleVersions] as it stands, null until the sources are read, see
     * [PatchBundleRepository.snapshot]. For a reader that needs it at hand, which can tell from
     * the same value whether there is anything to read yet.
     *
     * Walks every version of every patch, so it is built once in the background and shared by
     * all readers instead of being rebuilt by each of them, on whatever thread collects it.
     */
    val loadedVersions: StateFlow<Map<String, List<BundledAppTarget>>?> = combine(
        patchBundleRepository.snapshot,
        prefs.bundleExperimentalVersionsEnabled.flow,
        sourceMuteRepository.mutedSources
    ) { snapshot, experimentalEnabledUids, mutedSources ->
        snapshot ?: return@combine null
        extract(
            bundleInfo = snapshot.enabledInfo,
            bundleNames = snapshot.enabledSources.associate { it.uid to it.displayTitle },
            // The order the user arranged the sources in, which the source list keeps
            sourceOrder = snapshot.enabledSources.withIndex().associate { [index, source] -> source.uid to index },
            experimentalEnabledUids = experimentalEnabledUids
        ).mapValues { [packageName, targets] ->
            // Or the picker suggests a download none of the sources left standing can patch
            val muted = mutedSources[packageName].orEmpty()
            targets.filterNot { it.bundleUid in muted }
        }
            // Unlike the source list this drops the last one: extract promises that a listed
            // package has a version to offer, and one with none left is a state readers handle
            .filterValues { it.isNotEmpty() }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    /**
     * Every version each package can be patched at, grouped by source, newest first. This is the
     * full set, which is what an APK already on the device has to be judged against; [offered]
     * narrows it to what a picker should put in front of the user.
     *
     * Empty while the sources are being read. A reader that acts on it once rather than
     * following it asks [loadedCompatibleVersions] instead.
     */
    val compatibleVersions: Flow<Map<String, List<BundledAppTarget>>> = loadedVersions.map { it.orEmpty() }

    /** [compatibleVersions] once the sources have been read. */
    suspend fun loadedCompatibleVersions() = loadedVersions.filterNotNull().first()

    private fun extract(
        bundleInfo: Map<Int, PatchBundleInfo>,
        bundleNames: Map<Int, String>,
        sourceOrder: Map<Int, Int>,
        experimentalEnabledUids: Set<String> = emptySet(),
    ): Map<String, List<BundledAppTarget>> {
        // packageName → bundleUid → version → AppTarget
        val targetsByPackage = mutableMapOf<String, MutableMap<Int, MutableMap<String, AppTarget>>>()
        // packageName → bundleUid → version → the build it is for, null once several name it
        val versionBuilds = mutableMapOf<String, MutableMap<Int, MutableMap<String, FormFactor?>>>()
        // bundleUid → packageName → patches
        val patchCounts = mutableMapOf<Int, Map<String, Int>>()

        bundleInfo.forEach { [bundleUid, info] ->
            if (bundleUid !in sourceOrder) return@forEach
            patchCounts[bundleUid] = info.patchCountsByApp()

            info.patches.forEach { patch ->
                patch.compatiblePackages?.forEach { pkg ->
                    val packageName = pkg.packageName ?: return@forEach
                    val bundleMap = targetsByPackage
                        .getOrPut(packageName) { mutableMapOf() }
                        .getOrPut(bundleUid) { mutableMapOf() }
                    val builds = versionBuilds
                        .getOrPut(packageName) { mutableMapOf() }
                        .getOrPut(bundleUid) { mutableMapOf() }

                    pkg.versions?.forEach { version ->
                        // A version named for several builds covers them all
                        builds[version] = pkg.formFactor?.takeIf { version !in builds || builds[version] == it }
                        val isExperimental = pkg.experimentalVersions?.contains(version) == true
                        // If a version appears in multiple patches of the same bundle, prefer stable
                        if (version !in bundleMap || !isExperimental) {
                            bundleMap[version] = AppTarget(
                                version = version,
                                versionCodes = pkg.abiVersionCodes?.get(version),
                                isExperimental = isExperimental,
                                description = pkg.versionDescriptions?.get(version),
                                minSdk = pkg.versionMinSdks?.get(version),
                            )
                        }
                    }
                }
            }
        }

        // Flatten: bundles in the user's source order, versions newest→oldest within each bundle
        return targetsByPackage
            .mapValues { [packageName, byBundle] ->
                byBundle.entries
                    .sortedBy { sourceOrder[it.key] }
                    .flatMap { [uid, versionMap] ->
                        val builds = versionBuilds[packageName]?.get(uid).orEmpty()
                        val splitsBuilds = bundleInfo[uid]?.patches?.splitsBuildsOf(packageName) == true
                        val patchCount = patchCounts[uid]?.get(packageName) ?: 0
                        versionMap.values
                            .sortedDescending()
                            .map { target ->
                                BundledAppTarget(
                                    target = target,
                                    bundleUid = uid,
                                    bundleName = bundleNames[uid] ?: "Bundle $uid",
                                    formFactor = target.version?.let(builds::get),
                                    splitsBuilds = splitsBuilds,
                                    experimentalEnabled = uid.toString() in experimentalEnabledUids,
                                    patchCount = patchCount
                                )
                            }
                    }
            }
            // A package whose patches declare no versions has nothing to offer, and every
            // consumer below assumes a non-empty list
            .filterValues { it.isNotEmpty() }
    }
}
