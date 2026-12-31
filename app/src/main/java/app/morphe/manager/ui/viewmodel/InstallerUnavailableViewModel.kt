/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.morphe.manager.R
import app.morphe.manager.domain.installer.InstallerManager
import app.morphe.manager.domain.installer.SessionInstaller
import app.morphe.manager.notification.UserMessages
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

/** What stands between the [installer] picked for an install and that install. */
class InstallerUnavailableViewModel(
    installer: InstallerManager.Token,
    private val installerManager: InstallerManager,
    private val messages: UserMessages
) : ViewModel() {
    /** Where Shizuku stands, followed while the page is on screen, null until read and for any other installer. */
    val shizukuStatus: StateFlow<SessionInstaller.ShizukuStatus?> =
        (if (installer.usesShizuku) installerManager.shizukuStatusUpdates else flowOf(null))
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)

    /** Opens the app of Shizuku, for the user to start it or grant it access there. */
    fun openShizuku() {
        if (!installerManager.openShizukuApp()) messages.show(R.string.installer_status_shizuku_not_installed)
    }
}
