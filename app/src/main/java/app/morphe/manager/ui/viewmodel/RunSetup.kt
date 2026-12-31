/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import app.morphe.manager.domain.bundles.BundledAppTarget
import app.morphe.manager.ui.model.ApkDownloadHelperHost
import app.morphe.manager.ui.model.ApkRequest
import app.morphe.manager.ui.model.DownloadedApkLookup
import app.morphe.manager.ui.model.SourceQuestion
import app.morphe.manager.ui.model.navigation.Screen

/**
 * A run as it is set up: the source its app is patched from, where the APK comes from and the patches
 * it is built with. The screens of [Screen.RunStep] show it, for a run of one app in [PatchFlow] and
 * for an app of the queue in [BatchPatcherViewModel] alike.
 */
interface RunSetup : ApkDownloadHelperHost {
    /** The sources to pick one of, null while that is not asked. */
    val sourceQuestion: SourceQuestion?

    /** The APK looked for, null while none is. */
    val apkRequest: ApkRequest?

    /** The APK the user went to the browser for, taken once it is saved as if it had been picked. */
    val downloadedApk: DownloadedApkLookup

    /** The patches being picked by hand, null while none are. */
    val patchChoice: PatchSelectionEditor?

    /**
     * Patches the app from [bundleUid] and moves on. With [rememberChoice] the question is settled for
     * good, the app being kept from the other sources offered.
     */
    fun chooseSource(bundleUid: Int, rememberChoice: Boolean)

    /** Picks [version] to look an APK up at. */
    fun selectVersion(version: BundledAppTarget)

    fun useSavedApk()

    fun useInstalledApk()

    /** Takes the APK at [uri], null where the user picked none after all. */
    fun useApk(uri: Uri?)

    /** Shows how the APK is downloaded, over the screen that asks for it. */
    fun openDownload()

    /** Has [handOff] take the user to the download and waits for the APK, unless that failed. */
    fun leaveForDownload(handOff: (url: String) -> Boolean)

    /** Goes on with the [patchChoice] as it is. */
    fun confirmPatches()
}

/**
 * The screens a run being set up has open. A step opened over another is gone back from to it, while
 * one that moves the run on takes the place of all before it.
 *
 * @param queue The queue the app is in, null for a run of one app.
 * @param onLeft Called once the last step has been closed rather than moved on from.
 */
class RunSteps(
    private val navigator: Navigator,
    private val queue: Screen.BatchPatcher?,
    private val onLeft: () -> Unit
) {
    val isEmpty: Boolean get() = navigator.screens.none { it in this }

    operator fun contains(screen: Screen) = screen is Screen.RunStep && screen.queue == queue

    fun open(step: Screen.RunStep) = navigator.open(step, ::onClosed)

    /** Opens [step] in place of those before it, or right over [origin] as the first. */
    fun advanceTo(step: Screen.RunStep, origin: Screen) =
        navigator.replace(step, over = origin, onClosed = ::onClosed) { it in this }

    fun closeAll() = navigator.closeAll { it in this }

    private fun onClosed() {
        if (isEmpty) onLeft()
    }
}

/** Counts the work going on, so pieces of it that overlap show as busy until the last one is done. */
class BusyCount {
    private var count by mutableIntStateOf(0)

    val isBusy: Boolean get() = count > 0

    suspend fun <T> during(work: suspend () -> T): T {
        count++
        try {
            return work()
        } finally {
            count--
        }
    }
}
