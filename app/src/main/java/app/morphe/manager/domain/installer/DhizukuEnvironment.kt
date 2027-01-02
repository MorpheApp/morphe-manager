/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.installer

import android.app.Application
import android.content.Intent
import android.util.Log
import app.morphe.manager.R
import com.rosan.dhizuku.api.Dhizuku
import com.rosan.dhizuku.api.DhizukuRequestPermissionListener
import com.rosan.dhizuku.shared.DhizukuVariables
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

private const val TAG = "Morphe DhizukuEnvironment"

/**
 * What stands between Dhizuku and an install through it.
 *
 * @param active Whether it is the device owner and answers.
 * @param packageName The app serving Dhizuku, null when there is none.
 */
data class DhizukuStatus(
    val installed: Boolean,
    val active: Boolean,
    val permissionGranted: Boolean,
    val packageName: String?
) {
    val availability: InstallerManager.Availability
        get() = dhizukuAvailability(installed, active, permissionGranted)
}

/** Whether Dhizuku can install, or else the first thing to set right. */
internal fun dhizukuAvailability(
    installed: Boolean,
    active: Boolean,
    permissionGranted: Boolean
): InstallerManager.Availability = when {
    !installed -> InstallerManager.Availability(false, R.string.installer_status_dhizuku_not_installed)
    !active -> InstallerManager.Availability(false, R.string.installer_status_dhizuku_not_active)
    !permissionGranted -> InstallerManager.Availability(false, R.string.installer_status_dhizuku_permission)
    else -> InstallerManager.Availability(true)
}

/**
 * Finds the app serving Dhizuku and how it is doing. Only [status] and [requestPermission] reach out
 * to it, which starts it, so neither runs unless Dhizuku is picked as an installer.
 */
class DhizukuEnvironment(private val app: Application) {
    private val _changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /**
     * Emits when [status] may have changed. Dhizuku announces nothing by itself, so this covers the
     * answers to its permission prompt and whatever [recheck] is called for.
     */
    val changes: Flow<Unit> = _changes.asSharedFlow()

    fun recheck() {
        _changes.tryEmit(Unit)
    }

    /**
     * The app serving Dhizuku: the device owner where it does, which can be another app than
     * Dhizuku, or else Dhizuku itself while it is installed but not active. Null for neither.
     */
    fun packageName(): String? = servingOwner() ?: DhizukuVariables.OFFICIAL_PACKAGE_NAME.takeIf(::isInstalled)

    private fun servingOwner(): String? = runCatching {
        Dhizuku.getOwnerComponent(app)?.packageName?.takeIf { owner ->
            val authority = DhizukuVariables.getProviderAuthorityName(owner)
            app.packageManager.resolveContentProvider(authority, 0)?.packageName == owner
        }
    }.getOrNull()

    private fun isInstalled(packageName: String): Boolean =
        runCatching { app.packageManager.getPackageInfo(packageName, 0) }.isSuccess

    /** Asks Dhizuku itself, so this stays off the main thread. */
    fun status(): DhizukuStatus {
        val packageName = packageName()
        val active = packageName != null && runCatching { Dhizuku.init(app) }.getOrDefault(false)
        return DhizukuStatus(
            installed = packageName != null,
            active = active,
            permissionGranted = active && runCatching { Dhizuku.isPermissionGranted() }.getOrDefault(false),
            packageName = packageName
        )
    }

    /** Opens Dhizuku's permission prompt. Returns false when there is nothing to ask for or no one to ask. */
    fun requestPermission(): Boolean {
        val status = status()
        if (!status.active || status.permissionGranted) return false
        return runCatching {
            Dhizuku.requestPermission(object : DhizukuRequestPermissionListener() {
                override fun onRequestPermission(grantResult: Int) = recheck()
            })
        }.onFailure { Log.w(TAG, "Failed to request the Dhizuku permission", it) }.isSuccess
    }

    /** Opens the app serving Dhizuku. Returns false when none can be opened. */
    fun launchManager(): Boolean {
        val intent = packageName()?.let(app.packageManager::getLaunchIntentForPackage) ?: return false
        app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }
}
