/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.SavedStateHandleSaveableApi
import androidx.lifecycle.viewmodel.compose.saveable
import app.morphe.manager.R
import app.morphe.manager.domain.batch.BatchPatchCoordinator
import app.morphe.manager.domain.batch.BatchPlanResolver
import app.morphe.manager.domain.batch.BatchTarget
import app.morphe.manager.domain.manager.HomeAppButtonPreferences
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.ui.model.navigation.Screen
import kotlinx.coroutines.launch

/**
 * The app as a whole: the screens open, the tour of them, and what a notification or another app
 * asks to show over them.
 */
@OptIn(SavedStateHandleSaveableApi::class)
class MainViewModel(
    savedState: SavedStateHandle,
    val prefs: PreferencesManager,
    private val homeAppButtonPrefs: HomeAppButtonPreferences,
    private val messages: UserMessages,
    private val batchPlanResolver: BatchPlanResolver,
    private val batchPatchCoordinator: BatchPatchCoordinator
) : ViewModel() {
    val navigator = Navigator(savedState)

    /** Whether the onboarding tour runs, which it does over the main screen. */
    var tourRunning by savedState.saveable { mutableStateOf(false) }
        private set

    /** Source whose changelog an update notification asked for, null while none is shown. */
    var changelogSourceUid: Int? by mutableStateOf(null)

    /** Whether the changelog a manager update notification asked for is shown. */
    var showManagerChangelog by mutableStateOf(false)

    /** Request currently shown in the confirmation dialog. */
    var batchPatchConfirmation: BatchPatchRequest? by mutableStateOf(null)
        private set

    /** Starts the onboarding tour over from its first step, whichever screen it is asked for on. */
    fun startTour() {
        navigator.backHome()
        // The tour points at app cards, which a saved filter could leave out of the list
        homeAppButtonPrefs.setFilterMode(null)
        tourRunning = true
    }

    fun endTour() {
        tourRunning = false
        declineTour()
    }

    /** Keeps the tour from being offered again. */
    fun declineTour() {
        viewModelScope.launch { prefs.firstLaunch.update(false) }
    }

    /**
     * Takes a batch patch another app asked for through
     * [app.morphe.manager.MainActivity.ACTION_BATCH_PATCH]. Starting a queue installs software,
     * so an unknown caller never gets through without the user saying so, and the whole
     * entry point stays off until it is enabled in settings.
     *
     * @param packageNames The apps named, null for every app newer patches are out for.
     * @param outdatedOnly Whether only those of [packageNames] newer patches are out for are queued.
     * @param caller Package that sent the intent, null when it could not be determined.
     */
    fun requestBatchPatch(packageNames: List<String>?, outdatedOnly: Boolean, caller: String?) {
        viewModelScope.launch {
            if (!prefs.externalBatchPatchEnabled.get()) return@launch

            // Resolved before gating, so the dialog names the same apps the queue gets
            val targets = if (packageNames == null || outdatedOnly) {
                batchPlanResolver.findOutdatedTargets(packageNames)
            } else {
                batchPlanResolver.targetsFor(packageNames)
            }
            when {
                targets.isEmpty() -> messages.show(R.string.batch_patch_nothing_outdated)
                caller != null && caller in prefs.externalBatchPatchAllowlist.get() -> openBatchQueue(targets)
                else -> batchPatchConfirmation = BatchPatchRequest(targets, caller)
            }
        }
    }

    /**
     * @param trustCaller Remembers the calling package so later requests from it skip the dialog.
     */
    fun approveExternalBatch(trustCaller: Boolean) {
        val request = batchPatchConfirmation ?: return
        batchPatchConfirmation = null
        viewModelScope.launch {
            val caller = request.callerPackage
            if (trustCaller && caller != null) {
                prefs.externalBatchPatchAllowlist.update(
                    prefs.externalBatchPatchAllowlist.get() + caller
                )
            }
            openBatchQueue(request.targets)
        }
    }

    fun dismissExternalBatch() {
        batchPatchConfirmation = null
    }

    /**
     * Resolves the apps the launcher shortcut asked about. No confirmation dialog here: the
     * request comes from Morphe itself and only opens the preflight list, which the user still
     * has to start by hand.
     */
    fun repatchOutdated() {
        viewModelScope.launch {
            val targets = batchPlanResolver.findOutdatedTargets()
            if (targets.isEmpty()) messages.show(R.string.batch_patch_nothing_outdated) else openBatchQueue(targets)
        }
    }

    /**
     * Reopens the queue a run finished in the background. Opening it on its own target list
     * keeps the finished state, which the batch screen would otherwise re-plan away.
     */
    fun openBatchResult() {
        val targets = batchPatchCoordinator.state.value?.targets
        if (!targets.isNullOrEmpty()) openBatchQueue(targets)
    }

    private fun openBatchQueue(targets: List<BatchTarget>) {
        navigator.backHome()
        navigator.open(Screen.BatchPatcher(targets))
    }

    /**
     * A batch patch run, resolved to the apps it queues.
     *
     * @param callerPackage Package that sent the intent, null when it could not be determined.
     */
    data class BatchPatchRequest(
        val targets: List<BatchTarget>,
        val callerPackage: String?
    )
}
