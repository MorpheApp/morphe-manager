/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.installer

import android.app.Application
import android.content.pm.PackageInstaller
import android.os.IBinder
import com.rosan.dhizuku.api.Dhizuku
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Installs silently via Dhizuku, which shares the rights of the device owner.
 *
 * Android lets a device owner install without asking only under its own name, so the install source
 * is always the app serving Dhizuku and never Google Play.
 */
class DhizukuInstaller(private val app: Application) : PrivilegedPackageInstaller() {

    // Dhizuku does not hold the permission to claim updates
    override val claimsUpdateOwnership = false

    override fun wrap(binder: IBinder): IBinder = Dhizuku.binderWrapper(binder)

    override fun identity(installerPackageNameOverride: String?) = InstallerIdentity(
        packageName = Dhizuku.getOwnerPackageName(),
        attributionTag = null,
        // Only the owner of the user Morphe runs in can be reached
        userId = appUserId
    )

    override suspend fun install(
        sourceFile: File,
        expectedPackage: String,
        installerPackageNameOverride: String?
    ): InstallerStatus = reached { super.install(sourceFile, expectedPackage, installerPackageNameOverride) }

    override suspend fun uninstall(packageName: String): InstallerStatus = reached { super.uninstall(packageName) }

    /**
     * Runs [operation] once Dhizuku answers. Its client reports a server that is gone or refuses
     * with unchecked exceptions, which are a failed operation like any other here.
     */
    private suspend fun reached(operation: suspend () -> InstallerStatus): InstallerStatus = try {
        check(withContext(Dispatchers.IO) { Dhizuku.init(app) }) { "Dhizuku is not active" }
        operation()
    } catch (e: CancellationException) {
        throw e
    } catch (e: RuntimeException) {
        throw InstallerOperationException(PackageInstaller.STATUS_FAILURE, e.message ?: e.toString())
    }
}
