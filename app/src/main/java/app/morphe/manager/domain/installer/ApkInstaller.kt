/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.installer

import android.app.Application
import android.util.Log
import app.morphe.manager.domain.apk.PM
import app.morphe.manager.domain.installer.InstallerManager.InstallPlan
import app.morphe.manager.util.sha256OrNull
import app.morphe.manager.util.simpleMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG = "Morphe ApkInstaller"

/**
 * Installs an APK through the installer an [InstallPlan] names. Patched apps, the batch queue and
 * the manager's own update all go through here, so each installer behaves the same for all of them.
 */
class ApkInstaller(
    private val app: Application,
    private val pm: PM,
    private val sessionInstaller: SessionInstaller,
    private val rootInstaller: RootInstaller,
    private val installerManager: InstallerManager
) {
    /**
     * Installs [apk], which installs as [packageName], through [plan]. Morphe updating itself ends
     * this process once the install goes through, so only a dismissed or failed one reports back.
     *
     * @throws InstallCancelledException if the user dismissed the installer.
     */
    suspend fun install(plan: InstallPlan, apk: File, packageName: String): InstallResult {
        Log.d(TAG, "Installing $packageName through ${plan::class.simpleName}")
        val replacesSelf = packageName == app.packageName
        unmountIfMounted(packageName)

        val result = try {
            when (plan) {
                InstallPlan.Internal -> if (replacesSelf) {
                    sessionInstaller.installWithIntent(apk)
                } else {
                    installWithSession(apk)
                }

                // Only the install screen takes an install source to pass on, a session ignores it
                InstallPlan.PlayStore -> sessionInstaller.installWithIntent(apk, asPlayStore = true)

                InstallPlan.Root, InstallPlan.RootPlayStore -> {
                    if (replacesSelf) scheduleRelaunch(::runRootShell)
                    installWithRoot(apk, asPlayStore = plan == InstallPlan.RootPlayStore)
                }

                InstallPlan.Shizuku, InstallPlan.ShizukuPlayStore -> {
                    if (replacesSelf) scheduleRelaunch(sessionInstaller::runShizukuShell)
                    if (plan == InstallPlan.ShizukuPlayStore) {
                        sessionInstaller.installShizukuAsPlayStore(apk, packageName)
                    } else {
                        sessionInstaller.installShizuku(apk, packageName)
                    }
                }

                // Dhizuku has no shell that outlives Morphe, so an update of itself leaves it closed
                InstallPlan.Dhizuku -> sessionInstaller.installDhizuku(apk, packageName)

                is InstallPlan.External -> installerManager.installExternal(plan)
            }
        } catch (e: InstallCancelledException) {
            if (!isInstalled(apk, packageName)) throw e
            Log.w(TAG, "The installer reported $packageName canceled, but the installed APK matches")
            return InstallResult.Success
        }

        if (result is InstallResult.Failure && isInstalled(apk, packageName)) {
            Log.w(TAG, "The installer reported $packageName failed, but the installed APK matches")
            return InstallResult.Success
        }
        return result
    }

    /**
     * Installs [apk] through a session. Some OEM builds kill the session before the user can
     * answer it, which leaves the install screen of the system installer.
     */
    private suspend fun installWithSession(apk: File): InstallResult = try {
        sessionInstaller.installInternal(apk)
    } catch (_: SessionDeadException) {
        Log.w(TAG, "Session dead, falling back to intent-based install")
        sessionInstaller.installWithIntent(apk)
    }

    private suspend fun installWithRoot(apk: File, asPlayStore: Boolean): InstallResult = try {
        rootInstaller.installPackage(apk, asPlayStore)
        InstallResult.Success
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        InstallResult.Failure(e.simpleMessage())
    }

    /** Leaves [runShell] a command that opens the updated manager, see [selfRelaunchCommand]. */
    private suspend fun scheduleRelaunch(runShell: suspend (String) -> Unit) {
        // Without it the update still goes ahead, it only leaves the user to open Morphe again
        try {
            selfRelaunchCommand(app)?.let { runShell(it) }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w(TAG, "Could not schedule a relaunch after the update", e)
        }
    }

    private suspend fun runRootShell(command: String) {
        check(rootInstaller.execute(command).isSuccess) { "Relaunch command failed" }
    }

    /** Lifts a root mount over [packageName], which would otherwise keep showing the build being replaced. */
    private suspend fun unmountIfMounted(packageName: String) = withContext(Dispatchers.IO) {
        if (rootInstaller.hasRootAccess() && rootInstaller.isAppMounted(packageName)) {
            rootInstaller.unmount(packageName, recompile = false)
        }
    }

    /**
     * Whether [packageName] is installed from [apk] itself. Some installers report a failure or a
     * cancel for an install that went through all the same.
     */
    private suspend fun isInstalled(apk: File, packageName: String): Boolean = withContext(Dispatchers.IO) {
        val installed = pm.getApplicationInfo(packageName)?.sourceDir?.takeIf { it.isNotEmpty() }
            ?: return@withContext false
        val installedHash = File(installed).sha256OrNull() ?: return@withContext false
        installedHash == apk.sha256OrNull()
    }
}
