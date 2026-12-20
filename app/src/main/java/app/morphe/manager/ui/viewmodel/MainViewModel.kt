/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.morphe.manager.domain.batch.BatchPatchCoordinator
import app.morphe.manager.domain.batch.BatchPlanResolver
import app.morphe.manager.domain.batch.BatchTarget
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.ui.model.SourceScope
import kotlinx.coroutines.launch

class MainViewModel(
    val prefs: PreferencesManager,
    private val batchPlanResolver: BatchPlanResolver,
    private val batchPatchCoordinator: BatchPatchCoordinator
) : ViewModel() {

    /**
     * Set by [app.morphe.manager.MainActivity.onNewIntent] when the user taps an FCM
     * update notification. HomeScreen observes this via LaunchedEffect, triggers
     * an update check, then resets the flag back to false.
     */
    var pendingUpdateCheck by mutableStateOf(false)

    /**
     * Set by [app.morphe.manager.MainActivity.handleDeepLinkIntent] when the changelog action of
     * an update notification is tapped. MorpheManager shows it, then resets the flag to null.
     */
    var pendingBundleChangelogUid: Int? by mutableStateOf(null)

    /**
     * Set by [app.morphe.manager.MainActivity.handleDeepLinkIntent] when the changelog action of
     * a manager update notification is tapped. MorpheManager shows it, then clears the flag.
     */
    var pendingManagerChangelog by mutableStateOf(false)

    /**
     * Set by [app.morphe.manager.MainActivity.handleDeepLinkIntent] when the app is opened
     * via a deep link to add a patch source. HomeScreen observes this via LaunchedEffect,
     * shows a confirmation dialog, then resets the flag to null.
     */
    var pendingDeepLinkSource: DeepLinkSource? by mutableStateOf(null)

    /**
     * A file opened with Morphe or shared to it, set by [app.morphe.manager.MainActivity.handleDeepLinkIntent]
     * and handed to [app.morphe.manager.ui.viewmodel.HomeViewModel.openIncomingFile], which tells what it is.
     */
    var pendingIncomingFile: IncomingFile? by mutableStateOf(null)

    /** Batch patch request received from another app, waiting to be gated. */
    var pendingBatchPatch: ExternalBatchRequest? by mutableStateOf(null)

    /** Set by the launcher shortcut, which asks the app to work out what needs re-patching. */
    var pendingOutdatedBatch by mutableStateOf(false)

    /** Package a notification wants the app info dialog opened for. */
    var pendingAppInfoPackage: String? by mutableStateOf(null)

    /** Set when an automatic re-patch notification asks to reopen its queue. */
    var pendingBatchResult by mutableStateOf(false)

    /** True once a run asked for outdated apps found none, so the UI can say so and move on. */
    var nothingToRepatch by mutableStateOf(false)
        private set

    /** Request currently shown in the confirmation dialog. */
    var batchPatchConfirmation: BatchPatchRequest? by mutableStateOf(null)
        private set

    /** Request the user let through, consumed by the navigation host. */
    var approvedBatchPatch: BatchPatchRequest? by mutableStateOf(null)
        private set

    /**
     * Decides what happens to an incoming batch request. Starting a queue installs software,
     * so an unknown caller never gets through without the user saying so, and the whole
     * entry point stays off until it is enabled in settings.
     */
    fun onExternalBatchRequest(request: ExternalBatchRequest) {
        pendingBatchPatch = null
        viewModelScope.launch {
            if (!prefs.externalBatchPatchEnabled.get()) return@launch

            // Resolved before gating, so the dialog names the same apps the queue gets
            val packageNames = request.packageNames
            val targets = if (packageNames == null || request.outdatedOnly) {
                batchPlanResolver.findOutdatedTargets(packageNames)
            } else {
                batchPlanResolver.targetsFor(packageNames)
            }
            if (targets.isEmpty()) {
                nothingToRepatch = true
                return@launch
            }

            val caller = request.callerPackage
            val resolved = BatchPatchRequest(targets, caller)
            if (caller != null && caller in prefs.externalBatchPatchAllowlist.get()) {
                approvedBatchPatch = resolved
            } else {
                batchPatchConfirmation = resolved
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
            approvedBatchPatch = request
        }
    }

    /**
     * Resolves the apps the launcher shortcut asked about. No confirmation dialog here: the
     * request comes from Morphe itself and only opens the preflight list, which the user still
     * has to start by hand.
     */
    fun onShortcutBatchRequest() {
        pendingOutdatedBatch = false
        viewModelScope.launch {
            val targets = batchPlanResolver.findOutdatedTargets()
            if (targets.isEmpty()) {
                nothingToRepatch = true
            } else {
                approvedBatchPatch = BatchPatchRequest(targets, callerPackage = null)
            }
        }
    }

    fun consumeNothingToRepatch() {
        nothingToRepatch = false
    }

    /**
     * Reopens the queue a run finished in the background. Navigating with its own target list
     * keeps the finished state, which the batch screen would otherwise re-plan away.
     */
    fun onShowBatchResult() {
        pendingBatchResult = false
        val targets = batchPatchCoordinator.state.value?.targets
        if (targets.isNullOrEmpty()) return
        approvedBatchPatch = BatchPatchRequest(targets, callerPackage = null)
    }

    fun dismissExternalBatch() {
        batchPatchConfirmation = null
    }

    fun consumeApprovedBatch() {
        approvedBatchPatch = null
    }

    /**
     * A file another app handed over. [shared] when it came through the share sheet, which also
     * takes APK-family files, rather than opened with Morphe.
     */
    data class IncomingFile(val uri: Uri, val shared: Boolean)

    /** A source a link asks to add, as much of it as [scope] says. */
    data class DeepLinkSource(
        val url: String,
        val name: String?,
        val scope: SourceScope = SourceScope.Whole
    )

    /**
     * What another app asked for through [app.morphe.manager.MainActivity.ACTION_BATCH_PATCH],
     * before it is resolved to the apps to queue.
     *
     * @param packageNames The apps named, null for every app newer patches are out for.
     * @param outdatedOnly Whether only those of [packageNames] newer patches are out for are queued.
     * @param callerPackage Package that sent the intent, null when it could not be determined.
     */
    data class ExternalBatchRequest(
        val packageNames: List<String>?,
        val outdatedOnly: Boolean,
        val callerPackage: String?
    )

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
