/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.bundles

import app.morphe.manager.data.room.apps.installed.InstalledApp
import app.morphe.manager.domain.apk.PM
import app.morphe.manager.domain.bundles.PatchBundleSource.Extensions.asRemoteOrNull
import app.morphe.manager.domain.manager.HomeAppButtonPreferences
import app.morphe.manager.domain.repository.PatchBundleRepository
import app.morphe.manager.domain.selection.bundleVersions
import app.morphe.manager.patcher.patch.BundleAppMetadata
import app.morphe.manager.patcher.patch.PatchBundleInfo
import app.morphe.manager.util.ChangelogParser
import app.morphe.manager.util.ChangelogSubject
import app.morphe.manager.util.KnownApps
import app.morphe.manager.util.isNewerVersion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * A patch update waiting for an installed app: the source carrying it, the version the app was
 * patched with and the one the source is at now. An app patched from several sources can have one
 * waiting from each.
 */
data class AppPatchUpdate(
    val bundleUid: Int,
    val patchedWithVersion: String?,
    val availableVersion: String
) {
    /** The source and the version it is at, which an ignored update is remembered by. */
    val release: String get() = "$bundleUid:$availableVersion"
}

/**
 * Patch updates split by whether the user turned down the release each one brings, keyed by the
 * package the app is installed as. An app is in neither map with nothing on that side of the split.
 */
internal data class PatchUpdates(
    val offered: Map<String, List<AppPatchUpdate>>,
    val ignored: Map<String, List<AppPatchUpdate>>
)

/**
 * [updates] split by the releases turned down for each package in [ignoredReleases], see
 * [AppPatchUpdate.release]. Each source is judged on its own, so turning one down leaves another
 * source's update on offer.
 */
internal fun splitPatchUpdates(
    updates: Map<String, List<AppPatchUpdate>>,
    ignoredReleases: Map<String, Set<String>>
): PatchUpdates {
    val offered = mutableMapOf<String, List<AppPatchUpdate>>()
    val ignored = mutableMapOf<String, List<AppPatchUpdate>>()
    updates.forEach { (packageName, appUpdates) ->
        val turnedDown = ignoredReleases[packageName].orEmpty()
        val (held, open) = appUpdates.partition { it.release in turnedDown }
        if (open.isNotEmpty()) offered[packageName] = open
        if (held.isNotEmpty()) ignored[packageName] = held
    }
    return PatchUpdates(offered, ignored)
}

/**
 * Answers whether the patches of an installed app have moved on since it was patched. The one
 * rule both the badges of the home screen and the apps a batch offers to rebuild go by, so the two
 * never disagree about what is waiting.
 *
 * A source at a newer version than the one an app was patched with carries an update for it. A
 * remote source whose changelog uses conventional-changelog scopes narrows that to the releases
 * with changes for the app, so a release that never touched it is not an update. Where the
 * changelog cannot be read, or the app has no name to match scopes against, the update stands.
 */
