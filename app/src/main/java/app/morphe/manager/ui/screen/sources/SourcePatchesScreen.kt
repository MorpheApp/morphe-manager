/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.sources

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.R
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.patcher.patch.PatchInfo
import app.morphe.manager.ui.screen.home.*
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.theme.appIconColorOf
import app.morphe.manager.ui.viewmodel.SourcePatches
import app.morphe.manager.ui.viewmodel.SourcePatchesViewModel
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf

/**
 * One block of a source's patches: those of one app, or the universal ones.
 *
 * @param packageName App the block lists its patches for, so their cards leave out what the block
 *   already says. Null for universal patches, which target no app.
 * @param accentColor Tints the block's header and cards, so blocks side by side tell apart.
 */
@Stable
private class PatchListSection(
    val key: String,
    val title: String,
    val patches: List<PatchInfo>,
    val packageName: String?,
    val accentColor: Color? = null,
    val icon: @Composable (Modifier) -> Unit
)

/**
 * The patches of the source [uid], one block per app they patch and the universal ones last, with a
 * search and a filter over the blocks when there are several.
 *
 * @param initialQuery Query to open filtered by, carried over from the search that found the source.
 * @param initialApp Package of the app whose block the filter opens on, the whole source where null.
 */
@Composable
fun SourcePatchesScreen(
    uid: Int,
    onBack: () -> Unit,
    initialQuery: String = "",
    initialApp: String? = null,
    viewModel: SourcePatchesViewModel = koinViewModel { parametersOf(uid) }
) {
    val source = rememberSource(uid, onMissing = onBack) ?: return PendingPage(onBack)
    val messages = koinInject<UserMessages>()
    val patches by viewModel.patches.collectAsStateWithLifecycle()
    val patchCount = patches?.count ?: 0
    val appCount = patches?.byApp?.size ?: 0

    val universalTitle = stringResource(R.string.expert_mode_universal_patches)
    val sections = remember(patches, universalTitle) { patches?.let { patchSections(it, universalTitle) }.orEmpty() }
    val hasSections = sections.size > 1
    val expertBadgeTooltip = stringResource(
        R.string.sources_patch_expert_badge_tooltip,
        settingsPath(R.string.settings_advanced_expert_mode)
    )

    val search = rememberSearchFieldState(initialQuery = initialQuery)
    var selectedKey by rememberSaveable { mutableStateOf(initialApp) }
    var isFilterOpen by rememberSaveable { mutableStateOf(false) }
    // A block the list no longer holds cannot stay picked, or the filter would hide everything
    val selected = selectedKey?.takeIf { key -> sections.any { it.key == key } }
    var foldedKeys by rememberSaveable { mutableStateOf(emptySet<String>()) }
    val patchSections = rememberPatchSectionState()
    val patchFolds = patchSections.folds

    val allPatches = remember(sections) { sections.flatMap { it.patches }.distinct() }
    val matchesPatch = rememberPatchMatcher(search.query, allPatches)
    val groupingOptions = rememberPatchGroupingOptions()

    // Each block with what the search and the filter leave of it, grouped the way the bundle asks
    val shownSections = remember(sections, matchesPatch, selected, groupingOptions) {
        sections
            .filter { selected == null || it.key == selected }
            .mapNotNull { section ->
                val kept = section.patches.withIndex().filter { [_, patch] -> matchesPatch(patch) }
                when {
                    kept.isEmpty() -> null
                    // A block of universal patches already is the universal tail, which grouping would
                    // only fold away behind a second header of the same name
                    section.packageName == null ->
                        section to listOf(PatchGroup(key = section.key, title = null, items = kept))
                    else -> section to buildPatchGroups(kept, groupingOptions, infoOf = { it.value })
                }
            }
    }
    // Read from the whole block, so a search does not change the versions it names
    val commonTargets = remember(sections) {
        sections.associate { it.key to commonTargetOf(it.patches, it.packageName) }
    }
    // A list about one app names its versions in the header, having no block to name them
    val headerTarget = sections.singleOrNull()?.let { commonTargets[it.key] }
    val isFiltering = search.isFiltering || selected != null
    val saveStateKey = "source_$uid"

    PageScaffold(
        header = {
            PageHeader(
                title = source.displayTitle,
                subtitle = listOfNotNull(
                    pluralStringResource(R.plurals.patch_count, patchCount, patchCount.toString()),
                    pluralStringResource(R.plurals.home_category_app_count, appCount, appCount.toString())
                        .takeIf { appCount > 1 }
                ).joinToString(" · "),
                subtitleLoading = patches == null,
                icon = { modifier -> BundleIcon(bundle = source, modifier = modifier) },
                onBack = onBack,
                search = search,
                searchLabel = stringResource(R.string.expert_mode_search)
            ) {
                // A source can patch dozens of apps, more than a row of chips could hold
                if (hasSections) {
                    TitleAction(
                        icon = MaterialSymbols.Rounded.Filter_list,
                        contentDescription = stringResource(R.string.filter),
                        onClick = { isFilterOpen = !isFilterOpen },
                        style = TitleActionStyle.Toggle,
                        // Engaged while the panel is open, and marked while one block is shown alone
                        active = isFilterOpen,
                        marked = selected != null
                    )
                }
            }
            HeaderBadges(headerTarget?.let { { VersionBadges(it, saveStateKey) } })
        },
        accentColor = rememberSourceHeaderColor(source),
        footer = translateFooter(),
        // Docked under the list rather than over it, so the list stays live and narrows as a block is picked
        bottomBar = if (isFilterOpen && hasSections) {
            {
                SectionFilterPanel(
                    sections = sections,
                    selectedKey = selected,
                    onSelect = { selectedKey = it },
                    onClose = { isFilterOpen = false }
                )
            }
        } else null,
        hideFooterWhileTyping = true
    ) {
        // Back closes the search, then the filter, before the page itself. The last handler
        // registered is the first one asked, so they go in reverse
        BackHandler(enabled = selected != null) { selectedKey = null }
        SearchFieldBackHandler(search)

        PageBody(loading = patches == null) {
            val listState = rememberLazyListState()
            // The list otherwise holds on to whichever row led it, which another block leaves
            // somewhere in the middle, so picking one starts the list over from its top
            OnValueChange(selected) { listState.requestScrollToItem(0) }
            PageLazyList(state = listState, verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
                // The list is reachable while the source is off, so it says so up front rather than
                // reading as patches that are ready to be applied
                if (!source.enabled) {
                    item(key = "source_off") {
                        Notice(
                            text = stringResource(R.string.sources_patches_source_disabled_hint),
                            icon = MaterialSymbols.Rounded.Visibility_off,
                            tone = SemanticTone.Warning,
                            density = NoticeDensity.Compact,
                            modifier = Modifier.endsBlock()
                        )
                    }
                }

                if (shownSections.isEmpty()) {
                    item(key = "empty_state") {
                        PatchesListEmptyState(modifier = Modifier.animatedListItem(this))
                    }
                }

                shownSections.forEach { [section, groups] ->
                    // A filter narrows the list far enough that a fold would only hide results
                    val isFolded = !isFiltering && section.key in foldedKeys
                    val target = commonTargets[section.key]

                    // A list of several apps heads each one's patches as a block of its own
                    val head = if (!hasSections) null else PatchBlockHead(
                        key = "section_${section.key}",
                        folded = isFolded
                    ) { segment ->
                        PatchGroupHeader(
                            title = section.title,
                            count = groups.sumOf { it.items.size },
                            isExpanded = !isFolded,
                            onToggle = if (isFiltering) null else ({
                                foldedKeys = if (isFolded) foldedKeys - section.key else foldedKeys + section.key
                            }),
                            leading = { section.icon(Modifier.size(24.dp)) },
                            accentColor = section.accentColor,
                            badges = target?.let { { VersionBadges(it, "$saveStateKey:${section.key}") } },
                            shape = segment.shape,
                            modifier = Modifier
                                .animatedListItem(this)
                                .endsBlock(segment.endsBlock)
                        )
                    }

                    patchInfoRows(
                        sectionKey = section.key,
                        groups = groups,
                        packageName = section.packageName,
                        commonVersions = target?.versions,
                        saveStateKey = saveStateKey,
                        isFiltering = isFiltering,
                        folds = patchFolds,
                        onToggle = { group -> patchSections.toggle(section.key, group) },
                        accentColor = section.accentColor,
                        head = head,
                        onExpertBadgeClick = { messages.show(expertBadgeTooltip) }
                    )
                }
            }
        }
    }
}

