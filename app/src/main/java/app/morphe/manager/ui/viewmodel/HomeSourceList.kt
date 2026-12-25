/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import app.morphe.manager.domain.bundles.PatchBundleSource
import app.morphe.manager.domain.bundles.RemotePatchBundle
import app.morphe.manager.domain.bundles.PatchBundleSource.Extensions.isHeldBack
import app.morphe.manager.domain.manager.CategoryState
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.domain.manager.SourceBundleSortMode
import app.morphe.manager.domain.manager.SourceCategoryStore
import app.morphe.manager.domain.manager.SourceGrouping
import app.morphe.manager.domain.repository.BlocklistRepository
import app.morphe.manager.domain.repository.PatchBundleRepository
import app.morphe.manager.domain.repository.SourceMuteRepository
import app.morphe.manager.domain.repository.appsBrought
import app.morphe.manager.patcher.patch.BundleAppMetadata
import app.morphe.manager.patcher.patch.PatchBundleInfo
import app.morphe.manager.ui.model.CategoryGroup
import app.morphe.manager.ui.model.SourceFilterMode
import app.morphe.manager.ui.model.groupedByCategory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Apps a source still [brought] to the home screen, out of all it [listed], and how many of them
 * were left out on arrival without the user having looked yet. None listed drops the card's row.
 */
data class SourceAppCount(val brought: Int, val listed: Int, val unseen: Int) {
    companion object {
        val NONE = SourceAppCount(0, 0, 0)
    }
}

/** The apps and patches of a source the page's search finds, at least one of them above zero. */
data class SourceSearchMatches(val apps: Int, val patches: Int)

/**
 * What a search of the sources page looks through: the patches and apps of every source, disabled
 * ones included, as a disabled source still answers a patch search. Built once per change of the
 * bundles rather than per keystroke.
 */
class SourceSearch internal constructor(
    bundleInfo: Map<Int, PatchBundleInfo> = emptyMap(),
    appMetadata: Map<String, BundleAppMetadata> = emptyMap(),
    blocked: Set<Int> = emptySet()
) {
    // The texts PatchInfo.matchesQuery and appMatchesQuery read, lowercased once here, so a
    // keystroke runs a plain contains instead of a case-blind one, which costs several times more.
    // Blocked sources stay out, since nothing they hold is reachable anyway
    private val sources: List<SearchedSource> = bundleInfo.mapNotNull { (uid, info) ->
        if (uid in blocked) return@mapNotNull null
        SearchedSource(
            uid = uid,
            apps = info.listedApps.map { packageName ->
                searchText(appMetadata[packageName]?.displayName, packageName)
            },
            patches = info.patches.map { searchText(it.displayName, it.description) }
        )
    }

    /**
     * What [query] finds in each source, apps and patches alike, so one query answers which source
     * carries them. Apps kept from a source still count, as this is how they are found again.
     */
    fun matches(query: String): Map<Int, SourceSearchMatches> {
        if (query.isEmpty()) return emptyMap()
        val needle = query.lowercase(Locale.ROOT)
        return buildMap {
            sources.forEach { source ->
                val apps = source.apps.count { needle in it }
                val patches = source.patches.count { needle in it }
                if (apps > 0 || patches > 0) put(source.uid, SourceSearchMatches(apps, patches))
            }
        }
    }
}

private class SearchedSource(val uid: Int, val apps: List<String>, val patches: List<String>)

/** [texts] as one lowercased text, joined by a line break that no single line query can span. */
private fun searchText(vararg texts: String?): String =
    texts.filterNotNull().joinToString("\n").lowercase(Locale.ROOT)

/**
 * The patch sources as the sources page lists them, with everything their cards show. The page
 * puts them in its own sort, filter and search with [arrange]. Compared by identity, as a deep
 * comparison would walk every patch of every source.
 */