class AppPatchUpdateChecker(
    private val patchBundleRepository: PatchBundleRepository,
    private val homeAppButtonPrefs: HomeAppButtonPreferences,
    private val pm: PM
) {
    /**
     * The updates waiting for each of [installedApps], keyed by the package it is installed as,
     * the ones the user turned down included. An app with none is left out.
     */
    suspend fun check(installedApps: List<InstalledApp>): Map<String, List<AppPatchUpdate>> =
        withContext(Dispatchers.IO) {
            // The sources as read, so a check made while they load does not find anything waiting
            val snapshot = patchBundleRepository.awaitSnapshot()
            val sources = snapshot.sources
            if (sources.isEmpty()) return@withContext emptyMap()

            val currentVersionByUid: Map<Int, String?> = sources.associate { it.uid to it.version }

            val storedVersionsByApp = installedApps.associateWith { it.bundleVersions }

            // A changelog only refines the update of an app whose bundle is newer than the one it
            // was patched with, so no other bundle's changelog is worth downloading
            val outdatedUids = outdatedBundleUids(storedVersionsByApp.values, currentVersionByUid)
            if (outdatedUids.isEmpty()) return@withContext emptyMap()

            // Remote bundles with an outdated app whose changelog can be read, tried once each up
            // front so a failing one is not retried for every app. runCatching per bundle so a
            // network failure in one doesn't block others
            val readableByUid: Map<Int, RemotePatchBundle> = sources
                .filter { it.uid in outdatedUids }
                .mapNotNull { it.asRemoteOrNull }
                .filter { runCatching { it.fetchChangelogEntries() }.isSuccess }
                .associateBy { it.uid }

            val bundlesInfo = snapshot.info
            val soleApps = soleAppByUid(bundlesInfo)

            val updates = mutableMapOf<String, List<AppPatchUpdate>>()

            installedApps.forEach { app ->
                val storedVersions = storedVersionsByApp.getValue(app)
                val appNames = changelogNames(app.originalPackageName, snapshot.appMetadata)

                // Every bundle used for this app that has been updated
                val appUpdates = storedVersions.mapNotNull { (bundleUid, storedVersion) ->
                    val currentVersion = currentVersionByUid[bundleUid] ?: return@mapNotNull null
                    patchUpdateOrNull(
                        bundleUid = bundleUid,
                        storedVersion = storedVersion,
                        currentVersion = currentVersion,
                        solelyForApp = soleApps[bundleUid] == app.originalPackageName
                    ) {
                        // Nothing to tell by without the changelog, or a name to match its scopes against
                        val source = readableByUid[bundleUid]?.takeIf { appNames.isNotEmpty() }
                        // The same releases the update's changelog lists, so the update never
                        // promises changes the dialog does not show, nor misses ones it does
                        val entries = source?.let { runCatching { it.fetchChangelogSince(storedVersion) }.getOrNull() }
                        entries?.let {
                            ChangelogParser.hasChangesFor(
                                entries = it,
                                installedVersion = storedVersion,
                                subject = scopedSubject(app, bundleUid, appNames, bundlesInfo, snapshot.allAppMetadata),
                            )
                        }
                    }
                }

                if (appUpdates.isNotEmpty()) updates[app.currentPackageName] = appUpdates
            }

            updates
        }

    /** [check], less the updates the user turned down. */
    suspend fun offered(installedApps: List<InstalledApp>): Map<String, List<AppPatchUpdate>> =
        splitPatchUpdates(check(installedApps), homeAppButtonPrefs.ignoredPatchReleases.first()).offered

    /**
     * Stops offering [updates] for [packageName], leaving the next release of each source to be
     * offered as usual.
     *
     * @param ignored The updates turned down for it already that are still waiting. Kept on top of
     *   [updates], while a release a source has moved past drops out.
     */
    fun ignore(packageName: String, updates: List<AppPatchUpdate>, ignored: List<AppPatchUpdate>) =
        homeAppButtonPrefs.ignorePatchReleases(packageName, (ignored + updates).map { it.release })

    /** Undoes [ignore], so every update waiting for [packageName] is offered again. */
    fun stopIgnoring(packageName: String) = homeAppButtonPrefs.stopIgnoringPatchRelease(packageName)

    /**
     * What picks [app]'s changes out of the changelog of the [bundleUid] source, the same its
     * updates are judged by. Null when the whole changelog is the app's: the source lists only
     * this app, or no name of it is known to match scopes against.
     *
     * @param appNames See [changelogNames].
     */
    fun changelogSubject(
        app: InstalledApp,
        bundleUid: Int,
        appNames: Set<String>,
        bundlesInfo: Map<Int, PatchBundleInfo>
    ): ChangelogSubject? {
        if (bundlesInfo[bundleUid]?.listedApps?.singleOrNull() == app.originalPackageName) return null
        if (appNames.isEmpty()) return null
        return scopedSubject(app, bundleUid, appNames, bundlesInfo, patchBundleRepository.allAppMetadata.value)
    }

    private fun scopedSubject(
        app: InstalledApp,
        bundleUid: Int,
        appNames: Set<String>,
        bundlesInfo: Map<Int, PatchBundleInfo>,
        appMetadata: Map<String, BundleAppMetadata>
    ) = ChangelogSubject(
        appNames = appNames,
        patchNames = app.selectionPayload?.bundles
            ?.find { it.bundleUid == bundleUid }?.patches.orEmpty().toSet(),
        packageName = app.originalPackageName,
        otherAppNames = bundlesInfo[bundleUid]?.listedApps.orEmpty()
            .minus(app.originalPackageName)
            .mapNotNullTo(mutableSetOf()) { appMetadata[it]?.displayName }
    )

    /**
     * Resolves candidate changelog scope names for [packageName].
     *
     * Returns the union of:
     *  1. Bundle Compatibility declaration displayName (canonical, not localized,
     *     controlled by the same author who writes the changelog scopes).
     *     Falls back to [KnownApps.fallbackName] inside [BundleAppMetadata.buildFrom].
     *  2. System PM label (localized, may differ per user locale).
     *
     * Matching against any candidate is enough. This handles the common case where
     * the PM label is localized ("Шахи") while the changelog scope uses the
     * canonical English name ("Chess.com"), and also tolerates author drift when
     * the bundle displayName and the changelog scope diverge slightly.
     */
    fun changelogNames(packageName: String) = changelogNames(packageName, patchBundleRepository.appMetadata.value)

    private fun changelogNames(packageName: String, appMetadata: Map<String, BundleAppMetadata>): Set<String> {
        val names = mutableSetOf<String>()
        appMetadata[packageName]?.displayName?.let { names += it }
        pm.getPackageInfo(packageName)?.let { with(pm) { it.label() } }?.let { names += it }
        return names
    }
}

