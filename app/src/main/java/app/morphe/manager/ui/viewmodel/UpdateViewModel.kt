/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 *
 * Original hard forked code:
 * https://github.com/Jman-Github/Universal-ReVanced-Manager/blob/597b3173a004f5a9aae54326046dd7fd4c5b7777/app/src/main/java/app/revanced/manager/ui/viewmodel/UpdateViewModel.kt
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.manager.ui.viewmodel

import android.app.Application
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.morphe.manager.BuildConfig
import app.morphe.manager.R
import app.morphe.manager.data.platform.NetworkInfo
import app.morphe.manager.domain.apk.KeyConflict
import app.morphe.manager.domain.apk.PM
import app.morphe.manager.domain.installer.ApkInstaller
import app.morphe.manager.domain.installer.InstallCancelledException
import app.morphe.manager.domain.installer.InstallResult
import app.morphe.manager.domain.installer.InstallerManager
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.domain.repository.ManagerUpdateRepository
import app.morphe.manager.network.api.ReleaseAPI
import app.morphe.manager.network.dto.AppUpdateCheck
import app.morphe.manager.network.dto.ReleaseAsset
import app.morphe.manager.notification.OngoingContent
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.notification.reportingFailure
import app.morphe.manager.service.ForegroundWork
import app.morphe.manager.ui.model.UpdateDownload
import app.morphe.manager.util.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import java.io.File

/** What ended an attempt to update, with the [keys] when the installed manager is signed unlike the update. */
data class UpdateFailure(val message: String, val keys: KeyConflict? = null)

/**
 * Drives the manager self-update, from the release lookup down to handing the APK to an
 * installer. Must live as a single instance shared by every screen that shows update or
 * changelog UI, so they all show the same attempt.
 */
