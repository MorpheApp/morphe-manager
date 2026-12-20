/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 *
 * Original hard forked code:
 * https://github.com/Jman-Github/Universal-ReVanced-Manager/blob/597b3173a004f5a9aae54326046dd7fd4c5b7777/app/src/main/java/app/revanced/manager/domain/repository/PatchBundleRepository.kt
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.manager.domain.repository

import android.app.Application
import android.database.SQLException
import android.util.Log
import androidx.annotation.StringRes
import app.morphe.manager.R
import app.morphe.manager.data.platform.NetworkInfo
import app.morphe.manager.data.redux.Action
import app.morphe.manager.data.redux.ActionContext
import app.morphe.manager.data.redux.Store
import app.morphe.manager.data.platform.Filesystem
import app.morphe.manager.data.room.AppDatabase
import app.morphe.manager.data.room.AppDatabase.Companion.generateUid
import app.morphe.manager.data.room.apps.installed.SelectionPayload
import app.morphe.manager.data.room.bundles.PatchBundleEntity
import app.morphe.manager.data.room.bundles.PatchBundleProperties
import app.morphe.manager.data.room.bundles.Source
import app.morphe.manager.domain.bundles.*
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.network.utils.APIError
import app.morphe.manager.notification.UpdateNotificationDelivery
import app.morphe.manager.patcher.patch.BundleAppMetadata
import app.morphe.manager.patcher.patch.PatchBundle
import app.morphe.manager.patcher.patch.PatchBundleIncompleteException
import app.morphe.manager.patcher.patch.Option
import app.morphe.manager.patcher.patch.PatchBundleInfo
import app.morphe.manager.patcher.patch.PatchInfo
import app.morphe.manager.patcher.patch.splitsBuildsOf
import app.morphe.manager.ui.screen.shared.UserMessages
import app.morphe.manager.ui.viewmodel.BundleSnapshot
import app.morphe.manager.util.*
import app.morphe.patcher.currentPatcherVersion
import app.morphe.patcher.patch.FormFactor
import io.ktor.client.plugins.ResponseException
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.mutate
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toPersistentMap
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds
import app.morphe.manager.data.room.bundles.Source as SourceInfo

