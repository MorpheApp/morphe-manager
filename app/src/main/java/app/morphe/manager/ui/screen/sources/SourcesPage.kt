/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.sources

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.morphe.manager.R
import app.morphe.manager.domain.bundles.*
import app.morphe.manager.domain.bundles.PatchBundleSource.Extensions.hasPrereleaseChannel
import app.morphe.manager.domain.bundles.PatchBundleSource.Extensions.isDefault
import app.morphe.manager.domain.bundles.PatchBundleSource.Extensions.usesPrerelease
import app.morphe.manager.domain.bundles.RemoteUrlCheck
import app.morphe.manager.domain.manager.SourceBundleSortMode
import app.morphe.manager.domain.manager.SourceGrouping
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.ui.model.BundleChangelogRequest
import app.morphe.manager.ui.model.CategoryGroup
import app.morphe.manager.ui.model.SourceFilterMode
import app.morphe.manager.ui.screen.home.*
import app.morphe.manager.ui.screen.patcher.IncompatiblePatcherVersionDialog
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.CategoryActions
import app.morphe.manager.ui.viewmodel.HomeViewModel
import app.morphe.manager.ui.viewmodel.SourceAppCount
import app.morphe.manager.ui.viewmodel.SourceListState
import app.morphe.manager.util.*
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import com.composables.icons.materialsymbols.roundedfilled.*
import org.koin.compose.koinInject
import sh.calvin.reorderable.ReorderableItem

/** Enough placeholder rows to fill the page on open without implying a count. */
private val SourceShimmerRows = (0 until 4).toList()

/**
 * The sources page of the main screen: every patch source as a card folding out its details and
 * actions, searched from the page's header, sorted, filtered and grouped from a panel docked under
 * the list, and long-pressed into a selection acted on at once or dragged into order.
 *
 * @param bottomBarHeight Height of the navigation floating over the page, which the list ends clear of.
 * @param state The panels docked under the list, held by the screen, whose navigation gives way to them.
 * @param onboardingState Set while the tour runs, which points into the first source.
 * @param alertsHeight How far down the alerts reach under the header, which the list starts below.
 * @param onHeaderHeightChange Told the header's height, for the alerts floating over the page below it.
 * @param onSourceAdded Called once sources are submitted from the add source panel.
 */
@Composable
fun SourcesPage(
    homeViewModel: HomeViewModel,
    bottomBarHeight: Dp,
    state: SourcesPageState,
    onboardingState: OnboardingState? = null,
    alertsHeight: () -> Dp = { 0.dp },
    onHeaderHeightChange: (Dp) -> Unit = {},
    onSourceAdded: () -> Unit = {}
) {

    // Replacing the file of a local source keeps its uid, so the patch selection and options
    // stay attached instead of being stranded on a freshly added second source
    val openLocalBundleUpdatePicker = rememberAdaptiveFilePicker(
        mimeTypes = MPP_FILE_MIME_TYPES,
        onResult = { uri ->
            val uid = homeViewModel.sources.localBundleUpdateUid
            homeViewModel.sources.localBundleUpdateUid = null
            if (uri != null && uid != null) homeViewModel.sources.updateLocalSource(uid, uri)
        }
    )

    val openBundlePicker = rememberAdaptiveMultiFilePicker(
        mimeTypes = MPP_FILE_MIME_TYPES,
        onResult = homeViewModel.sources::pickBundles
    )

    // The files picked are held outside for the picker's round trip, so they go once the panel does
    LaunchedEffect(state.isAddingSource) {
        if (!state.isAddingSource) homeViewModel.sources.clearPickedBundles()
    }

    // Read here rather than by the screen, so an update recomposes this page alone
    val list by homeViewModel.sourceList.state.collectAsStateWithLifecycle()

    SourcesPageContent(
        list = list,
        bottomBarHeight = bottomBarHeight,
        state = state,
        onboardingState = onboardingState,
        alertsHeight = alertsHeight,
        onHeaderHeightChange = onHeaderHeightChange,
        addSourcePanel = {
            AddSourcePanel(
                visible = state.isAddingSource,
                onClose = state::closeAddSource,
                onSubmit = { urls, options ->
                    homeViewModel.sources.addSources(urls, options)
                    state.closeAddSource()
                    onSourceAdded()
                },
                onPickFiles = { openBundlePicker() },
                onRemoveFile = homeViewModel.sources::unpickBundle,
                localFiles = homeViewModel.sources.pickedBundleImports,
                onCheckUrl = homeViewModel.patchBundleRepository::checkRemoteUrl,
                modifier = Modifier.fillMaxWidth()
            )
        },
        onDelete = homeViewModel.sources::removeSources,
        onToggleEnabled = homeViewModel.sources::toggleSources,
        onUpdate = { bundles ->
            // A local source has nothing to fetch from, so it asks for a replacement file instead,
            // which can only be picked for one at a time
            val local = bundles.singleOrNull()?.takeUnless { it is RemotePatchBundle }
            if (local != null) {
                homeViewModel.sources.localBundleUpdateUid = local.uid
                openLocalBundleUpdatePicker()
            } else {
                homeViewModel.sources.updateSources(bundles.filterIsInstance<RemotePatchBundle>())
            }
        },
        onRename = { bundle ->
            homeViewModel.sources.bundleToRename = bundle
            homeViewModel.sources.showRenameBundleDialog = true
        },
        onReorder = homeViewModel.sources::reorderSources,
        onSetUsePrerelease = homeViewModel.sources::setUsePrerelease,
        onSetUseExperimentalVersions = homeViewModel.sources::setUseExperimentalVersions,
        onTrustSigningKey = homeViewModel.sources::trustNewSigningKey,
        onSortModeChange = homeViewModel.sourceList::setSortMode,
        onGroupingChange = homeViewModel.sourceList::setGrouping,
        categories = homeViewModel.sourceList.categories,
        onCheckChangedLink = { url, bundle -> homeViewModel.patchBundleRepository.checkRemoteUrl(url, replacing = bundle) },
        onChangeLink = homeViewModel.sources::changeSourceLink
    )
}

