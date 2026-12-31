/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import android.graphics.drawable.Drawable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.morphe.manager.R
import app.morphe.manager.domain.repository.SelectionSetSummary
import app.morphe.manager.domain.repository.withoutMutedSources
import app.morphe.manager.domain.selection.CopySelectionCandidate
import app.morphe.manager.domain.selection.PatchChanges
import app.morphe.manager.domain.selection.PatchSelectionUtils
import app.morphe.manager.domain.selection.PatchSelectionUtils.bulkEnableHoldsUniversal
import app.morphe.manager.domain.selection.PatchSelectionUtils.bulkEnablePatches
import app.morphe.manager.domain.selection.PatchSelectionUtils.hasMissingRequiredOptions
import app.morphe.manager.domain.selection.PatchSelectionUtils.listedWith
import app.morphe.manager.domain.selection.PatchSelectionUtils.mergeBundleOptions
import app.morphe.manager.domain.selection.PatchSelectionUtils.resetOptionsForPatch
import app.morphe.manager.domain.selection.PatchSelectionUtils.spansMultipleBundles
import app.morphe.manager.domain.selection.PatchSelectionUtils.togglePatch
import app.morphe.manager.domain.selection.PatchSelectionUtils.updateOption
import app.morphe.manager.domain.selection.PatchSelectionUtils.withBundle
import app.morphe.manager.domain.selection.PatchTarget
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.patcher.patch.PatchBundleInfo
import app.morphe.manager.patcher.patch.PatchBundleInfo.Extensions.patchesByName
import app.morphe.manager.patcher.patch.PatchInfo
import app.morphe.manager.patcher.patch.PatchLockState
import app.morphe.manager.patcher.patch.PathValidationResult
import app.morphe.manager.patcher.patch.blocksToggle
import app.morphe.manager.patcher.patch.withoutFailingPaths
import app.morphe.manager.util.Options
import app.morphe.manager.util.PatchSelection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The patches and options of one app picked by hand, with every edit made on them. Opened anew for
 * each run and each queued app, and held in memory until the run or the queue takes it, so an edit
 * given up changes nothing.
 *
 * @param scope Scope the work of the selection panel runs in, sets and copies read or written.
 * @param panel State of the panel docked under the list, with the sets kept for the app and the
 *   selections a source can be copied from.
 * @param packageName The app the patches are for.
 * @param appIcon Its icon where no source has one, as for a file picked from storage.
 * @param configurationKey Key the selection is saved under, which a copy leaves out. A clone keeps
 *   one apart from its app's.
 * @param allBundles Every source the app has patches in, so one it is kept from can be offered back
 *   without opening the editor again.
 * @param mutedSources Those the app is kept from, held back until revealed.
 * @param leadingBundleUid The source chosen for the APK, whose tab leads.
 * @param savedSelection The selection the editor opens with, which restoring it goes back to.
 * @param savedOptions Its options, as switching to a set replaces those too.
 * @param changes What the sources changed since the selection was last saved.
 * @param allowIncompatible Whether the run reaches patches that declare other app versions, so bulk
 *   actions offer the same set the selection was built from.
 * @param target What the patches are picked against, whose rules every edit is settled by.
 */
