/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import app.morphe.manager.patcher.patch.CompatiblePackage
import app.morphe.manager.patcher.patch.PatchInfo
import app.morphe.manager.ui.screen.shared.*
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/**
 * One block of a patch list dialog: the patches of one app, or the universal ones.
 *
 * @param packageName App the block lists its patches for, so their cards leave out what the block
 *   already says. Null for universal patches, which target no app.
 * @param accentColor Tints the block's header and cards, so blocks side by side tell apart.
 */
@Stable
internal class PatchListSection(
    val key: String,
    val title: String,
    val patches: List<PatchInfo>,
    val packageName: String?,
    val accentColor: Color? = null,
    val icon: @Composable (Modifier) -> Unit
)

/**
 * A patch list dialog: a header naming the source the list belongs to, a search, a filter over
 * [sections] when there are several, and the patches block by block.
 *
 * @param subtitle What the header sums the list up as.
 * @param accentColor Color of the source the list belongs to.
 * @param notice Shown above the list, for what the user should know before reading it.
 * @param onExpertBadgeClick Marks the patches left out by default, and explains the mark.
 * @param initialSection Key of the block the filter opens on, the whole list where null.
 */
@Composable
internal fun DialogHostScope.PatchListDialog(
    icon: @Composable (Modifier) -> Unit,
    title: String,
    subtitle: String,
    sections: List<PatchListSection>,
    isLoading: Boolean,
    saveStateKey: String,
    onDismiss: () -> Unit,
    initialQuery: String = "",
    initialSection: String? = null,
    accentColor: Color? = null,
    notice: (@Composable () -> Unit)? = null,
    onExpertBadgeClick: (() -> Unit)? = null
) {
    val search = rememberSearchFieldState(initialQuery = initialQuery)

    var selectedKey by remember { mutableStateOf(initialSection) }
    var showFilterPanel by remember { mutableStateOf(false) }
    // A block the list no longer holds cannot stay picked, or the filter would hide everything
    val selected = selectedKey?.takeIf { key -> sections.any { it.key == key } }
    var foldedKeys by remember { mutableStateOf(emptySet<String>()) }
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
    val searchLabel = stringResource(R.string.expert_mode_search)
    val hasSections = sections.size > 1

    ListDialog(
        onDismissRequest = onDismiss,
        accentColor = accentColor,
        header = {
            ListDialogHeader(
                icon = icon,
                title = title,
                subtitle = subtitle,
                subtitleLoading = isLoading,
                search = search,
                searchLabel = searchLabel,
                badges = headerTarget?.let { { VersionBadges(it, saveStateKey) } }
            ) {
                // A source can patch dozens of apps, more than a row of chips could hold
                if (hasSections) {
                    TitleAction(
                        icon = MaterialSymbols.Rounded.Filter_list,
                        contentDescription = stringResource(R.string.filter),
                        onClick = { showFilterPanel = !showFilterPanel },
                        style = TitleActionStyle.Toggle,
                        // Engaged while the panel is open, and marked while one block is shown alone
                        active = showFilterPanel,
                        marked = selected != null
                    )
                }
            }
        },
        footer = { PatchListFooter(onClose = onDismiss) },
        // Docked under the list rather than over it, so the list stays live and narrows as a block is picked
        bottomBar = if (showFilterPanel) {
            {
                SectionFilterPanel(
                    sections = sections,
                    selectedKey = selected,
                    onSelect = { selectedKey = it },
                    onClose = { showFilterPanel = false }
                )
            }
        } else null,
        hideFooterWhileTyping = true
    ) {
        // Back closes the search, then the filter, before the dialog itself. The last handler
        // registered is the first one asked, so they go in reverse
        BackHandler(enabled = selected != null) { selectedKey = null }
        SearchFieldBackHandler(search)

        PatchListBody(isLoading) {
            val listState = rememberLazyListState()
            // The list otherwise holds on to whichever row led it, which another block leaves
            // somewhere in the middle, so picking one starts the list over from its top
            LaunchedEffect(selected) { listState.scrollToItem(0) }
            DialogLazyList(
                modifier = Modifier.fillMaxSize(),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(SegmentGap)
            ) {
                if (notice != null) item(key = "notice") { Box(Modifier.endsBlock()) { notice() } }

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
                                foldedKeys = if (isFolded) foldedKeys - section.key
                                else foldedKeys + section.key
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
                        onExpertBadgeClick = onExpertBadgeClick
                    )
                }
            }
        }
    }
}

/**
 * [content] of a patch list dialog, or the loading mark until the patches are read. They arrive a
 * frame or two late, and an empty list reads as "nothing to patch" until they do.
 */
