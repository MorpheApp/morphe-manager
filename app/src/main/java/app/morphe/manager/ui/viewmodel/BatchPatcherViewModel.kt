/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.morphe.manager.R
import app.morphe.manager.data.platform.Filesystem
import app.morphe.manager.data.room.apps.installed.InstallType
import app.morphe.manager.domain.apk.DownloadedApk
import app.morphe.manager.domain.apk.DownloadedApkFinder
import app.morphe.manager.domain.apk.InstalledApkInfo
import app.morphe.manager.domain.apk.LocalApkSources
import app.morphe.manager.domain.apk.PM
import app.morphe.manager.domain.apk.SavedApkInfo
import app.morphe.manager.domain.batch.*
import app.morphe.manager.domain.bundles.AppVersionCatalog
import app.morphe.manager.domain.bundles.BundledAppTarget
import app.morphe.manager.domain.bundles.patchableBy
import app.morphe.manager.domain.bundles.recommendedEntry
import app.morphe.manager.domain.installer.RootInstaller
import app.morphe.manager.domain.manager.DownloadUrlResolver
import app.morphe.manager.domain.manager.HomeAppButtonPreferences
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.domain.repository.InstalledAppRepository
import app.morphe.manager.domain.repository.PatchBundleRepository
import app.morphe.manager.domain.repository.SelectionSetSummary
import app.morphe.manager.domain.repository.SourceMuteRepository
import app.morphe.manager.domain.selection.CopySelectionCandidate
import app.morphe.manager.domain.selection.PatchChanges
import app.morphe.manager.domain.selection.PatchSelectionUtils.applyAvailability
import app.morphe.manager.domain.selection.PatchSelectionUtils.listedWith
import app.morphe.manager.domain.selection.PatchSelectionUtils.mergeBundleOptions
import app.morphe.manager.domain.selection.PatchSelectionUtils.spansMultipleBundles
import app.morphe.manager.domain.selection.SavedPatchConfiguration
import app.morphe.manager.notification.UpdateNotificationDelivery
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.patcher.patch.*
import app.morphe.manager.patcher.patch.PatchBundleInfo.Extensions.patchesByName
import app.morphe.manager.ui.model.ApkDownloadHelperHost
import app.morphe.manager.ui.model.DownloadedApkLookup
import app.morphe.manager.ui.model.PostPatchPrompts
import app.morphe.manager.ui.model.createApkDownloadHelperRequest
import app.morphe.manager.ui.model.helperSignatureCheckAvailable
import app.morphe.manager.util.*
import app.morphe.patcher.patch.ApkArchitecture
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.InstallerType
import app.morphe.patcher.patch.compareVersions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Live patch selection for one queued app while its editor is open.
 *
 * Mirrors the state the expert dialog drives in the single-app flow, so the batch screen can
 * reuse that dialog instead of growing a second patch list. Edits stay here until they are
 * applied, which keeps a canceled edit from touching the plan.
 */