@Stable
class PatchSelectionEditor(
    private val scope: CoroutineScope,
    private val messages: UserMessages,
    val panel: SelectionPanelController,
    val packageName: String,
    val appName: String,
    val appIcon: Drawable? = null,
    private val configurationKey: String = packageName,
    private val allBundles: List<PatchBundleInfo.Scoped>,
    mutedSources: Set<Int> = emptySet(),
    private val leadingBundleUid: Int? = null,
    private val savedSelection: PatchSelection,
    private val savedOptions: Options,
    val changes: PatchChanges,
    val allowIncompatible: Boolean,
    private val target: PatchTarget
) {
    /** The sources shown, those the app is kept from left out until revealed. */
    var bundles by mutableStateOf(allBundles.withoutMutedSources(mutedSources) { it.uid })
        private set

    /**
     * How many sources are held back, which is what the button offering them counts. Read off the two
     * lists rather than off the stored set, because muting every source of an app hides none of them.
     */
    val hiddenSources get() = allBundles.size - bundles.size

    /** The patches picked, by source, as the install target's rules last settled them. */
    var selection by mutableStateOf(savedSelection)
        private set

    var options by mutableStateOf(savedOptions)
        private set

    /**
     * Option paths of the selection that cannot be read, asked about over it rather than left for the
     * run to fail on. Empty while there is nothing to answer.
     */
    var unreadablePaths by mutableStateOf<List<PathValidationResult>>(emptyList())
        private set

    // Bundle and selection left behind by the last "Enable all". Universal patches are applied
    // only while this still matches the live selection, so any other edit disarms them again
    private var universalArmedFor by mutableStateOf<Pair<Int, Set<String>>?>(null)

    private val patchesByName = allBundles.patchesByName()

    init {
        // Kept by the page of the last edit as it left
        panel.close()
    }

    /**
     * All patches per bundle with their enabled state, in the order the page lists them, see
     * [listedWith]. The final per-section ordering (new patches first) is
     * applied in the UI layer.
     */
    val allPatchesInfo: List<Pair<PatchBundleInfo.Scoped, List<Pair<PatchInfo, Boolean>>>>
        get() = bundles.listedWith(selection, openedWith = savedSelection, leadingBundleUid = leadingBundleUid)

    /**
     * The selection as the run would use it: what the page shows, minus what it holds back.
     *
     * A hidden source keeps its patches in the selection so that offering it back returns the
     * selection made from it rather than an empty tab. Everything that speaks for the run - the
     * counter, the multiple-sources warning, the patches handed to the patcher - reads this
     * instead, or it would answer for a source the run never reaches.
     */
    val runSelection: PatchSelection
        get() {
            if (hiddenSources == 0) return selection
            val shown = bundles.mapTo(mutableSetOf()) { it.uid }
            return selection.filterKeys { it in shown }
        }

    /** Total number of currently selected patches across all bundles. */
    val totalSelectedCount: Int get() = runSelection.values.sumOf { it.size }

    /** True when patches from more than one bundle are selected (triggers warning on proceed). */
    val hasMultipleBundles: Boolean get() = runSelection.spansMultipleBundles()

    /**
     * Lock state of [patch] for the install target the selection is for.
     *
     * A REQUIRED patch only locks while the selection draws on one bundle, see
     * [PatchSelectionUtils.applyAvailability].
     */
    fun lockState(patch: PatchInfo): PatchLockState = target.lockState(patch, singleBundle = !hasMultipleBundles)

    /** Takes [selection] as edited, settled by the install target's rules for the sources shown. */
    private fun update(selection: PatchSelection) {
        this.selection = target.applyTo(selection, bundles)
    }

    /** Replaces what [bundleUid] has selected with [patches]. */
    private fun replaceBundle(bundleUid: Int, patches: Set<String>) {
        update(selection.withBundle(bundleUid, patches))
    }

    /** Toggles a patch, from a bundle that may have nothing selected yet. */
    fun togglePatch(bundleUid: Int, patchName: String) {
        // Locked patches are toggled only through availability rules; no-op here
        val patch = patchesOf(bundleUid)[patchName]
        val selected = patchName in selection[bundleUid].orEmpty()
        if (patch != null && lockState(patch).blocksToggle(selected)) return

        update(selection.togglePatch(bundleUid, patchName))
    }

    /**
     * Selects every patch in [patches], the list the page currently shows, so an active search
     * narrows both stages. Locked off patches are skipped, and universal patches are staged
     * behind the regular ones for a second call, see [PatchSelectionUtils.bulkEnablePatches].
     */
    fun selectAll(bundleUid: Int, patches: List<Pair<PatchInfo, Boolean>>) {
        val selected = selection[bundleUid].orEmpty()
        replaceBundle(
            bundleUid,
            bulkEnablePatches(patches, selected, universalArmed(bundleUid, selected), ::lockState)
        )
        // Armed against what the availability rules left behind, so the next tap sees the
        // selection it is compared to
        universalArmedFor = bundleUid to selection[bundleUid].orEmpty()
    }

    /** True when the next [selectAll] holds universal patches back for another tap. */
    fun selectAllHoldsUniversal(bundleUid: Int, patches: List<Pair<PatchInfo, Boolean>>): Boolean {
        val selected = selection[bundleUid].orEmpty()
        return bulkEnableHoldsUniversal(patches, universalArmed(bundleUid, selected), ::lockState)
    }

    private fun universalArmed(bundleUid: Int, selected: Set<String>) =
        universalArmedFor == (bundleUid to selected)

    /** Deselects every patch in [patches] but the locked on ones. */
    fun deselectAll(bundleUid: Int, patches: List<Pair<PatchInfo, Boolean>>) {
        val removed = patches
            .filterNot { [patch, _] -> lockState(patch) == PatchLockState.LockedOn }
            .mapTo(mutableSetOf()) { [patch, _] -> patch.name }
        replaceBundle(bundleUid, selection[bundleUid].orEmpty() - removed)
    }

    /**
     * Switches [bundleUid] to what it selects on its own for the install target.
     *
     * Read from the bundle rather than the page's list, which also carries the patches declaring
     * other app versions so they can be enabled by hand: those belong to the defaults only where
     * the run itself reaches them.
     */
    fun resetToDefault(bundleUid: Int) {
        val bundle = bundles.firstOrNull { it.uid == bundleUid } ?: return
        val defaults = bundle.patchSequence(allowIncompatible)
            .filter(target::defaultSelected)
            .mapTo(mutableSetOf()) { it.name }
        replaceBundle(bundleUid, defaults)
        panel.defaultsApplied()
    }

    /** The patch the options of [patchName] in [bundleUid] are set for, or null when the source holds none. */
    fun patch(bundleUid: Int, patchName: String): PatchInfo? = patchesOf(bundleUid)[patchName]

    fun updateOption(bundleUid: Int, patchName: String, optionKey: String, value: Any?) {
        options = options.updateOption(bundleUid, patchName, optionKey, value)
    }

    fun resetOptions(bundleUid: Int, patchName: String) {
        options = options.resetOptionsForPatch(bundleUid, patchName)
    }

    /** Tells the user leaving the options of a picked patch where a required one is still unfilled. */
    fun remindOfRequiredOptions(bundleUid: Int, patchName: String) {
        val patch = patch(bundleUid, patchName) ?: return
        if (patchName !in selection[bundleUid].orEmpty()) return
        if (patch.hasMissingRequiredOptions(options[bundleUid]?.get(patchName))) {
            messages.show(R.string.patch_option_required_missing, patch.displayName)
        }
    }

    /** Whether there is a selection to restore, the one the editor opened with. */
    val hasSavedSelection get() = savedSelection.values.any { it.isNotEmpty() }

    /** Puts back the selection the editor opened with, every source at once. */
    fun restoreSaved() {
        update(savedSelection)
        options = savedOptions
        panel.restored()
    }

    /**
     * Brings the sources this app is kept from back into the open page, for this run only.
     *
     * Nothing is written: the app stays kept from them, and the next run hides them again. Which
     * sources an app is patched from is a standing decision made where the apps are, and a look at
     * what was left out is not the place to overturn it by accident. The patches revealed here do
     * take part in this run, since the page counts them and the user can edit them.
     */
    fun revealHiddenSources() {
        bundles = allBundles
    }

    /** Loads what [targetBundleUid] can copy its selection from. */
    fun loadCopyCandidates(targetBundleUid: Int) {
        panel.loadCandidates(
            scope = scope,
            targetPackageName = configurationKey,
            targetBundleUid = targetBundleUid,
            targetPatchNames = patchesOf(targetBundleUid).keys
        )
    }

    /**
     * Copies the selection of [candidate] into the source the panel loaded candidates for. Changes
     * reach the database only when the user proceeds.
     */
    fun applyCopy(candidate: CopySelectionCandidate) {
        val targetBundleUid = panel.copyTargetUid ?: return

        scope.launch {
            val copied = panel.resolveCopy(
                candidate = candidate,
                targetPatches = patchesOf(targetBundleUid)
            ) ?: return@launch

            // The copy comes from a run that may have targeted another installer
            replaceBundle(targetBundleUid, copied.patches)
            options = options.mergeBundleOptions(targetBundleUid, copied.options)

            panel.copied(copied.patches.size)
        }
    }

    /**
     * Switches every source to what [set] holds, a source it leaves out left unused. Covers every
     * source the app has patches in, the hidden ones included.
     */
    fun applySet(set: SelectionSetSummary) {
        scope.launch {
            val snapshot = panel.resolveSet(set, allBundles)
            update(snapshot.patches)
            options = snapshot.options
            panel.applied(set)
        }
    }

    /**
     * Keeps what the run would patch with as a set named [name], so a source held back is left out
     * of it.
     */
    fun saveSet(name: String) {
        panel.saveSet(scope, packageName, name, runSelection, options)
    }

    fun deleteSet(set: SelectionSetSummary) {
        panel.deleteSet(scope, set)
    }

    /** Names [set] [name], in place of any other set of the app under that name. */
    fun renameSet(set: SelectionSetSummary, name: String) {
        panel.renameSet(scope, set, name)
    }

    /** Raises [failures] over the selection, for the user to fix or drop before the run goes on. */
    fun reportUnreadablePaths(failures: List<PathValidationResult>) {
        unreadablePaths = failures
    }

    /** Leaves the values alone and puts the user back in the selection to deal with them. */
    fun dismissUnreadablePaths() {
        unreadablePaths = emptyList()
    }

    /**
     * Drops the options behind the unreadable paths, so the run uses the defaults the patches
     * declare and the selection is saved without them as well.
     */
    fun dropUnreadablePaths() {
        options = options.withoutFailingPaths(unreadablePaths)
        unreadablePaths = emptyList()
    }

    /** Patch schema of [bundleUid], which a copied selection is filtered against. */
    private fun patchesOf(bundleUid: Int): Map<String, PatchInfo> = patchesByName[bundleUid].orEmpty()
}
