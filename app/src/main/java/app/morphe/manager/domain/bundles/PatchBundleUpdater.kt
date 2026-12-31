/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.bundles

import android.util.Log
import app.morphe.manager.R
import app.morphe.manager.data.platform.NetworkInfo
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.domain.repository.BlocklistRepository
import app.morphe.manager.network.utils.APIError
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.patcher.patch.PatchBundleIncompleteException
import app.morphe.manager.util.*
import io.ktor.client.plugins.ResponseException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds

/**
 * Brings the remote sources up to date. One pass runs at a time, as two updates of a source share
 * its staging file, and what is asked for meanwhile follows it as one more.
 *
 * @param unnamed The name of a source whose bundle gave it none yet.
 * @param sources The remote sources there are now.
 * @param install Takes over what was downloaded.
 */
class PatchBundleUpdater(
    private val scope: CoroutineScope,
    private val messages: UserMessages,
    private val networkInfo: NetworkInfo,
    private val prefs: PreferencesManager,
    private val blocklist: BlocklistRepository,
    private val unnamed: String,
    private val sources: () -> List<RemotePatchBundle>,
    private val install: suspend (Map<RemotePatchBundle, PatchBundleDownloadResult>) -> Unit
) {
    private val _progress = MutableStateFlow<BundleUpdateProgress?>(null)

    /** How the running update is getting on, or how the last one ended for as long as that is shown. */
    val progress: StateFlow<BundleUpdateProgress?> = _progress.asStateFlow()

    private val _fetchErrors = MutableStateFlow<Map<Int, Throwable>>(emptyMap())

    /** Why the last update of each source failed, for those it did. */
    val fetchErrors: StateFlow<Map<Int, Throwable>> = _fetchErrors.asStateFlow()

    private val _pendingUpdates = MutableStateFlow<Map<Int, String>>(emptyMap())

    /**
     * Sources a check found an update for and left it to the user to download, see
     * [PreferencesManager.autoUpdates], each with the version waiting. A source leaves it once
     * it is updated.
     */
    val pendingUpdates: StateFlow<Map<Int, String>> = _pendingUpdates.asStateFlow()

    private val _activeUids = MutableStateFlow<Set<Int>>(emptySet())

    /** The sources the running update covers. */
    val activeUids: StateFlow<Set<Int>> = _activeUids.asStateFlow()

    private val jobMutex = Mutex()
    private var job: Job? = null
    private var activeRequest: BundleUpdateRequest? = null
    private val pendingRequests = mutableListOf<BundleUpdateRequest>()

    private val stateMutex = Mutex()

    @Volatile
    private var canceledUids: Set<Int> = emptySet()

    /** The download of each source that has one running. */
    private val downloads = ConcurrentHashMap<Int, Job>()

    /** Takes down the result of the last update, see [showFinished]. */
    private var autoClearJob: Job? = null

    /** Forgets why the updates of [uids] failed. */
    fun forgetErrors(uids: Set<Int>) = _fetchErrors.update { it - uids }

    /**
     * Drops the sources [uids] from the running update, as they are removed. Returns once their
     * downloads have stopped, so nothing is written to their directories anymore.
     */
    suspend fun cancel(uids: Set<Int>) {
        val remaining = stateMutex.withLock {
            val affected = _activeUids.value intersect uids
            if (affected.isEmpty()) return
            canceledUids += affected
            _activeUids.updateAndGet { it - affected }.size
        }
        if (remaining == 0) {
            _progress.value = null
            val running = jobMutex.withLock { job }
            running?.cancelAndJoin()
        } else {
            _progress.update { it?.copy(total = remaining, completed = it.completed.coerceAtMost(remaining)) }
        }
        uids.mapNotNull(downloads::get).onEach { it.cancel() }.joinAll()
    }

    /** Runs [download] of the source [uid] so that [cancel] can stop it without the rest of the update. */
    private suspend fun <T> stoppable(uid: Int, download: suspend () -> T): T = supervisorScope {
        val running = async(start = CoroutineStart.LAZY) { download() }
        downloads[uid] = running
        try {
            // Looked at after the download is listed, so a cancellation is seen on either side of it
            if (uid in canceledUids) throw BundleUpdateCanceled()
            running.await()
        } catch (e: CancellationException) {
            if (uid in canceledUids) throw BundleUpdateCanceled()
            throw e
        } finally {
            running.cancel()
            downloads.remove(uid, running)
        }
    }

    /** Runs [request] once no other update does, and returns when it is over. */
    suspend fun runAndAwait(request: BundleUpdateRequest) {
        while (true) {
            val [running, ours] = jobMutex.withLock {
                job?.takeIf { it.isActive }?.let { it to false } ?: (launch(request) to true)
            }
            running.join()
            if (ours) return
        }
    }

    /** Starts [request], or has it follow the running update unless that one covers it. */
    suspend fun start(request: BundleUpdateRequest) {
        jobMutex.withLock {
            if (job?.isActive == true) {
                // Opening the manager checks for updates from the application scope, and again
                // from HomeViewModel when it was launched from an update notification. Both ask for
                // the same bundles, so running the second one would download them twice and raise
                // a duplicate progress snackbar
                // A source dropped from the running one, as its link changed, is not covered by it
                if (activeRequest?.covers(request) == true && request.target.uids.none { it in canceledUids }) {
                    Log.d(LOG_TAG, "Skipping update request already covered by the running one")
                    return
                }
                pendingRequests += request
            } else {
                launch(request)
            }
        }
    }

    /**
     * Starts [request] as [job], which then takes up the requests queued meanwhile.
     * Call it with [jobMutex] held and no job active.
     */
    private fun launch(request: BundleUpdateRequest): Job {
        activeRequest = request
        return scope.launch {
            try {
                perform(request)
            } finally {
                val finished = coroutineContext.job
                // Held in one step, so a request made as this one ends is either taken up here or
                // starts on its own. A canceled job may be followed by another one already
                withContext(NonCancellable) {
                    jobMutex.withLock {
                        if (job === finished) {
                            job = null
                            activeRequest = null
                            takePending()?.let(::launch)
                        }
                    }
                }
            }
        }.also { job = it }
    }

    private suspend fun perform(request: BundleUpdateRequest) = coroutineScope {
        val force = request.force
        val showMessage = request.showMessage
        val allowUnsafeNetwork = request.allowUnsafeNetwork
        val autoUpdates = prefs.autoUpdates.get()
        try {
            // Turned off, the launch check does not even say it is offline
            if (request.onLaunch && !allowUnsafeNetwork && !autoUpdates.checksOnLaunch) return@coroutineScope

            if (!networkInfo.isConnected()) {
                Log.d(LOG_TAG, "No internet connection for bundle update")
                showFinished(BundleUpdateResult.NoInternet)
                return@coroutineScope
            }

            val targets = sources().filter { it.isIn(request.target) }

            if (targets.isEmpty()) {
                if (showMessage) messages.showIfInForeground(R.string.sources_update_unavailable)
                _progress.value = null
                return@coroutineScope
            }

            val metered = networkInfo.isMetered()
            val downloads = allowUnsafeNetwork || if (request.onLaunch) {
                autoUpdates.downloadsOnLaunch(metered)
            } else {
                !autoUpdates.sparesMobileData || !metered
            }
            if (!downloads) {
                // The versions alone cost a few kilobytes, so what is waiting is still known
                val check = availableUpdates(targets)
                val available = check.available.associate { it.bundleUid to it.version }
                _pendingUpdates.update { it - (targets.uids() - check.failedUids) + available }
                if (available.isNotEmpty()) {
                    showFinished(BundleUpdateResult.UpdatesAvailable, targets.size, check.failedUids.size)
                } else {
                    showNothingNew(request, targets.size, check.failedUids.size)
                }
                return@coroutineScope
            }

            stateMutex.withLock {
                // Shown before the sources can be canceled, or it would stay up after they are
                _progress.value = BundleUpdateProgress(
                    total = targets.size,
                    completed = 0,
                    phase = BundleUpdatePhase.Checking,
                    result = BundleUpdateResult.None,
                    quiet = !request.reportUpToDate,
                )
                _activeUids.value = targets.uids()
                canceledUids = emptySet()
            }

            val bundleBytes = ConcurrentHashMap<Int, Pair<Long, Long?>>()
            val completedCount = AtomicInteger(0)
            val failedUids = ConcurrentHashMap.newKeySet<Int>()
            val downloadDispatcher = Dispatchers.IO.limitedParallelism(4)

            // Read snapshots below use toMutableList() rather than toList(): the latter's
            // size==1 fast path calls iterator().next() without a hasNext() guard, so
            // concurrent removal (many parallel downloads race here) can throw
            // NoSuchElementException between the size check and the read
            val activeNamesMap = ConcurrentHashMap<Int, String>()

            val updated: Map<RemotePatchBundle, PatchBundleDownloadResult> = try {
                coroutineScope {
                    targets.map { bundle ->
                        async(downloadDispatcher) {
                            if (bundle.uid in canceledUids) return@async null

                            Log.d(LOG_TAG, "Updating patch bundle: ${bundle.name}")

                            activeNamesMap[bundle.uid] = progressLabelFor(bundle)
                            val active = activeNamesMap.entries.toMutableList()
                            _progress.update {
                                it?.copy(activeNames = active.map { e -> e.value }, activeUids = active.map { e -> e.key })
                            }

                            val result = try {
                                val onProgress: PatchBundleDownloadProgress = { bytesRead, bytesTotal ->
                                    if (bundle.uid in canceledUids) throw BundleUpdateCanceled()
                                    bundleBytes[bundle.uid] = bytesRead to bytesTotal
                                    val snapshot = bundleBytes.values.toList()
                                    val aggRead = snapshot.sumOf { it.first }
                                    val knownTotals = snapshot.mapNotNull { it.second }
                                    val aggTotal = if (knownTotals.size == snapshot.size) knownTotals.sum() else null
                                    _progress.update { progress ->
                                        progress?.copy(
                                            phase = BundleUpdatePhase.Downloading,
                                            bytesRead = aggRead,
                                            bytesTotal = aggTotal,
                                        )
                                    }
                                }
                                val r = stoppable(bundle.uid) {
                                    if (force) bundle.downloadLatest(onProgress) else bundle.update(onProgress)
                                }
                                // Clear any previous metadata error on success
                                _fetchErrors.update { it - bundle.uid }
                                r
                            } catch (_: BundleUpdateCanceled) {
                                bundleBytes.remove(bundle.uid)
                                null
                            } catch (e: CancellationException) {
                                bundleBytes.remove(bundle.uid)
                                activeNamesMap.remove(bundle.uid)
                                throw e
                            } catch (e: Exception) {
                                bundleBytes.remove(bundle.uid)
                                failedUids += bundle.uid
                                _fetchErrors.update { it + (bundle.uid to e) }
                                handleBundleDownloadError(e, bundle, announce = !request.onLaunch)
                                null
                            }

                            val nextTotal = _activeUids.value.size.takeIf { it > 0 } ?: targets.size
                            val newCompleted = completedCount.incrementAndGet().coerceAtMost(nextTotal)
                            activeNamesMap.remove(bundle.uid)
                            val stillActive = activeNamesMap.entries.toMutableList()
                            _progress.update { progress ->
                                progress?.copy(
                                    completed = newCompleted,
                                    activeNames = stillActive.map { it.value },
                                    activeUids = stillActive.map { it.key },
                                )
                            }

                            if (result != null) bundle to result else null
                        }
                    }.awaitAll().filterNotNull().toMap()
                }
            } catch (e: CancellationException) {
                // Every source was removed, which is no failed update
                throw e
            } catch (e: Exception) {
                Log.e(LOG_TAG, "Failed to update patches", e)
                showFinished(BundleUpdateResult.Error, phase = BundleUpdatePhase.Finalizing)
                messages.showIfInForeground(R.string.sources_download_fail, e.simpleMessage())
                return@coroutineScope
            }

            // Updated, or found to have nothing newer, so nothing waits on the user anymore
            _pendingUpdates.update { it - (targets.uids() - failedUids) }

            // With every source removed meanwhile there is no result to show
            val remaining = targets.uids() - canceledUids
            if (remaining.isEmpty()) return@coroutineScope
            val failed = remaining.count { it in failedUids }

            if (updated.isEmpty()) {
                // Each failure had its own message
                if (showMessage && failed == 0) messages.showIfInForeground(R.string.sources_update_unavailable)
                showNothingNew(request, remaining.size, failed)
                return@coroutineScope
            }

            install(updated)

            if (showMessage) messages.showIfInForeground(R.string.sources_update_success)
            showFinished(BundleUpdateResult.Success, remaining.size, failed, BundleUpdatePhase.Finalizing)
        } finally {
            stateMutex.withLock {
                _activeUids.value = emptySet()
                canceledUids = emptySet()
            }
        }
    }

    /**
     * Ends a check of [count] sources that found nothing new, said only by a check that reports it.
     * The [failed] ones are always told of, except on launch, where the home screen alert does.
     */
    private fun showNothingNew(request: BundleUpdateRequest, count: Int, failed: Int) {
        val silent = if (failed > 0) request.onLaunch else !request.reportUpToDate
        when {
            silent -> _progress.value = null
            failed >= count -> showFinished(BundleUpdateResult.Error, count, failed)
            else -> showFinished(BundleUpdateResult.NoUpdates, count, failed)
        }
    }

    /**
     * Shows how an update of [count] sources ended, [failed] of them without being reached, until
     * the next one starts or for a few seconds.
     */
    private fun showFinished(
        result: BundleUpdateResult,
        count: Int = 1,
        failed: Int = 0,
        phase: BundleUpdatePhase = BundleUpdatePhase.Checking
    ) {
        val finished = BundleUpdateProgress(
            total = count,
            completed = count,
            phase = phase,
            result = result,
            failed = failed
        )
        _progress.value = finished
        // A result equal to the one before would otherwise be taken down on the earlier clock
        autoClearJob?.cancel()
        autoClearJob = scope.launch {
            delay(4.seconds)
            _progress.compareAndSet(finished, null)
        }
    }

    private fun List<RemotePatchBundle>.uids() = mapTo(mutableSetOf(), RemotePatchBundle::uid)

    private class BundleUpdateCanceled : Exception()

    /**
     * The requests that came in during an update as one, or null when none did. Merged, they stay on
     * the safer network, so those that differ in it are left for the next pass. Call it with
     * [jobMutex] held.
     */
    private fun takePending(): BundleUpdateRequest? {
        val first = pendingRequests.firstOrNull() ?: return null
        val next = pendingRequests.filter { it.allowUnsafeNetwork == first.allowUnsafeNetwork }
        pendingRequests.removeAll(next)
        return BundleUpdateRequest.merged(next)
    }

    private fun RemotePatchBundle.isIn(target: BundleUpdateTarget): Boolean =
        uid in target.uids ||
                target.custom?.invoke(this) == true ||
                (target.allEnabled && enabled && !blocklist.isBlocked(endpoint))

    /**
     * The [bundles] with a newer release than the one installed, read from the versions alone,
     * which costs a few kilobytes rather than the bundles themselves.
     */
    suspend fun availableUpdates(bundles: List<RemotePatchBundle>): BundleUpdateCheck {
        val failedUids = ConcurrentHashMap.newKeySet<Int>()
        val available = try {
            // Checked in parallel, as each one waits on the network
            coroutineScope {
                bundles
                    .map { bundle ->
                        async {
                            try {
                                val latest = bundle.checkLatestReleaseInfo().version.normalizeVersion()
                                // The installed signature keeps the tag's prefix, so both sides are normalized
                                val installed = bundle.installedVersionSignature?.normalizeVersion()
                                if (latest.isNotEmpty() && installed != latest)
                                    AvailableBundleUpdate(bundle.uid, latest)
                                else
                                    null
                            } catch (e: Exception) {
                                Log.w(LOG_TAG, "Failed to check update for bundle ${bundle.name}", e)
                                failedUids += bundle.uid
                                null
                            }
                        }
                    }
                    .awaitAll()
                    .filterNotNull()
            }
        } catch (e: Exception) {
            Log.e(LOG_TAG, "Failed to quietly check for bundle updates", e)
            failedUids += bundles.uids()
            emptyList()
        }
        return BundleUpdateCheck(available, failedUids)
    }

    private fun progressLabelFor(bundle: RemotePatchBundle): String {
        val explicitDisplayName = bundle.displayName?.trim().takeUnless { it.isNullOrBlank() }
        if (explicitDisplayName != null) return explicitDisplayName

        if (bundle.name == unnamed) {
            guessNameFromEndpoint(bundle.endpoint)?.let { return it }
        }
        return bundle.name
    }

    private fun guessNameFromEndpoint(endpoint: String): String? {
        val source = SourceUrl.parse(endpoint) ?: return null
        val host = source.host
        val segments = source.segments

        // Prefer a segment containing "bundle" (case-insensitive), e.g. ".../piko-latest-patches-bundle.json".
        val bundleCandidates = segments.filter { it.contains("bundle", ignoreCase = true) }
        val chosen = bundleCandidates
            .lastOrNull { seg ->
                val normalized = seg.lowercase(Locale.US)
                normalized !in setOf("bundle", "bundles")
            }
            ?: bundleCandidates.lastOrNull()

        if (chosen != null) {
            val withoutExt = chosen.replace(Regex("\\.[A-Za-z0-9]+$"), "")
            val normalized = withoutExt
                .replace(Regex("[._\\-]+"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
                .lowercase(Locale.US)

            if (normalized.isNotBlank()) {
                return normalized.replaceFirstChar { c -> c.titlecase(Locale.US) }
            }
        }

        // Fallbacks for code host URL patterns.
        if (segments.isEmpty()) return host
        return when {
            source.codeHost != null -> source.repo ?: host
            host == GITHUB_API_HOST && segments.size >= 3 && segments[0] == "repos" -> segments[2]
            else -> host
        }
    }

    /**
     * Extracts the HTTP status code from an exception.
     */
    private fun Exception.httpCodeOrNull(): Int? = when (this) {
        is APIError -> statusCode.value
        is ResponseException -> response.status.value
        else -> null
    }

    /**
     * Shows an appropriate message for a per-bundle download failure.
     *
     * @param announce False for a check nobody asked for whose failures the home screen alert
     *   already reports and would otherwise be repeated on every launch.
     */
    private fun handleBundleDownloadError(e: Exception, bundle: RemotePatchBundle, announce: Boolean) {
        val code = e.httpCodeOrNull()
        Log.e(LOG_TAG, "Failed to update bundle ${bundle.name} (HTTP $code)", e)
        if (!announce) return
        val message = when {
            e is PatchBundleSignerChangedException -> R.string.sources_signing_key_changed_named
            e is PatchBundleIncompleteException -> R.string.sources_release_incomplete_named
            code != null && code in 400..499 && bundle is JsonPatchBundle && bundle.supportsPrerelease ->
                R.string.sources_download_endpoint_not_found
            else -> R.string.sources_download_fail_named
        }
        messages.showIfInForeground(message, bundle.displayTitle)
    }
}

/** What a check of the versions alone found: the updates [available], and the sources it could not reach. */
class BundleUpdateCheck(val available: List<AvailableBundleUpdate>, val failedUids: Set<Int>)

/** A remote source that has an update waiting, and the version waiting for it. */
data class AvailableBundleUpdate(val bundleUid: Int, val version: String)
