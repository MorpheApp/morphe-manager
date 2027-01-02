/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.installer

import android.app.Application
import androidx.annotation.PluralsRes
import app.morphe.manager.R
import app.morphe.manager.data.room.apps.installed.InstallType
import app.morphe.manager.data.room.apps.installed.InstalledApp
import app.morphe.manager.domain.apk.AppRemoval
import app.morphe.manager.domain.apk.InstalledPatchState
import app.morphe.manager.domain.apk.LocalApkSources
import app.morphe.manager.domain.apk.appRemoval
import app.morphe.manager.domain.repository.InstalledAppRepository
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.util.BATCH_UNINSTALL_TIMEOUT
import app.morphe.manager.util.batchActionSummary
import app.morphe.manager.util.simpleMessage
import kotlinx.coroutines.withTimeoutOrNull

/** Removes apps from the device one after another, reporting the whole batch in one summary. */
class BatchUninstaller(
    private val app: Application,
    private val installerManager: InstallerManager,
    private val installedAppRepository: InstalledAppRepository,
    private val localApkSources: LocalApkSources,
    private val messages: UserMessages
) {
    /**
     * One app to remove.
     *
     * @param tracked The record of the patched app, if it is one. Its package is only removed once
     *   the device still holds the build the record describes, so an app the user replaced since
     *   is left alone. A mount is the exception: it only lifts a bind mount and its module.
     * @param verify Whether a package needs that proof at all, which an unpatched app has no way to give.
     */
    class Target(
        val packageName: String,
        val installType: InstallType?,
        val tracked: InstalledApp? = null,
        val verify: Boolean = true
    )

    /** Removes [targets] in turn, calling [onRemoved] for each one that is gone. */
    suspend fun uninstall(
        targets: List<Target>,
        onRemoved: (Target) -> Unit = {}
    ) = removeEach(targets, R.plurals.batch_uninstall_summary, onRemoved) { target ->
        val mount = target.installType == InstallType.MOUNT
        if (target.verify && !mount &&
            (target.tracked == null ||
                    localApkSources.trackedPatchState(target.tracked) != InstalledPatchState.Patched)
        ) {
            return@removeEach false
        }
        uninstallPackage(target.packageName, target.installType)
        // A mount leaves the stock app behind, which the record no longer describes
        if (mount && target.tracked != null) installedAppRepository.delete(target.tracked)
        true
    }

    /**
     * Deletes [records] in turn with everything Morphe keeps for them, uninstalling the patched
     * builds still on the device first. An app that did not leave the device keeps all of it.
     */
    suspend fun delete(
        records: List<InstalledApp>,
        onDeleted: (InstalledApp) -> Unit = {}
    ) = removeEach(records, R.plurals.batch_delete_summary, onDeleted) { record ->
        when (appRemoval(record.installType, localApkSources.trackedPatchState(record))) {
            AppRemoval.Uninstall -> uninstallPackage(record.currentPackageName, record.installType)
            AppRemoval.Forget -> Unit
            AppRemoval.Keep -> return@removeEach false
        }
        localApkSources.forget(record)
        true
    }

    private suspend fun uninstallPackage(packageName: String, installType: InstallType?) {
        withTimeoutOrNull(BATCH_UNINSTALL_TIMEOUT) {
            installerManager.uninstallPackage(packageName, installType)
        } ?: error(app.getString(R.string.uninstall_timeout))
    }

    /**
     * Runs [remove] on each of [items], which answers false for an app it could not verify, and
     * reports the batch as [summary].
     */
    private suspend fun <T> removeEach(
        items: List<T>,
        @PluralsRes summary: Int,
        onRemoved: (T) -> Unit,
        remove: suspend (T) -> Boolean
    ) {
        var completed = 0
        var skipped = 0
        var unverified = 0
        for (item in items) {
            runCatching { remove(item) }.onSuccess { removed ->
                if (removed) {
                    completed++
                    onRemoved(item)
                } else {
                    unverified++
                    skipped++
                }
            }.onFailure { error ->
                skipped++
                if (error !is UninstallCancelledException) {
                    messages.show(R.string.uninstall_app_fail, error.simpleMessage())
                }
            }
        }

        if (unverified > 0) messages.show(R.string.uninstall_app_unverified)
        app.batchActionSummary(summary, completed, skipped)?.let { messages.show(it) }
    }
}
