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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What stands between Shizuku and an install through it, and what can be done about that. */
class ShizukuViewModel(
    private val installerManager: InstallerManager,
    private val messages: UserMessages
) : ViewModel() {
    /** Followed while something shows it, null until read. */
    val status: StateFlow<SessionInstaller.ShizukuStatus?> = installerManager.shizukuStatusUpdates
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)

    /** Opens the app of Shizuku, for the user to start it or grant it access there. */
    fun openApp() {
        if (!installerManager.openShizukuApp()) messages.show(R.string.installer_status_shizuku_not_installed)
    }

    /** Has Shizuku ask the user to let the manager install through it, which [status] tells the answer to. */
    fun requestPermission() {
        viewModelScope.launch(Dispatchers.IO) { installerManager.requestShizukuPermission() }
    }
}
