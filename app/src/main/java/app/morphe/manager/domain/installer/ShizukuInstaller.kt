/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 *
 * Original hard forked code:
 * https://github.com/Jman-Github/Universal-ReVanced-Manager/blob/597b3173a004f5a9aae54326046dd7fd4c5b7777/app/src/main/java/app/revanced/manager/domain/installer/ShizukuInstaller.kt
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.manager.domain.installer

import android.app.Application
import android.os.Build
import android.os.IBinder
import app.morphe.manager.util.SHELL_INSTALLER_PACKAGE
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import java.io.IOException

/**
 * Installs silently via the Shizuku/Sui privileged service.
 *
 * Expects the binder bootstrap [ShizukuEnvironment] performs to have already run.
 */
class ShizukuInstaller(private val app: Application) : PrivilegedPackageInstaller() {

    override fun wrap(binder: IBinder): IBinder = ShizukuBinderWrapper(binder)

    /**
     * Runs [command] in a shell of the Shizuku service, as shell or root, and waits for it to
     * return. The service ends the shell once Morphe dies, so a command meant to outlive it detaches.
     */
    suspend fun runShell(command: String): Unit = withContext(Dispatchers.IO) {
        val binder = Shizuku.getBinder() ?: throw IOException("Shizuku is not running")
        // Called on the service itself, as the client API keeps it private
        val process = IShizukuService.Stub.asInterface(binder)
            .newProcess(arrayOf("sh", "-c", command), null, null)
        try {
            process.waitFor()
        } finally {
            runCatching { process.destroy() }
        }
    }

    override fun identity(installerPackageNameOverride: String?): InstallerIdentity {
        val isRoot = runCatching { Shizuku.getUid() }.getOrDefault(-1) == 0
        return InstallerIdentity(
            packageName = installerPackageNameOverride
                ?: if (isRoot) app.packageName else SHELL_INSTALLER_PACKAGE,
            attributionTag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) app.attributionTag else null,
            userId = if (isRoot) appUserId else 0
        )
    }
}