@Composable
private fun SourcesPageContent(
    list: SourceListState,
    bottomBarHeight: Dp,
    state: SourcesPageState,
    onboardingState: OnboardingState?,
    alertsHeight: () -> Dp,
    onHeaderHeightChange: (Dp) -> Unit,
    addSourcePanel: @Composable () -> Unit,
    onDelete: (List<PatchBundleSource>) -> Unit,
    // Flips each source, on or off
    onToggleEnabled: (List<PatchBundleSource>) -> Unit,
    onUpdate: (List<PatchBundleSource>) -> Unit,
    onRename: (PatchBundleSource) -> Unit,
    onReorder: (List<Int>) -> Unit,
    onSetUsePrerelease: (List<PatchBundleSource>, Boolean) -> Unit,
    onSetUseExperimentalVersions: (List<PatchBundleSource>, Boolean) -> Unit,
    onTrustSigningKey: (RemotePatchBundle) -> Unit,
    onSortModeChange: (SourceBundleSortMode) -> Unit,
    onGroupingChange: (SourceGrouping) -> Unit,
    categories: CategoryActions<Int>,
    // The link a source was added with, as the user typed it
    onCheckChangedLink: (String, RemotePatchBundle) -> RemoteUrlCheck,
    onChangeLink: (RemotePatchBundle, String) -> Unit
) {
    val messages: UserMessages = koinInject()

    // Aliases for values used many times in the body
    val sources = list.sources
    val isLoadingSources = list.isLoading
    val metadataFetchErrors = list.metadataFetchErrors
    val blockedSources = list.blocked
    val withExperimentalVersions = list.withExperimentalVersions
    val experimentalVersionsEnabled = list.experimentalVersionsEnabled

    // The tour points into the first source, so it stays open while the tour runs
    val isTourRunning = onboardingState != null

    // The sources a delete waits on confirmation for, one from its card or several from a selection
    val bundlesToDelete = remember { mutableStateOf<List<PatchBundleSource>>(emptyList()) }
    // Set when the user flips pre-releases on, from a card or a selection: the switch waits for
    // confirmation first, so the meaning of unstable testing builds is explained before anything changes
    val bundlesToConfirmPrerelease = remember { mutableStateOf<List<PatchBundleSource>>(emptyList()) }
    // Search, sorting and filtering are offered from two sources up
    val isSearchable = sources.size >= 2
    val search = rememberSearchFieldState(searchable = isSearchable)
    var pickedFilter by rememberSaveable { mutableStateOf(SourceFilterMode.ALL) }
    // An alert's list holds while any source still needs attention, then gives way to the picked one
    val sourceFilter = if (state.isShowingIssues && list.hasIssues) SourceFilterMode.ISSUES else pickedFilter
    // Not while loading, when the sources are only not there yet
    LaunchedEffect(isSearchable, isLoadingSources) {
        if (!isLoadingSources && !isSearchable) {
            state.isListOptionsOpen = false
            pickedFilter = SourceFilterMode.ALL
        }
    }
    // Expanded state lifted out of LazyColumn so it survives scroll-off-screen recomposition
    var expandedBundleUids by remember { mutableStateOf<Set<Int>>(emptySet()) }

    // Drag-and-drop state
    val listState = rememberLazyListState()
    val listBackdrop = rememberGlassBackdrop()
    // The rows the tour points at are on the first card, which has to be in the list for them to
    // bring themselves into view
    val tourTarget = onboardingState?.target
    LaunchedEffect(tourTarget) {
        if (tourTarget in SourceTourTargets && listState.firstVisibleItemIndex > 0) listState.scrollToItem(0)
    }
    var localOrder by remember { mutableStateOf(sources.map { it.uid }) }
    var isDragging by remember { mutableStateOf(false) }
    LaunchedEffect(sources) {
        val sourceUids = sources.map { it.uid }
        // A source deleted or gone from under the selection is nothing left to act on
        state.selection.retain { it in sourceUids }
        if (isDragging) return@LaunchedEffect
        localOrder = localOrder.reconciledWith(sourceUids)
    }
    val sourceSortMode = list.sortMode
    // The tour points into the first source, which a collapsed category would hide
    val isGrouped = list.grouping == SourceGrouping.CATEGORIES && isSearchable && !isTourRunning
    val isManualSort = sourceSortMode == SourceBundleSortMode.MANUAL
    // The list otherwise holds on to whichever source led it, which a new order leaves somewhere
    // in the middle, so a new order starts the list over from its top. A search ranks its results,
    // so every new query is a new order too, and so is a new filter or grouping. Requested in the
    // pass that brings the order, so the list is laid out from the top at once rather than a frame
    // later
    val order = listOf(sourceSortMode, sourceFilter, isGrouped, search.query)
    OnValueChange(order) { listState.requestScrollToItem(0) }
    val searchMatches = remember(list.search, search.query) { list.search.matches(search.query) }
    val visibleSources = remember(list, localOrder, sourceFilter, search.query, searchMatches) {
        list.arrange(localOrder, sourceFilter, search.query, searchMatches)
    }
    // What a search or a filter finds is shown whichever category it is in
    val isExpandingAll = search.isFiltering || sourceFilter.isActive
    val rows = remember(list, visibleSources, isGrouped, isExpandingAll, state.reorder) {
        list.rows(visibleSources, isGrouped, isExpandingAll, state.reorder)
    }
    val reorderedCategory = (state.reorder as? SourceReorder.Sources)?.category
    // The list holds on to the card that led the reorder, which leaves the header of its category
    // above the screen, so the list goes on from that header instead
    ScopedReorderEnd(reorderedCategory) { left ->
        val header = rows.indexOfFirst { it is SourceRow.Header && it.group.category?.id == left.category?.id }
        if (header >= 0) listState.requestScrollToItem(header)
    }
    // The alphabet rail reads positions off a list that is in name order, which a search ranking
    // results by relevance no longer is
    val alphabetScrollMode = !search.isFiltering &&
            (sourceSortMode == SourceBundleSortMode.NAME_ASC ||
                    sourceSortMode == SourceBundleSortMode.NAME_DESC)
    val sourceScrollTargets = remember(alphabetScrollMode, rows) {
        if (!alphabetScrollMode) {
            emptyList()
        } else {
            buildScrollTargets { emit ->
                rows.forEachIndexed { index, row ->
                    if (row is SourceRow.Card) emit(index, row.source.displayTitle)
                }
            }
        }
    }
    val haptic = LocalHapticFeedback.current

    fun moveRow(from: Int, to: Int) {
        when (val reorder = state.reorder) {
            is SourceReorder.Categories -> state.startCategoryReorder(reorder.order.moved(from, to))
            is SourceReorder.Sources -> localOrder = localOrder.movedWithin(reorder.uids, from, to)
            null -> Unit
        }
    }

    val bundleToShowPatches = remember { mutableStateOf<PatchBundleSource?>(null) }
    val bundleToShowApps = remember { mutableStateOf<PatchBundleSource?>(null) }
    var bundleRequiringManagerUpdate by remember { mutableStateOf<PatchBundleSource?>(null) }
    var bundleToTrustKey by remember { mutableStateOf<RemotePatchBundle?>(null) }
    var bundleToChangeLink by remember { mutableStateOf<RemotePatchBundle?>(null) }
    var bundleToShowChangelogUid by remember { mutableStateOf<Int?>(null) }

    // Switching branches invalidates whatever the changelog dialog is holding, so an open dialog
    // closes rather than keeping entries from the branch that was just left
    fun applyPrerelease(bundles: List<PatchBundleSource>, usePrerelease: Boolean) {
        if (bundles.any { it.uid == bundleToShowChangelogUid }) {
            bundleToShowChangelogUid = null
        }
        onSetUsePrerelease(bundles, usePrerelease)
    }

    fun setPrerelease(bundles: List<PatchBundleSource>, usePrerelease: Boolean) {
        if (usePrerelease) bundlesToConfirmPrerelease.value = bundles else applyPrerelease(bundles, false)
    }

    fun setExperimentalVersions(bundles: List<PatchBundleSource>, useExperimental: Boolean) =
        onSetUseExperimentalVersions(bundles, useExperimental)

    // Check if only default bundle exists
    val isSingleDefaultBundle = sources.size == 1

    // Auto-enable the default bundle if it's the only one and disabled. Keyed by that condition
    // rather than the list: the call toggles, so a second emission before it lands would undo it
    val lonelyDisabledDefault = sources.singleOrNull()?.takeIf { it.isDefault && !it.enabled }
    LaunchedEffect(lonelyDisabledDefault != null) {
        lonelyDisabledDefault?.let { onToggleEnabled(listOf(it)) }
    }

    val context = LocalContext.current
    val openUrl = rememberOpenUrl()

    fun shareText(text: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = TEXT_MIMETYPE
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(intent, null))
    }

    val patchesExporter = rememberFileExporter(
        mimeType = MPP_MIMETYPE,
        successMessage = R.string.sources_management_export_patches_success,
        failureMessage = R.string.sources_management_export_patches_failed
    )

    // Registered inside the page so it outranks the main screen's own back handling
    SearchFieldBackHandler(search)
    val searchLabel = stringResource(R.string.sources_search)
    val manualSortHint = stringResource(R.string.sources_sort_manual_hint)
    val groupHint = stringResource(R.string.sources_group_categories_hint)
    val categoryActionsUnavailable = stringResource(R.string.home_category_actions_unavailable)

    // What the options panel offers
    val listOptions = listOf(
        listOptionSection(
            R.string.sort, MaterialSymbols.Rounded.Sort.autoMirrored, sourceSortMode, SourceBundleSortMode.MANUAL
        ) { mode ->
            if (mode == SourceBundleSortMode.MANUAL) messages.show(manualSortHint)
            onSortModeChange(mode)
        },
        listOptionSection(
            R.string.filter, MaterialSymbols.Rounded.Filter_list, sourceFilter, SourceFilterMode.ALL
        ) {
            state.stopShowingIssues()
            pickedFilter = it
        },
        listOptionSection(
            R.string.group, MaterialSymbols.Rounded.Category, list.grouping, SourceGrouping.NONE
        ) { grouping ->
            // Nothing on the page offers a first category until a source is selected
            if (grouping == SourceGrouping.CATEGORIES && list.categoryState.categories.isEmpty()) {
                messages.show(groupHint)
            }
            onGroupingChange(grouping)
        }
    )

    val uncategorizedTitle = stringResource(R.string.home_category_uncategorized)
    val listReorder = state.reorder?.let { reorder ->
        ListReorder(
            onDone = {
                when (reorder) {
                    is SourceReorder.Categories -> categories.saveOrder(reorder.order)
                    is SourceReorder.Sources -> onReorder(localOrder)
                }
                state.exitReorder()
            },
            onCancel = {
                localOrder = sources.map { it.uid }
                state.exitReorder()
            },
            groupTitle = reorderedCategory?.let { it.category?.name ?: uncategorizedTitle }
        )
    }

    // Each category orders its sources on its own, so a selection spread over several has no order to edit
    val selectedCategory = if (isGrouped) list.categoryHolding(state.selection.keys.toSet()) else null

    // Every source an update reaches, the same as selecting them all and updating
    val refresh = { onUpdate(sources.filter { it is RemotePatchBundle && it.uid !in blockedSources }) }
    // Selecting, reordering and the tour each hold the list still
    val canRefresh = !isLoadingSources && !state.isSelecting && !state.isReordering && !isTourRunning

    PinnedHeaderPage(
        header = {
            PageHeader(
                title = stringResource(R.string.sources),
                subtitle = listReorder?.subtitle
                    ?: pluralStringResource(R.plurals.sources_management_subtitle, sources.size, sources.size.toString()),
                // A query would narrow the list the order is being dragged on
                search = search.takeIf { listReorder == null },
                searchLabel = searchLabel,
                searchEnabled = isSearchable
            ) {
                if (listReorder != null) {
                    ReorderHeaderActions(listReorder)
                    return@PageHeader
                }
                RefreshAction(onRefresh = refresh, enabled = canRefresh)
                AnimatedVisibility(visible = isSearchable) {
                    ListOptionsButton(
                        sortRes = sourceSortMode.labelRes,
                        filterRes = sourceFilter.labelRes.takeIf { sourceFilter.isActive },
                        open = state.isListOptionsOpen,
                        onClick = state::toggleListOptions
                    )
                }
                TitleAction(
                    icon = MaterialSymbols.RoundedFilled.Add,
                    contentDescription = stringResource(R.string.add),
                    onClick = state::openAddSource,
                    style = TitleActionStyle.Accent,
                    modifier = Modifier.tourTarget(TourTarget.ADD_SOURCE, onboardingState)
                )
            }
        },
        scrollState = listState,
        bottomBar = {
            addSourcePanel()
            ListOptionsPanel(
                visible = state.isListOptionsOpen,
                sections = listOptions,
                onClose = { state.isListOptionsOpen = false },
                modifier = Modifier.fillMaxWidth()
            )
            SourcesSelectionBar(
                state = state,
                sources = sources,
                listed = rows.filterIsInstance<SourceRow.Card>().map { it.source },
                blocked = blockedSources.keys,
                withExperimentalVersions = withExperimentalVersions,
                experimentalVersionsEnabled = experimentalVersionsEnabled,
                onUpdate = onUpdate,
                onToggleEnabled = onToggleEnabled,
                onSetPrerelease = ::setPrerelease,
                onSetExperimentalVersions = ::setExperimentalVersions,
                onDelete = { bundlesToDelete.value = it },
                onMoveToCategory = { state.categoryDialogs.isMovingSelection = true }.takeIf { isGrouped },
                // Reorder maps list positions onto the full order, so a filtered list would move
                // the wrong sources. A search is only put away, being typed again in a moment
                onStartReorder = if (
                    isManualSort && !sourceFilter.isActive && (!isGrouped || selectedCategory != null)
                ) {
                    {
                        search.collapse()
                        state.startReorder(selectedCategory)
                    }
                } else null,
                modifier = Modifier.fillMaxWidth()
            )
            CategoryActionBar(
                activeCategoryTitle = state.activeCategory?.name,
                visible = state.activeCategory != null,
                onRename = {
                    state.categoryDialogs.renaming = state.activeCategory
                    state.closeCategory()
                },
                onDelete = {
                    state.categoryDialogs.deleting = state.activeCategory
                    state.closeCategory()
                },
                onEnterReorder = {
                    search.collapse()
                    state.startCategoryReorder(list.categoryState.categories.map { it.id })
                },
                onClose = state::closeCategory,
                modifier = Modifier.fillMaxWidth()
            )
        },
        onHeaderHeightChange = onHeaderHeightChange
    ) { insets ->
        // Clear of whichever floats over the list's lower edge, the navigation or the options
        val listBottom = maxOf(bottomBarHeight, insets.bottom)
        val reorderableState = rememberPageReorderState(listState, insets.top, listBottom) { from, to ->
            moveRow(from.index, to.index)
        }
        // Bundle cards, running on under the header and the navigation floating over the page
        val listRowResizing = remember { ListRowResizing() }
        CompositionLocalProvider(LocalListRowResizing provides listRowResizing) {
            // A row the tour turns to comes out from under the header, the alerts and the navigation
            ProvideBringIntoViewInsets(top = insets.top, bottom = listBottom, extraTop = alertsHeight) {
                AppPullToRefreshBox(
                    // The cards show which sources are being updated, and the update says how it went
                    isRefreshing = false,
                    onRefresh = refresh,
                    enabled = canRefresh,
                    modifier = Modifier.fillMaxSize(),
                    // Drawn out from under the header and the alerts rather than the status bar, as the list is
                    indicatorTop = { insets.top + alertsHeight() }
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .backdropSource(listBackdrop)
                            .verticalScrollFade(listState),
                        verticalArrangement = Arrangement.spacedBy(Defaults.SpaceMedium),
                        contentPadding = remember(insets, listBottom, alertsHeight) {
                            ListContentPadding(
                                horizontal = insets.horizontal,
                                top = insets.top + Defaults.SpaceMedium,
                                bottom = listBottom + Defaults.SpaceLarge,
                                extraTop = alertsHeight
                            )
                        }
                    ) {
                        if (isLoadingSources) {
                            items(SourceShimmerRows, key = { index -> "shimmer_$index" }) {
                                ShimmerBundleRow()
                            }
                        }

                        if ((search.isFiltering || sourceFilter.isActive) && visibleSources.isEmpty()) {
                            item(key = "search_empty") {
                                EmptyState(
                                    message = stringResource(R.string.search_no_results),
                                    icon = MaterialSymbols.Rounded.Search_off
                                )
                            }
                        }

                        items(rows, key = { it.key }, contentType = { it::class }) { row ->
                            if (row is SourceRow.Header) {
                                val category = row.group.category
                                ReorderableItem(
                                    reorderableState,
                                    key = row.key,
                                    animateItemModifier = Modifier.animatedListItem(this)
                                ) {
                                    SourceCategoryHeader(
                                        group = row.group,
                                        hasIssues = row.group.items.any { list.matches(it, SourceFilterMode.ISSUES) },
                                        onToggle = { categories.toggleCollapsed(category?.id) }
                                            .takeUnless { isExpandingAll },
                                        onLongPress = {
                                            if (category != null) state.openCategory(category)
                                            else messages.show(categoryActionsUnavailable)
                                        },
                                        isSelecting = state.isSelecting,
                                        dragHandle = if (state.isReordering) {
                                            {
                                                DragHandle(
                                                    modifier = Modifier.draggableHandle(
                                                        onDragStarted = { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
                                                    )
                                                )
                                            }
                                        } else null
                                    )
                                }
                                return@items
                            }
                            val bundle = (row as SourceRow.Card).source
                            val useExperimentalVersions = bundle.uid.toString() in experimentalVersionsEnabled

                            val isFirstCard = bundle.uid == visibleSources.firstOrNull()?.uid
                            val toggleSelected = { state.selection.toggle(bundle.uid) }
                            val toggleExpanded = {
                                expandedBundleUids = if (bundle.uid in expandedBundleUids) {
                                    expandedBundleUids - bundle.uid
                                } else {
                                    expandedBundleUids + bundle.uid
                                }
                            }
                            val selectOnLongPress = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                if (state.isSelecting) toggleSelected() else state.startSelection(bundle.uid)
                            }
                            ReorderableItem(
                                reorderableState,
                                key = bundle.uid,
                                animateItemModifier = Modifier.animatedListItem(this)
                            ) { itemIsDragging ->
                                BundleManagementCard(
                                    bundle = bundle,
                                    info = SourceCardInfo(
                                        patchCount = list.patchCounts[bundle.uid] ?: 0,
                                        searchMatches = searchMatches[bundle.uid],
                                        appCount = list.appCounts[bundle.uid] ?: SourceAppCount.NONE,
                                        isUpdating = bundle.uid in list.activeUpdateUids,
                                        metadataFetchError = metadataFetchErrors[bundle.uid],
                                        blockedInfo = blockedSources[bundle.uid],
                                        useExperimentalVersions = useExperimentalVersions
                                    ),
                                    actions = SourceCardActions(
                                        onPatchesClick = { bundleToShowPatches.value = bundle },
                                        onAppsClick = { bundleToShowApps.value = bundle },
                                        onVersionClick = {
                                            if (bundle is RemotePatchBundle) {
                                                bundleToShowChangelogUid = bundle.uid
                                            }
                                        },
                                        onOutdatedManagerClick = { bundleRequiringManagerUpdate = bundle },
                                        onReviewSigningKey = { (bundle as? RemotePatchBundle)?.let { bundleToTrustKey = it } },
                                        // Only while nothing was downloaded, see PatchBundleRepository.changeRemoteLink
                                        onChangeLink = (bundle as? RemotePatchBundle)
                                            ?.takeIf { !it.isDefault && it.state is PatchBundleSource.State.Missing }
                                            ?.let { remote -> { bundleToChangeLink = remote } },
                                        onOpenInBrowser = {
                                            openUrl((bundle as? RemotePatchBundle)?.browsePageUrl ?: SOURCE_REPO_URL)
                                        },
                                        onReportIssue = {
                                            openUrl((bundle as? RemotePatchBundle)?.issuesPageUrl ?: SOURCE_REPO_URL)
                                        },
                                        onShare = (bundle as? RemotePatchBundle)?.addSourceLink?.let { link ->
                                            { shareText(link) }
                                        },
                                        onExport = bundle.installedPatchesFile?.let { file ->
                                            { patchesExporter.export(file, bundle.exportFileName) }
                                        },
                                        onPrereleasesToggle = if (bundle.hasPrereleaseChannel) {
                                            { usePrerelease -> setPrerelease(listOf(bundle), usePrerelease) }
                                        } else null,
                                        onExperimentalVersionsToggle = if (bundle.offersExperimentalVersions(withExperimentalVersions)) {
                                            { useExperimental -> setExperimentalVersions(listOf(bundle), useExperimental) }
                                        } else null,
                                        onDisable = { onToggleEnabled(listOf(bundle)) },
                                        onUpdate = { onUpdate(listOf(bundle)) },
                                        onRename = { onRename(bundle) },
                                        onDelete = { bundlesToDelete.value = listOf(bundle) }
                                    ),
                                    // Folded while reordering, so a card is dragged by its header alone
                                    expanded = !state.isReordering && (isSingleDefaultBundle ||
                                        bundle.uid in expandedBundleUids || (isTourRunning && isFirstCard)),
                                    onHeaderClick = when {
                                        state.isReordering -> null
                                        state.isSelecting -> toggleSelected
                                        isSingleDefaultBundle -> null
                                        else -> toggleExpanded
                                    },
                                    // The tour holds the first card open for its own steps, and a lone
                                    // source has its own card for everything a selection would offer
                                    onLongClick = selectOnLongPress.takeUnless {
                                        isTourRunning || state.isReordering || isSingleDefaultBundle
                                    },
                                    isSelectionMode = state.isSelecting,
                                    isSelected = state.selection.contains(bundle.uid),
                                    forceExpanded = isSingleDefaultBundle,
                                    isDragging = itemIsDragging,
                                    dragHandleModifier = if (state.isReordering) {
                                        Modifier.draggableHandle(
                                            onDragStarted = {
                                                isDragging = true
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            },
                                            onDragStopped = { isDragging = false }
                                        )
                                    } else null,
                                    onMove = if (state.isReordering) {
                                        // A step without the drag, which a screen reader moves a source by instead
                                        { by -> rows.indexOf(row).let { moveRow(it, it + by) } }
                                    } else null,
                                    tour = onboardingState?.takeIf { isFirstCard },
                                    modifier = Modifier.zIndex(if (itemIsDragging) 1f else 0f)
                                )
                            }
                        }
                    }
                }
            }
        }

        ListScrollbar(
            listState = listState,
            modifier = Modifier.padding(insets.scrollbarPadding(bottom = listBottom)),
            alphabetTargets = sourceScrollTargets,
            alphabetMode = alphabetScrollMode
        )

        ScrollToTopButton(
            listState = listState,
            backdrop = listBackdrop,
            enabled = !state.isReordering,
            extraBottomPadding = listBottom
        )
    }

    // Delete confirmation dialog: one source is shown as itself, several are listed by name
    DialogHost(target = bundlesToDelete.value.takeIf { it.isNotEmpty() }) { bundles ->
        val single = bundles.singleOrNull()
        ConfirmDialog(
            title = stringResource(R.string.delete),
            message = stringResource(R.string.sources_dialog_delete_confirm_body),
            primaryText = stringResource(R.string.delete),
            subject = single?.let { bundle ->
                {
                    ConfirmSubject(name = bundle.displayTitle) { modifier ->
                        BundleIcon(bundle = bundle, modifier = modifier)
                    }
                }
            },
            accentColor = single?.let { rememberSourceHeaderColor(it) },
            items = if (single == null) {
                bundles.map { ConfirmItem(MaterialSymbols.Rounded.Folder_code, it.displayTitle) }
            } else emptyList(),
            onDismiss = { bundlesToDelete.value = emptyList() },
            onConfirm = {
                onDelete(bundles)
                bundlesToDelete.value = emptyList()
                state.exitSelection()
            }
        )
    }

    // Pre-release enable confirmation dialog, which a selection waits on as it does when deleting
    DialogHost(target = bundlesToConfirmPrerelease.value.takeIf { it.isNotEmpty() }) { bundles ->
        ConfirmDialog(
            title = stringResource(R.string.sources_prerelease_warning_title),
            message = stringResource(R.string.sources_prerelease_warning_message),
            primaryText = stringResource(R.string.enable),
            isPrimaryDestructive = false,
            onDismiss = { bundlesToConfirmPrerelease.value = emptyList() },
            onConfirm = {
                bundlesToConfirmPrerelease.value = emptyList()
                applyPrerelease(bundles, true)
                state.exitSelection()
            }
        )
    }

    CategoryDialogs(
        state = state.categoryDialogs,
        actions = categories,
        categories = list.categoryState.categories,
        nameDescription = R.string.sources_category_name_description,
        deleteMessage = R.string.sources_category_delete_moves_sources,
        selection = { state.selection.keys.toSet() },
        onSelectionMoved = state::exitSelection
    )

    // New signing key confirmation dialog
    DialogHost(target = bundleToTrustKey) { bundle ->
        SigningKeyTrustDialog(
            bundle = bundle,
            trustedKey = bundle.signingKeyFingerprint,
            newKey = (metadataFetchErrors[bundle.uid] as? PatchBundleSignerChangedException)?.signerFingerprint,
            onTrust = {
                bundleToTrustKey = null
                onTrustSigningKey(bundle)
            },
            onDismiss = { bundleToTrustKey = null }
        )
    }

    // Link change dialog, for a source that could not download from the link it was added with
    DialogHost(target = bundleToChangeLink) { bundle ->
        ChangeSourceLinkDialog(
            initialValue = bundle.typedLink.bareLink(),
            onCheckUrl = { onCheckChangedLink(it, bundle) },
            onDismissRequest = { bundleToChangeLink = null },
            onConfirm = { url ->
                bundleToChangeLink = null
                onChangeLink(bundle, url)
            }
        )
    }

    // Patches dialog
    DialogHost(target = bundleToShowPatches.value) { src ->
        BundlePatchesDialog(
            onDismissRequest = { bundleToShowPatches.value = null },
            src = src,
            initialQuery = search.query
        )
    }

    DialogHost(target = bundleToShowApps.value) { src ->
        SourceAppsDialog(
            onDismissRequest = { bundleToShowApps.value = null },
            src = src,
            initialQuery = search.query
        )
    }

    // Outdated manager dialog, shared with the pre-flight check done when patching starts
    DialogHost(target = bundleRequiringManagerUpdate) { bundle ->
        IncompatiblePatcherVersionDialog(
            bundleUid = bundle.uid,
            bundleName = bundle.displayTitle,
            requiredVersion = bundle.requiredPatcherVersion.orEmpty(),
            onDismiss = { bundleRequiringManagerUpdate = null }
        )
    }

    // Changelog dialog
    BundleChangelogHost(
        request = bundleToShowChangelogUid?.let { BundleChangelogRequest(it) },
        sources = sources,
        onDismissRequest = { bundleToShowChangelogUid = null }
    )
}

