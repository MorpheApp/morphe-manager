/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.R
import app.morphe.manager.domain.bundles.PatchBundleSource.Extensions.usesPrerelease
import app.morphe.manager.domain.selection.PatchChanges
import app.morphe.manager.domain.selection.PatchSelectionUtils.hasCustomizedOptions
import app.morphe.manager.domain.selection.PatchSelectionUtils.hasMissingRequiredOptions
import app.morphe.manager.domain.selection.PatchSelectionUtils.hasUniversalToEnable
import app.morphe.manager.domain.selection.PatchSelectionUtils.requiredUnselected
import app.morphe.manager.domain.selection.PatchSelectionUtils.selectedForOtherVersions
import app.morphe.manager.domain.selection.renamesByDefault
import app.morphe.manager.patcher.patch.PatchBundleInfo
import app.morphe.manager.patcher.patch.PatchInfo
import app.morphe.manager.patcher.patch.PatchLockState
import app.morphe.manager.ui.model.buildText
import app.morphe.manager.ui.screen.patcher.UnusableOptionPathsDialog
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.PatchSelectionEditor
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.seconds

/**
 * The source whose tab is open, as the selection panel heads with it: its name and how much of it
 * is selected, and the buttons acting on its patches in view.
 */
@Stable
private class OpenSource(
    val bundle: PatchBundleInfo.Scoped,
    val summary: String,
    val actions: @Composable RowScope.() -> Unit
)