class SourceListState internal constructor(
    /** Every source, in the order the user dragged them into. */
    val sources: List<PatchBundleSource> = emptyList(),
    val isLoading: Boolean = true,
    val sortMode: SourceBundleSortMode = SourceBundleSortMode.MANUAL,
    val grouping: SourceGrouping = SourceGrouping.NONE,
    val categoryState: CategoryState = CategoryState(),
    val patchCounts: Map<Int, Int> = emptyMap(),
    val appCounts: Map<Int, SourceAppCount> = emptyMap(),
    val activeUpdateUids: Set<Int> = emptySet(),
    val metadataFetchErrors: Map<Int, Throwable> = emptyMap(),
    val blocked: Map<Int, BlocklistRepository.BlockedEntry> = emptyMap(),
    /** Uids of the sources declaring experimental app versions. */
    val withExperimentalVersions: Set<Int> = emptySet(),
    /** Uids, as text, of the sources the user turned experimental versions on for. */
    val experimentalVersionsEnabled: Set<String> = emptySet(),
    /** Uids of the sources built for a newer patcher than this manager ships. */
    val outdatedManager: Set<Int> = emptySet(),
    /** Uids of the sources skipped for having taken the process down while being read. */
    val heldBack: Set<Int> = emptySet(),
    val search: SourceSearch = SourceSearch()
) {
    /** Whether any source needs attention, the ones [SourceFilterMode.ISSUES] lists. */
    val hasIssues: Boolean = sources.any { matches(it, SourceFilterMode.ISSUES) }

    fun matches(source: PatchBundleSource, filter: SourceFilterMode): Boolean = filter.matches(
        source = source,
        blocked = source.uid in blocked,
        unreachable = source.uid in metadataFetchErrors
    )

    /** [arranged] sorted into the user's categories, see [groupedByCategory] for [expandAll]. */
    fun grouped(arranged: List<PatchBundleSource>, expandAll: Boolean): List<CategoryGroup<PatchBundleSource>> =
        arranged.groupedByCategory(categoryState, expandAll) { it.uid.toString() }

    /** The category that has all of [uids] in it, with every source it holds, or null when none has. */
    fun categoryHolding(uids: Set<Int>): CategoryGroup<PatchBundleSource>? {
        if (uids.isEmpty()) return null
        return grouped(sources, expandAll = true).firstOrNull { group ->
            group.items.mapTo(mutableSetOf()) { it.uid }.containsAll(uids)
        }
    }

    /**
     * The sources [filter] and [query] leave, in [sortMode], with [manualOrder] standing for the
     * user's own order so a drag in progress shows before it is saved. [searchMatches] is what
     * [search] found for [query].
     */
    fun arrange(
        manualOrder: List<Int>,
        filter: SourceFilterMode,
        query: String,
        searchMatches: Map<Int, SourceSearchMatches>
    ): List<PatchBundleSource> {
        val filtered = sources.sortedForSourceSort(sortMode, manualOrder).filter { matches(it, filter) }
        if (query.isEmpty()) return filtered
        return filtered
            .filter { source -> source.matchesQuery(query) || source.uid in searchMatches }
            // A source the query names comes first, then the ones patching an app it names, then
            // the rest by matching patches. The sort is stable, so ties keep the order the sort
            // mode gave them, and clearing the query drops back to that order untouched
            .sortedWith(
                compareByDescending<PatchBundleSource> { it.matchesQuery(query) }
                    .thenByDescending { searchMatches[it.uid]?.apps ?: 0 }
                    .thenByDescending { searchMatches[it.uid]?.patches ?: 0 }
            )
    }
}

/**
 * What the home screen reads of the sources: the ones each alert is about, and the links the local
 * network permission is asked for.
 */
data class HomeSourceSummary(
    val outdatedManager: Set<Int> = emptySet(),
    val heldBack: Set<Int> = emptySet(),
    val blocked: Set<Int> = emptySet(),
    val unreachable: Set<Int> = emptySet(),
    /** Links of the enabled remote sources. */
    val remoteEndpoints: Set<String> = emptySet()
)

