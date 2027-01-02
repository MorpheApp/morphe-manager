/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.morphe.manager.R
import app.morphe.manager.domain.links.AppLinksManager
import app.morphe.manager.domain.links.AppLinksStatus
import app.morphe.manager.domain.links.LinkSelectionAccess
import app.morphe.manager.notification.UserMessages
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Which of the web links the app installed as [packageName] declares open in it, and what changes that. */
class AppLinksViewModel(
    private val packageName: String,
    private val appLinksManager: AppLinksManager,
    private val messages: UserMessages
) : ViewModel() {
    /** Where the links stand, null until read. */
    val status: StateFlow<AppLinksStatus?>
        field = MutableStateFlow<AppLinksStatus?>(null)

    init {
        refresh()
    }

    /** Reads the links again, as the system screen changes them as well. */
    fun refresh() {
        viewModelScope.launch { status.value = appLinksManager.getStatus(packageName) }
    }

    private val accessChecks = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    /**
     * The channel a change of the selection would go through, none until it is read. Read every
     * time something starts showing it, a return to Morphe included, and whenever Shizuku starts,
     * stops or has its prompt answered.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val access: StateFlow<LinkSelectionAccess> = merge(accessChecks, appLinksManager.shizukuChanges)
        .onStart { emit(Unit) }
        .mapLatest { appLinksManager.getSelectionAccess() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), LinkSelectionAccess.NONE)

    /** Shows Shizuku's prompt to grant Morphe access, whose answer [access] picks up. */
    fun requestShizukuPermission() {
        // No prompt means no answer to wait for, so what stands in the way is read again now
        if (!appLinksManager.requestShizukuPermission()) accessChecks.tryEmit(Unit)
    }

    /** Opens the Shizuku app, where its server is started. */
    fun openShizuku() {
        appLinksManager.openShizuku()
    }

    /** The domains whose change is still being applied. */
    var pendingDomains by mutableStateOf(emptySet<String>())
        private set

    /** Selects or deselects every link, [domains] being the ones it changes. */
    fun setAllSelected(
        domains: Set<String>,
        selected: Boolean,
        @StringRes successMessage: Int,
        @StringRes failureMessage: Int
    ) = change(domains, successMessage, failureMessage) {
        appLinksManager.setAllDomainsSelected(packageName, selected)
    }

    fun setSelected(domain: String, selected: Boolean) =
        change(setOf(domain), null, R.string.app_links_change_failed) {
            appLinksManager.setDomainsSelected(packageName, listOf(domain), selected)
        }

    // Marked before launching, so a second tap in the same frame starts nothing. The rows show the
    // status read once the change lands rather than what was asked for
    private fun change(
        domains: Set<String>,
        @StringRes successMessage: Int?,
        @StringRes failureMessage: Int,
        apply: suspend () -> Boolean
    ) {
        if (domains.isEmpty() || domains.any { it in pendingDomains }) return
        pendingDomains += domains
        viewModelScope.launch {
            // Leaving the page does not cut a change to every link off with only some of them switched
            withContext(NonCancellable) {
                val success = apply()
                (if (success) successMessage else failureMessage)?.let { messages.show(it) }
            }
            status.value = appLinksManager.getStatus(packageName)
            pendingDomains -= domains
        }
    }
}