class PatchBundleRepository(
    private val app: Application,
    private val messages: UserMessages,
    private val remoteBundleServices: RemoteBundleServices,
    private val networkInfo: NetworkInfo,
    private val prefs: PreferencesManager,
    private val blocklistRepository: BlocklistRepository,
    private val sourceMuteRepository: SourceMuteRepository,
    private val updateDelivery: UpdateNotificationDelivery,
    db: AppDatabase,
    fs: Filesystem,
) {
    private val dao = db.patchBundleDao()
    private val bundlesDir = fs.patchBundlesDir

    /** Crash attribution for every in-process bundle read, the patcher runtime's included. */
    val loadGuard = PatchBundleLoadGuard(app, bundlesDir)

    /**
     * Patches read from each bundle, keyed by uid and tagged with the stamp of the file they came
     * from. A reload follows nearly every change to the source list, so a change to one bundle
     * must not read the dex of all the others again.
     */
    private val metadataCache = ConcurrentHashMap<Int, CachedMetadata>()

    private data class CachedMetadata(val stamp: String, val patches: List<PatchInfo>)

    private val progressiveGeneration = AtomicInteger(0)
    private var progressiveJob: Job? = null

    private val scope = CoroutineScope(Dispatchers.Default)
    private val store = Store<BundleState>(scope, BundleState.Loading)

    val bundleState: StateFlow<BundleState> = store.state
        .stateIn(scope, SharingStarted.Eagerly, BundleState.Loading)

    // Hot so collectors see the loaded sources on their first frame instead of an empty list
    val sources = store.state
        .map { (it as? BundleState.Ready)?.sources?.values?.toList() ?: emptyList() }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /**
     * Everything worked out from one read of the sources, so no reader pairs parts of it from
     * different moments. Null until the sources are first read.
     */
    val snapshot: StateFlow<SourcesSnapshot?> =
        combine(store.state, blocklistRepository.entries) { state, blocklist ->
            (state as? BundleState.Ready)?.let { SourcesSnapshot(it, blockedIn(it, blocklist)) }
        }.stateIn(scope, SharingStarted.Eagerly, null)

    /** [snapshot] once the sources have been read, for a reader that acts on them once. */
    suspend fun awaitSnapshot(): SourcesSnapshot = snapshot.filterNotNull().first { !it.metadataLoading }

    val allBundlesInfoFlow = snapshot.map { it?.info ?: persistentMapOf() }

    /**
     * Sources that appear on the remote blocklist, keyed by source uid. Blocked sources are
     * removed from [enabledBundlesInfoFlow] and skipped by update predicates, and the UI can
     * render a badge from this map.
     */
    val blockedSources = snapshot.view(emptyMap()) { it.blocked }

    val enabledBundlesInfoFlow = snapshot.map { it?.enabledInfo.orEmpty() }

    /** See [SourcesSnapshot.appMetadata]. */
    val appMetadata = snapshot.view(emptyMap()) { it.appMetadata }

    /** See [SourcesSnapshot.allAppMetadata]. */
    val allAppMetadata = snapshot.view(emptyMap()) { it.allAppMetadata }

    /** How many patches the enabled sources hold, none while they are still loading. */
    val availablePatchCount = snapshot.view(0) { it.patchCount }

    /** What the sources call each app, see [BundleAppMetadata.displayNames]. */
    val appDisplayNames = snapshot.view(emptyMap()) {
        BundleAppMetadata.displayNames(it.appMetadata, it.allAppMetadata)
    }

    private fun <T> StateFlow<SourcesSnapshot?>.view(empty: T, select: (SourcesSnapshot) -> T): StateFlow<T> =
        map { it?.let(select) ?: empty }.stateIn(scope, SharingStarted.Eagerly, empty)

    private fun blockedIn(
        ready: BundleState.Ready,
        blocklist: Map<String, BlocklistRepository.BlockedEntry>
    ): Map<Int, BlocklistRepository.BlockedEntry> =
        ready.sources.values.asSequence()
            .filterIsInstance<RemotePatchBundle>()
            .mapNotNull { src ->
                val key = toBlocklistKey(src.endpoint) ?: return@mapNotNull null
                blocklist[key]?.let { entry -> src.uid to entry }
            }
            .toMap()

    /**
     * The enabled sources scoped to [packageName] at [version].
     *
     * [readFormFactor] reads the build the APK is for, see
     * [app.morphe.manager.patcher.patch.ApkFormFactorResolver]. It narrows the patches of a source
     * only when that source tells builds of the package apart, see [splitsBuildsOf], and is not
     * called for any other app, which spares nearly every run reading the APK.
     */
    fun scopedBundleInfoFlow(
        packageName: String,
        version: String?,
        versionCode: Long? = null,
        readFormFactor: (suspend () -> FormFactor?)? = null
    ) = enabledBundlesInfoFlow.map { bundles ->
        val narrowTo = readFormFactor
            ?.takeIf { bundles.values.any { it.patches.splitsBuildsOf(packageName) } }
            ?.invoke()
        bundles.map { (_, bundleInfo) ->
            bundleInfo.forPackage(packageName, version, versionCode, narrowTo)
        }
    }

    /**
     * [scopedBundleInfoFlow] narrowed to the sources this app may be patched from, which is what
     * every point that offers the user a choice reads.
     *
     * The unnarrowed flow stays the description of what exists, and a run reads that one. A
     * selection is answered for by the sources it was made from, whether the app has since
     * been kept from one.
     */
    fun offeredBundleInfoFlow(
        packageName: String,
        version: String?,
        versionCode: Long? = null,
        readFormFactor: (suspend () -> FormFactor?)? = null
    ) =
        combine(
            scopedBundleInfoFlow(packageName, version, versionCode, readFormFactor),
            sourceMuteRepository.mutedFor(packageName)
        ) { bundles, muted ->
            bundles.withoutMutedSources(muted) { it.uid }
        }

    /**
     * The enabled sources an APK of [version] is resolved against. A chosen source answers for
     * the version alone, while one no longer offered leaves the choice with nothing to stand for.
     */
    suspend fun resolvingBundleInfo(
        packageName: String,
        version: String?,
        versionCode: Long?,
        readFormFactor: suspend () -> FormFactor?,
        chosenBundleUid: Int?
    ): List<PatchBundleInfo.Scoped> =
        offeredBundleInfoFlow(packageName, version, versionCode, readFormFactor).first()
            .filter { it.enabled }
            .let { offered -> offered.filter { it.uid == chosenBundleUid }.ifEmpty { offered } }

    /**
     * The sources simple mode asks the user to choose between for [packageName], each with the
     * patches it would apply. Asked before the APK is known, so every version a source covers
     * counts.
     */
    suspend fun simpleSourceChoices(packageName: String): List<Pair<PatchBundleInfo.Scoped, Set<String>>> =
        offeredBundleInfoFlow(packageName, version = null).first()
            .filter { it.enabled }
            .map { bundle ->
                bundle to bundle.patchSequence(allowIncompatible = true)
                    .filter { it.include }
                    .mapTo(mutableSetOf()) { it.name }
            }
            .filter { (_, patches) -> patches.isNotEmpty() }

    /**
     * [PatchBundleSource.Extensions.patchSourceHeaders] for the sources [uids], or when there are
     * none for every source with patches for [packageName].
     */
    suspend fun patchSourceHeaders(packageName: String, uids: Collection<Int>): PatchSourceHeaders? {
        val wanted = uids.ifEmpty { simpleSourceChoices(packageName).map { (bundle, _) -> bundle.uid } }
        val byUid = sources.value.associateBy { it.uid }
        return PatchBundleSource.patchSourceHeaders(wanted.distinct().mapNotNull { byUid[it] })
    }

    /**
     * How many sources with patches for [packageName] it is kept from, which every point
     * offering a choice leaves out. Counted the way [offeredBundleInfoFlow] drops them, so an
     * app kept from every source hides none.
     */
    suspend fun hiddenSourceCount(packageName: String): Int {
        val covering = scopedBundleInfoFlow(packageName, version = null).first()
            .filter { it.enabled && it.patchSequence(allowIncompatible = true).any() }
        val muted = sourceMuteRepository.getMutedFor(packageName)
        return covering.size - covering.withoutMutedSources(muted) { it.uid }.size
    }

    private val metadataFetchErrorsFlow = MutableStateFlow<Map<Int, Throwable>>(emptyMap())
    val metadataFetchErrors: StateFlow<Map<Int, Throwable>> = metadataFetchErrorsFlow.asStateFlow()

    private val bundleUpdateProgressFlow = MutableStateFlow<BundleUpdateProgress?>(null)
    val bundleUpdateProgress: StateFlow<BundleUpdateProgress?> = bundleUpdateProgressFlow.asStateFlow()

    /**
     * Whether an update of the sources is running, for what only waits it out and has no use for
     * [bundleUpdateProgress] changing with every chunk downloaded.
     */
    val isUpdatingBundles: StateFlow<Boolean> = bundleUpdateProgress
        .map { it?.result == BundleUpdateResult.None }
        .stateIn(scope, SharingStarted.Eagerly, false)

    /** Takes down the result of the last update, see [showFinished]. */
    private var bundleUpdateAutoClearJob: Job? = null

    private val pendingUpdatesFlow = MutableStateFlow<Map<Int, String>>(emptyMap())

    /**
     * Sources a check found an update for and left it to the user to download, see
     * [PreferencesManager.autoUpdates], each with the version waiting. A source leaves it once
     * it is updated.
     */
    val pendingUpdates: StateFlow<Map<Int, String>> = pendingUpdatesFlow.asStateFlow()

    private val bundleImportProgressFlow = MutableStateFlow<ImportProgress?>(null)

    private val updateJobMutex = Mutex()
    private var updateJob: Job? = null
    private var activeUpdateRequest: UpdateRequest? = null
    private val updateStateMutex = Mutex()
    private val _activeUpdateUidsFlow = MutableStateFlow<Set<Int>>(emptySet())
    val activeUpdateUidsFlow: StateFlow<Set<Int>> = _activeUpdateUidsFlow.asStateFlow()

    @Volatile
    private var activeUpdateUids: Set<Int> = emptySet()
    @Volatile
    private var cancelledUpdateUids: Set<Int> = emptySet()
    private val pendingUpdateRequests = mutableListOf<UpdateRequest>()
    private val localImportMutex = Mutex()
    private val localImportStateMutex = Mutex()
    private var localImportQueued = 0
    @Volatile
    private var localImportProcessedSteps = 0
    @Volatile
    private var localImportTotalSteps = 0

    private var bundleImportAutoClearJob: Job? = null

    fun setBundleImportProgress(progress: ImportProgress?) {
        bundleImportProgressFlow.value = progress
        bundleImportAutoClearJob?.cancel()
        if (progress == null) return

        val isDownloadComplete = progress.bytesTotal?.takeIf { it > 0L }?.let { total ->
            progress.bytesRead >= total
        } == true

        val isDone = progress.processed >= progress.total &&
                (progress.phase != BundleImportPhase.Downloading || isDownloadComplete)

        if (!isDone) return

        bundleImportAutoClearJob = scope.launch {
            delay(8.seconds)
            val current = bundleImportProgressFlow.value ?: return@launch
            val currentDownloadComplete = current.bytesTotal?.takeIf { it > 0L }?.let { total ->
                current.bytesRead >= total
            } == true
            val currentDone = current.processed >= current.total &&
                    (current.phase != BundleImportPhase.Downloading || currentDownloadComplete)
            if (currentDone) {
                bundleImportProgressFlow.value = null
            }
        }
    }

    private fun currentUpdateTotal(defaultTotal: Int): Int {
        val active = activeUpdateUids
        return if (active.isNotEmpty()) active.size else defaultTotal
    }

    private suspend fun markActiveUpdateUids(uids: Set<Int>) {
        updateStateMutex.withLock {
            activeUpdateUids = uids
            cancelledUpdateUids = emptySet()
            _activeUpdateUidsFlow.value = uids
        }
    }

    private suspend fun clearActiveUpdateState() {
        updateStateMutex.withLock {
            activeUpdateUids = emptySet()
            cancelledUpdateUids = emptySet()
            _activeUpdateUidsFlow.value = emptySet()
        }
    }

    private suspend fun cancelRemoteUpdates(uids: Set<Int>): Pair<Int, Int> {
        return updateStateMutex.withLock {
            if (activeUpdateUids.isEmpty()) return@withLock 0 to 0
            val affected = activeUpdateUids.intersect(uids)
            if (affected.isEmpty()) return@withLock 0 to activeUpdateUids.size
            activeUpdateUids = activeUpdateUids - affected
            cancelledUpdateUids = cancelledUpdateUids + affected
            affected.size to activeUpdateUids.size
        }
    }

    private fun isRemoteUpdateCancelled(uid: Int): Boolean = cancelledUpdateUids.contains(uid)

    private suspend fun cancelUpdateJob() {
        updateJobMutex.withLock {
            updateJob?.cancel()
            updateJob = null
            activeUpdateRequest = null
        }
    }

    private suspend fun updateProgressAfterRemoval(affectedCount: Int, remaining: Int) {
        if (affectedCount <= 0) return
        if (remaining <= 0) {
            bundleUpdateProgressFlow.value = null
            cancelUpdateJob()
            return
        }
        bundleUpdateProgressFlow.update { progress ->
            if (progress == null) return@update null
            val clampedCompleted = progress.completed.coerceAtMost(remaining)
            progress.copy(total = remaining, completed = clampedCompleted)
        }
    }

    private suspend fun enqueueLocalImport() {
        localImportStateMutex.withLock {
            localImportQueued += 1
            localImportTotalSteps += LOCAL_IMPORT_STEPS
            val total = localImportTotalSteps
            bundleImportProgressFlow.update { progress ->
                if (progress?.isStepBased != true) return@update progress
                progress.copy(
                    total = total,
                    processed = progress.processed.coerceAtMost(total)
                )
            }
        }
    }

    private suspend fun completeLocalImport() {
        localImportStateMutex.withLock {
            localImportQueued = (localImportQueued - 1).coerceAtLeast(0)
            localImportProcessedSteps += LOCAL_IMPORT_STEPS
            if (localImportQueued == 0 && localImportProcessedSteps >= localImportTotalSteps) {
                localImportProcessedSteps = 0
                localImportTotalSteps = 0
            }
        }
    }

    private fun localImportBaseSteps(): Int = localImportProcessedSteps

    private fun localImportTotalSteps(): Int = localImportTotalSteps.coerceAtLeast(LOCAL_IMPORT_STEPS)

    private fun setLocalImportProgress(
        baseProcessed: Int,
        offset: Int,
        displayName: String?,
        phase: BundleImportPhase,
        bytesRead: Long = 0L,
        bytesTotal: Long? = null,
    ) {
        val total = localImportTotalSteps()
        val processed = (baseProcessed + offset).coerceAtMost(total)
        setBundleImportProgress(
            ImportProgress(
                processed = processed,
                total = total,
                currentBundleName = displayName?.takeIf { it.isNotBlank() },
                phase = phase,
                bytesRead = bytesRead,
                bytesTotal = bytesTotal,
                isStepBased = true
            )
        )
    }

    private fun progressLabelFor(bundle: RemotePatchBundle): String {
        val explicitDisplayName = bundle.displayName?.trim().takeUnless { it.isNullOrBlank() }
        if (explicitDisplayName != null) return explicitDisplayName

        val unnamed = app.getString(R.string.home_app_info_patches_name_fallback)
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

    fun snapshotSelection(selection: PatchSelection): SelectionPayload {
        val sourcesByUid = sources.value.associateBy { it.uid }
        return SelectionPayload(
            bundles = selection.map { (bundleUid, patches) ->
                val source = sourcesByUid[bundleUid]
                SelectionPayload.BundleSelection(
                    bundleUid = bundleUid,
                    patches = patches.toList(),
                    options = emptyMap(),
                    bundleName = source?.displayTitle,
                    bundleVersion = source?.version
                )
            }
        )
    }

    /** @param await Returns only once the action is applied, see [Store.dispatchAndAwait]. */
    private suspend inline fun dispatchAction(
        name: String,
        await: Boolean = false,
        crossinline block: suspend ActionContext.(current: BundleState) -> BundleState
    ) {
        val action = object : Action<BundleState> {
            override suspend fun ActionContext.execute(current: BundleState) = block(current)
            override fun toString() = name
        }
        if (await) store.dispatchAndAwait(action) else store.dispatch(action)
    }

    /**
     * Performs a reload. Do not call this outside of a store action.
     */
    private suspend fun doReload(): BundleState.Ready {
        val generation = progressiveGeneration.incrementAndGet()
        progressiveJob?.cancel()
        loadGuard.prepare()

        val entities = loadEntitiesEnforcingOfficialOrder()

        // Read the preferences once for the whole list rather than blocking on them per source
        val prereleaseUids = prefs.bundlePrereleasesEnabled.get()
        val sources = entities.associate { it.uid to it.load(prereleaseUids) }.toMutableMap()

        val hasOutOfDateNames = sources.values.any { it.isNameOutOfDate }
        if (hasOutOfDateNames) dispatchAction(
            "Sync names"
        ) { state ->
            val ready = state as? BundleState.Ready ?: return@dispatchAction state
            val nameChanges = ready.sources.mapNotNull { (_, src) ->
                if (!src.isNameOutOfDate) return@mapNotNull null
                val newName = src.patchBundle?.manifest?.name?.takeIf { it != src.name }
                    ?: return@mapNotNull null

                src.uid to newName
            }
            val sources = ready.sources.toMutableMap()
            val info = ready.info.toMutableMap()
            nameChanges.forEach { (uid, name) ->
                updateDb(uid) { it.copy(name = name) }
                sources[uid] = sources[uid]!!.copy(name = name)
                info[uid] = info[uid]?.copy(name = name) ?: return@forEach
            }

            ready.copy(sources = sources.toPersistentMap(), info = info.toPersistentMap())
        }

        // Ensure official bundle has default display name if none is set
        val officialSource = sources[0]
        if (officialSource != null && officialSource.displayName.isNullOrBlank()) {
            updateDb(officialSource.uid) { it.copy(displayName = SOURCE_NAME) }
            sources[officialSource.uid] = officialSource.copy(displayName = SOURCE_NAME)
        }

        // Publish the source list immediately and read the bundles' metadata in the background,
        // so the sources page is usable while the slower dex reads are still running.
        val initial = BundleState.Ready(
            sources = sources.toPersistentMap(),
            info = persistentMapOf(),
            metadataLoading = true,
        )
        startProgressiveMetadataLoad(sources.toMap(), generation)
        return initial
    }

    private fun startProgressiveMetadataLoad(
        sources: Map<Int, PatchBundleSource>,
        generation: Int,
    ) {
        val allEntries = sources.values.mapNotNull { src ->
            (src.patchBundle ?: return@mapNotNull null) to src
        }
        if (allEntries.isEmpty()) {
            scope.launch {
                dispatchAction("Finish metadata", await = true) { state ->
                    val ready = state as? BundleState.Ready ?: return@dispatchAction state
                    if (progressiveGeneration.get() != generation) return@dispatchAction state
                    ready.copy(metadataLoading = false)
                }
            }
            return
        }

        val enabledEntries = allEntries.filter { it.second.enabled }
        val disabledEntries = allEntries.filterNot { it.second.enabled }

        progressiveJob = scope.launch {
            if (enabledEntries.isNotEmpty()) {
                val outcomes = loadMetadataEntries(enabledEntries)
                val (metadata, failures) = collectMetadata(outcomes, generation)
                    ?: return@launch
                publishMetadata(
                    actionName = "Finish metadata",
                    metadata = metadata,
                    failures = failures,
                    generation = generation,
                    markLoaded = true,
                )
            } else {
                dispatchAction("Finish metadata", await = true) { state ->
                    val ready = state as? BundleState.Ready ?: return@dispatchAction state
                    if (progressiveGeneration.get() != generation) return@dispatchAction state
                    ready.copy(metadataLoading = false)
                }
            }

            if (disabledEntries.isNotEmpty()) {
                val outcomes = loadMetadataEntries(disabledEntries)
                val (metadata, failures) = collectMetadata(outcomes, generation) ?: return@launch
                publishMetadata(
                    actionName = "Load disabled bundles",
                    metadata = metadata,
                    failures = failures,
                    generation = generation,
                    markLoaded = false,
                )
            }
        }
    }

    private suspend fun loadMetadataEntries(
        entries: List<Pair<PatchBundle, PatchBundleSource>>,
    ): List<Pair<PatchBundleSource, Result<PatchBundleInfo.Global>>> {
        // Heaviest bundles start first, so no long-running source is left queued at the end of
        // the last worker wave.
        val ordered = entries.sortedByDescending { it.second.patchesJarFile.length() }
        val workers = minOf(ordered.size, METADATA_LOAD_PARALLELISM)
        val readDispatcher = Dispatchers.Default.limitedParallelism(workers)
        return coroutineScope {
            ordered.map { (bundle, src) ->
                async(readDispatcher) {
                    src to readBundleMetadata(bundle, src)
                }
            }.awaitAll()
        }
    }

    private suspend fun collectMetadata(
        outcomes: List<Pair<PatchBundleSource, Result<PatchBundleInfo.Global>>>,
        generation: Int,
    ): Pair<Map<Int, PatchBundleInfo.Global>, List<Pair<Int, Throwable>>>? {
        if (progressiveGeneration.get() != generation) return null
        val metadata = mutableMapOf<Int, PatchBundleInfo.Global>()
        val failures = mutableListOf<Pair<Int, Throwable>>()
        for ((src, outcome) in outcomes) {
            outcome.fold(
                onSuccess = { metadata[src.uid] = it },
                onFailure = { error ->
                    val bundle = src.patchBundle
                    if (bundle != null) logMetadataFailure(src, bundle, error)
                    failures += src.uid to error
                }
            )
        }
        try {
            sourceMuteRepository.leaveOutNewApps(metadata)
        } catch (e: SQLException) {
            Log.e(LOG_TAG, "Failed to leave out new apps", e)
        }
        return metadata to failures
    }

    private suspend fun publishMetadata(
        actionName: String,
        metadata: Map<Int, PatchBundleInfo.Global>,
        failures: List<Pair<Int, Throwable>>,
        generation: Int,
        markLoaded: Boolean,
    ) {
        dispatchAction(actionName, await = true) { state ->
            val ready = state as? BundleState.Ready ?: return@dispatchAction state
            if (progressiveGeneration.get() != generation) return@dispatchAction state
            val updatedSources = if (failures.isEmpty()) ready.sources else ready.sources.mutate { mut ->
                failures.forEach { (uid, throwable) ->
                    mut[uid] = mut[uid]?.copy(error = throwable) ?: return@forEach
                }
            }
            // Keep the name and enabled state the source carries now, in case a toggle or
            // the name sync action landed while the bundles were being read.
            val currentInfo = metadata.mapValues { (uid, info) ->
                val src = ready.sources[uid]
                if (src == null) info else info.copy(name = src.displayTitle, enabled = src.enabled)
            }
            ready.copy(
                sources = updatedSources,
                info = ready.info.puttingAll(currentInfo),
                metadataLoading = if (markLoaded) false else ready.metadataLoading,
            )
        }
    }

    suspend fun reload() = dispatchAction("Full reload") {
        doReload()
    }

    private suspend fun loadFromDb(): List<PatchBundleEntity> {
        val all = dao.all()
        if (all.isEmpty()) {
            // Always restore default bundle if database is empty
            val default = createDefaultEntity()
            dao.upsert(default)
            return listOf(default)
        }

        return all
    }

    private fun readBundleMetadata(
        bundle: PatchBundle,
        src: PatchBundleSource,
    ): Result<PatchBundleInfo.Global> = try {
        Result.success(
            PatchBundleInfo.Global(
                name = src.displayTitle,
                version = bundle.manifest?.version,
                uid = src.uid,
                enabled = src.enabled,
                patches = readPatches(src.uid, src.patchesJarFile, bundle),
                patcherVersion = bundle.manifest?.patcherVersion,
                requiresNewerPatcher = bundle.manifest?.requiresNewerPatcher() == true,
            )
        )
    } catch (e: CancellationException) {
        throw e
    } catch (error: Throwable) {
        Result.failure(error)
    }

    private fun logMetadataFailure(
        src: PatchBundleSource,
        bundle: PatchBundle,
        error: Throwable,
    ) {
        if (error is PatchBundleHeldBackException) {
            // The bundle took the process down with it, so the launch it would break is
            // worth more than the patches it carries
            Log.e(LOG_TAG, "Held back bundle ${src.name}", error)
        } else if (bundle.manifest?.requiresNewerPatcher() == true) {
            // Loading fails with linkage errors when the bundle uses patcher APIs this
            // manager does not have. Spell it out so logs are not just a NoSuchMethodError
            Log.e(
                LOG_TAG,
                "Failed to load bundle ${src.name}: it requires patcher ${bundle.manifest?.patcherVersion}, " +
                        "but this manager ships ${currentPatcherVersion.orEmpty()}. Update the manager",
                error
            )
        } else {
            Log.e(LOG_TAG, "Failed to load bundle ${src.name}", error)
        }
    }

    /**
     * The patches in [bundle], read from its dex only when the file changed since the last read.
     * A cache on disk avoids loading the dex again on the next process start.
     */
    private fun readPatches(uid: Int, patchesJar: File, bundle: PatchBundle): List<PatchInfo> {
        val stamp = loadGuard.stampOf(patchesJar)
        metadataCache[uid]?.takeIf { it.stamp == stamp }?.let { return it.patches }

        val freshPatches = lazy {
            loadGuard.read(uid, patchesJar) { PatchBundle.Loader.metadata(bundle) }
        }
        PatchMetadataCache.read(
            patchesJar,
            stamp,
            object : PatchMetadataCache.CachedOptionValidator {
                override fun accepts(
                    patchIndex: Int,
                    optionIndex: Int,
                    optionKey: String,
                    value: Any?,
                ): Boolean {
                    val freshPatch = freshPatches.value.getOrNull(patchIndex)
                        ?: error("Cached patch $patchIndex is missing from a fresh read")
                    val options = freshPatch.options
                        ?: error("Cached option $optionKey is missing from a fresh read")
                    val freshOption = options.getOrNull(optionIndex)?.takeIf { it.key == optionKey }
                        ?: options.firstOrNull { it.key == optionKey }
                        ?: error("Cached option $optionKey is missing from a fresh read")
                    @Suppress("UNCHECKED_CAST")
                    return (freshOption as Option<Any?>).validator(value)
                }
            }
        )?.let { cached ->
            metadataCache[uid] = CachedMetadata(stamp, cached)
            return cached
        }

        val result = loadGuard.read(uid, patchesJar) { PatchBundle.Loader.metadata(bundle) }
        metadataCache[uid] = CachedMetadata(stamp, result)
        PatchMetadataCache.write(patchesJar, stamp, result)
        return result
    }

    /** Drops everything kept about [uid], for a bundle that is being taken off disk. */
    private fun forgetBundle(uid: Int) {
        loadGuard.forget(uid)
        metadataCache.remove(uid)
    }

    /**
     * Get the directory of the [PatchBundleSource] with the specified [uid], creating it if needed.
     */
    private fun directoryOf(uid: Int) = bundlesDir.resolve(uid.toString()).also { it.mkdirs() }

    private fun PatchBundleEntity.load(prereleaseUids: Set<String>): PatchBundleSource {
        val dir = directoryOf(uid)
        val actualName =
            name.ifEmpty { app.getString(if (uid == 0) R.string.home_app_info_patches_name_default else R.string.home_app_info_patches_name_fallback) }
        val normalizedDisplayName = displayName?.takeUnless { it.isBlank() }

        return when (source) {
            is SourceInfo.Local -> LocalPatchBundle(
                actualName,
                uid,
                normalizedDisplayName,
                createdAt,
                updatedAt,
                null,
                dir,
                enabled
            )
            is SourceInfo.API -> APIPatchBundle(
                actualName,
                uid,
                normalizedDisplayName,
                createdAt,
                updatedAt,
                versionHash,
                null,
                dir,
                SourceInfo.API.SENTINEL,
                enabled,
                remoteBundleServices,
                usePrerelease = uid.toString() in prereleaseUids,
            )

            is SourceInfo.Remote -> JsonPatchBundle(
                actualName,
                uid,
                normalizedDisplayName,
                createdAt,
                updatedAt,
                versionHash,
                null,
                dir,
                source.url.toString(),
                enabled,
                remoteBundleServices,
                usePrerelease = shouldUsePrerelease(uid, source.url.toString(), prereleaseUids),
            )
            is SourceInfo.GitHubPullRequest -> GitHubPullRequestBundle(
                actualName,
                uid,
                normalizedDisplayName,
                createdAt,
                updatedAt,
                versionHash,
                null,
                dir,
                source.url.toString(),
                enabled,
                remoteBundleServices
            )
        }
    }

    private suspend fun loadEntitiesEnforcingOfficialOrder(): List<PatchBundleEntity> {
        val entities = loadFromDb()
        entities.forEach { Log.d(LOG_TAG, "Bundle: $it") }
        return entities
    }

    private suspend fun nextSortOrder(): Int = (dao.maxSortOrder() ?: -1) + 1

    private suspend fun ensureUniqueName(requestedName: String?, excludeUid: Int? = null): String {
        val base = requestedName?.trim().takeUnless { it.isNullOrBlank() }
            ?: app.getString(R.string.home_app_info_patches_name_fallback)

        val existing = dao.all()
            .filterNot { entity -> excludeUid != null && entity.uid == excludeUid }
            .map { it.name.lowercase(Locale.US) }
            .toSet()

        if (base.lowercase(Locale.US) !in existing) return base

        var suffix = 2
        var candidate: String
        do {
            candidate = "$base ($suffix)"
            suffix += 1
        } while (candidate.lowercase(Locale.US) in existing)
        return candidate
    }

    private suspend fun createEntity(
        name: String,
        source: Source,
        displayName: String? = null,
        uid: Int? = null,
        sortOrder: Int? = null,
        createdAt: Long? = null,
        updatedAt: Long? = null,
        enabled: Boolean? = null,
        /**
         * Skips the uniqueness suffix. Set when [name] is a name this source already carries, so
         * re-saving an existing entry cannot drift into "Name (2)" by colliding with itself.
         */
        keepName: Boolean = false
    ): PatchBundleEntity {
        // A source added back takes the uid it had, and with it what the user saved for it. A new
        // one avoids the uids of removed sources too, whose rows would otherwise come along
        val resolvedUid = uid
            ?: source.takeIf { it is Source.Remote || it is Source.GitHubPullRequest }
                ?.let { dao.removedUidOf(it.toString()) }
            ?: dao.allUids().toSet().let { taken -> generateSequence { generateUid() }.first { it !in taken } }
        val existingProps = dao.getProps(resolvedUid)
        val normalizedDisplayName = displayName?.takeUnless { it.isBlank() }
            ?: existingProps?.displayName?.takeUnless { it.isBlank() }
            ?: if (resolvedUid == DEFAULT_SOURCE_UID) SOURCE_NAME else null
        val normalizedName = if (resolvedUid == DEFAULT_SOURCE_UID || keepName) {
            name
        } else {
            ensureUniqueName(name, resolvedUid)
        }
        val assignedSortOrder = when {
            sortOrder != null -> sortOrder
            else -> existingProps?.sortOrder ?: nextSortOrder()
        }
        val now = System.currentTimeMillis()
        val resolvedCreatedAt = createdAt ?: existingProps?.createdAt ?: now
        val resolvedUpdatedAt = updatedAt ?: now
        val resolvedEnabled = enabled ?: (existingProps?.enabled != false)
        val entity = PatchBundleEntity(
            uid = resolvedUid,
            name = normalizedName,
            displayName = normalizedDisplayName,
            versionHash = null,
            source = source,
            enabled = resolvedEnabled,
            sortOrder = assignedSortOrder,
            createdAt = resolvedCreatedAt,
            updatedAt = resolvedUpdatedAt
        )
        dao.upsert(entity)
        return entity
    }

    /**
     * Updates a patch bundle in the database. Do not use this outside an action.
     */
    private suspend fun updateDb(
        uid: Int,
        block: (PatchBundleProperties) -> PatchBundleProperties
    ) {
        val previous = dao.getProps(uid)!!
        val new = block(previous)
        dao.upsert(
            PatchBundleEntity(
                uid = uid,
                name = new.name,
                displayName = new.displayName?.takeUnless { it.isBlank() },
                versionHash = new.versionHash,
                source = new.source,
                enabled = new.enabled,
                sortOrder = new.sortOrder,
                createdAt = new.createdAt,
                updatedAt = new.updatedAt
            )
        )
    }

    suspend fun reset() = dispatchAction("Reset") { state ->
        dao.reset()
        (state as? BundleState.Ready)?.sources?.keys?.forEach {
            directoryOf(it).deleteRecursively()
            forgetBundle(it)
        }
        doReload()
    }

    /**
     * The bundles an update pass covers. Described declaratively rather than as a bare predicate
     * so a new request can be compared against the pass already in flight. [custom] is an opaque
     * selection for one-off callers - a request carrying one is never folded into another.
     */
    private data class UpdateTarget(
        val allEnabled: Boolean = false,
        val uids: Set<Int> = emptySet(),
        val custom: ((RemotePatchBundle) -> Boolean)? = null,
    ) {
        fun covers(other: UpdateTarget) =
            custom == null && other.custom == null &&
                    (allEnabled || !other.allEnabled) &&
                    uids.containsAll(other.uids)

        operator fun plus(other: UpdateTarget): UpdateTarget {
            val customs = listOfNotNull(custom, other.custom)
            return UpdateTarget(
                allEnabled = allEnabled || other.allEnabled,
                uids = uids + other.uids,
                custom = if (customs.isEmpty()) null else ({ bundle -> customs.any { it(bundle) } }),
            )
        }
    }

    private data class UpdateRequest(
        val target: UpdateTarget,
        val force: Boolean = false,
        val showMessage: Boolean = false,
        val allowUnsafeNetwork: Boolean = false,
        // False for a check that only speaks up once something arrives, and ends without a word
        // when nothing was new
        val reportUpToDate: Boolean = true,
        // The check opening Morphe runs, which the auto updates setting holds to less
        val onLaunch: Boolean = false,
    ) {
        /**
         * True when running this request already does everything [other] asks for. A request
         * carrying a message or a forced redownload has an observable effect of its own, so it
         * always runs even when its bundles are already being updated.
         */
        fun covers(other: UpdateRequest) =
            !other.force &&
                    !other.showMessage &&
                    (allowUnsafeNetwork || !other.allowUnsafeNetwork) &&
                    (reportUpToDate || !other.reportUpToDate) &&
                    (!onLaunch || other.onLaunch) &&
                    target.covers(other.target)
    }

    private fun predicateFor(target: UpdateTarget): (RemotePatchBundle) -> Boolean = { bundle ->
        bundle.uid in target.uids ||
                target.custom?.invoke(bundle) == true ||
                (target.allEnabled && bundle.enabled && !isSourceBlocked(bundle))
    }

    private fun mergeUpdateRequests(requests: List<UpdateRequest>): UpdateRequest {
        return UpdateRequest(
            force = requests.any { it.force },
            showMessage = requests.any { it.showMessage },
            allowUnsafeNetwork = requests.all { it.allowUnsafeNetwork },
            reportUpToDate = requests.any { it.reportUpToDate },
            onLaunch = requests.all { it.onLaunch },
            target = requests.map { it.target }.reduce(UpdateTarget::plus),
        )
    }

    private suspend fun enqueueUpdateRequest(request: UpdateRequest) {
        updateStateMutex.withLock {
            pendingUpdateRequests += request
        }
    }

    private suspend fun drainPendingUpdateRequests(): UpdateRequest? {
        return updateStateMutex.withLock {
            if (pendingUpdateRequests.isEmpty()) return@withLock null
            val drained = pendingUpdateRequests.toList()
            pendingUpdateRequests.clear()
            mergeUpdateRequests(drained)
        }
    }

    /**
     * Persists a new display order for bundles.
     * [orderedUids] is the full list of bundle UIDs in the desired order.
     */
    suspend fun reorderBundles(orderedUids: List<Int>) =
        dispatchAction("Reorder (${orderedUids.joinToString(",")})") {
            orderedUids.forEachIndexed { index, uid ->
                updateDb(uid) { it.copy(sortOrder = index) }
            }
            doReload()
        }

    suspend fun disable(vararg bundles: PatchBundleSource) {
        // Capture uids of bundles that are currently disabled and will be toggled ON
        val beingEnabledUids = bundles
            .filter { !it.enabled }
            .map { it.uid }
            .toSet()

        dispatchAction("Disable (${bundles.map { it.uid }.joinToString(",")})") { current ->
            bundles.forEach { bundle ->
                updateDb(bundle.uid) { it.copy(enabled = !it.enabled) }
            }

            // Fast path: toggling enabled needs no metadata reparse; doReload would stall the
            // store queue by parsing every bundle's patches.jar on each flip.
            val newState = when (current) {
                is BundleState.Ready -> current.copy(
                    sources = current.sources.mutate { mut ->
                        bundles.forEach { bundle ->
                            mut[bundle.uid]?.let { src ->
                                mut[bundle.uid] = src.copy(enabled = !src.enabled)
                            }
                        }
                    },
                    info = current.info.mutate { mut ->
                        bundles.forEach { bundle ->
                            mut[bundle.uid]?.let { info ->
                                mut[bundle.uid] = info.copy(enabled = !info.enabled)
                            }
                        }
                    }
                )
                else -> doReload()
            }

            // After store is updated, trigger update for bundles that were just enabled
            if (beingEnabledUids.isNotEmpty()) {
                Log.d(LOG_TAG, "Triggering update for re-enabled bundles: $beingEnabledUids")
                startRemoteUpdateJob(
                    UpdateRequest(
                        target = UpdateTarget(custom = { bundle ->
                            val matches = bundle.uid in beingEnabledUids && bundle.enabled
                            Log.d(LOG_TAG, "  predicate check uid=${bundle.uid} inEnabled=${bundle.uid in beingEnabledUids} enabled=${bundle.enabled} → $matches")
                            matches
                        })
                    )
                )
            }

            newState
        }
    }

    suspend fun remove(vararg bundles: PatchBundleSource) =
        dispatchAction("Remove (${bundles.map { it.uid }.joinToString(",")})") { state ->
            val ready = state as? BundleState.Ready ?: return@dispatchAction state
            val sources = ready.sources.toMutableMap()
            val info = ready.info.toMutableMap()
            bundles.forEach {
                dao.remove(it.uid)
                directoryOf(it.uid).deleteRecursively()
                forgetBundle(it.uid)
                sources.remove(it.uid)
                info.remove(it.uid)
            }

            val removedUids = bundles.map { it.uid }.toSet()
            metadataFetchErrorsFlow.update { it - removedUids }

            val (affectedCount, remaining) = cancelRemoteUpdates(removedUids)
            updateProgressAfterRemoval(affectedCount, remaining)

            ready.copy(sources = sources.toPersistentMap(), info = info.toPersistentMap())
        }

    enum class DisplayNameUpdateResult {
        SUCCESS,
        NO_CHANGE,
        DUPLICATE,
        NOT_FOUND
    }

    suspend fun setDisplayName(uid: Int, displayName: String?): DisplayNameUpdateResult {
        val normalized = displayName?.trim()?.takeUnless { it.isEmpty() }

        val result = withContext(Dispatchers.IO) {
            val props = dao.getProps(uid) ?: return@withContext DisplayNameUpdateResult.NOT_FOUND
            val currentName = props.displayName?.trim()

            if (normalized == null && currentName == null) {
                return@withContext DisplayNameUpdateResult.NO_CHANGE
            }
            if (normalized != null && currentName != null && normalized == currentName) {
                return@withContext DisplayNameUpdateResult.NO_CHANGE
            }

            if (normalized != null && dao.hasDisplayNameConflict(uid, normalized)) {
                return@withContext DisplayNameUpdateResult.DUPLICATE
            }

            dao.upsert(
                PatchBundleEntity(
                    uid = uid,
                    name = props.name,
                    displayName = normalized,
                    versionHash = props.versionHash,
                    source = props.source,
                    enabled = props.enabled,
                    sortOrder = props.sortOrder,
                    createdAt = props.createdAt,
                    updatedAt = props.updatedAt
                )
            )
            DisplayNameUpdateResult.SUCCESS
        }

        if (result == DisplayNameUpdateResult.SUCCESS || result == DisplayNameUpdateResult.NO_CHANGE) {
            dispatchAction("Sync display name ($uid)") { state ->
                val ready = state as? BundleState.Ready ?: return@dispatchAction state
                val src = ready.sources[uid] ?: return@dispatchAction state
                val updated = src.copy(displayName = normalized)
                val updatedInfo = ready.info[uid]?.copy(name = updated.displayTitle)
                ready.copy(
                    sources = ready.sources.putting(uid, updated),
                    info = if (updatedInfo != null) ready.info.putting(uid, updatedInfo) else ready.info
                )
            }
        }

        return result
    }

    /**
     * Switches the sources [uids] onto the prerelease (dev) branch or back. Only an [APIPatchBundle]
     * or [JsonPatchBundle] has one, any other uid is left alone in memory.
     *
     * The enabled sources are redownloaded in one pass, so the new channel takes effect at once;
     * a disabled one picks it up once enabled again, see [disable].
     */
    suspend fun setUsePrerelease(uids: Set<Int>, usePrerelease: Boolean) {
        if (uids.isEmpty()) return
        prefs.bundlePrereleasesEnabled.update(
            prefs.bundlePrereleasesEnabled.get().toMutableSet().apply {
                uids.forEach { toggleUid(it, usePrerelease) }
            }
        )
        // The experimental switch is offered only on the prerelease branch, so leaving it turns
        // the mode off rather than keeping it on out of reach, see offersExperimentalVersions
        if (!usePrerelease) setUseExperimentalVersions(uids, false)

        dispatchAction("Set prerelease (${uids.joinToString(",")}=$usePrerelease)") { state ->
            val ready = state as? BundleState.Ready ?: return@dispatchAction state
            val switched = mutableSetOf<Int>()
            val sources = ready.sources.mutate { mut ->
                uids.forEach { uid ->
                    val updated = when (val src = mut[uid]) {
                        is APIPatchBundle -> src.copy(usePrerelease = usePrerelease)
                        is JsonPatchBundle -> src.copy(usePrerelease = usePrerelease)
                        else -> return@forEach
                    }
                    // What was read from the branch just left no longer describes the source
                    updated.clearChangelogCache()
                    mut[uid] = updated
                    if (updated.enabled) switched += uid
                }
            }
            if (switched.isNotEmpty()) {
                startRemoteUpdateJob(UpdateRequest(target = UpdateTarget(uids = switched), force = true))
            }
            ready.copy(sources = sources)
        }

        // The default source's channel decides which patches topic notifications come from
        if (DEFAULT_SOURCE_UID in uids) updateDelivery.sync()
    }

    /**
     * Toggles experimental-version mode for the sources [uids].
     *
     * When enabled, the highest experimental app version declared in a source's
     * Compatibility targets becomes the recommended patching target for that app.
     * When disabled, the highest stable (non-experimental) version is recommended instead.
     */
    suspend fun setUseExperimentalVersions(uids: Set<Int>, useExperimental: Boolean) {
        if (uids.isEmpty()) return
        prefs.bundleExperimentalVersionsEnabled.update(
            prefs.bundleExperimentalVersionsEnabled.get().toMutableSet().apply {
                uids.forEach { toggleUid(it, useExperimental) }
            }
        )
    }

    /** @return The uid of the source the file landed under, or null when it could not be read. */
    suspend fun createLocal(expectedSize: Long? = null, createStream: suspend () -> InputStream) =
        importLocal(targetUid = null, expectedSize = expectedSize, createStream = createStream)

    /**
     * Replaces the file behind an existing local source instead of adding a second one.
     *
     * A local source is identified by the hash of its file, so re-adding an updated bundle lands
     * under a new uid and leaves the patch selection and options - both keyed by uid - behind on
     * the old entry. Reusing [uid] keeps them attached. Entries for patches the new file no
     * longer has are ignored on read, exactly as they are after a remote bundle updates.
     */
    suspend fun replaceLocal(
        uid: Int,
        expectedSize: Long? = null,
        createStream: suspend () -> InputStream
    ) = importLocal(targetUid = uid, expectedSize = expectedSize, createStream = createStream)

    private suspend fun importLocal(
        targetUid: Int?,
        expectedSize: Long?,
        createStream: suspend () -> InputStream
    ): Int? {
        var copyTotal: Long? = expectedSize?.takeIf { it > 0L }
        var copyRead = 0L
        var displayName: String? = null
        var importedUid: Int? = null
        fun reportFailure(e: Exception) {
            if (e is CancellationException) throw e
            Log.e(LOG_TAG, "Got exception while importing bundle", e)
            when (e) {
                is PatchBundleSignerChangedException ->
                    messages.showIfInForeground(R.string.sources_signing_key_changed_local)
                is PatchBundleIncompleteException ->
                    messages.showIfInForeground(R.string.sources_release_incomplete_local)
                else -> messages.showIfInForeground(R.string.home_app_info_patches_replace_fail, e.simpleMessage())
            }
        }
        enqueueLocalImport()
        localImportMutex.withLock {
            val baseProcessed = localImportBaseSteps()
            // Every step reports against the same place in the queue, under the name read so far
            fun reportProgress(offset: Int, phase: BundleImportPhase, bytesRead: Long = 0L, bytesTotal: Long? = null) =
                setLocalImportProgress(baseProcessed, offset, displayName, phase, bytesRead, bytesTotal)
            val reportProcessing = { read: Long, total: Long? ->
                reportProgress(1, BundleImportPhase.Processing, read, total)
            }

            try {
                reportProgress(0, BundleImportPhase.Downloading)

                val tempFile = withContext(Dispatchers.IO) {
                    File.createTempFile("local_bundle", ".jar", app.cacheDir)
                }
                try {
                    // A provider that went away or a read cut short ends the import, not the app
                    val precomputedDigest = try {
                        withContext(Dispatchers.IO) {
                            tempFile.outputStream().use { output ->
                                createStream().use { input ->
                                    if (copyTotal == null) {
                                        copyTotal = when (input) {
                                            is FileInputStream -> runCatching { input.channel.size() }.getOrNull()
                                            else -> runCatching { input.available().takeIf { it > 0 }?.toLong() }.getOrNull()
                                        }
                                    }
                                    reportProgress(0, BundleImportPhase.Downloading, bytesTotal = copyTotal)

                                    input.sha256Digest { buffer, read ->
                                        output.write(buffer, 0, read)
                                        copyRead += read
                                        reportProgress(0, BundleImportPhase.Downloading, copyRead, copyTotal)
                                    }
                                }
                            }
                        }
                    } catch (e: Exception) {
                        reportFailure(e)
                        return null
                    }
                    if (copyTotal == null && copyRead > 0L) {
                        copyTotal = copyRead
                    }

                    val manifestName = runCatching {
                        PatchBundle(tempFile.absolutePath).manifest?.name
                    }.getOrNull()?.takeUnless { it.isBlank() }

                    val uid = targetUid ?: localUidOf(precomputedDigest)
                    val existingProps = dao.getProps(uid)
                    displayName = (manifestName ?: existingProps?.name).orEmpty()

                    val replaceTotal = tempFile.length().takeIf { it > 0L } ?: copyTotal
                    reportProgress(1, BundleImportPhase.Processing, bytesTotal = replaceTotal)

                    // Updating a source keeps the name it is listed under: the file it points at
                    // changed, the source did not, and renaming stays a separate action
                    val nameToKeep = targetUid?.let { existingProps?.name }
                    val entity = createEntity(
                        name = nameToKeep ?: manifestName ?: existingProps?.name.orEmpty(),
                        source = SourceInfo.Local,
                        uid = uid,
                        displayName = existingProps?.displayName,
                        keepName = nameToKeep != null
                    )
                    val localBundle = entity.load(emptySet()) as LocalPatchBundle

                    try {
                        val moved = localBundle.replaceFromTempFile(
                            tempFile,
                            totalBytes = replaceTotal,
                            onProgress = reportProcessing
                        )
                        if (!moved) {
                            tempFile.inputStream().use { patches ->
                                localBundle.replace(
                                    patches,
                                    totalBytes = replaceTotal,
                                    onProgress = reportProcessing
                                )
                            }
                        }
                        importedUid = uid
                    } catch (e: Exception) {
                        reportFailure(e)

                        // Both writes swap the file in one step, so a replaced bundle is still intact
                        if (existingProps == null) withContext(Dispatchers.IO) {
                            dao.remove(uid)
                            directoryOf(uid).deleteRecursively()
                        }
                    }
                } finally {
                    tempFile.delete()
                }
                reportProgress(LOCAL_IMPORT_STEPS - 1, BundleImportPhase.Finalizing)
                dispatchAction(if (targetUid != null) "Replace bundle" else "Add bundle") { doReload() }
                reportProgress(LOCAL_IMPORT_STEPS, BundleImportPhase.Finalizing)
            } finally {
                completeLocalImport()
            }
        }
        return importedUid
    }

    /** The uid a local source is saved under, derived from the SHA-256 of its file's contents. */
    private fun localUidOf(contentDigest: ByteArray): Int {
        val digest = MessageDigest.getInstance("SHA-256").digest(contentDigest)
        val raw = ByteBuffer.wrap(digest, 0, 4).order(ByteOrder.BIG_ENDIAN).int
        return if (raw != 0) raw else 1
    }

    /**
     * Checks a file the way importing it would land it, so a form can say what the import will do.
     * The file adds a source, is one already added, or is another version of a local source, which
     * it then replaces as that source's update action does.
     *
     * @param manifestName The bundle name the file's manifest declares, which a new version keeps.
     */
    suspend fun checkLocal(manifestName: String?, createStream: suspend () -> InputStream): LocalFileCheck {
        val uid = localUidOf(withContext(Dispatchers.IO) { createStream().use { it.sha256Digest() } })
        val sources = (store.state.value as? BundleState.Ready)?.sources ?: persistentMapOf()
        if (uid in sources) return LocalFileCheck.Duplicate

        val sameBundle = manifestName?.let { name ->
            sources.values.firstOrNull { it is LocalPatchBundle && it.name.equals(name, ignoreCase = true) }
        }
        return if (sameBundle != null) {
            LocalFileCheck.Update(sameBundle.uid, sameBundle.displayTitle)
        } else {
            LocalFileCheck.New(uid)
        }
    }

    /**
     * Adds a remote source for each of [urls] and downloads them in one update pass, so a batch
     * reports as one download rather than one per source. A URL that is invalid, blocked or
     * already added is skipped, with one message per kind of refusal.
     *
     * With [keptApps] each added source leaves out every other app it names, the ones it adds later
     * included. It is recorded before the download starts, so the others never reach the home screen.
     * With [usePrerelease] each source that has a prerelease branch downloads from it from the start.
     *
     * @return The uid of each source added, in the order of [urls].
     */
    suspend fun createRemotes(
        urls: List<String>,
        keptApps: Set<String>? = null,
        usePrerelease: Boolean = false
    ): List<Int> {
        val added = CompletableDeferred<List<Int>>()
        dispatchAction("Add bundles (${urls.size})") { state ->
            val ready = state as? BundleState.Ready
            if (ready == null) {
                added.complete(emptyList())
                return@dispatchAction state
            }

            val takenKeys = ready.remoteSourceKeys().toMutableSet()
            val rejections = linkedSetOf<RemoteSourceRejection>()
            val created = mutableListOf<RemotePatchBundle>()
            try {
                for (url in urls) {
                    when (val check = checkRemoteUrl(url, takenKeys)) {
                        is RemoteUrlCheck.Rejected -> {
                            Log.i(LOG_TAG, "Skipped source $url: ${check.reason}")
                            rejections += check.reason
                        }
                        is RemoteUrlCheck.Accepted -> {
                            // The same repository pasted twice is one source
                            takenKeys += check.endpoint.lowercase(Locale.US)
                            created += createRemoteEntity(check.endpoint, usePrerelease)
                        }
                    }
                }
            } finally {
                // A caller waits on this, so it is answered even when an entity fails to save
                added.complete(created.map { it.uid })
            }

            rejections.forEach { messages.showIfInForeground(it.messageRes) }
            if (created.isEmpty()) return@dispatchAction state

            keptApps?.let { apps ->
                created.forEach { sourceMuteRepository.setBringsNewApps(it.uid, false, apps) }
            }
            update(*created.toTypedArray())
            ready.copy(sources = ready.sources.mutate { sources -> created.forEach { sources[it.uid] = it } })
        }
        return added.await()
    }

    /**
     * Points [src] at [url] instead and downloads from there, for a source that never installed a
     * bundle, as one added with a mistyped link. Without a bundle it holds no signing key, patch
     * selections or options of the old link, so it stays the same source, keeping its name and place.
     * A link that would not be added is refused the way [createRemotes] refuses it.
     */
    suspend fun changeRemoteLink(src: RemotePatchBundle, url: String) =
        dispatchAction("Change link (${src.uid})") { state ->
            val ready = state as? BundleState.Ready ?: return@dispatchAction state
            val current = ready.sources[src.uid] as? RemotePatchBundle ?: return@dispatchAction state
            if (current.state !is PatchBundleSource.State.Missing) return@dispatchAction state

            val endpoint = when (val check = checkRemoteUrl(url, ready.remoteSourceKeys(except = current))) {
                is RemoteUrlCheck.Rejected -> {
                    messages.showIfInForeground(check.reason.messageRes)
                    return@dispatchAction state
                }
                is RemoteUrlCheck.Accepted -> check.endpoint
            }

            // Whatever the old link left behind, such as a refused release, is of no use to the new one
            directoryOf(current.uid).deleteRecursively()
            forgetBundle(current.uid)
            metadataFetchErrorsFlow.update { it - current.uid }

            val changed = createEntity("", SourceInfo.from(endpoint), uid = current.uid)
                .load(prefs.bundlePrereleasesEnabled.get()) as RemotePatchBundle
            update(changed)
            ready.copy(sources = ready.sources.putting(changed.uid, changed))
        }

    /**
     * Checks [url] against the sources there are now, the way [createRemotes] will, so a form can
     * flag it before it is submitted. With [replacing], the way [changeRemoteLink] will.
     */
    fun checkRemoteUrl(url: String, replacing: RemotePatchBundle? = null): RemoteUrlCheck =
        checkRemoteUrl(url, (store.state.value as? BundleState.Ready)?.remoteSourceKeys(except = replacing).orEmpty())

    /**
     * The link [src] reads as where it is typed: its repository when that expands to the same
     * bundle, as a link typed in short does, and its endpoint otherwise, such as for another branch.
     */
    fun typedRemoteLink(src: RemotePatchBundle): String =
        RemotePatchBundle.inferPageUrlFromEndpoint(src.endpoint)
            ?.takeIf { runCatching { SourceUrl.normalizeBundleUrl(it) }.getOrNull() == src.endpoint }
            ?: src.endpoint

    private fun checkRemoteUrl(url: String, takenKeys: Set<String>): RemoteUrlCheck {
        val endpoint = try {
            SourceUrl.normalizeBundleUrl(url)
        } catch (_: IllegalArgumentException) {
            return RemoteUrlCheck.Rejected(RemoteSourceRejection.Invalid)
        }

        // Website gate is UX-only, so enforce the blocklist here for every code path
        val blocklistKey = toBlocklistKey(endpoint)
        if (blocklistKey != null && blocklistRepository.isBlocked(blocklistKey)) {
            return RemoteUrlCheck.Rejected(RemoteSourceRejection.Blocked)
        }
        // A pull request is a source of its own, though it shares its repository with one
        val repositoryKey = blocklistKey.takeUnless { SourceInfo.from(endpoint) is SourceInfo.GitHubPullRequest }
        if (endpoint.lowercase(Locale.US) in takenKeys || repositoryKey in takenKeys) {
            return RemoteUrlCheck.Rejected(RemoteSourceRejection.Duplicate)
        }
        return RemoteUrlCheck.Accepted(endpoint)
    }

    /**
     * What the remote sources are recognized by when a new one is checked against them: each
     * endpoint, lowercased. The built-in source's endpoint is an API identifier no link reads as,
     * so it is also known by the repository it publishes, in the form [toBlocklistKey] gives.
     * The source [except] is left out, as its own link does not duplicate it.
     */
    private fun BundleState.Ready.remoteSourceKeys(except: RemotePatchBundle? = null): Set<String> =
        sources.values.filterIsInstance<RemotePatchBundle>()
            .filter { it.uid != except?.uid }
            .flatMapTo(mutableSetOf()) { it.sourceKeys() }

    private fun RemotePatchBundle.sourceKeys(): Set<String> = buildSet {
        add(endpoint.lowercase(Locale.US))
        if (this@sourceKeys is APIPatchBundle) toBlocklistKey(SourceUrl.normalizeBundleUrl(SOURCE_REPO_URL))?.let(::add)
    }

    /** The source [url] would duplicate, by the same rule [createRemotes] turns it down with. */
    fun existingSourceUid(url: String): Int? {
        val ready = store.state.value as? BundleState.Ready ?: return null
        val duplicate = RemoteUrlCheck.Rejected(RemoteSourceRejection.Duplicate)
        return ready.sources.values.filterIsInstance<RemotePatchBundle>()
            .firstOrNull { checkRemoteUrl(url, it.sourceKeys()) == duplicate }
            ?.uid
    }

    /**
     * Saves and loads a new remote source for [endpoint], on prerelease with [usePrerelease] where
     * it can be. Do not use this outside an action.
     */
    private suspend fun createRemoteEntity(endpoint: String, usePrerelease: Boolean): RemotePatchBundle {
        val prereleaseUids = prefs.bundlePrereleasesEnabled.get()
        val src = createEntity("", SourceInfo.from(endpoint)).load(prereleaseUids) as RemotePatchBundle

        // Auto-enable prerelease if asked for or if the URL explicitly targets the "dev" branch
        if (src is JsonPatchBundle &&
            (src.endpointBranch == BRANCH_DEV || usePrerelease && src.supportsPrerelease)
        ) {
            val current = prereleaseUids.toMutableSet()
            current.add(src.uid.toString())
            prefs.bundlePrereleasesEnabled.update(current)
            return src.copy(usePrerelease = true)
        }
        return src
    }

    /**
     * Returns true if 'usePrerelease' should be enabled for a [JsonPatchBundle] with the given [url].
     * Prerelease is enabled if:
     * - the uid is already stored in [PreferencesManager.bundlePrereleasesEnabled] (user toggled it on)
     * - the endpoint URL explicitly targets the [BRANCH_DEV] branch.
     */
    private fun shouldUsePrerelease(uid: Int, url: String, prereleaseUids: Set<String>): Boolean =
        uid.toString() in prereleaseUids ||
                SourceUrl.parse(url)?.branch == BRANCH_DEV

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

    private fun isSourceBlocked(src: RemotePatchBundle): Boolean =
        toBlocklistKey(src.endpoint)?.let { blocklistRepository.isBlocked(it) } == true

    /**
     * Logs any user sources that appear on the current blocklist. The in-app snackbar is
     * state-driven from [blockedSources], so this only exists to surface the match in
     * logcat for support/diagnostics.
     */
    suspend fun logBlockedSources() {
        val ready = awaitReady()
        val blocked = blocklistRepository.entries.value

        val matched = ready.sources.values.mapNotNull { src ->
            val remote = src as? RemotePatchBundle ?: return@mapNotNull null
            val key = toBlocklistKey(remote.endpoint) ?: return@mapNotNull null
            val entry = blocked[key] ?: return@mapNotNull null
            Triple(remote.endpoint, remote.name, entry)
        }
        Log.d(LOG_TAG, "logBlockedSources: blocked=${blocked.size}, matched=${matched.size}")
        matched.forEach { (endpoint, name, entry) ->
            Log.i(LOG_TAG, "Blocked source disabled: $name endpoint=$endpoint reason=${entry.reason}")
        }
    }

    /** Suspends until the sources have been read from the database for the first time. */
    suspend fun awaitReady(): BundleState.Ready =
        bundleState.filterIsInstance<BundleState.Ready>().first { !it.metadataLoading }

    /** Returns the blocklist key for a normalized bundle URL, or null for hosts other than a [CodeHost]. */
    private fun toBlocklistKey(normalizedUrl: String): String? =
        SourceUrl.parse(normalizedUrl)?.repositoryKey?.lowercase(Locale.US)

    /** Returns true if [uid] corresponds to a currently loaded bundle. */
    fun isUidLoaded(uid: Int): Boolean =
        (store.state.value as? BundleState.Ready)?.sources?.containsKey(uid) == true

    /** Returns the endpoint URL of [uid] if it is a remote bundle, or null otherwise. */
    fun getEndpointForUid(uid: Int): String? =
        ((store.state.value as? BundleState.Ready)?.sources?.get(uid) as? RemotePatchBundle)?.endpoint

    /** Returns the user-visible name of [uid], or null if the bundle is not currently loaded. */
    fun getNameForUid(uid: Int): String? =
        (store.state.value as? BundleState.Ready)?.sources?.get(uid)?.name

    /**
     * Returns the current UID of the loaded bundle whose endpoint matches [endpoint], or null
     * if no such bundle is loaded. Uses [SourceUrl.normalizeBundleUrl] for comparison so that
     * GitHub shorthand and raw URLs for the same repo are treated as equal.
     */
    fun resolveUidForEndpoint(endpoint: String): Int? {
        val normalizedInput = runCatching { SourceUrl.normalizeBundleUrl(endpoint) }
            .getOrElse { endpoint.lowercase(Locale.US) }
        return (store.state.value as? BundleState.Ready)?.sources?.entries
            ?.firstOrNull { (_, src) ->
                (src as? RemotePatchBundle)?.let { bundle ->
                    runCatching { SourceUrl.normalizeBundleUrl(bundle.endpoint) }
                        .getOrElse { bundle.endpoint.lowercase(Locale.US) } == normalizedInput
                } == true
            }?.key
    }

    /**
     * Updates [sources] from their endpoints. With [force] the latest release is downloaded even
     * when its version matches the installed one, which repairs a bundle that failed to load.
     */
    suspend fun update(
        vararg sources: RemotePatchBundle,
        force: Boolean = false,
        showMessage: Boolean = false,
        allowUnsafeNetwork: Boolean = false,
    ) {
        val uids = sources.map { it.uid }.toSet()
        store.dispatch(
            Update(
                UpdateRequest(
                    target = UpdateTarget(uids = uids),
                    force = force,
                    showMessage = showMessage,
                    allowUnsafeNetwork = allowUnsafeNetwork,
                )
            )
        )
    }

    /**
     * Updates [sources] as their update action does. A source that failed to load may hold a broken
     * jar of the current version, which a plain version check would keep, so it is downloaded again.
     */
    suspend fun updateOrRepair(sources: List<RemotePatchBundle>, showMessage: Boolean = false) {
        val (failed, loaded) = sources.partition { it.state is PatchBundleSource.State.Failed }
        if (failed.isNotEmpty()) update(*failed.toTypedArray(), force = true, showMessage = showMessage)
        if (loaded.isNotEmpty()) update(*loaded.toTypedArray(), showMessage = showMessage)
    }

    /**
     * Trusts the key the latest bundle of [source] is signed with, after an update refused it for
     * not being signed by the key the source trusted, and updates the source again.
     */
    suspend fun trustNewSigningKey(source: RemotePatchBundle) {
        val refused = metadataFetchErrorsFlow.value[source.uid] as? PatchBundleSignerChangedException ?: return
        source.trustSigningKey(refused.signer)
        metadataFetchErrorsFlow.update { it - source.uid }
        update(source, showMessage = true)
    }

    /**
     * Same as [updateCheck] but suspends until the update job fully completes.
     * Waits for any in-progress update to finish first, then runs its own one as [updateJob].
     *
     * @param reportUpToDate False for a check whose caller already shows it ran, which then ends
     *   without a progress result when nothing was new.
     */
    suspend fun updateCheckAndAwait(allowUnsafeNetwork: Boolean = false, reportUpToDate: Boolean = true) {
        awaitReady()
        val request = UpdateRequest(
            target = UpdateTarget(allEnabled = true),
            allowUnsafeNetwork = allowUnsafeNetwork,
            reportUpToDate = reportUpToDate,
        )
        // Run as the one update job, since two updates of a source share its staging file
        while (true) {
            val (job, ours) = updateJobMutex.withLock {
                updateJob?.takeIf { it.isActive }?.let { it to false }
                    ?: (launchRemoteUpdateJob(request) to true)
            }
            job.join()
            if (ours) return
        }
    }

    /**
     * Updates every remote bundle that is currently enabled.
     * Disabled bundles are skipped - they will be updated automatically when re-enabled.
     * Blocked sources are skipped even if enabled.
     * Follows [PreferencesManager.autoUpdates], which can hold it to a check that leaves what it
     * finds in [pendingUpdates], or skip it altogether.
     *
     * @param allowUnsafeNetwork When `true`, downloads whatever the auto updates setting and the
     *   network allow. Use this when the user explicitly requests an update (e.g. "Update & patch"
     *   dialog action).
     */
    suspend fun updateCheck(allowUnsafeNetwork: Boolean = false) {
        // Launch dispatches this alongside the first reload, and a check that runs ahead of it
        // finds no sources and leaves the whole launch without updates. Started past the store
        // queue, so it does not wait out the disabled sources being read in the meantime
        awaitReady()
        startRemoteUpdateJob(
            // Nobody asked for it, so it only tells what it brought or what went wrong
            UpdateRequest(
                target = UpdateTarget(allEnabled = true),
                allowUnsafeNetwork = allowUnsafeNetwork,
                reportUpToDate = false,
                onLaunch = true,
            )
        )
    }

    /** A remote source that has an update waiting, and the version waiting for it. */
    data class AvailableBundleUpdate(val bundleUid: Int, val version: String)

    /**
     * Silently checks whether any remote bundle has a newer version available.
     * Does NOT download or apply the update - only compares version signatures.
     *
     * Used by [app.morphe.manager.worker.UpdateCheckWorker] for background update notifications.
     *
     * @return The first updated bundle found and its latest version (e.g. "4.21.0"),
     *   or null if no updates are available or the check could not be completed.
     */
    suspend fun checkForBundleUpdatesQuiet(): AvailableBundleUpdate? {
        if (!networkInfo.isConnected()) return null

        // Only sources an update can reach, or the notification points at one that never comes.
        // The background check can run before the app has read them, so it waits for that
        val remoteBundles = awaitSnapshot().enabledSources.filterIsInstance<RemotePatchBundle>()

        return availableUpdates(remoteBundles).firstOrNull()
    }

    /**
     * The [bundles] with a newer release than the one installed, read from the versions alone,
     * which costs a few kilobytes rather than the bundles themselves. A source that cannot be
     * reached is left out.
     */
    private suspend fun availableUpdates(bundles: List<RemotePatchBundle>): List<AvailableBundleUpdate> {
        if (bundles.isEmpty()) return emptyList()

        return try {
            // Checked in parallel, as each one waits on the network
            coroutineScope {
                bundles
                    .map { bundle ->
                        async {
                            try {
                                val latest = bundle.fetchLatestReleaseInfo().version.normalizeVersion()
                                // The installed signature keeps the tag's prefix, so both sides are normalized
                                val installed = bundle.installedVersionSignature?.normalizeVersion()
                                if (latest.isNotEmpty() && installed != latest)
                                    AvailableBundleUpdate(bundle.uid, latest)
                                else
                                    null
                            } catch (e: Exception) {
                                Log.w(LOG_TAG, "Failed to check update for bundle ${bundle.name}", e)
                                null
                            }
                        }
                    }
                    .awaitAll()
                    .filterNotNull()
            }
        } catch (e: Exception) {
            Log.e(LOG_TAG, "Failed to quietly check for bundle updates", e)
            emptyList()
        }
    }

    private inner class Update(private val request: UpdateRequest) : Action<BundleState> {
        override fun toString() = if (request.force) "Redownload remote bundles" else "Update check"

        override suspend fun ActionContext.execute(
            current: BundleState
        ): BundleState {
            startRemoteUpdateJob(request)
            return current
        }

        override suspend fun catch(exception: Exception) {
            Log.e(LOG_TAG, "Failed to update patches", exception)
            messages.showIfInForeground(R.string.sources_download_fail, exception.simpleMessage())
        }
    }

    private suspend fun startRemoteUpdateJob(request: UpdateRequest) {
        var queued = false
        updateJobMutex.withLock {
            if (updateJob?.isActive == true) {
                // Opening the manager checks for updates from the application scope, and again
                // from HomeScreen when it was launched from an update notification. Both ask for
                // the same bundles, so running the second one would download them twice and raise
                // a duplicate progress snackbar
                if (activeUpdateRequest?.covers(request) == true) {
                    Log.d(LOG_TAG, "Skipping update request already covered by the running one")
                    return
                }
                queued = true
            } else {
                launchRemoteUpdateJob(request)
            }
        }
        if (queued) {
            enqueueUpdateRequest(request)
        }
    }

    /**
     * Starts [request] as [updateJob], which then takes up the requests queued meanwhile.
     * Call it with [updateJobMutex] held and no job active.
     */
    private fun launchRemoteUpdateJob(request: UpdateRequest): Job {
        activeUpdateRequest = request
        return scope.launch {
            try {
                performRemoteUpdateWithResult(request)
            } finally {
                updateJobMutex.withLock {
                    updateJob = null
                    activeUpdateRequest = null
                }
                val next = drainPendingUpdateRequests()
                if (next != null) {
                    startRemoteUpdateJob(next)
                }
            }
        }.also { updateJob = it }
    }

    private suspend fun performRemoteUpdateWithResult(request: UpdateRequest) = coroutineScope {
        val force = request.force
        val showMessage = request.showMessage
        val allowUnsafeNetwork = request.allowUnsafeNetwork
        val predicate = predicateFor(request.target)
        val autoUpdates = prefs.autoUpdates.get()
        try {
            // Turned off, the launch check does not even say it is offline
            if (request.onLaunch && !allowUnsafeNetwork && !autoUpdates.checksOnLaunch) return@coroutineScope

            if (!networkInfo.isConnected()) {
                Log.d(LOG_TAG, "No internet connection for bundle update")
                showFinished(BundleUpdateResult.NoInternet)
                return@coroutineScope
            }

            val targets = (store.state.value as? BundleState.Ready)?.sources?.values
                .orEmpty()
                .filterIsInstance<RemotePatchBundle>()
                .filter { predicate(it) }

            if (targets.isEmpty()) {
                if (showMessage) messages.showIfInForeground(R.string.sources_update_unavailable)
                bundleUpdateProgressFlow.value = null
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
                val available = availableUpdates(targets).associate { it.bundleUid to it.version }
                pendingUpdatesFlow.update { it - targets.uids() + available }
                if (available.isNotEmpty()) showFinished(BundleUpdateResult.UpdatesAvailable, targets.size)
                else showUpToDate(request, targets.size)
                return@coroutineScope
            }

            markActiveUpdateUids(targets.uids())

            bundleUpdateProgressFlow.value = BundleUpdateProgress(
                total = currentUpdateTotal(targets.size),
                completed = 0,
                phase = BundleUpdatePhase.Checking,
                result = BundleUpdateResult.None,
                quiet = !request.reportUpToDate,
            )

            val bundleBytes = ConcurrentHashMap<Int, Pair<Long, Long?>>()
            val completedCount = AtomicInteger(0)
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
                            if (isRemoteUpdateCancelled(bundle.uid)) return@async null

                            Log.d(LOG_TAG, "Updating patch bundle: ${bundle.name}")

                            activeNamesMap[bundle.uid] = progressLabelFor(bundle)
                            val active = activeNamesMap.entries.toMutableList()
                            bundleUpdateProgressFlow.update {
                                it?.copy(activeNames = active.map { e -> e.value }, activeUids = active.map { e -> e.key })
                            }

                            val result = try {
                                val onProgress: PatchBundleDownloadProgress = { bytesRead, bytesTotal ->
                                    if (isRemoteUpdateCancelled(bundle.uid)) throw BundleUpdateCancelled()
                                    bundleBytes[bundle.uid] = bytesRead to bytesTotal
                                    val snapshot = bundleBytes.values.toList()
                                    val aggRead = snapshot.sumOf { it.first }
                                    val knownTotals = snapshot.mapNotNull { it.second }
                                    val aggTotal = if (knownTotals.size == snapshot.size) knownTotals.sum() else null
                                    bundleUpdateProgressFlow.update { progress ->
                                        progress?.copy(
                                            phase = BundleUpdatePhase.Downloading,
                                            bytesRead = aggRead,
                                            bytesTotal = aggTotal,
                                        )
                                    }
                                }
                                val r = if (force) bundle.downloadLatest(onProgress) else bundle.update(onProgress)
                                // Clear any previous metadata error on success
                                metadataFetchErrorsFlow.update { it - bundle.uid }
                                r
                            } catch (_: BundleUpdateCancelled) {
                                bundleBytes.remove(bundle.uid)
                                null
                            } catch (e: CancellationException) {
                                bundleBytes.remove(bundle.uid)
                                activeNamesMap.remove(bundle.uid)
                                throw e
                            } catch (e: Exception) {
                                bundleBytes.remove(bundle.uid)
                                metadataFetchErrorsFlow.update { it + (bundle.uid to e) }
                                handleBundleDownloadError(e, bundle, announce = !request.onLaunch)
                                null
                            }

                            val nextTotal = currentUpdateTotal(targets.size)
                            val newCompleted = completedCount.incrementAndGet().coerceAtMost(nextTotal)
                            activeNamesMap.remove(bundle.uid)
                            val stillActive = activeNamesMap.entries.toMutableList()
                            bundleUpdateProgressFlow.update { progress ->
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
            } catch (e: Exception) {
                Log.e(LOG_TAG, "Failed to update patches", e)
                showFinished(BundleUpdateResult.Error, phase = BundleUpdatePhase.Finalizing)
                messages.showIfInForeground(R.string.sources_download_fail, e.simpleMessage())
                return@coroutineScope
            }

            // Updated, or found to have nothing newer, so nothing waits on the user anymore
            pendingUpdatesFlow.update { it - targets.uids() }

            if (updated.isEmpty()) {
                if (showMessage) messages.showIfInForeground(R.string.sources_update_unavailable)
                showUpToDate(request, targets.size)
                return@coroutineScope
            }

            dispatchAction("Apply updated bundles") {
                updated.forEach { (src, downloadResult) ->
                    if (dao.getProps(src.uid) == null) return@forEach
                    val rawName = runCatching {
                        PatchBundle(src.patchesJarFile.absolutePath).manifest?.name
                    }.getOrNull()?.trim().takeUnless { it.isNullOrBlank() } ?: src.name
                    val name = if (src.uid == DEFAULT_SOURCE_UID) rawName else ensureUniqueName(rawName, src.uid)
                    val now = System.currentTimeMillis()

                    updateDb(src.uid) {
                        it.copy(
                            versionHash = downloadResult.versionSignature,
                            name = name,
                            createdAt = downloadResult.assetCreatedAtMillis ?: it.createdAt,
                            updatedAt = now
                        )
                    }
                }

                doReload()
            }

            if (showMessage) messages.showIfInForeground(R.string.sources_update_success)
            showFinished(BundleUpdateResult.Success, targets.size, BundleUpdatePhase.Finalizing)
        } finally {
            clearActiveUpdateState()
        }
    }

    /** Ends a check of [count] sources that found nothing new, said only by a check that reports it. */
    private fun showUpToDate(request: UpdateRequest, count: Int) {
        if (request.reportUpToDate) showFinished(BundleUpdateResult.NoUpdates, count)
        else bundleUpdateProgressFlow.value = null
    }

    /** Shows how an update of [count] sources ended, until the next one starts or for a few seconds. */
    private fun showFinished(
        result: BundleUpdateResult,
        count: Int = 1,
        phase: BundleUpdatePhase = BundleUpdatePhase.Checking
    ) {
        val finished = BundleUpdateProgress(total = count, completed = count, phase = phase, result = result)
        bundleUpdateProgressFlow.value = finished
        // A result equal to the one before would otherwise be taken down on the earlier clock
        bundleUpdateAutoClearJob?.cancel()
        bundleUpdateAutoClearJob = scope.launch {
            delay(4.seconds)
            bundleUpdateProgressFlow.compareAndSet(finished, null)
        }
    }

    private fun List<RemotePatchBundle>.uids() = mapTo(mutableSetOf(), RemotePatchBundle::uid)

    private class BundleUpdateCancelled : Exception()

    /** See [snapshot]. */
    class SourcesSnapshot(ready: BundleState.Ready, val blocked: Map<Int, BlocklistRepository.BlockedEntry>) {
        /** Whether some source's metadata is still being read. */
        val metadataLoading: Boolean = ready.metadataLoading

        /** Every source, in the order the user arranged them. */
        val sources: List<PatchBundleSource> = ready.sources.values.toList()

        /** What every source holds, disabled and blocked ones included. */
        val info: PersistentMap<Int, PatchBundleInfo.Global> = ready.info

        /** What the sources patching uses hold: enabled and off the blocklist. */
        val enabledInfo: Map<Int, PatchBundleInfo.Global> =
            info.filter { (uid, bundle) -> bundle.enabled && uid !in blocked }

        /** The sources patching uses, in the order the user arranged them. */
        val enabledSources: List<PatchBundleSource> = sources.filter { it.uid in enabledInfo }

        /** How many patches the sources patching uses hold. */
        val patchCount = enabledInfo.values.sumOf { it.patches.size }

        /** What the sources patching uses know about each app, built once per read of them. */
        val appMetadata = BundleAppMetadata.buildFrom(enabledInfo)

        /**
         * [appMetadata] widened to every bundle, disabled and blocked ones included.
         * A patched app outlives the state of the source it came from, so what the bundle knows
         * about it stays the last description of an app whose own artifacts are gone.
         */
        val allAppMetadata = BundleAppMetadata.buildFrom(info)
    }

    sealed class BundleState {
        /** DB not yet read - UI shows shimmer */
        data object Loading : BundleState()

        /** Pipeline ready (even if sources list is empty) */
        data class Ready(
            val sources: PersistentMap<Int, PatchBundleSource> = persistentMapOf(),
            val info: PersistentMap<Int, PatchBundleInfo.Global> = persistentMapOf(),
            /** True while enabled sources are still being read in the background. */
            val metadataLoading: Boolean = false,
        ) : BundleState()
    }

    /** Why [createRemotes] leaves a URL out. */
    enum class RemoteSourceRejection(@StringRes val messageRes: Int) {
        Invalid(R.string.sources_management_invalid_url),
        Blocked(R.string.sources_management_blocked),
        Duplicate(R.string.sources_management_already_exists),
    }

    /** What importing a file as a local source would do, as [checkLocal] finds it. */
    sealed interface LocalFileCheck {
        /** Becomes a source of its own, saved under [uid]. */
        data class New(val uid: Int) : LocalFileCheck

        /** Is another version of the local source [uid], shown as [title], which it replaces. */
        data class Update(val uid: Int, val title: String) : LocalFileCheck

        /** Is the very file a source already holds. */
        data object Duplicate : LocalFileCheck

        /** Is not a patch bundle at all. */
        data object NotBundle : LocalFileCheck
    }

    /** A URL checked against what [createRemotes] accepts. */
    sealed interface RemoteUrlCheck {
        /** Would be added, as a source reading [endpoint]. */
        data class Accepted(val endpoint: String) : RemoteUrlCheck {
            /** Whether the source could start on prerelease, see [createRemotes]. */
            val supportsPrerelease get() = JsonPatchBundle.supportsPrerelease(endpoint)
        }

        data class Rejected(val reason: RemoteSourceRejection) : RemoteUrlCheck
    }

    enum class BundleUpdateResult {
        None,           // Update in progress
        Success,        // Successfully updated
        NoUpdates,      // Already up to date
        NoInternet,     // No internet connection
        Error,          // Error occurred
        UpdatesAvailable, // Checked only, the updates found wait in pendingUpdates
    }

    data class BundleUpdateProgress(
        val total: Int,
        val completed: Int,
        val currentBundleName: String? = null,
        val activeNames: List<String> = emptyList(),
        /** Sources being downloaded right now, read in the same pass as [activeNames]. */
        val activeUids: List<Int> = emptyList(),
        val phase: BundleUpdatePhase = BundleUpdatePhase.Checking,
        val bytesRead: Long = 0L,
        val bytesTotal: Long? = null,
        val result: BundleUpdateResult = BundleUpdateResult.None, // Morphe
        /** Whether the update says nothing while it only checks, as nothing new may turn up. */
        val quiet: Boolean = false,
    )

    enum class BundleUpdatePhase {
        Checking,
        Downloading,
        Finalizing,
    }

    data class ImportProgress(
        val processed: Int,
        val total: Int,
        val currentBundleName: String? = null,
        val phase: BundleImportPhase = BundleImportPhase.Processing,
        val bytesRead: Long = 0L,
        val bytesTotal: Long? = null,
        val isStepBased: Boolean = false,
    )

    enum class BundleImportPhase {
        Processing,
        Downloading,
        Finalizing,
    }

    /**
     * Adds or removes [uid] from a set of bundle UID preference keys, reporting whether it changed.
     */
    private fun MutableSet<String>.toggleUid(uid: Int, enabled: Boolean) =
        if (enabled) add(uid.toString()) else remove(uid.toString())

    /**
     * Export all third-party remote bundles as a list of snapshots.
     */
    suspend fun exportCustomBundles(): List<BundleSnapshot> {
        // Only the toggles the user set are exported. Prerelease implied by a "dev" endpoint is
        // derived from the URL again on import, so it must not be baked into the snapshot
        val prereleaseUids = prefs.bundlePrereleasesEnabled.get()
        val experimentalUids = prefs.bundleExperimentalVersionsEnabled.get()

        return dao.all()
            .filter { it.uid != DEFAULT_SOURCE_UID && it.source !is Source.Local }
            .map { entity ->
                BundleSnapshot(
                    name = entity.name,
                    displayName = entity.displayName,
                    source = entity.source.toString(),
                    autoUpdate = true,
                    enabled = entity.enabled,
                    sortOrder = entity.sortOrder,
                    createdAt = entity.createdAt,
                    updatedAt = entity.updatedAt,
                    prerelease = entity.uid.toString() in prereleaseUids,
                    experimentalVersions = entity.uid.toString() in experimentalUids,
                )
            }
    }

    /**
     * Import strategy for [importCustomBundles].
     */
    enum class ImportMode {
        /** Add only bundles whose endpoint is not present. Keep everything else. */
        Merge,
        /** Match the backup exactly: remove custom remotes not in the backup, then add missing ones. */
        Replace,
    }

    /**
     * Import a list of [BundleSnapshot] entries produced by [exportCustomBundles].
     *
     * In [ImportMode.Merge] mode this only adds bundles whose endpoint is not already present.
     * In [ImportMode.Replace] mode this first removes existing custom remote bundles that are
     * absent from [snapshots] (the default source and local bundles are always kept), then adds
     * the missing ones. Triggers a full reload and starts a download job for newly added bundles.
     *
     * Returns once the bundles are in place, so what a backup refers to them by, such as the
     * selections made from them, finds them when it is imported right after.
     */
    suspend fun importCustomBundles(
        snapshots: List<BundleSnapshot>,
        mode: ImportMode = ImportMode.Merge,
    ) {
        // Empty snapshot in Merge mode is a no-op; in Replace mode it still needs to clear existing customs
        if (snapshots.isEmpty() && mode == ImportMode.Merge) return

        dispatchAction("Import custom bundles ($mode)", await = true) { state ->
            val ready = state as? BundleState.Ready ?: return@dispatchAction state

            val incomingEndpoints = snapshots
                .mapNotNull { runCatching { SourceUrl.normalizeBundleUrl(it.source) }.getOrNull() }
                .map { it.lowercase(Locale.US) }
                .toSet()

            val customRemotes = ready.sources.values
                .filterIsInstance<RemotePatchBundle>()
                .filter { it.uid != DEFAULT_SOURCE_UID }

            var changedAny = false

            // Toggles are collected here and written once at the end, so a backup with many
            // sources does not commit the preference store twice per source
            val prereleaseUids = prefs.bundlePrereleasesEnabled.get().toMutableSet()
            val experimentalUids = prefs.bundleExperimentalVersionsEnabled.get().toMutableSet()
            var togglesChanged = false

            // Replace mode: remove custom remotes whose endpoint is not in the backup
            if (mode == ImportMode.Replace) {
                val toRemove = customRemotes
                    .filter { it.endpoint.lowercase(Locale.US) !in incomingEndpoints }
                if (toRemove.isNotEmpty()) {
                    toRemove.forEach { bundle ->
                        dao.remove(bundle.uid)
                        directoryOf(bundle.uid).deleteRecursively()
                        forgetBundle(bundle.uid)
                    }
                    val removedUids = toRemove.map { it.uid }.toSet()
                    removedUids.forEach { uid ->
                        togglesChanged = prereleaseUids.toggleUid(uid, false) || togglesChanged
                        togglesChanged = experimentalUids.toggleUid(uid, false) || togglesChanged
                    }
                    metadataFetchErrorsFlow.update { it - removedUids }
                    val (affectedCount, remaining) = cancelRemoteUpdates(removedUids)
                    updateProgressAfterRemoval(affectedCount, remaining)
                    changedAny = true
                }
            }

            // Bundles that survive the (possible) Replace pruning - used to skip duplicates
            val keptCustoms = customRemotes.filter {
                mode == ImportMode.Merge || it.endpoint.lowercase(Locale.US) in incomingEndpoints
            }
            // Grows as sources are added, so a backup listing one twice adds it once
            val knownEndpoints = keptCustoms.mapTo(mutableSetOf()) { it.endpoint.lowercase(Locale.US) }

            // Replace mode also reconciles the enabled toggle; Merge preserves the local state.
            if (mode == ImportMode.Replace) {
                val snapshotByEndpoint = snapshots.mapNotNull { snapshot ->
                    runCatching { SourceUrl.normalizeBundleUrl(snapshot.source) }.getOrNull()
                        ?.lowercase(Locale.US)
                        ?.let { it to snapshot }
                }.toMap()
                keptCustoms.forEach { bundle ->
                    val snapshot = snapshotByEndpoint[bundle.endpoint.lowercase(Locale.US)]
                        ?: return@forEach
                    if (bundle.enabled != snapshot.enabled) {
                        updateDb(bundle.uid) { it.copy(enabled = snapshot.enabled) }
                        changedAny = true
                    }
                    // Reconcile prerelease and experimental-version toggles by endpoint,
                    // so they survive a cross-device import
                    snapshot.prerelease?.let {
                        togglesChanged = prereleaseUids.toggleUid(bundle.uid, it) || togglesChanged
                    }
                    snapshot.experimentalVersions?.let {
                        togglesChanged = experimentalUids.toggleUid(bundle.uid, it) || togglesChanged
                    }
                }
            }

            snapshots.forEach { snapshot ->
                val normalizedUrl = runCatching {
                    SourceUrl.normalizeBundleUrl(snapshot.source)
                }.getOrNull() ?: return@forEach

                if (!knownEndpoints.add(normalizedUrl.lowercase(Locale.US))) return@forEach
                if (toBlocklistKey(normalizedUrl)?.let(blocklistRepository::isBlocked) == true) return@forEach

                val created = createEntity(
                    name = snapshot.name,
                    source = Source.from(normalizedUrl),
                    displayName = snapshot.displayName,
                    sortOrder = snapshot.sortOrder,
                    createdAt = snapshot.createdAt,
                    updatedAt = snapshot.updatedAt,
                    enabled = snapshot.enabled,
                )
                // New bundles get fresh UIDs, so carry the toggles over by UID
                if (snapshot.prerelease == true) {
                    togglesChanged = prereleaseUids.toggleUid(created.uid, true) || togglesChanged
                }
                if (snapshot.experimentalVersions == true) {
                    togglesChanged = experimentalUids.toggleUid(created.uid, true) || togglesChanged
                }
                changedAny = true
            }

            if (togglesChanged) {
                prefs.edit {
                    prefs.bundlePrereleasesEnabled.value = prereleaseUids.toSet()
                    prefs.bundleExperimentalVersionsEnabled.value = experimentalUids.toSet()
                }
                changedAny = true
            }

            if (!changedAny) return@dispatchAction state

            val newState = doReload()

            startRemoteUpdateJob(
                UpdateRequest(
                    target = UpdateTarget(custom = { bundle ->
                        bundle.uid != DEFAULT_SOURCE_UID &&
                                // Disabled bundles are not refreshed, but ones that were never
                                // downloaded still need their initial fetch
                                (bundle.enabled || bundle.state is PatchBundleSource.State.Missing) &&
                                snapshots.any { s ->
                                    bundle.endpoint.equals(
                                        runCatching { SourceUrl.normalizeBundleUrl(s.source) }.getOrNull(),
                                        ignoreCase = true
                                    )
                                }
                    })
                )
            )

            newState
        }
    }

    internal companion object {
        const val DEFAULT_SOURCE_UID = 0
        const val LOCAL_IMPORT_STEPS = 2

        /** Sources whose bundles are read at once, see [loadMetadata]. */
        private const val METADATA_LOAD_PARALLELISM = 4

        // Create default entity with sortOrder 0
        fun createDefaultEntity() = PatchBundleEntity(
            uid = DEFAULT_SOURCE_UID,
            name = "",
            displayName = null,
            versionHash = null,
            source = Source.API,
            enabled = true,
            sortOrder = 0,
            createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis()
        )
    }
}
