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
import app.morphe.manager.domain.bundles.PatchBundleSource.Extensions.usesPrerelease
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.notification.UpdateNotificationDelivery
import app.morphe.manager.patcher.patch.BundleAppMetadata
import app.morphe.manager.patcher.patch.PatchBundle
import app.morphe.manager.patcher.patch.PatchBundleIncompleteException
import app.morphe.manager.patcher.patch.PatchBundleInfo
import app.morphe.manager.patcher.patch.PatchInfo
import app.morphe.manager.patcher.patch.splitsBuildsOf
import app.morphe.manager.util.*
import app.morphe.patcher.currentPatcherVersion
import app.morphe.patcher.patch.FormFactor
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.mutate
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toPersistentMap
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import app.morphe.manager.data.room.bundles.Source as SourceInfo
import app.morphe.manager.domain.backup.BundleSnapshot
import app.morphe.manager.domain.repository.BlocklistRepository.Companion.entryFor
import app.morphe.manager.domain.selection.PatchSelectionUtils.inSourceOrder
import app.morphe.manager.notification.UserMessages

class PatchBundleRepository(
    private val app: Application,
    private val messages: UserMessages,
    private val remoteBundleServices: RemoteBundleServices,
    private val networkInfo: NetworkInfo,
    private val prefs: PreferencesManager,
    private val blocklistRepository: BlocklistRepository,
    private val linkChecker: SourceLinkChecker,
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
    suspend fun awaitSnapshot(): SourcesSnapshot = snapshot.filterNotNull().first()

    /** Path of the installed patches of each source, or of the enabled ones alone. */
    suspend fun awaitPatchFiles(enabledOnly: Boolean = false): Map<Int, String> = awaitSnapshot()
        .let { if (enabledOnly) it.enabledSources else it.sources }
        .mapNotNull { source -> source.patchBundle?.let { source.uid to it.patchesJar } }
        .toMap()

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
            .mapNotNull { src -> blocklist.entryFor(src.endpoint)?.let { entry -> src.uid to entry } }
            .toMap()

    /**
     * The enabled sources scoped to [packageName] at [version].
     *
     * [readFormFactor] reads the build the APK is for, see
     * [app.morphe.manager.domain.apk.ApkFormFactorResolver]. It narrows the patches of a source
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
        bundles.map { [_, bundleInfo] ->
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
            .filter { [_, patches] -> patches.isNotEmpty() }

    /**
     * [PatchBundleSource.Extensions.patchSourceHeaders] for the sources [uids], or when there are
     * none for every source with patches for [packageName].
     */
    suspend fun patchSourceHeaders(packageName: String, uids: Collection<Int>): PatchSourceHeaders? {
        val wanted = uids.ifEmpty { simpleSourceChoices(packageName).map { [bundle, _] -> bundle.uid } }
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

    private val updater = PatchBundleUpdater(
        scope = scope,
        messages = messages,
        networkInfo = networkInfo,
        prefs = prefs,
        blocklist = blocklistRepository,
        unnamed = app.getString(R.string.home_app_info_patches_name_fallback),
        sources = ::remoteSources,
        install = ::installUpdates
    )

    /** See [PatchBundleUpdater.fetchErrors]. */
    val metadataFetchErrors = updater.fetchErrors

    /** See [PatchBundleUpdater.progress]. */
    val bundleUpdateProgress = updater.progress

    /**
     * Whether an update of the sources is running, for what only waits it out and has no use for
     * [bundleUpdateProgress] changing with every chunk downloaded.
     */
    val isUpdatingBundles: StateFlow<Boolean> = bundleUpdateProgress
        .map { it?.result == BundleUpdateResult.None }
        .stateIn(scope, SharingStarted.Eagerly, false)

    /** See [PatchBundleUpdater.pendingUpdates]. */
    val pendingUpdates = updater.pendingUpdates

    /** See [PatchBundleUpdater.activeUids]. */
    val activeUpdateUidsFlow = updater.activeUids

    private val localImportMutex = Mutex()

    fun snapshotSelection(selection: PatchSelection): SelectionPayload {
        val sourcesByUid = sources.value.associateBy { it.uid }
        return SelectionPayload(
            bundles = selection.inSourceOrder(sourcesByUid.keys.toList()).map { [bundleUid, patches] ->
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
        loadGuard.prepare()

        val entities = loadEntitiesEnforcingOfficialOrder()

        val sources = entities.associate { it.uid to it.load() }.toMutableMap()

        val hasOutOfDateNames = sources.values.any { it.isNameOutOfDate }
        if (hasOutOfDateNames) dispatchAction(
            "Sync names"
        ) { state ->
            val ready = state as? BundleState.Ready ?: return@dispatchAction state
            val nameChanges = ready.sources.mapNotNull { [_, src] ->
                if (!src.isNameOutOfDate) return@mapNotNull null
                val newName = src.patchBundle?.manifest?.name?.takeIf { it != src.name }
                    ?: return@mapNotNull null

                src.uid to newName
            }
            val sources = ready.sources.toMutableMap()
            val info = ready.info.toMutableMap()
            nameChanges.forEach { [uid, name] ->
                updateDb(uid) { it.copy(name = name) }
                sources[uid] = sources[uid]!!.copy(name = name)
                info[uid] = info[uid]?.copy(name = name) ?: return@forEach
            }

            ready.copy(sources = sources.toPersistentMap(), info = info.toPersistentMap())
        }
        // Only enabled sources hold the screens back. Disabled ones are read in an action of their
        // own, so the list is ready without waiting on sources nothing is patched with
        val info = loadMetadata(sources.filterValues { it.enabled }).toMutableMap()
        if (sources.values.any { !it.enabled && it.patchBundle != null }) dispatchAction(
            "Load disabled bundles"
        ) { state ->
            val ready = state as? BundleState.Ready ?: return@dispatchAction state
            // Read from the sources as they are now, as actions queued ahead may have changed them
            val unread = ready.sources.filter { [uid, src] -> uid !in ready.info && src.patchBundle != null }
            if (unread.isEmpty()) return@dispatchAction state
            ready.copy(info = ready.info.puttingAll(loadMetadata(unread)))
        }

        // Ensure official bundle has default display name if none is set
        val officialSource = sources[0]
        if (officialSource != null && officialSource.displayName.isNullOrBlank()) {
            updateDb(officialSource.uid) { it.copy(displayName = SOURCE_NAME) }
            sources[officialSource.uid] = officialSource.copy(displayName = SOURCE_NAME)
        }

        return BundleState.Ready(sources.toPersistentMap(), info.toPersistentMap())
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

    private suspend fun loadMetadata(sources: Map<Int, PatchBundleSource>): Map<Int, PatchBundleInfo.Global> {
        // Map bundles -> sources
        val map = sources.mapNotNull { [_, src] ->
            (src.patchBundle ?: return@mapNotNull null) to src
        }.toMap()

        if (map.isEmpty()) return emptyMap()

        val failures = mutableListOf<Pair<Int, Throwable>>()

        val metadata = map.mapNotNull { [bundle, src] ->
            try {
                src.uid to PatchBundleInfo.Global(
                    name = src.displayTitle,
                    version = bundle.manifest?.version,
                    uid = src.uid,
                    enabled = src.enabled,
                    patches = readPatches(src.uid, src.patchesJarFile, bundle),
                    patcherVersion = bundle.manifest?.patcherVersion,
                    requiresNewerPatcher = bundle.manifest?.requiresNewerPatcher() == true,
                )
            } catch (error: Throwable) {
                failures += src.uid to error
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
                null
            }
        }.toMap()

        // Recorded before the patches are published, so an app a source leaves out never gets a
        // card first. A failure here costs the leaving out, not the source
        try {
            sourceMuteRepository.leaveOutNewApps(metadata)
        } catch (e: SQLException) {
            Log.e(LOG_TAG, "Failed to leave out new apps", e)
        }

        if (failures.isNotEmpty()) {
            dispatchAction("Mark bundles as failed") { state ->
                val ready = state as? BundleState.Ready ?: return@dispatchAction state
                ready.copy(sources = ready.sources.mutate {
                    failures.forEach { [uid, throwable] ->
                        it[uid] = it[uid]?.copy(error = throwable) ?: return@forEach
                    }
                })
            }
        }

        return metadata
    }

    /** The patches in [bundle], read from its dex only when the file changed since the last read. */
    private fun readPatches(uid: Int, patchesJar: File, bundle: PatchBundle): List<PatchInfo> {
        val stamp = loadGuard.stampOf(patchesJar)
        metadataCache[uid]?.takeIf { it.stamp == stamp }?.let { return it.patches }

        return loadGuard.read(uid, patchesJar) { PatchBundle.Loader.metadata(bundle) }
            .also { metadataCache[uid] = CachedMetadata(stamp, it) }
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

    private fun PatchBundleEntity.load(): PatchBundleSource {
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
                usePrerelease = prefs.bundlePrereleasesEnabled.getBlocking().contains(uid.toString()),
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
                usePrerelease = shouldUsePrerelease(uid, source.url.toString()),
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
                queueUpdate(
                    BundleUpdateRequest(
                        target = BundleUpdateTarget(custom = { bundle ->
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
            val removedUids = bundles.map { it.uid }.toSet()
            takeOffDisk(removedUids)
            sources -= removedUids
            info -= removedUids

            ready.copy(sources = sources.toPersistentMap(), info = info.toPersistentMap())
        }

    /** Removes the sources [uids] with everything kept for them. The state is left to the caller. */
    private suspend fun takeOffDisk(uids: Set<Int>) {
        // A download still running would bring the directory back
        updater.cancel(uids)
        uids.forEach { uid ->
            dao.remove(uid)
            directoryOf(uid).deleteRecursively()
            forgetBundle(uid)
        }
        updater.forgetErrors(uids)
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
     * a disabled one picks it up once enabled again, see [disable]. One already on the channel
     * asked for has nothing to download.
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
                    val src = mut[uid]
                    if (src?.usesPrerelease == usePrerelease) return@forEach
                    val updated = when (src) {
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
                queueUpdate(BundleUpdateRequest(target = BundleUpdateTarget(uids = switched), force = true))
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
    suspend fun createLocal(createStream: suspend () -> InputStream) = importLocal(targetUid = null, createStream)

    /**
     * Replaces the file behind an existing local source instead of adding a second one.
     *
     * A local source is identified by the hash of its file, so re-adding an updated bundle lands
     * under a new uid and leaves the patch selection and options - both keyed by uid - behind on
     * the old entry. Reusing [uid] keeps them attached. Entries for patches the new file no
     * longer has are ignored on read, exactly as they are after a remote bundle updates.
     */
    suspend fun replaceLocal(uid: Int, createStream: suspend () -> InputStream) =
        importLocal(targetUid = uid, createStream)

    private suspend fun importLocal(targetUid: Int?, createStream: suspend () -> InputStream): Int? =
        localImportMutex.withLock {
            val tempFile = withContext(Dispatchers.IO) { File.createTempFile("local_bundle", ".jar", app.cacheDir) }
            try {
                // A provider that went away or a read cut short ends the import, not the app
                val digest = try {
                    withContext(Dispatchers.IO) {
                        tempFile.outputStream().use { output ->
                            createStream().use { input ->
                                input.sha256Digest { buffer, read -> output.write(buffer, 0, read) }
                            }
                        }
                    }
                } catch (e: Exception) {
                    reportImportFailure(e)
                    return@withLock null
                }

                val manifestName = runCatching {
                    PatchBundle(tempFile.absolutePath).manifest?.name
                }.getOrNull()?.takeUnless { it.isBlank() }

                val uid = targetUid ?: localUidOf(digest)
                val existingProps = dao.getProps(uid)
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

                val imported = try {
                    (entity.load() as LocalPatchBundle).replace(tempFile)
                    true
                } catch (e: Exception) {
                    reportImportFailure(e)

                    // The file is swapped in one step, so a replaced bundle is still intact
                    if (existingProps == null) withContext(Dispatchers.IO) {
                        dao.remove(uid)
                        directoryOf(uid).deleteRecursively()
                    }
                    false
                }
                dispatchAction(if (targetUid != null) "Replace bundle" else "Add bundle") { doReload() }
                uid.takeIf { imported }
            } finally {
                tempFile.delete()
            }
        }

    private fun reportImportFailure(e: Exception) {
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

            val takenKeys = linkChecker.keysOf(remoteSources(ready)).toMutableSet()
            val rejections = linkedSetOf<RemoteSourceRejection>()
            val created = mutableListOf<RemotePatchBundle>()
            try {
                for (url in urls) {
                    when (val check = linkChecker.check(url, takenKeys)) {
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

            val endpoint = when (val check = linkChecker.check(url, remoteSources(ready, except = current))) {
                is RemoteUrlCheck.Rejected -> {
                    messages.showIfInForeground(check.reason.messageRes)
                    return@dispatchAction state
                }
                is RemoteUrlCheck.Accepted -> check.endpoint
            }

            // Whatever the old link left behind, such as a refused release or a download still
            // running, is of no use to the new one
            updater.cancel(setOf(current.uid))
            directoryOf(current.uid).deleteRecursively()
            forgetBundle(current.uid)
            updater.forgetErrors(setOf(current.uid))

            val changed = createEntity("", SourceInfo.from(endpoint), uid = current.uid).load() as RemotePatchBundle
            update(changed)
            ready.copy(sources = ready.sources.putting(changed.uid, changed))
        }

    /**
     * Checks [url] against the sources there are now, the way [createRemotes] will, so a form can
     * flag it before it is submitted. With [replacing], the way [changeRemoteLink] will.
     */
    fun checkRemoteUrl(url: String, replacing: RemotePatchBundle? = null): RemoteUrlCheck =
        linkChecker.check(url, remoteSources(except = replacing))

    /** The source [url] would duplicate, by the same rule [createRemotes] turns it down with. */
    fun existingSourceUid(url: String): Int? = linkChecker.duplicateOf(url, remoteSources())?.uid

    private fun remoteSources(
        state: BundleState = store.state.value,
        except: RemotePatchBundle? = null
    ): List<RemotePatchBundle> = (state as? BundleState.Ready)?.sources?.values.orEmpty()
        .filterIsInstance<RemotePatchBundle>()
        .filter { it.uid != except?.uid }

    /**
     * Saves and loads a new remote source for [endpoint], on prerelease with [usePrerelease] where
     * it can be. Do not use this outside an action.
     */
    private suspend fun createRemoteEntity(endpoint: String, usePrerelease: Boolean): RemotePatchBundle {
        val src = createEntity("", SourceInfo.from(endpoint)).load() as RemotePatchBundle

        // Auto-enable prerelease if asked for or if the URL explicitly targets the "dev" branch
        if (src is JsonPatchBundle &&
            (src.endpointBranch == BRANCH_DEV || usePrerelease && src.supportsPrerelease)
        ) {
            val current = prefs.bundlePrereleasesEnabled.get().toMutableSet()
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
    private fun shouldUsePrerelease(uid: Int, url: String): Boolean =
        prefs.bundlePrereleasesEnabled.getBlocking().contains(uid.toString()) ||
                SourceUrl.parse(url)?.branch == BRANCH_DEV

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
            val entry = blocked.entryFor(remote.endpoint) ?: return@mapNotNull null
            Triple(remote.endpoint, remote.name, entry)
        }
        Log.d(LOG_TAG, "logBlockedSources: blocked=${blocked.size}, matched=${matched.size}")
        matched.forEach { [endpoint, name, entry] ->
            Log.i(LOG_TAG, "Blocked source disabled: $name endpoint=$endpoint reason=${entry.reason}")
        }
    }

    /** Suspends until the sources have been read from the database for the first time. */
    suspend fun awaitReady(): BundleState.Ready =
        bundleState.filterIsInstance<BundleState.Ready>().first()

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
            ?.firstOrNull { [_, src] ->
                (src as? RemotePatchBundle)?.let { bundle ->
                    runCatching { SourceUrl.normalizeBundleUrl(bundle.endpoint) }
                        .getOrElse { bundle.endpoint.lowercase(Locale.US) } == normalizedInput
                } == true
            }?.key
    }

    /**
     * Updates [sources] from their endpoints. With [force] the latest release is downloaded even
     * when its version matches the installed one, which repairs a bundle that failed to load.
     *
     * For what the user asks of a source itself, so it downloads whatever the auto updates setting
     * and the network allow.
     */
    suspend fun update(
        vararg sources: RemotePatchBundle,
        force: Boolean = false,
        showMessage: Boolean = false,
    ) {
        val uids = sources.map { it.uid }.toSet()
        queueUpdate(
            BundleUpdateRequest(
                target = BundleUpdateTarget(uids = uids),
                force = force,
                showMessage = showMessage,
                allowUnsafeNetwork = true
            )
        )
    }

    /**
     * Updates [sources] as their update action does. A source that failed to load may hold a broken
     * jar of the current version, which a plain version check would keep, so it is downloaded again.
     */
    suspend fun updateOrRepair(sources: List<RemotePatchBundle>, showMessage: Boolean = false) {
        val [failed, loaded] = sources.partition { it.state is PatchBundleSource.State.Failed }
        if (failed.isNotEmpty()) update(*failed.toTypedArray(), force = true, showMessage = showMessage)
        if (loaded.isNotEmpty()) update(*loaded.toTypedArray(), showMessage = showMessage)
    }

    /**
     * Trusts the key the latest bundle of [source] is signed with, after an update refused it for
     * not being signed by the key the source trusted, and updates the source again.
     */
    suspend fun trustNewSigningKey(source: RemotePatchBundle) {
        val refused = metadataFetchErrors.value[source.uid] as? PatchBundleSignerChangedException ?: return
        source.trustSigningKey(refused.signer)
        updater.forgetErrors(setOf(source.uid))
        update(source, showMessage = true)
    }

    /**
     * Same as [updateCheck] but suspends until the update job fully completes.
     * Waits for any in-progress update to finish first, then runs its own one.
     *
     * @param reportUpToDate False for a check whose caller already shows it ran, which then ends
     *   without a progress result when nothing was new.
     */
    suspend fun updateCheckAndAwait(allowUnsafeNetwork: Boolean = false, reportUpToDate: Boolean = true) {
        awaitReady()
        val request = BundleUpdateRequest(
            target = BundleUpdateTarget(allEnabled = true),
            allowUnsafeNetwork = allowUnsafeNetwork,
            reportUpToDate = reportUpToDate,
        )
        updater.runAndAwait(request)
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
        updater.start(
            // Nobody asked for it, so it only tells what it brought or what went wrong
            BundleUpdateRequest(
                target = BundleUpdateTarget(allEnabled = true),
                allowUnsafeNetwork = allowUnsafeNetwork,
                reportUpToDate = false,
                onLaunch = true,
            )
        )
    }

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

        return updater.availableUpdates(remoteBundles).firstOrNull()
    }

    private suspend fun installUpdates(updated: Map<RemotePatchBundle, PatchBundleDownloadResult>) =
        // Awaited, as an update that follows compares the releases with the versions this one sets
        dispatchAction("Apply updated bundles", await = true) {
            updated.forEach { [src, downloadResult] ->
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

    /**
     * Starts [request] through the store queue. Asked for from within an action, the update then
     * reads the sources as that action leaves them.
     */
    private suspend fun queueUpdate(request: BundleUpdateRequest) = store.dispatch(Update(request))

    private inner class Update(private val request: BundleUpdateRequest) : Action<BundleState> {
        override fun toString() = if (request.force) "Redownload remote bundles" else "Update check"

        override suspend fun ActionContext.execute(
            current: BundleState
        ): BundleState {
            updater.start(request)
            return current
        }

        override suspend fun catch(exception: Exception) {
            Log.e(LOG_TAG, "Failed to update patches", exception)
            messages.showIfInForeground(R.string.sources_download_fail, exception.simpleMessage())
        }
    }

    /** See [snapshot]. */
    class SourcesSnapshot(ready: BundleState.Ready, val blocked: Map<Int, BlocklistRepository.BlockedEntry>) {
        /** Every source, in the order the user arranged them. */
        val sources: List<PatchBundleSource> = ready.sources.values.toList()

        /** What every source holds, disabled and blocked ones included. */
        val info: PersistentMap<Int, PatchBundleInfo.Global> = ready.info

        /** What the sources patching uses hold: enabled and off the blocklist. */
        val enabledInfo: Map<Int, PatchBundleInfo.Global> =
            info.filter { [uid, bundle] -> bundle.enabled && uid !in blocked }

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
        ) : BundleState()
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
                    val removedUids = toRemove.map { it.uid }.toSet()
                    takeOffDisk(removedUids)
                    removedUids.forEach { uid ->
                        togglesChanged = prereleaseUids.toggleUid(uid, false) || togglesChanged
                        togglesChanged = experimentalUids.toggleUid(uid, false) || togglesChanged
                    }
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
                if (blocklistRepository.isBlocked(normalizedUrl)) return@forEach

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

            queueUpdate(
                BundleUpdateRequest(
                    target = BundleUpdateTarget(custom = { bundle ->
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
