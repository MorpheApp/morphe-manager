/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.morphe.manager.R
import app.morphe.manager.domain.installer.DhizukuStatus
import app.morphe.manager.domain.installer.InstallerManager
import app.morphe.manager.notification.UserMessages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What stands between Dhizuku and an install through it, and what can be done about that. */
class DhizukuViewModel(
    private val installerManager: InstallerManager,
    private val messages: UserMessages
) : ViewModel() {
    /** Followed while something shows it, null until read. Reading it starts Dhizuku. */
    val status: StateFlow<DhizukuStatus?> = installerManager.dhizukuStatusUpdates
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)

    /** Reads [status] again, as Dhizuku does not tell when it was activated or granted access. */
    fun recheck() = installerManager.recheckDhizuku()

    /** Opens Dhizuku, for the user to activate it. */
    fun openApp() {
        if (!installerManager.openDhizukuApp()) messages.show(R.string.installer_status_dhizuku_not_installed)
    }

    /** Has Dhizuku ask the user to let the manager install through it, which [status] tells the answer to. */
    fun requestPermission() {
        viewModelScope.launch(Dispatchers.IO) { installerManager.requestDhizukuPermission() }
    }
}