class UpdateViewModel(
    private val app: Application,
    private val messages: UserMessages,
    private val releaseAPI: ReleaseAPI,
    private val managerUpdateRepository: ManagerUpdateRepository,
    private val networkInfo: NetworkInfo,
    private val prefs: PreferencesManager,
    private val installerManager: InstallerManager,
    private val apkInstaller: ApkInstaller,
    private val pm: PM,
    private val foregroundWork: ForegroundWork
) : ViewModel() {
    var download by mutableStateOf(UpdateDownload())
        private set
    var showInternetCheckDialog by mutableStateOf(false)
    var state by mutableStateOf(State.CAN_DOWNLOAD)
        private set

    /** Whether the download is held up by the device being offline. */
    val waitingForNetwork: StateFlow<Boolean> = networkInfo
        .offlineWhile(snapshotFlow { state == State.DOWNLOADING })
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** What ended the last download or install, until the next one starts. */
    var failure by mutableStateOf<UpdateFailure?>(null)
        private set

    // The screen shows how an update ended by itself, and a message would only cover its buttons
    private var isScreenShown = false

    // Release info for the changelog screen
    var releaseInfo: ReleaseAsset? by mutableStateOf(null)
        private set

    // True while an update check is in flight, so the screen can tell a check that is still
    // resolving apart from one that resolved to nothing
    var isCheckingForUpdate by mutableStateOf(true)
        private set

    // Releases the changelog opens with, newest first: those an available update brings,
    // then the installed version with the rest of its pre-release cycle. Null until loaded
    var changelogEntries: List<ChangelogEntry>? by mutableStateOf(null)
        private set

    // Why the releases above could not be loaded, shown by the screen in their place
    var changelogError: Throwable? by mutableStateOf(null)
        private set

    // How many of the changelog entries lead the list as newer than the installed version
    var newReleaseCount by mutableIntStateOf(0)
        private set
    private var changelogJob: Job? = null

    // Older changelog entries, loaded once a changelog is scrolled to its end. Reset on
    // leaving the screen so the next opening starts from the releases it was opened for
    var olderManagerEntries: List<ChangelogEntry>? by mutableStateOf(null)
        private set
    var isLoadingOlderEntries by mutableStateOf(false)
        private set
    // Set when the last load failed, so the list offers a retry rather than loading again by itself
    var olderEntriesFailed by mutableStateOf(false)
        private set

    // Parsed CHANGELOG.md per branch (false = main, true = dev). Shared across all loaders
    // and the older-entries expander to avoid duplicate fetches inside one VM lifetime
    private val managerEntriesCache = mutableMapOf<Boolean, List<ChangelogEntry>>()

    private var job: Job? = null

    init {
        viewModelScope.launch {
            managerUpdateRepository.lastCheck.collect { check ->
                when (check) {
                    is AppUpdateCheck.Available -> onRelease(check.asset)
                    AppUpdateCheck.UpToDate -> onRelease(null)
                    AppUpdateCheck.Failed, null -> Unit
                }
            }
        }
    }

    /** Turns to the [release] the last check found, unless an attempt at an older one is under way. */
    private fun onRelease(release: ReleaseAsset?) {
        if (release?.version == releaseInfo?.version) return
        if (state == State.DOWNLOADING || state == State.INSTALLING) return
        releaseInfo = release
        failure = null
        // Whatever was downloaded is of the release before it
        state = State.CAN_DOWNLOAD
        if (isScreenShown) loadChangelog()
    }

    /** Looks for the update when its screen first opens, so one only watching the state costs no request. */
    fun onScreenShown() {
        isScreenShown = true
        if (job == null) job = resolveUpdate()
        loadChangelog()
    }

    /** Drops the older releases, so the screen reopens on the ones it starts with. */
    fun onScreenHidden() {
        isScreenShown = false
        resetOlderManagerEntries()
    }

    /**
     * Resolves the available update through [ManagerUpdateRepository] so the screen shows the
     * same release the home banner announced.
     */
    private fun resolveUpdate() = viewModelScope.launch {
        isCheckingForUpdate = true
        try {
            messages.reportingFailure(R.string.failed_to_download_update, "Failed to download Morphe Manager") {
                onRelease(managerUpdateRepository.getOrRefresh())
            }
        } finally {
            isCheckingForUpdate = false
        }
    }

    /**
     * Re-runs the update check. Offered when the check resolved nothing, which happens while
     * a release is announced but its APK is still uploading.
     */
    fun retryUpdateCheck() {
        if (isCheckingForUpdate) return
        job = resolveUpdate()
    }

    fun downloadUpdate(ignoreInternetCheck: Boolean = false) = viewModelScope.launch {
        val release = releaseInfo ?: return@launch
        if (prefs.autoUpdates.get().sparesMobileData && networkInfo.isMetered() && !ignoreInternetCheck) {
            showInternetCheckDialog = true
            return@launch
        }

        failure = null
        download = UpdateDownload()
        state = State.DOWNLOADING

        // Held in the foreground, since the system ends a process left without one once the user walks away
        val title = app.getText(R.string.downloading_manager_update)
        val hold = foregroundWork.hold(OngoingContent(title))
        val shownProgress = launch {
            snapshotFlow { download.fraction?.let { (it * 100).toInt() } }.collect {
                hold.update(OngoingContent(title, percent = it))
            }
        }
        try {
            managerUpdateRepository.download(release) { bytesRead, contentLength ->
                download = UpdateDownload(bytesRead, contentLength ?: 0L)
            }
            shownProgress.cancel()
            installUpdate().join()
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            Log.e(LOG_TAG, "Failed to download update", error)
            failDownload(app.getString(R.string.failed_to_download_update, error.simpleMessage()))
        } finally {
            shownProgress.cancel()
            hold.close()
        }
    }

    /** Repeats the step the last attempt ended on. */
    fun retryUpdate() = if (state == State.FAILED) installUpdate() else downloadUpdate()

    fun installUpdate() = viewModelScope.launch {
        failure = null

        // The download is staged in a directory that is wiped on every process start, so an
        // install started from a screen that outlived it has nothing left to hand over
        if (!managerUpdateRepository.hasDownloadedApk()) {
            failDownload(app.getString(R.string.update_download_missing))
            return@launch
        }

        val apk = managerUpdateRepository.downloadedApk
        // Set before the plan is resolved, which leaves the main thread free for a second tap on the button
        state = State.INSTALLING
        // Asks Shizuku, Dhizuku or root whether it can install, so this stays off the main thread
        val plan = withContext(Dispatchers.IO) {
            installerManager.resolvePlanWithStatus(apk, app.packageName).plan
        }

        (plan as? InstallerManager.InstallPlan.External)?.let {
            messages.show(R.string.installer_external_launched, it.installerLabel)
        }
        try {
            foregroundWork.hold(OngoingContent(app.getText(R.string.installing_manager_update))).use {
                handleInstallResult(apkInstaller.install(plan, apk, app.packageName), apk)
            }
        } catch (_: InstallCancelledException) {
            state = State.CAN_INSTALL
        } catch (error: Exception) {
            // A screen torn down mid-install cancels the wait, which is no failed install
            if (error is CancellationException) throw error
            failInstall(error.simpleMessage().orEmpty())
        }
    }

    /** Ends the attempt in [State.FAILED], telling [userMessage] in place of [message] outside its screen. */
    private fun failInstall(
        message: String,
        keys: KeyConflict? = null,
        userMessage: String = app.getString(R.string.install_app_fail, message)
    ) {
        failure = UpdateFailure(message, keys)
        state = State.FAILED
        showOutsideScreen(userMessage)
    }

    /** Offers to start a download over that has left nothing to install. */
    private fun failDownload(message: String) {
        failure = UpdateFailure(message)
        download = UpdateDownload()
        state = State.CAN_DOWNLOAD
        showOutsideScreen(message)
    }

    private fun showOutsideScreen(message: String) {
        if (!isScreenShown) messages.show(message)
    }

    private suspend fun handleInstallResult(result: InstallResult, apk: File) {
        // Asked only once Android refused, as a device with its signature check turned off installs it
        val keys = if (result is InstallResult.Conflict || result is InstallResult.Failure) {
            withContext(Dispatchers.IO) { pm.keyConflict(app.packageName, apk) }
        } else null
        if (keys != null) {
            failInstall(
                app.getString(
                    R.string.manager_update_key_conflict,
                    app.settingsPath(R.string.settings_section_backup),
                    MORPHE_WEBSITE_HOST
                ),
                keys = keys,
                userMessage = app.getString(R.string.install_update_manager_failed)
            )
            return
        }

        when (result) {
            InstallResult.Success -> {
                state = State.SUCCESS
                showOutsideScreen(app.getString(R.string.install_app_success))
            }
            is InstallResult.Conflict -> failInstall(result.message ?: app.getString(R.string.installer_hint_generic))
            is InstallResult.Failure -> failInstall(result.message ?: app.getString(R.string.patcher_unknown_error))
            is InstallResult.Unconfirmed -> {
                val timedOut = app.getString(R.string.installer_external_timeout, result.installerLabel)
                failInstall(timedOut, userMessage = timedOut)
            }
        }
    }

    override fun onCleared() {
        // The staged APK is deliberately left behind: an installer launched from here may still
        // be reading it, and Filesystem clears the directory on the next process start anyway
        job?.cancel()
    }

    /**
     * Loads the releases the changelog opens with: those newer than the installed version
     * when an update is available, then the installed version itself. On a pre-release build the
     * installed version brings along every dev entry down to the last stable release, which ends
     * the list as the one they build on, the way the patches changelog ends its dev releases.
     *
     * Runs again once the update check resolves, so a screen opened before then catches up.
     */
    fun loadChangelog() {
        changelogJob?.cancel()
        // A retry after a failure shows the list loading again rather than the error it replaces
        if (changelogError != null) {
            changelogError = null
            changelogEntries = null
        }
        changelogJob = viewModelScope.launch {
            try {
                val installedVersion = BuildConfig.VERSION_NAME.normalizeVersion()
                val release = releaseInfo

                // Use the dev branch if EITHER the installed version is a dev build OR the available
                // update is a pre-release. Without this, a stable user who has "Use pre-releases"
                // enabled would fetch CHANGELOG.md from main, which doesn't contain dev entries,
                // causing entriesNewerThan() to return an empty list even though a newer dev version
                // is available and its changelog lives on the dev branch
                val targetIsPrerelease = release?.version?.contains('-') == true
                val forDevBranch = releaseAPI.isDevBuild || targetIsPrerelease
                val entries = managerEntriesCache.getOrPut(forDevBranch) {
                    releaseAPI.fetchManagerChangelog(forDevBranch = forDevBranch)
                }

                val newer = if (release == null) emptyList() else {
                    val newerThanInstalled = ChangelogParser.entriesNewerThan(entries, installedVersion)
                    // Strip pre-release entries when on stable channel - main CHANGELOG.md
                    // contains merged pre-release entries that stable users should not see
                    val filtered = if (forDevBranch) newerThanInstalled else newerThanInstalled.filter { !it.isPrerelease }
                    // Right after a release the raw CDN can still serve a CHANGELOG.md that predates
                    // it, so fall back to the notes the release itself carries rather than show nothing
                    filtered.ifEmpty { listOfNotNull(releaseNotesEntry()) }
                }

                val installedIndex = entries.indexOfFirst { it.version.normalizeVersion() == installedVersion }
                val installed = when {
                    installedIndex < 0 -> emptyList()
                    entries[installedIndex].isPrerelease -> {
                        val devRun = entries.drop(installedIndex).takeWhile { it.isPrerelease }
                        // Ends on the stable release the run was built on, as the patches changelog does
                        devRun + listOfNotNull(entries.getOrNull(installedIndex + devRun.size))
                    }
                    else -> listOf(entries[installedIndex])
                }

                val shownVersions = newer.map { it.version.normalizeVersion() }.toSet()
                changelogEntries = newer + installed.filter { it.version.normalizeVersion() !in shownVersions }
                newReleaseCount = newer.size
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The screen shows the failure in place of the list, with its retry
                Log.e(LOG_TAG, "Failed to load changelog", e)
                changelogError = e
            }
        }
    }

    /**
     * Builds a changelog entry from the release notes attached to the update.
     * The leading version heading is dropped because the entry header already shows it.
     */
    private fun releaseNotesEntry(): ChangelogEntry? {
        val release = releaseInfo ?: return null
        val lines = release.description.trim().lines()
        val body = if (lines.firstOrNull()?.trimStart()?.startsWith("# ") == true) lines.drop(1) else lines
        val notes = body.joinToString("\n").trim()

        return if (notes.isBlank()) null else ChangelogEntry(
            version = release.version.normalizeVersion(),
            date = release.createdAt.toLocalDate().toString(),
            content = notes
        )
    }

    /**
     * Loads older stable changelog entries on demand. Always reads from main; older history
     * is the stable release timeline by definition, regardless of which channel the user is
     * currently on. Versions already shown above (via [changelogEntries]) are filtered out so
     * the list gains new content only.
     * Idempotent: repeat calls while loading or after a successful load are a no-op.
     */
    // Canceled when the screen closes, so a load finishing late never fills the next opening
    private var olderEntriesJob: Job? = null

    fun loadOlderManagerEntries() {
        if (isLoadingOlderEntries || olderManagerEntries != null) return
        isLoadingOlderEntries = true
        olderEntriesFailed = false
        val exclude = changelogEntries.orEmpty()
            .map { it.version.normalizeVersion() }
            .toSet()
        // On the main thread like loadChangelog, the only other user of the cache
        olderEntriesJob = viewModelScope.launch {
            try {
                val entries = managerEntriesCache.getOrPut(false) {
                    releaseAPI.fetchManagerChangelog(forDevBranch = false)
                }
                olderManagerEntries = entries.filter {
                    it.version.normalizeVersion() !in exclude && !it.isPrerelease
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The list itself shows the failure next to its retry, so no message on top
                Log.e(LOG_TAG, "Failed to load older releases", e)
                olderEntriesFailed = true
            } finally {
                isLoadingOlderEntries = false
            }
        }
    }

    private fun resetOlderManagerEntries() {
        olderEntriesJob?.cancel()
        olderManagerEntries = null
        isLoadingOlderEntries = false
        olderEntriesFailed = false
    }

    enum class State(@param:StringRes val title: Int) {
        CAN_DOWNLOAD(R.string.update_available),
        DOWNLOADING(R.string.downloading_manager_update),
        CAN_INSTALL(R.string.ready_to_install_update),
        INSTALLING(R.string.installing_manager_update),
        FAILED(R.string.install_update_manager_failed),
        SUCCESS(R.string.update_completed)
    }
}