class BatchPatchEdit(
    scope: CoroutineScope,
    override val panel: SelectionPanelController,
    val itemId: String,
    /** Key this item saves its patches and options under, and the one a copy excludes itself by. */
    val configurationKey: String,
    /** The app's own package, which a clone's [configurationKey] is not. */
    val packageName: String,
    val appName: String,
    val bundles: List<PatchBundleInfo.Scoped>,
    val savedSelection: PatchSelection,
    val changes: PatchChanges,
    // Kept for restoring the saved selection, as switching to a set replaces the options
    private val initialOptions: Options,
    private val installerType: InstallerType,
    private val apkArchitecture: ApkArchitecture,
    // Whether the queue reaches patches that declare other app versions, so bulk actions offer
    // the same set the plan was resolved from
    private val allowIncompatible: Boolean
) : PatchSelectionEditor(scope) {
    init {
        start(savedSelection, initialOptions)
    }

    val allPatchesInfo: List<Pair<PatchBundleInfo.Scoped, List<Pair<PatchInfo, Boolean>>>>
        get() = bundles.listedWith(selection, openedWith = savedSelection)

    val totalSelectedCount get() = selection.values.sumOf { it.size }

    val hasMultipleBundles get() = selection.spansMultipleBundles()

    private val patchesByName = bundles.patchesByName()

    override fun lockState(patch: PatchInfo) =
        patch.lockState(installerType, apkArchitecture, !hasMultipleBundles)

    /** Availability rules of the install target, so an edit lands on the plan already settled. */
    override fun settle(selection: PatchSelection) =
        selection.applyAvailability(installerType, apkArchitecture, patchesByName)

    override fun patchOf(bundleUid: Int, patchName: String) = patchesOf(bundleUid)[patchName]

    /** What the plan would have resolved on its own. */
    override fun defaultsOf(bundleUid: Int) = bundles.firstOrNull { it.uid == bundleUid }
        ?.patchSequence(allowIncompatible)
        ?.filter { it.defaultSelected(installerType, apkArchitecture) }
        ?.mapTo(mutableSetOf()) { it.name }

    override val setsPackageName get() = packageName

    override val hasSavedSelection get() = savedSelection.values.any { it.isNotEmpty() }

    override fun restoreSaved() {
        update(savedSelection)
        options = initialOptions
        panel.restored()
    }

    /** Patch schema of [bundleUid], which a copied selection is filtered against. */
    private fun patchesOf(bundleUid: Int) = patchesByName[bundleUid].orEmpty()

    /** Excludes the selection this item saves under, which a clone keeps apart from its app. */
    override fun loadCopyCandidates(targetBundleUid: Int) {
        panel.loadCandidates(
            scope = scope,
            targetPackageName = configurationKey,
            targetBundleUid = targetBundleUid,
            targetPatchNames = patchesOf(targetBundleUid).keys
        )
    }

    /**
     * Changes reach the plan only when the user confirms the editor, and the database only after
     * the run itself.
     */
    override fun applyCopy(candidate: CopySelectionCandidate) {
        val targetBundleUid = panel.copyTargetUid ?: return

        scope.launch {
            val copied = panel.resolveCopy(
                candidate = candidate,
                targetPatches = patchesOf(targetBundleUid)
            ) ?: return@launch

            replaceBundle(targetBundleUid, copied.patches)
            options = options.mergeBundleOptions(targetBundleUid, copied.options)
            panel.copied(copied.patches.size)
        }
    }

    override fun applySet(set: SelectionSetSummary) {
        scope.launch {
            val snapshot = panel.resolveSet(set, bundles)
            update(snapshot.patches)
            options = snapshot.options
            panel.applied(set)
        }
    }

    override fun saveSet(name: String) {
        panel.saveSet(scope, packageName, name, selection, options)
    }
}

/**
 * Screen-level wrapper around [BatchPatchCoordinator].
 *
 * The run itself lives in the coordinator on the application scope, so leaving and reopening
 * the batch screen keeps a queue going. This ViewModel only owns screen state such as which
 * item a file picker was opened for.
 */