/** The [SelectionPanel] of [editor], given the source whose tab is open, which a copy lands in. */
@Composable
private fun EditorSelectionPanel(editor: PatchSelectionEditor, openSource: OpenSource?) {
    val panel = editor.panel
    val sets by remember(editor.packageName) { panel.setsFor(editor.packageName) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val openBundle = openSource?.bundle
    // Follows the open tab, which is the source a copy lands in
    LaunchedEffect(openBundle?.uid) {
        openBundle?.let { editor.loadCopyCandidates(it.uid) }
    }
    SelectionPanel(
        title = stringResource(R.string.selection_panel_title),
        subtitle = openSource?.summary,
        headerActions = { openSource?.actions(this) },
        sets = SelectionSetActions(
            sets = sets,
            canApplyRecommended = openBundle != null,
            onApplyRecommended = { openBundle?.let { editor.resetToDefault(it.uid) } },
            hasSavedSelection = editor.hasSavedSelection,
            onRestoreSaved = editor::restoreSaved,
            onApply = editor::applySet,
            onSave = editor::saveSet,
            onDelete = editor::deleteSet,
            onRename = editor::renameSet
        ),
        copyTargetName = openBundle?.name,
        candidates = panel.candidates.takeIf { panel.copyTargetUid == openBundle?.uid },
        onCopy = editor::applyCopy,
        onClose = panel::close
    )
}

/**
 * Page to choose the patches of a run on and configure them, shown before patching in expert mode
 * and for an app of the queue.
 *
 * @param warnOnMultipleBundles Off where mixing sources is the norm rather than something the user
 *   just did.
 * @param onConfigure Opens the options of a patch.
 * @param onProceed Goes on with the patches picked.
 */
@Composable
fun PatchChoiceScreen(
    editor: PatchSelectionEditor,
    proceedText: String,
    warnOnMultipleBundles: Boolean,
    onConfigure: (bundleUid: Int, patch: PatchInfo) -> Unit,
    onProceed: () -> Unit,
    onBack: () -> Unit
) {
    // Put together from the whole selection, so kept until that changes
    val allPatchesInfo by remember(editor) { derivedStateOf { editor.allPatchesInfo } }
    val options = editor.options
    val totalSelectedCount = editor.totalSelectedCount
    val changes = editor.changes
    val hiddenSourceCount = editor.hiddenSources
    val panel = editor.panel
    val sourcesByUid = rememberSourcesByUid()
    val totalPatchesCount = allPatchesInfo.sumOf { [_, patches] -> patches.size }
    val narrowedTo = allPatchesInfo.firstNotNullOfOrNull { [bundle, _] -> bundle.formFactor }
    // Sources on pre-release patches or marking the APK's version experimental. A run leaves out
    // the ones whose experimental versions are off, so one added back by hand still says what its
    // patches are applied to
    val unstableBundleUids = allPatchesInfo.mapNotNullTo(mutableSetOf()) { [bundle, _] ->
        bundle.uid.takeIf { sourcesByUid[it]?.usesPrerelease == true || bundle.isVersionExperimental }
    }
    val search = rememberSearchFieldState()
    var showMultipleSourcesWarning by remember { mutableStateOf(false) }

    // Both markers are keyed by bundle, since the same patch name can come from several sources
    // with values of its own. Recomputed whenever the selected patches or options change
    val patchesWithMissingRequired: Map<Int, Set<String>> = remember(allPatchesInfo, options) {
        allPatchesInfo.patchNamesWhere { bundle, patch, isEnabled ->
            isEnabled && patch.hasMissingRequiredOptions(options[bundle.uid]?.get(patch.name))
        }
    }

    val patchesWithCustomOptions: Map<Int, Set<String>> = remember(allPatchesInfo, options) {
        allPatchesInfo.patchNamesWhere { bundle, patch, _ ->
            patch.hasCustomizedOptions(options[bundle.uid]?.get(patch.name))
        }
    }

    // Read from every patch rather than the filtered ones, as a search does not change what is applied
    val requiredUnselected = remember(allPatchesInfo) {
        allPatchesInfo.associate { [bundle, patches] -> bundle.uid to patches.requiredUnselected() }
    }

    val otherVersionPatches = remember(allPatchesInfo) {
        allPatchesInfo.associate { [bundle, patches] ->
            bundle.uid to bundle.selectedForOtherVersions(patches, editor::lockState)
        }
    }

    val patchSections = rememberPatchSectionState()

    // The unstable warning is worth a glance, not a permanent strip on top of the list. It retires
    // per source, so a source the user has not opened yet still gets its turn, and the state lives
    // for this page only: the next open warns again
    var retiredNotices by rememberSaveable { mutableStateOf(emptySet<Int>()) }

    // Names the filter holds on to, or null while it is off. A snapshot rather than a live read,
    // so a patch unticked under the filter keeps its place instead of vanishing mid-edit
    var selectedOnly by rememberSaveable { mutableStateOf<Map<Int, Set<String>>?>(null) }
    val isSelectedOnly = selectedOnly != null
    fun toggleSelectedOnly() {
        selectedOnly = if (isSelectedOnly) {
            null
        } else {
            allPatchesInfo.patchNamesWhere { _, _, isEnabled -> isEnabled }
        }
    }

    val allPatches = remember(allPatchesInfo) { allPatchesInfo.flatMap { [_, patches] -> patches.map { it.first } } }
    val matchesPatch = rememberPatchMatcher(search.query, allPatches)
    val appColor = rememberAppColor(editor.packageName)

    // The two filters stack: either can narrow what the other left. Keyed by bundle and in bundle
    // order, since every reader below already holds a bundle and asks only what it kept
    val filteredPatchesByUid: Map<Int, List<Pair<PatchInfo, Boolean>>> =
        remember(allPatchesInfo, search.query, matchesPatch, selectedOnly) {
            val query = search.query.takeIf { it.isNotBlank() }
            val onlySelected = selectedOnly
            if (query == null && onlySelected == null) {
                return@remember allPatchesInfo.associate { [bundle, patches] -> bundle.uid to patches }
            }

            allPatchesInfo.mapNotNull { [bundle, patches] ->
                val kept = onlySelected?.get(bundle.uid).orEmpty()
                val filtered = patches.filter { [patch, _] ->
                    val matchesQuery = query == null || matchesPatch(patch)
                    matchesQuery && (onlySelected == null || patch.name in kept)
                }
                if (filtered.isEmpty()) null else bundle.uid to filtered
            }.toMap()
        }

    // Both narrow the list far enough that a folded universal section would only hide results
    val isFiltering = search.isFiltering || isSelectedOnly

    // Tabs wherever the app has more sources than the one in view, the ones held back included,
    // as their row is where those are offered back
    val hasTabs = allPatchesInfo.size > 1 || hiddenSourceCount > 0

    // A source the filter left without rows is only an empty page to swipe past. Order is kept,
    // since a tab that moved mid-keystroke carries off the one thing the user navigates by. A lone
    // source stays, so its rows fade out under the empty state rather than the two swapping at once
    val displayedBundles = remember(filteredPatchesByUid, hasTabs) {
        allPatchesInfo.filter { [bundle, _] -> !hasTabs || bundle.uid in filteredPatchesByUid }
    }

    val markers = remember(
        changes,
        patchesWithMissingRequired,
        patchesWithCustomOptions,
        requiredUnselected,
        otherVersionPatches,
        unstableBundleUids,
        retiredNotices
    ) {
        PatchMarkers(
            changes = changes,
            missingRequiredOptions = patchesWithMissingRequired,
            customOptions = patchesWithCustomOptions,
            requiredUnselected = requiredUnselected,
            otherVersionPatches = otherVersionPatches,
            unstableNotices = unstableBundleUids - retiredNotices
        )
    }

    val pagerState = rememberSourcePagerState(
        uids = displayedBundles.map { [bundle, _] -> bundle.uid },
        query = search.query,
        order = isSelectedOnly
    )
    // The source whose controls head the selection panel: the lone one, or the one whose tab is open
    val openBundle = displayedBundles.getOrNull(pagerState.openIndex)?.first

    PageScaffold(
        header = {
            // Headed by the app, as its other pages are
            PageHeader(
                title = editor.appName,
                // How much of the app is selected, every source counted, while the tabs count each
                subtitle = listOfNotNull(
                    stringResource(R.string.expert_mode_selected_count, totalSelectedCount, totalPatchesCount),
                    // Named only where the app has builds for several devices, so a list shorter
                    // than the one another build gets is not taken for missing patches
                    narrowedTo?.buildText(
                        LocalResources.current,
                        phone = R.string.expert_mode_form_factor_mobile,
                        other = R.string.expert_mode_form_factor
                    ),
                    // An app's only source has no tab to be named on
                    openBundle?.name.takeIf { !hasTabs }
                ).joinToString(" · "),
                icon = { modifier ->
                    AppIcon(
                        packageName = editor.packageName,
                        icon = editor.appIcon,
                        contentDescription = null,
                        modifier = modifier
                    )
                },
                onBack = onBack,
                search = search,
                searchLabel = stringResource(R.string.expert_mode_search)
            ) {
                // Narrows how the list is shown rather than what is selected, so it stays in view
                // while it is on rather than in the panel, which closes
                val filterState = stringResource(
                    if (isSelectedOnly) {
                        R.string.expert_mode_selected_only_on
                    } else {
                        R.string.expert_mode_selected_only_off
                    }
                )
                TitleAction(
                    icon = MaterialSymbols.Rounded.Filter_alt,
                    contentDescription = stringResource(R.string.expert_mode_selected_only),
                    onClick = ::toggleSelectedOnly,
                    style = TitleActionStyle.Toggle,
                    active = isSelectedOnly,
                    // Still switchable off after the last patch is unticked under the filter
                    enabled = totalSelectedCount > 0 || isSelectedOnly,
                    modifier = Modifier.semantics { stateDescription = filterState }
                )
                TitleAction(
                    icon = MaterialSymbols.Rounded.Bookmarks,
                    contentDescription = stringResource(R.string.selection_panel_title),
                    onClick = panel::toggle,
                    style = TitleActionStyle.Toggle,
                    active = panel.isOpen
                )
            }
            // The tabs between the sources stay put while the patches scroll
            if (hasTabs && displayedBundles.isNotEmpty()) {
                Row(
                    modifier = Modifier.padding(top = Defaults.SpaceSmall),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SourceTabRow(pagerState, modifier = Modifier.weight(1f)) { index, selected, onClick ->
                        val [bundle, patches] = displayedBundles.getOrNull(index) ?: return@SourceTabRow
                        SourceTab(
                            source = sourcesByUid[bundle.uid],
                            name = bundle.name,
                            // How much of the source is picked
                            detail = "${patches.count { it.second }}/${patches.size}",
                            selected = selected,
                            onClick = onClick,
                            universalOnly = patches.all { [patch, _] -> patch.isUniversal }
                        )
                    }
                    // Outside the scrolling tabs, so it stays in reach however many there are
                    if (hiddenSourceCount > 0) {
                        HiddenSourcesButton(count = hiddenSourceCount, onClick = editor::revealHiddenSources)
                    }
                }
            }
        },
        accentColor = appColor,
        footer = {
            AppDialogActions(
                // A row lays its actions out from the right, so patching ends up there
                actions = listOfNotNull(
                    DialogAction(
                        text = proceedText,
                        onClick = {
                            // Check if multiple bundles are selected
                            if (editor.hasMultipleBundles && warnOnMultipleBundles) {
                                showMultipleSourcesWarning = true
                            } else {
                                onProceed()
                            }
                        },
                        icon = MaterialSymbols.Rounded.Auto_fix_high,
                        enabled = totalSelectedCount > 0
                    ),
                    translateAction()
                )
            )
        },
        // Docked under the list rather than over it, so a set applied or a copy made shows in the
        // list above the panel at once
        bottomBar = if (panel.isOpen) {
            {
                // Kept on a tab the filters emptied, so its buttons gray out rather than the
                // panel's head changing under the user
                val openSource = openBundle?.let { bundle ->
                    val patches = filteredPatchesByUid[bundle.uid].orEmpty()
                    OpenSource(
                        bundle = bundle,
                        summary = "${bundle.name} · ${patches.count { [_, isEnabled] -> isEnabled }}/${patches.size}",
                        actions = {
                            BundleControls(
                                editor = editor,
                                bundle = bundle,
                                patches = patches,
                                onExpandUniversal = { patchSections.setExpanded(it, UNIVERSAL_GROUP_KEY, true) }
                            )
                        }
                    )
                }
                EditorSelectionPanel(editor, openSource)
            }
        } else null,
        hideFooterWhileTyping = true
    ) {
        SearchFieldBackHandler(search)
        // Back unwinds the filter before the page itself, the way the search field does
        BackHandler(enabled = isSelectedOnly) { selectedOnly = null }

        RetireUnstableNotice(
            bundleUid = openBundle?.uid?.takeIf { it in markers.unstableNotices },
            onRetire = { retiredNotices += it }
        )

        // Nothing matched anywhere, so there is no tab to draw. The pager state outlives this,
        // so clearing the filter hands the open source back
        if (displayedBundles.isEmpty()) {
            PatchesListEmptyState(modifier = Modifier.padding(LocalPageInsets.current.contentPadding))
            return@PageScaffold
        }

        SourcePager(state = pagerState, modifier = Modifier.fillMaxSize()) { index, listState, modifier ->
            val [bundle, _] = displayedBundles.getOrNull(index) ?: return@SourcePager
            BundlePatchList(
                editor = editor,
                bundle = bundle,
                patches = filteredPatchesByUid[bundle.uid].orEmpty(),
                listState = listState,
                markers = markers,
                isFiltering = isFiltering,
                sectionState = patchSections,
                onConfigureOptions = { onConfigure(bundle.uid, it) },
                modifier = modifier
            )
        }
    }

    // Raised over the selection, so they wear its color
    ProvideAccent(appColor) {
        // Multiple bundles warning dialog
        DialogHost(visible = showMultipleSourcesWarning) {
            ConfirmDialog(
                title = stringResource(R.string.expert_mode_multiple_sources_warning_title),
                message = stringResource(R.string.expert_mode_multiple_sources_warning_conflict),
                primaryText = stringResource(R.string.home_dialog_unsupported_version_dialog_proceed),
                isPrimaryDestructive = false,
                onConfirm = {
                    showMultipleSourcesWarning = false
                    onProceed()
                },
                onDismiss = { showMultipleSourcesWarning = false }
            )
        }

        // Closing it puts the user back in the selection with the offending option still there
        // rather than dropping them out of the run entirely
        DialogHost(target = editor.unreadablePaths.takeIf { it.isNotEmpty() }) { failures ->
            UnusableOptionPathsDialog(
                failures = failures,
                onRetryAfterPermission = onProceed,
                onClearPaths = {
                    editor.dropUnreadablePaths()
                    onProceed()
                },
                onDismiss = editor::dismissUnreadablePaths
            )
        }
    }
}

/**
 * Closes the tab row with how many sources the app is kept from, which a tap brings in as tabs.
 * Bare of a fill, so it reads as an action on the row rather than as one more source in it, and
 * stacked as a tab is, the count on the line of the tabs' own counts.
 */
@Composable
private fun HiddenSourcesButton(count: Int, onClick: () -> Unit) {
    val description = pluralStringResource(R.plurals.expert_mode_hidden_sources_notice, count, count.toString())
    // Set off from the tab fading out beside it, which it would otherwise read as part of
    IconTooltip(text = description, modifier = Modifier.padding(start = Defaults.SpaceSmall)) {
        Column(
            modifier = Modifier
                .shapedClickable(Defaults.PillShape, role = Role.Button, onClick = onClick)
                // Read as the one sentence rather than as a bare number
                .clearAndSetSemantics { contentDescription = description }
                .padding(Defaults.SpaceSmall),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.Visibility_off,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = count.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = LocalContentColor.current.copy(alpha = 0.7f),
                    maxLines = 1
                )
            }
        }
    }
}

