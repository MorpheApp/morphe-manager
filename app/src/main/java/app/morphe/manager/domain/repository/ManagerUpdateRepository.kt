/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.repository

import app.morphe.manager.data.platform.Filesystem
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.network.api.ReleaseAPI
import app.morphe.manager.network.dto.AppUpdateCheck
import app.morphe.manager.network.dto.ReleaseAsset
import app.morphe.manager.network.service.AssetDownloader
import app.morphe.manager.util.requireCompleteZip
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * Single source of truth for the available Morphe Manager update.
 *
 * The home banner, the update screen and the background worker resolve the same asset here,
 * so every surface announces and downloads exactly the release the others resolved.
 */
class ManagerUpdateRepository(
    private val releaseAPI: ReleaseAPI,
    private val assetDownloader: AssetDownloader,
    private val prefs: PreferencesManager,
    fs: Filesystem,
) {
    /**
     * Where [download] stages the update for the installer. The directory is wiped on every
     * process start, so the file does not outlive the process that downloaded it.
     */
    val downloadedApk: File = fs.tempDir.resolve("updater.apk")

    /**
     * What the last check came back with, or null before the first one. It tells a manager that
     * is up to date from one whose check failed.
     */
    val lastCheck: StateFlow<AppUpdateCheck?>
        field = MutableStateFlow<AppUpdateCheck?>(null)

    // Outlives the caller that started a check, so callers sharing it are not left waiting on
    // a request canceled by whichever of them went away first
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Guards the in-flight checks so a pull-to-refresh and an opening screen share one network
    // round trip instead of racing each other. Keyed by channel: a check for the channel the
    // user just left cannot answer for the new one
    private val refreshMutex = Mutex()
    private val inFlight = mutableMapOf<Boolean, Deferred<ReleaseAsset?>>()

    // The channel of the latest request, the only one whose answer is still worth publishing
    private var requestedPrereleases: Boolean? = null

    private class Resolved(val prereleases: Boolean, val at: Long, val check: AppUpdateCheck) {
        val update: ReleaseAsset? get() = (check as? AppUpdateCheck.Available)?.asset
    }

    @Volatile
    private var resolved: Resolved? = null

    /**
     * Re-checks for an update on the current channel and publishes the result.
     *
     * Returns null both when the app is up to date and when the check failed, which
     * [ReleaseAPI.checkAppUpdate] tells apart.
     */
    suspend fun refresh(): ReleaseAsset? = awaitFetch(prefs.useManagerPrereleases.get())

    /** Returns the cached update if a check on the current channel resolved one, otherwise checks now. */
    suspend fun getOrRefresh(): ReleaseAsset? {
        val prereleases = prefs.useManagerPrereleases.get()
        return resolved?.takeIf { it.prereleases == prereleases }?.update ?: awaitFetch(prereleases)
    }

    /**
     * Resolves the update without repeating a check that just ran. Opening the manager asks for it
     * from more than one place at once - the home screen and the notification the app was launched
     * from - and every check is a round trip announcing the same release. Callers that arrive while
     * one is in flight await it; those arriving right after it resolved reuse its result, unless it failed,
     * as a retry is then worth a request. Both hold only within one channel, so switching it always
     * reaches the network.
     */
    private suspend fun awaitFetch(prereleases: Boolean): ReleaseAsset? {
        val pending = refreshMutex.withLock {
            requestedPrereleases = prereleases
            val last = resolved
            if (last != null && last.prereleases == prereleases && last.check != AppUpdateCheck.Failed &&
                System.currentTimeMillis() - last.at < RESULT_REUSE_WINDOW_MILLIS
            ) {
                return last.update
            }
            inFlight.getOrPut(prereleases) {
                scope.async {
                    try {
                        fetch(prereleases)
                    } finally {
                        refreshMutex.withLock { inFlight -= prereleases }
                    }
                }
            }
        }
        return pending.await()
    }

    private suspend fun fetch(prereleases: Boolean): ReleaseAsset? {
        val check = releaseAPI.checkAppUpdate(prereleases)
        val result = Resolved(prereleases, System.currentTimeMillis(), check)
        refreshMutex.withLock {
            // A slower check for the previous channel must not overwrite the current one's answer
            if (prereleases == requestedPrereleases) {
                resolved = result
                lastCheck.value = check
            }
        }
        return result.update
    }

    /**
     * Downloads [release] to [downloadedApk], which the installer is never handed as an error
     * page or a cut short APK.
     */
    suspend fun download(release: ReleaseAsset, onProgress: (bytesRead: Long, contentLength: Long?) -> Unit) =
        withContext(Dispatchers.IO) {
            // Routed through AssetDownloader so the manager update survives a blocked GitHub the
            // same way patch bundles do
            assetDownloader.downloadToFile(release.downloadUrl, downloadedApk, onProgress)
            downloadedApk.requireCompleteZip("Downloading manager update")
        }

    /** Whether [downloadedApk] is still on disk and holds anything worth installing. */
    fun hasDownloadedApk() = downloadedApk.exists() && downloadedApk.length() > 0

    private companion object {
        // Long enough to cover the checks a single app launch fans out, short enough that a
        // pull-to-refresh moments later still reaches the network
        const val RESULT_REUSE_WINDOW_MILLIS = 15_000L
    }
}