class BatchPatcherViewModel(
    private val app: Application,
    private val messages: UserMessages,
    private val fs: Filesystem,
    private val pm: PM,
    private val coordinator: BatchPatchCoordinator,
    private val installedAppRepository: InstalledAppRepository,
    private val patchBundleRepository: PatchBundleRepository,
    private val savedConfiguration: SavedPatchConfiguration,
    private val sourceMuteRepository: SourceMuteRepository,
    private val downloadUrlResolver: DownloadUrlResolver,
    private val versionCatalog: AppVersionCatalog,
    private val localApkSources: LocalApkSources,
    private val prefs: PreferencesManager,
    private val homeAppButtonPrefs: HomeAppButtonPreferences,
    updateDelivery: UpdateNotificationDelivery,
    downloadedApkFinder: DownloadedApkFinder,
    rootInstaller: RootInstaller,
    /** Panel the editor docks under its list, with the sets kept for the app and the copies. */
    val editPanel: SelectionPanelController
) : ViewModel(), ApkDownloadHelperHost {
    val state = coordinator.state

    /** The sources, and what they declare for each app, which the queue's dialogs show. */
    val sources = patchBundleRepository.sources
    val appMetadata = patchBundleRepository.appMetadata

    /** Settings the queue screen reads, edited elsewhere. */
    val useExpertMode = prefs.useExpertMode
    val autoDownloadApkHelpers = prefs.autoDownloadApkHelpersInBatch

    /** Notification and tour prompts raised once the queue installs or saves an app. */
    val postPatchPrompts = PostPatchPrompts(prefs, updateDelivery, viewModelScope)

    /** Package the attach-APK picker was opened for, null when no picker is pending. */
    var attachTarget: String? by mutableStateOf(null)
        private set

    /**
     * Adds [targets] to the queue being prepared, so re-entering the screen with the same apps
     * changes nothing. A finished run is kept for its own apps and replaced for any others.
     */
    fun ensurePlan(targets: List<BatchTarget>) {
        // Two cards can stand for the same install, such as a mount and a renamed build of one
        // app, and the queue lists each install once
        val queued = targets.distinctBy { it.id }
        val current = state.value
        if (current?.phase == BatchPhase.FINISHED) {
            if (current.targets == queued) return
            coordinator.clear()
        }
        // A queue the screen re-enters with the same apps keeps what its pass already tried
        if (current == null || current.phase != BatchPhase.PREFLIGHT || !current.targets.containsAll(queued)) {
            resetAutoDownload()
        }
        coordinator.enqueue(queued)
    }

    fun requestAttach(packageName: String) {
        attachTarget = packageName
    }

    /**
     * Everything the APK availability dialog needs about one queued app: which versions the
     * sources cover, and what is already on the device to patch from.
     */
    data class ApkChoice(
        val item: BatchPatchItem,
        val recommended: AppTarget?,
        val compatible: List<BundledAppTarget>,
        val saved: SavedApkInfo?,
        val installed: InstalledApkInfo?,
        /** The unpatched version on the device, even where [installed] is no source to patch from. */
        val installedVersion: String?,
        val hasStockInstall: Boolean,
        /** Kept with its source, since sources share versions and the pick is one entry. */
        val selectedVersion: BundledAppTarget?,
        /** Sources the app is kept from, which the dialog says how to bring back. */
        val hiddenSources: Int
    )

    var apkChoice: ApkChoice? by mutableStateOf(null)
        private set

    /**
     * Opens the APK availability dialog, asking simple mode which source to patch from first the
     * way the single-app flow does: the source settles which versions are worth looking for.
     */
    fun beginApkChoice(item: BatchPatchItem) {
        // The user took over this app, so the pass does not ask for it again
        autoDownloadTried += item.id
        cancelAutoDownload()
        viewModelScope.launch {
            if (!prefs.useExpertMode.get()) {
                val choices = withContext(Dispatchers.IO) {
                    patchBundleRepository.simpleSourceChoices(item.packageName)
                }
                if (choices.size > 1) {
                    sourcePick = SourcePick(
                        item = item,
                        choices = choices,
                        versions = versionCatalog.loadedCompatibleVersions()[item.packageName].orEmpty()
                    )
                    return@launch
                }
            }
            showApkChoice(item, item.chosenBundleUid)
        }
    }

    /**
     * The availability dialog for [item], covering the versions of [bundleUid] alone when given.
     * Looking into the APKs on hand can take a while for an installed app, which is checked for
     * being the stock one, so the screen says it is busy meanwhile.
     */
    private suspend fun showApkChoice(item: BatchPatchItem, bundleUid: Int?) = whileProcessingApk {
        val allCompatible = versionCatalog.loadedCompatibleVersions()[item.packageName].orEmpty()
        val compatible = allCompatible.filter { it.bundleUid == bundleUid }.ifEmpty { allCompatible }
        // The version the newer version badge and the automatic pass name, out of every one shown
        val recommended = item.patchSourceTargets(compatible).recommendedEntry()
        val expertMode = prefs.useExpertMode.get()
        val device = withContext(Dispatchers.IO) {
            localApkSources.installed(item.packageName)
        }
        val choice = ApkChoice(
            item = item,
            recommended = recommended?.target,
            compatible = compatible,
            saved = withContext(Dispatchers.IO) { localApkSources.saved(item.packageName) },
            // The installed source is an expert-mode offer, and only for a version the
            // patches target: the two conditions the single-app flow puts on the button
            installed = device.apk.takeIf { expertMode }.patchableBy(compatible),
            installedVersion = device.version,
            hasStockInstall = device.hasStockInstall,
            selectedVersion = recommended,
            hiddenSources = patchBundleRepository.hiddenSourceCount(item.packageName)
        )

        // Takes over from the source question it may follow, which stays up until now
        sourcePick = null
        apkChoice = choice
    }

    fun selectApkVersion(target: BundledAppTarget) {
        apkChoice = apkChoice?.copy(selectedVersion = target)
    }

    fun cancelApkChoice() {
        apkChoice = null
    }

    /**
     * Keeps the APK already on hand, re-resolving in case the user switched between the two. The
     * question stays up until the answer is in, so the editor it may lead to takes over from it.
     */
    fun useApkSource(preferInstalled: Boolean) {
        val choice = apkChoice ?: return
        val resolution = coordinator.useSource(choice.item.id, preferInstalled)
        viewModelScope.launch { settleGivenApk(choice.item.id, resolution) }
    }

    /**
     * App the download instructions are open for, with the best URL known so far.
     *
     * The unfollowed search URL is published first and replaced once the redirect resolves,
     * which is what tells the dialog the destination is not known yet.
     */
    data class ApkSearch(
        val item: BatchPatchItem,
        val version: String?,
        val url: String,
        /**
         * Versions the sources cover, carried so a download helper can be told what else is
         * acceptable when the requested version is no longer offered anywhere.
         */
        val compatible: List<BundledAppTarget> = emptyList(),
        /**
         * True when the queue asked a helper for this APK on its own. Such a search has no
         * instructions dialog and is dropped by [stopAutoDownload] rather than left waiting.
         */
        val auto: Boolean = false,
        /** True once an automatic search was handed to a helper. */
        val launched: Boolean = false
    )

    var apkSearch: ApkSearch? by mutableStateOf(null)
        private set

    /** The source version the APK is searched at, which names the build and form factor the patches need. */
    private fun searchTarget(item: BatchPatchItem, version: String?, compatible: List<BundledAppTarget>) =
        compatible.firstOrNull {
            it.target.version == version && (item.chosenBundleUid == null || it.bundleUid == item.chosenBundleUid)
        }

    /** [version] is what the user picked in the availability dialog, not just the recommended one. */
    fun beginApkSearch(item: BatchPatchItem, version: String?) {
        // Read before the choice is dropped, which is where the covered versions were resolved
        val compatible = apkChoice?.takeIf { it.item.id == item.id }?.compatible.orEmpty()
        apkChoice = null
        val target = searchTarget(item, version, compatible)
        apkSearch = ApkSearch(
            item = item,
            version = version,
            url = downloadUrlResolver.apiSearchUrl(item.packageName, version, target),
            compatible = compatible
        )
        viewModelScope.launch {
            val resolved = withContext(Dispatchers.IO) {
                val uids = item.chosenBundleUid?.let(::listOf) ?: item.bundles.map { it.uid }
                val patchSources = patchBundleRepository.patchSourceHeaders(item.packageName, uids)
                downloadUrlResolver.resolve(item.packageName, version, patchSources, target)
            }
            // A search reopened meanwhile, for another version or a clone, waits on its own answer
            apkSearch = apkSearch?.takeIf { it.item.id == item.id && it.version == version }?.copy(url = resolved)
        }
    }

    fun cancelApkSearch() {
        apkSearch = null
    }

    /** A queued app the automatic pass would fetch an APK for, with the versions it may ask for. */
    private data class AutoDownloadCandidate(
        val item: BatchPatchItem,
        val newest: BundledAppTarget?,
        val compatible: List<BundledAppTarget>
    )

    /** What the automatic pass does next, worked out from the state of the screen. */
    private sealed interface AutoDownloadStep {
        data object Wait : AutoDownloadStep
        data object StartQueue : AutoDownloadStep
        data class Request(val candidate: AutoDownloadCandidate) : AutoDownloadStep
    }

    /** Queued apps the pass would fetch an APK for, in queue order, null until the catalog is read. */
    private var autoDownloadCandidates: List<AutoDownloadCandidate>? by mutableStateOf(null)

    /** Why the pass leaves each app it cannot fetch for, by item id, see [autoDownloadSkip]. */
    private var autoDownloadSkips by mutableStateOf(emptyMap<String, AutoDownload>())

    private var autoDownloadEnabled by mutableStateOf(false)

    /** Apps the pass already asked for or the user took over, so one download cannot repeat. */
    private var autoDownloadTried by mutableStateOf(emptySet<String>())

    /** True once the pass was stopped, until another queue is planned. */
    private var autoDownloadStopped by mutableStateOf(false)

    /** Whether a trusted helper can take an automatic request, null while helpers are looked up. */
    private var autoHelperAvailable: Boolean? by mutableStateOf(null)

    /** True while a Start press waits on the automatic downloads before the queue begins. */
    var autoStartPending by mutableStateOf(false)
        private set

    /** Whether Start goes through the automatic downloads at all. */
    private val autoDownloadRuns: Boolean
        get() = autoDownloadEnabled && autoHelperAvailable == true && !autoDownloadStopped

    /** Ids of the apps the pass is still to fetch an APK for. */
    private val pendingAutoDownloads: Set<String>
        get() = if (!autoDownloadRuns) emptySet() else autoDownloadCandidates.orEmpty()
            .mapNotNullTo(mutableSetOf()) { it.item.id.takeUnless { id -> id in autoDownloadTried } }

    private val hasAutoDownloadWork: Boolean
        get() = pendingAutoDownloads.isNotEmpty()

    /** Apps Start would leave behind, as nothing they could be patched from is on hand or on its way. */
    fun leftOut(current: BatchRunState): List<BatchPatchItem> {
        val pending = pendingAutoDownloads
        return current.items.filter { it.state.needsAttention && it.id !in pending }
    }

    /** Why the pass will not fetch an APK for [item], null where it will or there is nothing to say. */
    internal fun autoDownloadSkip(item: BatchPatchItem): AutoDownload? =
        autoDownloadSkips[item.id]?.takeIf { autoDownloadRuns }

    /** Whether Start has anything to do: apps ready to patch, or apps the pass can fetch an APK for. */
    fun canStart(current: BatchRunState): Boolean =
        current.phase == BatchPhase.PREFLIGHT && !autoStartPending &&
                (current.runnable.isNotEmpty() || hasAutoDownloadWork)

    /** Takes what the screen found out about the trusted helpers, null while it is still looking. */
    fun updateAutoHelperAvailability(available: Boolean?) {
        autoHelperAvailable = available
    }

    private fun nextAutoDownloadStep(): AutoDownloadStep {
        if (!autoStartPending) return AutoDownloadStep.Wait
        // A helper is an activity of its own, so the next app is asked for only once nothing
        // else holds the screen
        if (apkSearch != null || processingApk || attachTarget != null || apkChoice != null ||
            sourcePick != null || attachPrompt != null || edit != null
        ) {
            return AutoDownloadStep.Wait
        }
        if (!autoDownloadEnabled || autoDownloadStopped || autoHelperAvailable == false) {
            return AutoDownloadStep.StartQueue
        }
        val candidates = autoDownloadCandidates
        if (autoHelperAvailable == null || candidates == null) return AutoDownloadStep.Wait
        val next = candidates.firstOrNull { it.item.id !in autoDownloadTried }
            ?: return AutoDownloadStep.StartQueue
        return AutoDownloadStep.Request(next)
    }

    private fun requestAutoDownload(candidate: AutoDownloadCandidate) {
        val item = candidate.item
        val version = candidate.newest?.target?.version
        autoDownloadTried += item.id
        apkSearch = ApkSearch(
            item = item,
            version = version,
            url = downloadUrlResolver.apiSearchUrl(item.packageName, version, candidate.newest),
            compatible = candidate.compatible,
            auto = true
        )
    }

    /** Marks the automatic request as handed to a helper, so coming back cannot start it twice. */
    fun onAutoDownloadLaunched() {
        val search = apkSearch?.takeIf { it.auto } ?: return
        apkSearch = search.copy(launched = true)
    }

    /** Drops an automatic request the screen could not hand to a helper, leaving the app for the user. */
    fun cancelAutoDownload() {
        if (apkSearch?.auto == true) apkSearch = null
    }

    /** Ends the pass, leaving every app still waiting for a download to the user. */
    fun stopAutoDownload() {
        if (!autoStartPending && apkSearch?.auto != true) return
        cancelAutoDownload()
        autoStartPending = false
        autoDownloadStopped = true
        messages.show(R.string.batch_patch_auto_download_stopped)
    }

    private fun resetAutoDownload() {
        // A request already with a helper is left to finish
        if (apkSearch?.auto == true) return
        autoDownloadTried = emptySet()
        autoDownloadStopped = false
    }

    override fun onHelperDismissed() {
        if (apkSearch?.auto == true) stopAutoDownload()
    }

    /** App waiting for its downloaded file, null when nothing was sent to the browser. */
    var attachPrompt: BatchPatchItem? by mutableStateOf(null)
        private set

    /** The APK [attachPrompt] waits on, given to its app once the browser saved it. */
    val downloadedApk = DownloadedApkLookup(downloadedApkFinder, ::useDownloadedApk)

    /**
     * Hands the download page to the browser or the clipboard and leaves a prompt behind.
     *
     * The file picker deliberately waits for that prompt rather than opening straight away:
     * the browser is coming to the front at this moment, and Android does not let a
     * backgrounded app reliably start anything on top of it.
     */
    fun confirmApkSearch(handOff: (String) -> Boolean) {
        val search = apkSearch ?: return
        apkSearch = null
        if (handOff(search.url)) {
            attachPrompt = search.item
            downloadedApk.expect(search.item.packageName)
        } else {
            messages.show(R.string.sources_management_failed_to_open_url)
        }
    }

    fun dismissAttachPrompt() {
        attachPrompt = null
        downloadedApk.clear()
    }

    /** Gives the app [attachPrompt] waits on the APK found in the Download folder. */
    private fun useDownloadedApk(apk: DownloadedApk) {
        val item = attachPrompt ?: return
        dismissAttachPrompt()
        attachApk(item.id, Uri.fromFile(apk.file), fetched = false)
    }

    override val helperSignatureCheckAvailable: Boolean
        get() = apkSearch?.let {
            helperSignatureCheckAvailable(patchBundleRepository.appMetadata.value[it.item.packageName])
        } == true

    /**
     * Build the request for an APK download helper, describing the original APK of the queued app
     * the download instructions are open for.
     */
    override fun createApkDownloadHelperIntent(component: ComponentName): Intent? {
        val search = apkSearch ?: return null
        val packageName = search.item.packageName

        return createApkDownloadHelperRequest(
            component = component,
            callerPackage = app.packageName,
            packageName = packageName,
            appName = search.item.appName,
            versionName = search.version,
            compatible = search.compatible,
            metadata = patchBundleRepository.appMetadata.value[packageName],
            stockInstallRequired = search.item.useMount &&
                    search.item.source !is BatchApkSource.Installed,
            webSearchUrl = downloadUrlResolver.apiSearchUrl(
                packageName,
                search.version,
                searchTarget(search.item, search.version, search.compatible)
            ),
            fallbackWebUrl = downloadUrlResolver.webSearchUrl(packageName, search.version)
        )
    }

    /**
     * Takes the archive a helper downloaded for the queued app, which then goes through the same
     * package, version and signature checks an attached file does.
     */
    override fun onHelperApkReceived(uri: Uri) {
        val search = apkSearch ?: return
        apkSearch = null
        dismissAttachPrompt()
        attachApk(search.item.id, uri, fetched = search.auto)
    }

    override fun onHelperInstalledAppChosen(packageName: String) {
        val item = apkSearch?.item ?: return
        if (packageName != item.packageName) {
            // The helper answered about an app the queue never asked to patch
            messages.show(R.string.home_apk_helper_wrong_package)
            onHelperDismissed()
            return
        }

        apkSearch = null
        dismissAttachPrompt()
        // Re-resolved rather than taken on the helper's word: an installed app is only accepted
        // while it still looks like the stock one, see BatchPlanResolver
        val resolution = coordinator.useSource(item.id, preferInstalled = true)
        viewModelScope.launch { settleGivenApk(item.id, resolution) }
    }

    /**
     * True while the APKs on hand for a queued app are looked into, or one given to it is read and
     * the app resolved against it.
     */
    val processingApk get() = apkProcessingCount > 0

    // Counted rather than flagged, so APKs given one over another keep it up until the last is in
    private var apkProcessingCount by mutableIntStateOf(0)

    private suspend fun <T> whileProcessingApk(block: suspend () -> T): T {
        apkProcessingCount++
        try {
            return block()
        } finally {
            apkProcessingCount--
        }
    }

    /**
     * Waits for [itemId] to be resolved against the APK just given to it. When none of its
     * patches is selected, the editor opens next, as the single-app flow opens the selection after
     * the APK, so the app is not left for the user to find the editor for. Otherwise, the APK
     * question is closed, having waited for the answer.
     *
     * @param confirm whether the user chose the APK, which is then confirmed with a message.
     */
    private suspend fun settleGivenApk(itemId: String, resolution: Job?, confirm: Boolean = true) = whileProcessingApk {
        resolution?.join()
        // Another APK given to the app meanwhile settles all this itself
        if (resolution?.isCancelled == true) return@whileProcessingApk
        val item = state.value?.items?.firstOrNull { it.id == itemId }?.takeIf { resolution != null }
        // The card changes little for an APK of the version it already had, so the choice is confirmed
        if (confirm && item?.source != null) messages.show(R.string.batch_patch_apk_selected)
        if (item?.state == BatchItemState.NO_SELECTION && item.source != null) {
            openEdit(item)
        } else if (apkChoice?.item?.id == itemId) {
            apkChoice = null
        }
    }

    /** Patch selection editor for one queued app, null when none is open. */
    var edit: BatchPatchEdit? by mutableStateOf(null)
        private set

    /**
     * Opens the editor for [item], scoping the patch list to the exact APK version the queue
     * resolved so the user never sees patches that could not run against it anyway.
     */
    fun beginEdit(item: BatchPatchItem) {
        autoDownloadTried += item.id
        cancelAutoDownload()
        viewModelScope.launch { openEdit(item) }
    }

    private suspend fun openEdit(item: BatchPatchItem) {
        val source = item.source ?: return
        val bundles = patchBundleRepository
            .offeredBundleInfoFlow(item.packageName, source.version, source.versionCode) { source.formFactor() }
            .first()
            .filter { it.enabled }

        val opened = BatchPatchEdit(
            scope = viewModelScope,
            panel = editPanel,
            itemId = item.id,
            configurationKey = item.configurationKey,
            packageName = item.packageName,
            appName = item.appName,
            bundles = bundles,
            savedSelection = item.selection,
            changes = if (prefs.useExpertMode.get()) {
                savedConfiguration.changes(item.configurationKey, bundles, item.forceVersionMismatch)
            } else {
                PatchChanges()
            },
            initialOptions = item.options,
            // The plan was resolved against this app's install target, so the editor has to
            // lock patches by the same rules the run will be executed with
            installerType = installerTypeFor(item.useMount),
            // Read from the same APK the plan was resolved against, so an edit answers the
            // architecture rules with what the run will hand the patcher
            apkArchitecture = source.apkArchitecture(),
            // Same rule the plan was resolved with, see BatchPlanResolver
            allowIncompatible = item.forceVersionMismatch
        )

        // Takes over from the APK question it may follow, which stays up until now
        apkChoice = null
        edit = opened
    }

    fun cancelEdit() {
        edit = null
        editPanel.close()
    }

    /** The source question simple mode answers before an APK is chosen for one queued app. */
    data class SourcePick(
        val item: BatchPatchItem,
        val choices: List<Pair<PatchBundleInfo.Scoped, Set<String>>>,
        val versions: List<BundledAppTarget>
    )

    var sourcePick: SourcePick? by mutableStateOf(null)
        private set

    fun cancelSourcePick() {
        sourcePick = null
    }

    /**
     * Patches the app from [bundleUid] and moves on to its APK. [rememberChoice] keeps the app
     * from the other sources the same way the single-app question does. The question stays up
     * until the APK one takes over from it.
     */
    fun pickSource(bundleUid: Int, rememberChoice: Boolean) {
        val pick = sourcePick ?: return
        coordinator.chooseSource(pick.item.id, bundleUid)
        viewModelScope.launch {
            if (rememberChoice) {
                val offered = pick.choices.mapTo(mutableSetOf()) { [bundle, _] -> bundle.uid }
                sourceMuteRepository.keepOnly(pick.item.packageName, bundleUid, offered)
            }
            showApkChoice(pick.item, bundleUid)
        }
    }

    fun applyEdit() {
        val current = edit ?: return
        coordinator.updateSelection(current.itemId, current.selection, current.options)
        edit = null
        editPanel.close()
    }

    /**
     * Copies the picked APK into the manager's private storage before handing it to the
     * resolver, because the content URI is not readable once the picker session ends.
     */
    fun onApkPicked(uri: Uri?) {
        val itemId = attachTarget
        attachTarget = null
        if (uri == null || itemId == null) return
        attachApk(itemId, uri, fetched = false)
    }

    /**
     * Gives [itemId] the APK at [uri]. One [fetched] by the automatic pass is dropped where it leaves
     * nothing to patch, see [BatchPatchCoordinator.attachFetchedApk].
     */
    private fun attachApk(itemId: String, uri: Uri, fetched: Boolean) {
        viewModelScope.launch {
            whileProcessingApk {
                val file = withContext(Dispatchers.IO) { copyToWorkspace(uri) }
                if (file == null) {
                    messages.show(R.string.home_invalid_apk_io_error)
                    return@whileProcessingApk
                }
                if (!fetched) {
                    settleGivenApk(itemId, coordinator.attachApk(itemId, file))
                    return@whileProcessingApk
                }
                val resolution = coordinator.attachFetchedApk(itemId, file)
                resolution?.join()
                val item = state.value?.items?.firstOrNull { it.id == itemId }
                if (resolution?.isCancelled == false && (item?.source as? BatchApkSource.UserFile)?.file != file) {
                    // The automatic pass moves on through the queue, so the message names its app
                    messages.show(R.string.batch_patch_auto_download_kept, item?.appName.orEmpty())
                } else {
                    // Nobody chose this APK, the card updating is all the pass needs to show
                    settleGivenApk(itemId, resolution, confirm = false)
                }
            }
        }
    }

    fun toggleExcluded(itemId: String) = coordinator.toggleExcluded(itemId)

    /** Whether the device can mount builds, which is when the install target is worth asking about. */
    val canMount = rootInstaller.isDeviceRooted()

    fun setInstallTarget(itemId: String, useMount: Boolean) = coordinator.setInstallTarget(itemId, useMount)

    /**
     * Accepts an unsupported version. Confirmed with a message because the card only drops its
     * notice, which does not say what was just taken on.
     */
    fun forceVersion(itemId: String) {
        coordinator.forceVersion(itemId)
        messages.show(R.string.batch_patch_force_version_done)
    }

    /**
     * Accepts an APK signed by someone the sources do not vouch for. Confirmed with a message for
     * the same reason as [forceVersion].
     */
    fun acceptUnverifiedSignature(itemId: String) {
        coordinator.acceptUnverifiedSignature(itemId)
        messages.show(R.string.batch_patch_accept_signature_done)
    }

    /** Deselects what [item] has picked for other versions of the app, as the editor would. */
    fun deselectOtherVersions(item: BatchPatchItem) =
        coordinator.updateSelection(item.id, item.selectionForVersion(), item.options)

    fun setPolicy(policy: BatchInstallPolicy) = coordinator.setPolicy(policy)

    fun markAutoInstallStarted() = coordinator.markAutoInstallStarted()

    private fun markInstalled(itemId: String, installedPackageName: String) =
        coordinator.markInstallResult(
            itemId = itemId,
            outcome = BatchInstallOutcome.INSTALLED,
            installedPackageName = installedPackageName
        )

    private fun markInstallFailed(itemId: String, message: String?) =
        coordinator.markInstallResult(itemId, BatchInstallOutcome.FAILED, message)

    /** Launches an app the summary just installed. */
    fun openApp(packageName: String) {
        pm.launch(packageName)
    }

    /** Starts the queue, first fetching the APKs the automatic pass finds missing or behind. */
    fun start() {
        if (autoStartPending) return
        if (hasAutoDownloadWork) autoStartPending = true else coordinator.start()
    }

    fun cancel() {
        cancelAutoDownload()
        autoStartPending = false
        coordinator.cancel()
    }

    fun keep() = coordinator.keep()

    fun clear() {
        cancelAutoDownload()
        autoStartPending = false
        coordinator.clear()
    }

    fun retryUnfinished() = coordinator.retryUnfinished()

    /**
     * What installs each patched app of [state] still to be installed, by item. Apps already on
     * the device drop out, so "Install all" means what is left and a card that is done stops
     * offering the button.
     *
     * Keyed by item rather than by package: an app queued in several cloned copies produces one
     * request per copy, and they all share the package name they were cloned from.
     */
    fun installRequests(state: BatchRunState?): Map<String, InstallQueueRequest> =
        state?.patchedItems.orEmpty().mapNotNull { item ->
            if (item.installOutcome == BatchInstallOutcome.INSTALLED) return@mapNotNull null
            val file = item.patchedBuild?.file ?: return@mapNotNull null
            item.id to InstallQueueRequest(
                file = file,
                appName = item.shownName,
                originalPackageName = item.packageName,
                builtForMount = item.useMount,
                onPersistApp = { packageName, installType ->
                    persistInstalled(item, packageName, installType)
                },
                onInstalled = { installedPackage ->
                    markInstalled(item.id, installedPackage)
                    installedAppRepository.notifyAppStateChanged(installedPackage)
                },
                onFailed = { message -> markInstallFailed(item.id, message) }
            )
        }.toMap()

    /**
     * Records the [InstallType] of a patched app once it is installed from the summary,
     * replacing the SAVED record the queue may have written after patching.
     */
    private suspend fun persistInstalled(
        item: BatchPatchItem,
        installedPackageName: String,
        installType: InstallType
    ): Boolean = withContext(Dispatchers.IO) {
        val build = item.patchedBuild ?: return@withContext false
        val version = build.exportData.appVersion
            ?: item.version
            ?: return@withContext false

        installedAppRepository.recordPatchedBuild(
            apk = build.file,
            currentPackageName = installedPackageName,
            originalPackageName = item.packageName,
            isClone = item.producesCloneAs(installedPackageName),
            version = version,
            installType = installType,
            patchSelection = item.selection
        )
        true
    }

    // Last in the class, as the pass reads state declared all over it
    init {
        viewModelScope.launch {
            prefs.autoDownloadApkHelpersInBatch.flow.collect { autoDownloadEnabled = it }
        }
        viewModelScope.launch {
            combine(
                state,
                versionCatalog.compatibleVersions,
                patchBundleRepository.appMetadata,
                homeAppButtonPrefs.ignoredVersions,
                installedAppRepository.getAll()
            ) { current, catalog, metadata, ignored, installs ->
                val allowUnverifiable = prefs.autoDownloadUnverifiableApkHelpers.get()
                val candidates = mutableListOf<AutoDownloadCandidate>()
                val skips = mutableMapOf<String, AutoDownload>()
                current?.takeIf { it.phase == BatchPhase.PREFLIGHT }?.items.orEmpty().forEach { item ->
                    val compatible = item.patchSourceTargets(catalog[item.packageName].orEmpty())
                    val newest = compatible.recommendedEntry()
                    when (val decision = item.autoDownload(
                        newest = newest,
                        canVerifySignature = helperSignatureCheckAvailable(metadata[item.packageName]),
                        ignoredVersion = ignored[item.packageName],
                        patchedVersion = installs.replacedBy(item.id)
                            .maxOfWithOrNull(Comparator(::compareVersions)) { it.version },
                        allowUnverifiable = allowUnverifiable
                    )) {
                        AutoDownload.FETCH -> candidates += AutoDownloadCandidate(item, newest, compatible)
                        AutoDownload.SKIP -> Unit
                        // Worth telling only where a download would have helped: an app that
                        // cannot run, or one patched from an older version
                        else -> if (item.state.needsAttention || item.newerVersion != null) {
                            skips[item.id] = decision
                        }
                    }
                }
                candidates to skips
            }.collect { [candidates, skips] ->
                autoDownloadCandidates = candidates
                autoDownloadSkips = skips
            }
        }
        viewModelScope.launch {
            snapshotFlow { nextAutoDownloadStep() }.collect { step ->
                when (step) {
                    AutoDownloadStep.Wait -> Unit
                    AutoDownloadStep.StartQueue -> {
                        autoStartPending = false
                        coordinator.start()
                    }
                    is AutoDownloadStep.Request -> requestAutoDownload(step.candidate)
                }
            }
        }
    }

    private fun copyToWorkspace(uri: Uri): File? = try {
        uri.copyApkInto(fs.uiTempDir, "batch_input", app.contentResolver)
    } catch (e: Exception) {
        Log.e(LOG_TAG, "Failed to copy attached APK", e)
        null
    }
}