@Composable
internal fun ColumnScope.PatchListBody(isLoading: Boolean, content: @Composable () -> Unit) {
    AnimatedContent(
        targetState = isLoading,
        transitionSpec = Animations.fadeCrossfade(),
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f),
        label = "patchListLoading"
    ) { loading ->
        if (loading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                PulsingLogoIndicator(delayed = true)
            }
        } else {
            content()
        }
    }
}

/**
 * The patches of one source or app in a [PatchItemCard] each, block by block, see [patchGroupRows].
 * A bundle may declare several patches under one name and compatibility, so rows are keyed by their
 * place in the section rather than by anything derived from the patch.
 */
internal fun LazyListScope.patchInfoRows(
    sectionKey: String,
    groups: List<PatchGroup<IndexedValue<PatchInfo>>>,
    packageName: String?,
    commonVersions: Set<String>?,
    saveStateKey: String,
    isFiltering: Boolean,
    folds: PatchFolds,
    onToggle: (PatchGroup<IndexedValue<PatchInfo>>) -> Unit,
    accentColor: Color? = null,
    head: PatchBlockHead? = null,
    onExpertBadgeClick: (() -> Unit)? = null
) = patchGroupRows(
    sectionKey = sectionKey,
    groups = groups,
    key = { [index, _] -> "$sectionKey:$index" },
    isFiltering = isFiltering,
    folds = folds,
    onToggle = onToggle,
    accentColor = accentColor,
    head = head
) { [_, patch], segment ->
    PatchItemCard(
        patch = patch,
        saveStateKey = "$saveStateKey:$sectionKey",
        packageName = packageName,
        commonVersions = commonVersions,
        onExpertBadgeClick = onExpertBadgeClick,
        accentColor = accentColor,
        shape = segment.shape,
        modifier = Modifier
            .animatedListItem(this)
            .endsBlock(segment.endsBlock)
    )
}

/**
 * Footer of a patch list dialog: translating the descriptions beside the close button, where the
 * app language has a translation to offer.
 */