/** What the bundles say of each source, read off their patches once per change of the bundles. */
private class SourceCatalog(
    bundleState: PatchBundleRepository.BundleState,
    val blocked: Map<Int, BlocklistRepository.BlockedEntry>
) {
    private val ready = bundleState as? PatchBundleRepository.BundleState.Ready
    val isLoading = ready == null
    val sources: List<PatchBundleSource> = ready?.sources?.values?.toList().orEmpty()
    val bundleInfo: Map<Int, PatchBundleInfo> = ready?.info.orEmpty()
    val patchCounts = bundleInfo.mapValues { (_, info) -> info.patches.size }
    val withExperimentalVersions = bundleInfo.filterValues { it.hasExperimentalVersions() }.keys
    // Reading what a source requires opens its patches.jar, so it is answered here, off the screen
    val outdatedManager = uidsWhere { it.requiresManagerUpdate }
    val heldBack = uidsWhere { it.isHeldBack }

    private fun uidsWhere(predicate: (PatchBundleSource) -> Boolean): Set<Int> =
        sources.filter(predicate).mapTo(mutableSetOf()) { it.uid }
}

private data class SourceHealth(
    val activeUpdateUids: Set<Int>,
    val metadataFetchErrors: Map<Int, Throwable>
)

private data class SourceListPrefs(
    val sortMode: SourceBundleSortMode,
    val grouping: SourceGrouping,
    val categoryState: CategoryState,
    val experimentalVersionsEnabled: Set<String>
)

/**
 * The sources page's list: the sources with what their cards show, built from the bundles, the
 * state of their updates, the apps kept from them and the preferences arranging them.
 *
 * Owned by [HomeViewModel], which runs it in its own scope.
 */