/** Everything the rows of a bundle badge or warn about, all keyed by bundle uid. */
@Immutable
private data class PatchMarkers(
    val changes: PatchChanges,
    val missingRequiredOptions: Map<Int, Set<String>>,
    val customOptions: Map<Int, Set<String>>,
    val requiredUnselected: Map<Int, Map<String, List<String>>>,
    val otherVersionPatches: Map<Int, List<Pair<PatchInfo, Boolean>>>,
    val unstableNotices: Set<Int>
)

/** How long the unstable warning holds its place, long enough to read it once. */
private val UnstableNoticeDuration = 8.seconds

/**
 * Retires the unstable warning of [bundleUid] once it has had its seconds on screen. Null while
 * the source in view carries no warning, and keyed on the bundle, so switching tabs hands the
 * countdown to whichever source the user just opened rather than expiring one never seen.
 */
@Composable
private fun RetireUnstableNotice(bundleUid: Int?, onRetire: (Int) -> Unit) {
    LaunchedEffect(bundleUid) {
        if (bundleUid == null) return@LaunchedEffect
        delay(UnstableNoticeDuration)
        onRetire(bundleUid)
    }
}

/**
 * One line heading a source whose patches may be unstable, pre-release or experimental alike. It
 * scrolls with the patches it belongs to rather than holding a fixed strip, which also keeps the
 * tabs from shifting as pages change.
 *
 * It animates its own placement like the rows below it, so the list closes the gap when the
 * warning retires instead of snapping shut.
 */