/** [patches] as the list's blocks, the universal ones last under [universalTitle]. */
private fun patchSections(patches: SourcePatches, universalTitle: String): List<PatchListSection> =
    buildList {
        patches.byApp.forEach { [app, appPatches] ->
            val packageName = app.packageName ?: return@forEach
            add(
                PatchListSection(
                    key = packageName,
                    title = app.displayName ?: packageName,
                    patches = appPatches,
                    packageName = packageName,
                    // Tinted after the app's own icon, so each block reads as that app at a glance
                    accentColor = app.appIconColor?.let(::appIconColorOf),
                    icon = { modifier ->
                        AppIcon(packageName = packageName, contentDescription = null, modifier = modifier)
                    }
                )
            )
        }
        val universal = patches.universal
        if (universal.isNotEmpty()) {
            add(
                PatchListSection(
                    key = UNIVERSAL_GROUP_KEY,
                    title = universalTitle,
                    patches = universal,
                    packageName = null,
                    icon = { modifier ->
                        Icon(
                            imageVector = MaterialSymbols.Rounded.Public,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = modifier
                        )
                    }
                )
            )
        }
    }

/** Panel picking one block of the list to show alone, in the order the list has them. */
@Composable
private fun SectionFilterPanel(
    sections: List<PatchListSection>,
    selectedKey: String?,
    onSelect: (String?) -> Unit,
    onClose: () -> Unit
) {
    DockedPanel(visible = true, onBack = onClose) {
        Column(modifier = Modifier.fillMaxWidth()) {
            PanelHeader(title = { PanelTitle(text = stringResource(R.string.filter)) }) {
                TitleAction(
                    icon = MaterialSymbols.Rounded.Close,
                    contentDescription = stringResource(R.string.close),
                    onClick = onClose,
                    style = TitleActionStyle.Neutral
                )
            }
            val scrollState = rememberScrollState()
            // Held short of the list it filters, which stays in view above it
            Box(Modifier.fillMaxWidth().heightIn(max = SectionFilterMaxHeight)) {
                FlowRow(
                    modifier = Modifier
                        .verticalScrollFade(scrollState)
                        .verticalScroll(scrollState)
                        .padding(start = Defaults.SpaceLarge, end = Defaults.SpaceLarge, bottom = Defaults.SpaceLarge),
                    horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)
                ) {
                    AppFilterChip(
                        selected = selectedKey == null,
                        onClick = { onSelect(null) },
                        label = stringResource(R.string.all),
                        selectedIcon = MaterialSymbols.Rounded.Done_all
                    )
                    sections.forEach { section ->
                        val isSelected = section.key == selectedKey
                        AppFilterChip(
                            selected = isSelected,
                            onClick = { onSelect(if (isSelected) null else section.key) },
                            label = section.title
                        )
                    }
                }

                ListScrollbar(scrollState = scrollState, modifier = Modifier.padding(vertical = Defaults.SpaceMedium))
            }
        }
    }
}

private val SectionFilterMaxHeight = 280.dp