/**
 * The header of a category, or of the uncategorized sources.
 *
 * @param hasIssues Whether a source in it needs attention, which a collapsed category still tells.
 * @param onToggle Folds or unfolds it, or null while every category is kept open.
 * @param dragHandle Set while the categories are being reordered, which nothing else is offered in.
 */
@Composable
private fun SourceCategoryHeader(
    group: CategoryGroup<PatchBundleSource>,
    hasIssues: Boolean,
    onToggle: (() -> Unit)?,
    onLongPress: () -> Unit,
    isSelecting: Boolean,
    dragHandle: (@Composable () -> Unit)?
) {
    CategoryHeader(
        title = group.category?.name ?: stringResource(R.string.home_category_uncategorized),
        count = pluralStringResource(R.plurals.source_count, group.items.size, group.items.size.toString()),
        collapsed = group.collapsed,
        onToggle = onToggle.takeIf { dragHandle == null },
        onLongPress = onLongPress.takeIf { dragHandle == null && !isSelecting },
        folderTint = if (hasIssues) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        dragHandle = dragHandle
    )
}

/**
 * Whether the experimental app versions switch is offered for the source, given the uids of the
 * sources [withExperimentalVersions] declaring any. One with a pre-release channel offers it only
 * while on that channel.
 */
internal fun PatchBundleSource.offersExperimentalVersions(withExperimentalVersions: Set<Int>) =
    uid in withExperimentalVersions && (!hasPrereleaseChannel || usesPrerelease)

/** Rows of the first card the tour points at. */
private val SourceTourTargets = setOf(
    TourTarget.SOURCE_PATCHES,
    TourTarget.SOURCE_VERSION,
    TourTarget.SOURCE_APPS,
    TourTarget.SOURCE_PRERELEASE
)