private fun LazyListScope.unstableNotice() = item(key = "unstable-notice") {
    WarningNotice(stringResource(R.string.expert_mode_unstable_notice))
}

/** Says how many selected patches are made for other app versions, and offers to deselect them. */
private fun LazyListScope.otherVersionsNotice(count: Int, onDeselect: () -> Unit) =
    item(key = "other-versions-notice") {
        WarningNotice(
            text = pluralStringResource(R.plurals.expert_mode_other_versions_notice, count, count.toString()),
            action = NoticeAction(stringResource(R.string.expert_mode_other_versions_deselect), onDeselect)
        )
    }

/** A warning heading the list as a row of its own. */
@Composable
private fun LazyItemScope.WarningNotice(text: String, action: NoticeAction? = null) = Notice(
    text = text,
    modifier = Modifier
        .animatedListItem(this)
        .endsBlock(),
    icon = MaterialSymbols.Rounded.Warning,
    tone = SemanticTone.Warning,
    density = NoticeDensity.Compact,
    action = action
)

/** Fold key of the block of patches a source no longer offers. */
private const val REMOVED_GROUP_KEY = "removed"

/**
 * The patches a source dropped since the selection was saved, as a folded block ahead of the ones
 * it offers: a line saying how many while shut, however many those are, and their names once opened.
 */