class HomeSourceList(
    private val scope: CoroutineScope,
    patchBundleRepository: PatchBundleRepository,
    sourceMuteRepository: SourceMuteRepository,
    private val prefs: PreferencesManager,
    categoryStore: SourceCategoryStore
) {
    /** Changes the user's own categories, whose items are the uids of the sources. */
    val categories = CategoryActions(categoryStore, Int::toString)

    // Sources, their state and their bundles all from the one state, as the repository's flows
    // derived from it would each rebuild the catalog, and some of those mixed old and new
    private val catalog = combine(
        patchBundleRepository.bundleState,
        patchBundleRepository.blockedSources,
        ::SourceCatalog
    ).flowOn(Dispatchers.Default).shareIn(scope, SharingStarted.Eagerly, replay = 1)

    // Apart from the rest, so the search a query runs through stays the same while updates come
    private val search = combine(catalog, patchBundleRepository.allAppMetadata) { catalog, appMetadata ->
        SourceSearch(catalog.bundleInfo, appMetadata, catalog.blocked.keys)
    }.flowOn(Dispatchers.Default)

    // Updates come and go many times a minute, so they leave what is read off the bundles alone
    private val health = combine(
        patchBundleRepository.activeUpdateUidsFlow,
        patchBundleRepository.metadataFetchErrors,
        ::SourceHealth
    )

    private val appCounts = combine(
        catalog,
        sourceMuteRepository.mutedSources,
        sourceMuteRepository.unseenNewApps
    ) { catalog, keptFrom, unseenNewApps ->
        catalog.bundleInfo.mapValues { (uid, info) ->
            val listed = info.listedApps
            SourceAppCount(
                brought = info.appsBrought(keptFrom).size,
                listed = listed.size,
                // An app the source has since dropped is nothing left to look at
                unseen = unseenNewApps[uid].orEmpty().count { it in listed }
            )
        }
    }

    private val listPrefs = combine(
        prefs.sourceBundleSortMode.flow,
        prefs.sourceGrouping.flow,
        categoryStore.state,
        prefs.bundleExperimentalVersionsEnabled.flow
    ) { sortMode, grouping, categoryState, experimental ->
        SourceListPrefs(SourceBundleSortMode.fromPreference(sortMode), grouping, categoryState, experimental)
    }

    val state: StateFlow<SourceListState> = combine(
        catalog, search, appCounts, health, listPrefs
    ) { catalog, search, appCounts, health, listPrefs ->
        SourceListState(
            sources = catalog.sources,
            isLoading = catalog.isLoading,
            sortMode = listPrefs.sortMode,
            grouping = listPrefs.grouping,
            categoryState = listPrefs.categoryState,
            patchCounts = catalog.patchCounts,
            appCounts = appCounts,
            activeUpdateUids = health.activeUpdateUids,
            metadataFetchErrors = health.metadataFetchErrors,
            blocked = catalog.blocked,
            withExperimentalVersions = catalog.withExperimentalVersions,
            experimentalVersionsEnabled = listPrefs.experimentalVersionsEnabled,
            outdatedManager = catalog.outdatedManager,
            heldBack = catalog.heldBack,
            search = search
        )
    }.stateIn(scope, SharingStarted.Eagerly, SourceListState())

    // Apart from the list, as it changes with every source an update starts and finishes, and the
    // whole home screen would recompose with it
    val summary: StateFlow<HomeSourceSummary> = state.map { list ->
        HomeSourceSummary(
            outdatedManager = list.outdatedManager,
            heldBack = list.heldBack,
            blocked = list.blocked.keys,
            unreachable = list.metadataFetchErrors.keys,
            remoteEndpoints = list.sources.filterIsInstance<RemotePatchBundle>()
                .filter { it.enabled }
                .mapTo(mutableSetOf()) { it.endpoint }
        )
    }.stateIn(scope, SharingStarted.Eagerly, HomeSourceSummary())

    fun setSortMode(mode: SourceBundleSortMode) {
        scope.launch { prefs.sourceBundleSortMode.update(mode.name) }
    }

    fun setGrouping(grouping: SourceGrouping) {
        scope.launch { prefs.sourceGrouping.update(grouping) }
    }
}

private fun List<PatchBundleSource>.sortedForSourceSort(
    sortMode: SourceBundleSortMode,
    manualOrder: List<Int>
): List<PatchBundleSource> = when (sortMode) {
    SourceBundleSortMode.MANUAL -> {
        val byUid = associateBy { it.uid }
        val ordered = manualOrder.mapNotNull { uid -> byUid[uid] }
        val orderedUids = ordered.map { it.uid }.toSet()
        ordered + filter { it.uid !in orderedUids }
    }

    SourceBundleSortMode.LAST_UPDATED -> sortedWith(
        compareByDescending<PatchBundleSource> { it.releasedAt ?: 0L }
            .thenBy { it.sourceSortTitle() }
            .thenBy { it.uid }
    )

    SourceBundleSortMode.NAME_ASC -> sortedWith(
        compareBy<PatchBundleSource> { it.sourceSortTitle() }
            .thenBy { it.uid }
    )

    SourceBundleSortMode.NAME_DESC -> sortedWith(
        compareByDescending<PatchBundleSource> { it.sourceSortTitle() }
            .thenBy { it.uid }
    )

    SourceBundleSortMode.ENABLED_FIRST -> sortedWith(
        compareByDescending<PatchBundleSource> { it.enabled }
            .thenBy { it.sourceSortTitle() }
            .thenBy { it.uid }
    )
}

private fun PatchBundleSource.sourceSortTitle(): String =
    displayTitle.lowercase(Locale.ROOT)

/** Whether the source's own name answers to a search query, before its patches are consulted. */
private fun PatchBundleSource.matchesQuery(query: String): Boolean =
    displayTitle.contains(query, ignoreCase = true) || name.contains(query, ignoreCase = true)
