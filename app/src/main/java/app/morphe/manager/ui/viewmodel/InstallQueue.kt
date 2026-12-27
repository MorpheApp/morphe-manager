/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import android.app.Application
import androidx.annotation.PluralsRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import app.morphe.manager.R
import app.morphe.manager.data.room.apps.installed.InstallType
import app.morphe.manager.data.room.apps.installed.InstalledApp
import app.morphe.manager.data.room.apps.installed.reinstallsByMount
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.util.batchActionSummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.File

/**
 * A single install request queued on an [InstallQueue].
 *
 * @param appName the name the install overlay shows while this request runs.
 * @param installedApp the tracked app a saved patched APK belongs to, which decides with the
 *        preferred installer whether it is mounted. Null for an APK that belongs to no record.
 * @param builtForMount whether [file] was patched for a root mount, which only works mounted
 *        over [originalPackageName] whatever the record or the preferred installer say.
 * @param onPersistApp forwarded to [InstallViewModel.install] or [InstallViewModel.installSavedMount];
 *        runs after a successful install to persist app metadata in the caller's repository, and
 *        returns whether it did.
 * @param onInstalled invoked with the installed package name after a successful install,
 *        before the next queue item starts.
 * @param onFailed invoked with the failure reason when an item is skipped or rejected, for
 *        callers that show per-item state instead of relying on the summary message alone.
 */
data class InstallQueueRequest(
    val file: File,
    val appName: String,
    val originalPackageName: String,
    val installedApp: InstalledApp? = null,
    val builtForMount: Boolean = false,
    val onPersistApp: suspend (String, InstallType) -> Boolean,
    val onInstalled: (installedPackageName: String) -> Unit = {},
    val onFailed: (message: String?) -> Unit = {}
)

/**
 * Sequential installs through the [installer] it belongs to. Skips missing files and dismissed
 * installer dialogs, and reports a summary once the queue drains.
 *
 * Kept by the view model rather than the screen, so a queue goes on to its end whatever the user
 * opens over it meanwhile.
 */
class InstallQueue internal constructor(
    private val installer: InstallViewModel,
    scope: CoroutineScope,
    private val app: Application,
    private val messages: UserMessages
) {
    private var queue = emptyList<InstallQueueRequest>()
    @PluralsRes private var completedPluralRes = R.plurals.batch_install_summary
    private var onDrained: (installed: Int) -> Unit = {}

    /** The request installing now, null while the queue is idle. */
    var active by mutableStateOf<InstallQueueRequest?>(null)
        private set

    /** Size of the queue as it started, so the overlay can say which item of how many is running. */
    var total by mutableIntStateOf(0)
        private set

    /** Position of [active] in the queue, counted from one. */
    var position by mutableIntStateOf(0)
        private set

    /** Whether [active] is mounted rather than installed, which the overlay says. */
    var activeMounts by mutableStateOf(false)
        private set

    // Whether the current item put an installer dialog on screen or began installing, either of
    // which the user can back out of. Ready on its own does not mean the user backed out, because
    // install() only reaches Installing from a coroutine, leaving a just-started item in the same
    // state as a dismissed one
    private var awaitedUser = false
    private var completed = 0
    // Counted apart from the installs, so the summary does not call a mount one
    private var mounted = 0
    private var skipped = 0

    /** Whether the installer has a dialog of its own up, which the overlay makes way for. */
    val installerDialogShowing: Boolean
        get() = installer.installerUnavailableDialog != null || installer.showInstallerSelectionDialog ||
                installer.mountDowngradeDialog != null

    /**
     * Whether the overlay standing for the queue is up. Up for the whole queue, also while the next
     * item starts and is not Installing yet, so it does not dip between apps. Only the installer's
     * own dialogs take its place.
     */
    val overlayShowing: Boolean
        get() = active != null &&
                (installer.installState is InstallViewModel.InstallState.Installing || !installerDialogShowing)

    init {
        scope.launch {
            snapshotFlow { installer.installState to installerDialogShowing }
                .collect { onInstallerChanged() }
        }
    }

    /**
     * Replaces the queue with [requests] and starts the first install.
     *
     * @param completedPluralRes How the summary counts what the queue got through.
     * @param onDrained Called with the number of apps installed or mounted once the queue runs out.
     */
    fun start(
        requests: List<InstallQueueRequest>,
        @PluralsRes completedPluralRes: Int,
        onDrained: (installed: Int) -> Unit = {}
    ) {
        if (requests.isEmpty()) return
        queue = requests
        total = requests.size
        position = 0
        this.completedPluralRes = completedPluralRes
        this.onDrained = onDrained
        active = null
        awaitedUser = false
        completed = 0
        mounted = 0
        skipped = 0
        installer.resetInstallState()
        startNext()
    }

    private fun startNext() {
        val next = queue.firstOrNull()
        if (next == null) {
            active = null
            awaitedUser = false
            app.batchActionSummary(completedPluralRes, completed, skipped, mounted)
                ?.let { messages.show(it) }
            onDrained(completed + mounted)
            return
        }

        queue = queue.drop(1)
        position++
        val file = next.file.takeIf { it.exists() }
        if (file == null) {
            // The patched APK went away, which its card reports like any other failure
            next.onFailed(null)
            skipped++
            startNext()
            return
        }

        active = next
        awaitedUser = false
        val installedApp = next.installedApp
        val mountPackageName = when {
            next.builtForMount -> next.originalPackageName
            installedApp != null && installedApp.reinstallsByMount(installer.mountsByDefault()) ->
                installedApp.currentPackageName
            else -> null
        }
        activeMounts = mountPackageName != null
        if (mountPackageName != null) {
            installer.installSavedMount(
                outputFile = file,
                packageName = mountPackageName,
                onPersistApp = next.onPersistApp
            )
        } else {
            installer.install(
                outputFile = file,
                originalPackageName = next.originalPackageName,
                onPersistApp = next.onPersistApp
            )
        }
    }

    private fun onInstallerChanged() {
        val current = active ?: return

        if (installerDialogShowing || installer.installState is InstallViewModel.InstallState.Installing) {
            awaitedUser = true
        }

        when (val state = installer.installState) {
            is InstallViewModel.InstallState.Ready -> {
                // What this item raised is gone without a result, so the user backed out of it
                if (awaitedUser && !installerDialogShowing) {
                    skipped++
                    current.onFailed(null)
                    finishActive(reset = false)
                }
            }
            is InstallViewModel.InstallState.Installed -> {
                if (activeMounts) mounted++ else completed++
                current.onInstalled(state.packageName)
                finishActive()
            }
            is InstallViewModel.InstallState.Error -> fail(current, state.message)
            is InstallViewModel.InstallState.Conflict -> fail(
                current,
                state.hint(R.string.installer_hint_conflict).let { app.getString(it.res, *it.args.toTypedArray()) }
            )
            else -> Unit
        }
    }

    private fun fail(request: InstallQueueRequest, reason: String) {
        skipped++
        request.onFailed(reason)
        // Named, as the summary that follows only counts what was skipped
        messages.show("${request.appName}: $reason")
        finishActive()
    }

    private fun finishActive(reset: Boolean = true) {
        active = null
        if (reset) installer.resetInstallState()
        startNext()
    }
}