@Composable
internal fun PatchListFooter(onClose: () -> Unit) {
    FoldsOnScroll {
        AppDialogActions(
            // A row lays its actions out from the right, so the close button ends up there
            actions = listOfNotNull(
                DialogAction(
                    text = stringResource(R.string.close),
                    onClick = onClose,
                    emphasis = DialogActionEmphasis.Outlined
                ),
                translateAction()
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

/**
 * One patch of a patch list: its name, description and what sets it apart from the rest of its
 * block. Versions show only where they differ from [commonVersions], which the block states once,
 * and the options fold out from a badge naming how many there are.
 *
 * @param packageName App the block lists the patch under, whose versions the card compares.
 * @param shape Its place among the rows of its block, see [ListSegment].
 */
@Composable
private fun PatchItemCard(
    patch: PatchInfo,
    saveStateKey: String,
    packageName: String?,
    commonVersions: Set<String>?,
    modifier: Modifier = Modifier,
    onExpertBadgeClick: (() -> Unit)? = null,
    accentColor: Color? = null,
    shape: CornerBasedShape? = null
) {
    var expandOptions by rememberSaveable(saveStateKey, patch.name, "options") {
        mutableStateOf(false)
    }

    val options = patch.options.orEmpty()
    // A universal patch has none, and most others share the versions their block names above them
    val ownTarget = packageName?.let(patch::targetFor)
        ?.takeIf { !it.versions.isNullOrEmpty() && it.versions != commonVersions }
    val isExpertOnly = !patch.include && onExpertBadgeClick != null

    val cardColor = cardFill()
    // A card without a color of its own still wears the dialog's on its badges
    val badgeAccent = accentColor ?: LocalAccent.current

    SettingsItemCard(
        onClick = if (options.isNotEmpty()) {
            { expandOptions = !expandOptions }
        } else null,
        foldsOnClick = true,
        modifier = modifier,
        showBorder = true,
        borderColor = appAccentBorder(accentColor),
        color = cardColor,
        shape = shape
    ) {
        // The badges on the card take the app's color, as its edge does
        ProvideCardAccent(badgeAccent, cardColor) {
            // The gaps go with what they part, so the options bring theirs as they fold out rather
            // than the column opening it at once
            Column(modifier = Modifier.padding(Defaults.SpaceLarge)) {
                Row(horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceMedium)) {
                    PatchCardText(
                        name = patch.displayName,
                        description = patch.description,
                        modifier = Modifier.weight(1f)
                    )
                    // The whole card folds the options out, and the chevron says so
                    if (options.isNotEmpty()) {
                        ExpandChevron(expanded = expandOptions, announced = true)
                    }
                }

                if (ownTarget != null || options.isNotEmpty() || isExpertOnly) {
                    FlowRow(
                        modifier = Modifier.padding(top = Defaults.SpaceMedium),
                        horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall),
                        verticalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)
                    ) {
                        if (ownTarget != null) VersionBadges(ownTarget, "$saveStateKey:${patch.name}")

                        if (options.isNotEmpty()) {
                            AppAccentBadge(
                                text = pluralStringResource(R.plurals.option_count, options.size, options.size.toString()),
                                icon = MaterialSymbols.Rounded.Tune,
                                onClick = { expandOptions = !expandOptions }
                            )
                        }

                        // Shown only for patches that are disabled by default
                        if (isExpertOnly) {
                            StatusBadge(
                                text = stringResource(R.string.sources_patch_expert_badge),
                                icon = MaterialSymbols.Rounded.Lock,
                                tone = SemanticTone.Warning,
                                onClick = onExpertBadgeClick
                            )
                        }
                    }
                }

                if (options.isNotEmpty()) {
                    ListRowFold(visible = expandOptions) {
                        Column(
                            modifier = Modifier.padding(top = Defaults.SpaceMedium),
                            verticalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)
                        ) {
                            options.forEach { option ->
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(Defaults.CornerMedium),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(Defaults.SpaceMedium),
                                        verticalArrangement = Arrangement.spacedBy(Defaults.SpaceExtraSmall)
                                    ) {
                                        Text(
                                            text = option.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = dialogTextColor()
                                        )
                                        Text(
                                            text = rememberTranslated(option.description),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = dialogSecondaryTextColor()
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * The versions [target] is patched at: the first, then the rest behind a badge that folds them out,
 * one after another. Emitted into the caller's row, so a card keeps its other badges beside them.
 * They wear the color of the header, block or card they belong to, see [LocalAccent].
 */
@Composable
private fun VersionBadges(target: CompatiblePackage, saveStateKey: String) {
    var expanded by rememberSaveable(saveStateKey) { mutableStateOf(false) }
    val versions = target.versions.orEmpty()
    val experimental = target.experimentalVersions.orEmpty()
    val accentColor = LocalAccent.current
    versions.forEachIndexed { index, version ->
        // The first version stands from the start, and only the ones folding out animate
        FoldingBadge(visible = index == 0 || expanded, order = index - 1) {
            PatchVersionBadge(version = version, isExperimental = version in experimental, accentColor = accentColor)
        }
    }
    if (versions.size > 1) {
        AppAccentBadge(
            text = if (expanded) stringResource(R.string.less) else "+${versions.size - 1}",
            accentColor = accentColor,
            onClick = { expanded = !expanded }
        )
    }
}

/**
 * A badge that folds out [order] steps after the first of a run. Shown as it stands on first
 * composition, so opening a list plays nothing.
 */
@Composable
private fun FoldingBadge(
    visible: Boolean,
    order: Int,
    content: @Composable () -> Unit
) {
    val state = remember { MutableTransitionState(visible) }
    // A badge coming or going can wrap the row onto another line, resizing the card at once. It
    // follows a frame behind, so the rows below have let go of their spring by the time it does
    ListRowResizes(resizing = state.targetState != visible || !state.isIdle)
    LaunchedEffect(visible) { state.targetState = visible }

    val enter = remember(order) { Animations.chipEnterStaggered(order) }
    // Gone at once: a badge fading out would hold its place, and the toggle after the run would
    // sit at the end of the row until it let go, then jump back to the first one
    AnimatedVisibility(visibleState = state, enter = enter, exit = ExitTransition.None) {
        content()
    }
}

/**
 * One version a patch declares support for, tagged the way every version list tags it.
 *
 * @param accentColor Color of the header or block the badge belongs to, which a plain version takes
 *   on as the app details' chips do. An experimental one keeps its warning.
 */
@Composable
internal fun PatchVersionBadge(
    version: String,
    isExperimental: Boolean,
    accentColor: Color? = null
) {
    AppAccentBadge(
        text = version,
        accentColor = accentColor.takeUnless { isExperimental },
        icon = if (isExperimental) VersionTag.Experimental.icon else MaterialSymbols.Rounded.Code,
        tone = if (isExperimental) VersionTag.Experimental.tone else SemanticTone.Neutral
    )
}

/**
 * What most of [patches] target on [packageName]: the compatibility entry they share, or null
 * where they name no versions, as universal patches do.
 */
internal fun commonTargetOf(patches: List<PatchInfo>, packageName: String?): CompatiblePackage? {
    if (packageName == null) return null
    return patches
        .mapNotNull { patch -> patch.targetFor(packageName) }
        .filter { !it.versions.isNullOrEmpty() }
        .groupBy { it.versions }
        .maxByOrNull { [_, entries] -> entries.size }
        ?.value
        ?.first()
}