private fun LazyListScope.removedPatches(
    bundleUid: Int,
    group: PatchGroup<String>,
    folds: PatchFolds,
    onToggle: (PatchGroup<String>) -> Unit
) = patchGroupRows(
    sectionKey = bundleUid,
    groups = listOf(group),
    key = { name -> "$REMOVED_GROUP_KEY:$bundleUid:$name" },
    isFiltering = false,
    folds = folds,
    onToggle = onToggle,
    foldable = true
) { name, segment ->
    RemovedPatchCard(
        name = name,
        shape = segment.shape,
        modifier = Modifier
            .animatedListItem(this)
            .endsBlock(segment.endsBlock)
    )
}

/**
 * Per-bundle patch names matching [predicate]. Bundles that match nothing are left out, so an
 * absent uid and an empty set mean the same thing to the caller.
 */
private inline fun List<Pair<PatchBundleInfo.Scoped, List<Pair<PatchInfo, Boolean>>>>.patchNamesWhere(
    predicate: (bundle: PatchBundleInfo.Scoped, patch: PatchInfo, isEnabled: Boolean) -> Boolean
): Map<Int, Set<String>> = mapNotNull { [bundle, patches] ->
    val names = patches.mapNotNullTo(mutableSetOf()) { [patch, isEnabled] ->
        patch.name.takeIf { predicate(bundle, patch, isEnabled) }
    }
    if (names.isEmpty()) null else bundle.uid to names
}.toMap()