/**
 * The update a source at [currentVersion] carries for an app patched from it at [storedVersion],
 * or null where it carries none: the source has not moved on, or its releases since changed
 * nothing for the app.
 *
 * @param solelyForApp Whether the source lists no other app, which makes every change of it the
 *   app's. Third-party authors rarely scope their commits, which would hide such a source's updates.
 * @param hasChangesForApp Whether the releases since [storedVersion] change anything for the app,
 *   null where that cannot be told, which leaves the update standing. Asked last and only of a
 *   source that has moved on, as answering it reads the changelog.
 */
internal inline fun patchUpdateOrNull(
    bundleUid: Int,
    storedVersion: String?,
    currentVersion: String,
    solelyForApp: Boolean,
    hasChangesForApp: () -> Boolean?
): AppPatchUpdate? {
    if (!isNewerVersion(storedVersion, currentVersion)) return null
    val update = AppPatchUpdate(bundleUid, storedVersion, currentVersion)
    if (solelyForApp) return update
    return update.takeIf { hasChangesForApp() != false }
}

/** Uids of the bundles that are newer than the version at least one of [storedVersions] was patched with. */
internal fun outdatedBundleUids(
    storedVersions: Collection<Map<Int, String?>>,
    currentVersionByUid: Map<Int, String?>
): Set<Int> = storedVersions.flatMapTo(mutableSetOf()) { versions ->
    versions.filter { (uid, storedVersion) ->
        val currentVersion = currentVersionByUid[uid] ?: return@filter false
        isNewerVersion(storedVersion, currentVersion)
    }.keys
}

/** The app each single-app bundle lists, by bundle uid. */
internal fun soleAppByUid(bundles: Map<Int, PatchBundleInfo>): Map<Int, String> =
    bundles.mapNotNull { (uid, info) -> info.listedApps.singleOrNull()?.let { uid to it } }.toMap()
