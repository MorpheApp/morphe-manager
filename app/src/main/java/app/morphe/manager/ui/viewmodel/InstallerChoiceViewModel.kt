/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.morphe.manager.domain.installer.InstallerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** The installers a single install can go through, the default one picked at first. */
class InstallerChoiceViewModel(installerManager: InstallerManager) : ViewModel() {
    private val picked = MutableStateFlow(installerManager.getPreferredToken())

    /** Followed while the page is on screen, null until the installers are read for the first time. */
    val state: StateFlow<InstallerChoiceState?> =
        combine(installerManager.preferredEntries, picked, InstallerChoiceState::of).stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            installerManager.knownEntries?.let { InstallerChoiceState.of(it, picked.value) }
        )

    fun pick(installer: InstallerManager.Token) {
        picked.value = installer
    }
}

/**
 * The [installers] to pick from and the one [picked].
 *
 * @param isUsable Whether an install can go through the one picked as it stands.
 */
@Immutable
data class InstallerChoiceState(
    val installers: List<InstallerManager.Entry>,
    val picked: InstallerManager.Token,
    val isUsable: Boolean
) {
    companion object {
        /** The state with [picked], or with the first installer that can be used once that one is gone. */
        fun of(installers: List<InstallerManager.Entry>, picked: InstallerManager.Token): InstallerChoiceState {
            val offered = installers.filterNot { it.token.isPlayStoreVariant }
            val entry = offered.find { it.token == picked.withoutPlayStore }
                ?: offered.firstOrNull { it.availability.available }
                ?: offered.firstOrNull()
            // Play Store mode stays with the installer it was picked for
            val token = if (entry == null || entry.token == picked.withoutPlayStore) picked else entry.token
            val state = installers.find { it.token == token } ?: entry
            return InstallerChoiceState(installers, token, isUsable = state?.availability?.available != false)
        }
    }
}