/**
 * Select all and deselect all for one bundle, wired to the patches currently in view: what turning
 * all on or off reaches is what the search and the filters left on screen.
 */
@Composable
private fun BundleControls(
    editor: PatchSelectionEditor,
    bundle: PatchBundleInfo.Scoped,
    patches: List<Pair<PatchInfo, Boolean>>,
    onExpandUniversal: (bundleUid: Int) -> Unit
) {
    val holdsUniversal = editor.selectAllHoldsUniversal(bundle.uid, patches)
    // Locked patches stay as they are either way, so they decide neither
    val canEnableMore = patches.any { [patch, isEnabled] ->
        !isEnabled && editor.lockState(patch) !is PatchLockState.LockedOff
    }
    val canDisable = patches.any { [patch, isEnabled] ->
        isEnabled && editor.lockState(patch) != PatchLockState.LockedOn
    }

    BulkSelectActions(
        canEnableMore = canEnableMore,
        canDisable = canDisable,
        holdsUniversalPatches = holdsUniversal,
        // The tap that applies every universal patch at once warns first
        warnOnUniversalAll = !holdsUniversal && patches.hasUniversalToEnable(editor::lockState),
        onSelectAll = {
            // This tap enables the universal patches, so it has to show what it turned on
            if (!holdsUniversal) onExpandUniversal(bundle.uid)
            editor.selectAll(bundle.uid, patches)
        },
        onDeselectAll = { editor.deselectAll(bundle.uid, patches) }
    )
}

/**
 * One bundle's scrolling list: its warnings, the patches it no longer offers, then the ones it does
 * block by block, each behind a collapsible header of its own. Every row animates its own placement,
 * so search results and the fold settle instead of jumping.
 *
 * The scrollbar stays with the pager, which draws one over all its pages. The block headers take the
 * page's color, the app's.
 */
