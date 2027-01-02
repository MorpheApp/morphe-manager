/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import android.content.res.Resources
import androidx.annotation.StringRes
import app.morphe.manager.R
import app.morphe.manager.domain.apk.KeyConflict
import app.morphe.manager.domain.apk.PackageOwner
import app.morphe.manager.domain.installer.MountStage
import app.morphe.manager.util.settingsPath

/** Where the install of an app stands. */
sealed interface InstallState {
    /** Ready to install - shows Install button. */
    data object Ready : InstallState

    /**
     * Currently installing - shows progress indicator, named by [stage] for a mount install.
     * [awaitingConfirmation] while the system dialog waits on the user, see
     * [app.morphe.manager.domain.installer.SessionInstaller.awaitingConfirmation].
     */
    data class Installing(
        val stage: MountStage? = null,
        val awaitingConfirmation: Boolean = false
    ) : InstallState

    /** Successfully installed - shows Open button. */
    data class Installed(val packageName: String) : InstallState

    /**
     * The installed app is in the way for [reason] - shows Uninstall button.
     * [canIgnoreSignatureMismatch] is set on rooted devices, where a module patching the
     * platform signature verification can still install the update over the existing app.
     * [owner] says where [packageName] is held, which decides whether uninstalling it here
     * makes way for the patched app.
     * [permissionHolders] names the apps of another signer that hold permissions the patched app
     * declares too, empty for a conflict with the installed app itself. [packageName] is then the
     * holder to uninstall first.
     */
    data class Conflict(
        val packageName: String,
        val canIgnoreSignatureMismatch: Boolean = false,
        val owner: PackageOwner = PackageOwner.USER,
        val permissionHolders: List<String> = emptyList(),
        val reason: InstallConflictReason = InstallConflictReason.DIFFERENT_KEY,
        val keys: KeyConflict? = null
    ) : InstallState {
        /** Whether uninstalling [packageName] here makes way. */
        val canUninstall: Boolean get() = owner == PackageOwner.USER

        /** What the user needs to know about the conflict. */
        val hint: ConflictHint get() = when {
            permissionHolders.isNotEmpty() -> ConflictHint(
                if (canUninstall) {
                    R.string.installer_hint_conflict_permissions
                } else {
                    R.string.installer_hint_conflict_permissions_unremovable
                },
                listOf(permissionHolders.joinToString())
            )
            owner == PackageOwner.SYSTEM -> ConflictHint(R.string.installer_hint_conflict_system)
            owner == PackageOwner.ELSEWHERE -> ConflictHint(R.string.installer_hint_conflict_elsewhere)
            else -> when (reason) {
                InstallConflictReason.DIFFERENT_KEY -> ConflictHint(R.string.patcher_conflict_hint)
                InstallConflictReason.PATCHED_WITH_OTHER_KEY -> ConflictHint(
                    R.string.patcher_conflict_other_key_hint,
                    settingPath = listOf(R.string.settings_system_signing_key)
                )
                InstallConflictReason.NEWER_INSTALLED -> ConflictHint(R.string.patcher_conflict_newer_hint)
            }
        }
    }

    /** Installation error - shows error message and retry. */
    data class Error(val message: String) : InstallState
}

/** A string resource and what it is formatted with, [args] or the [settingsPath] of [settingPath]. */
data class ConflictHint(
    @StringRes val res: Int,
    val args: List<String> = emptyList(),
    val settingPath: List<Int> = emptyList()
) {
    fun text(resources: Resources): String {
        val path = settingPath.takeIf { it.isNotEmpty() }?.let { resources.settingsPath(*it.toIntArray()) }
        return resources.getString(res, *(args + listOfNotNull(path)).toTypedArray())
    }
}

/** What to do about an [InstallState.Conflict]. */
enum class ConflictAnswer {
    /** Uninstall the app in the way, then install the patched one. */
    UNINSTALL,

    /** Install over it with the signature check skipped, which keeps the app data. */
    IGNORE_SIGNATURE
}

/** How to go on with an install whose installer is unavailable. */
enum class UnavailableInstallerAnswer {
    RETRY,
    CHOOSE_ANOTHER
}