@Composable
private fun BundlePatchList(
    editor: PatchSelectionEditor,
    bundle: PatchBundleInfo.Scoped,
    patches: List<Pair<PatchInfo, Boolean>>,
    listState: LazyListState,
    markers: PatchMarkers,
    isFiltering: Boolean,
    sectionState: PatchSectionState,
    onConfigureOptions: (PatchInfo) -> Unit,
    modifier: Modifier
) {
    val newPatchNames = markers.changes.added[bundle.uid].orEmpty()
    val missingRequiredOptions = markers.missingRequiredOptions[bundle.uid].orEmpty()
    val customOptions = markers.customOptions[bundle.uid].orEmpty()
    val requiredUnselected = markers.requiredUnselected[bundle.uid].orEmpty()
    val otherVersionPatches = markers.otherVersionPatches[bundle.uid].orEmpty()
    val removedTitle = stringResource(R.string.patcher_missing_patches_label)
    val removedGroup = remember(markers.changes, bundle.uid, removedTitle) {
        markers.changes.removed[bundle.uid]?.let { names ->
            PatchGroup(
                key = REMOVED_GROUP_KEY,
                title = removedTitle,
                items = names.sorted(),
                icon = MaterialSymbols.Rounded.Delete_sweep,
                defaultExpanded = false
            )
        }
    }
    // New patches float to the top of each block; within a block the order is alphabetical
    val ordered = remember(patches, newPatchNames) {
        val displayOrder = compareByDescending<Pair<PatchInfo, Boolean>> { [patch, _] ->
            patch.name in newPatchNames
        }.thenBy { [patch, _] -> patch.name }
        patches.sortedWith(displayOrder)
    }
    val groups = rememberPatchGroups(
        patches = ordered,
        infoOf = { [patch, _] -> patch },
        isEnabled = { [_, isEnabled] -> isEnabled }
    )
    val folds = sectionState.folds
    // Read here, as the rows are laid out by a builder that cannot read it
    val accentColor = LocalAccent.current

    PageLazyList(
        modifier = modifier,
        state = listState,
        verticalArrangement = Arrangement.spacedBy(SegmentGap),
        showIndicators = false
    ) {
        // Counts the whole source, which a filtered list would not show. Ahead of the unstable
        // warning, which retires and would move the button from under a tap
        if (otherVersionPatches.isNotEmpty() && !isFiltering) {
            otherVersionsNotice(otherVersionPatches.size) {
                editor.deselectAll(bundle.uid, otherVersionPatches)
            }
        }

        if (bundle.uid in markers.unstableNotices) unstableNotice()

        // About what the source did rather than a result of the search, which leaves it out
        if (removedGroup != null && !isFiltering) {
            removedPatches(bundle.uid, removedGroup, folds) { sectionState.toggle(bundle.uid, it) }
        }

        // Kept in the list rather than laid over it, so the message holds its place under a notice
        // and an opening keyboard shortens the surrounding page instead of moving it
        if (ordered.isEmpty()) {
            item(key = "empty_state") {
                PatchesListEmptyState(modifier = Modifier.animateItem())
            }
        }

        // Availability is resolved per patch, so a universal patch the installer requires or
        // rules out carries the same lock as an app-specific one
        patchGroupRows(
            sectionKey = bundle.uid,
            groups = groups,
            key = { [patch, _]: Pair<PatchInfo, Boolean> -> "${bundle.uid}:${patch.name}" },
            isFiltering = isFiltering,
            folds = folds,
            onToggle = { group -> sectionState.toggle(bundle.uid, group) },
            accentColor = accentColor
        ) { [patch, isEnabled], segment ->
            PatchCard(
                patch = patch,
                isEnabled = isEnabled,
                isNew = patch.name in newPatchNames,
                buildsClone = patch.renamesByDefault,
                hasRequiredOptionsMissing = patch.name in missingRequiredOptions,
                hasCustomOptions = patch.name in customOptions,
                lockState = editor.lockState(patch),
                requiredBy = requiredUnselected[patch.name].orEmpty(),
                onToggle = { editor.togglePatch(bundle.uid, patch.name) },
                onConfigureOptions = { onConfigureOptions(patch) },
                hasOptions = !patch.options.isNullOrEmpty(),
                shape = segment.shape,
                modifier = Modifier
                    .animatedListItem(this)
                    .endsBlock(segment.endsBlock)
            )
        }
    }
}
