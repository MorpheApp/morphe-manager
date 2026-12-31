/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import app.morphe.manager.patcher.patch.PatchInfo
import app.morphe.manager.ui.screen.shared.*
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/** Matches patches against [query] by name and description, see [rememberTranslatedMatcher]. */
@Composable
internal fun rememberPatchMatcher(query: String, patches: List<PatchInfo>): (PatchInfo) -> Boolean =
    rememberTranslatedMatcher(query, patches, PatchInfo::description, PatchInfo::matchesQuery)

/**
 * One collapsible block of a patch list.
 *
 * A null [title] is the ungrouped remainder: it carries no header and is always drawn, which is
 * how a bundle that declares no categories keeps the plain list it has today. [key] is what the
 * fold state is stored under, so a block holds its fold while a search reorders the surrounding list.
 */
@Immutable
internal data class PatchGroup<T>(
    val key: String,
    val title: String?,
    val items: List<T>,
    val icon: ImageVector = MaterialSymbols.Rounded.Category,
    /** Enabled patches, the ones a folded block would otherwise hide. */
    val selectedCount: Int = 0,
    val defaultExpanded: Boolean = true
)

/** Fold key of the universal block, for the callers that have to open it from the outside. */
internal const val UNIVERSAL_GROUP_KEY = "universal"

private const val UNGROUPED_GROUP_KEY = "ungrouped"

/**
 * Splits [patches] into the blocks a list is drawn as: whatever the bundle left uncategorized,
 * then one block per declared category, then the universal patches it did not categorize.
 *
 * A category is what the bundle asked for, so it wins over the universal split: a universal patch
 * that declares one joins that block rather than the tail. Bundles written entirely against
 * universal targets are the ones with the most patches to sort through, and folding all of them
 * into a single tail would leave them exactly as unsorted as before.
 *
 * The tail keeps the universal patches with no category of their own. Those apply to every app and
 * would otherwise bury the handful written for this one, so they stay last and folded. Categories
 * start out open instead, since folding a block that hides an enabled patch is only worth it for
 * the one the user is least likely to have picked from. A bundle that declares no categories at
 * all comes out as the plain list with only that tail split off.
 *
 * Order within a block is the order [patches] came in, so callers keep the sorting they want.
 */
internal fun <T> buildPatchGroups(
    patches: List<T>,
    options: PatchGroupingOptions,
    infoOf: (T) -> PatchInfo,
    isEnabled: (T) -> Boolean = { false }
): List<PatchGroup<T>> {
    val byCategory = patches.groupBy { infoOf(it).category }
    val [universal, ungrouped] = byCategory[null].orEmpty().partition { infoOf(it).isUniversal }

    return buildList {
        if (ungrouped.isNotEmpty()) {
            add(PatchGroup(key = UNGROUPED_GROUP_KEY, title = null, items = ungrouped))
        }

        byCategory.keys.filterNotNull().sortedBy { it.lowercase() }.forEach { category ->
            val items = byCategory.getValue(category)
            add(
                PatchGroup(
                    key = "category:$category",
                    title = category,
                    items = items,
                    selectedCount = items.count(isEnabled)
                )
            )
        }

        if (universal.isNotEmpty()) {
            add(
                PatchGroup(
                    key = UNIVERSAL_GROUP_KEY,
                    title = options.universalTitle,
                    items = universal,
                    icon = MaterialSymbols.Rounded.Public,
                    selectedCount = universal.count(isEnabled),
                    defaultExpanded = false
                )
            )
        }
    }
}

/**
 * Everything [buildPatchGroups] needs beyond the patches themselves, read once per list rather
 * than per bundle, so a screen that groups several lists does not call into composition per item.
 */
@Immutable
internal data class PatchGroupingOptions(
    val universalTitle: String
)

@Composable
internal fun rememberPatchGroupingOptions(): PatchGroupingOptions {
    val universalTitle = stringResource(R.string.expert_mode_universal_patches)

    return remember(universalTitle) { PatchGroupingOptions(universalTitle) }
}

/**
 * The blocks [patches] is drawn as.
 *
 * Categories are whatever the bundle declares, so a bundle that declares none ends up with the
 * plain list plus its universal tail.
 */
@Composable
internal fun <T> rememberPatchGroups(
    patches: List<T>,
    infoOf: (T) -> PatchInfo,
    isEnabled: (T) -> Boolean = { false }
): List<PatchGroup<T>> {
    val options = rememberPatchGroupingOptions()

    return remember(patches, options) {
        buildPatchGroups(patches, options, infoOf, isEnabled)
    }
}

/**
 * Collapsible header of one block of a patch list.
 *
 * A null [onToggle] drops the chevron and the click, for the cases where the block has nothing
 * left to fold away.
 *
 * [accentColor] is the color the bundle marks its own patches with, so the header stays part of
 * the block it opens when several bundles each contribute one.
 *
 * [selectedCount] is badged on the header itself, since a folded block is the one place a patch
 * can be enabled without being visible.
 *
 * @param leading Drawn in place of [icon], for a block that stands for an app or a source.
 * @param badges What the whole block shares, such as the app versions, under the title.
 * @param shape Its place among the rows of the block it heads, see [ListSegment].
 */
@Composable
internal fun PatchGroupHeader(
    title: String,
    count: Int,
    isExpanded: Boolean,
    onToggle: (() -> Unit)?,
    modifier: Modifier = Modifier,
    shape: CornerBasedShape? = null,
    icon: ImageVector = MaterialSymbols.Rounded.Category,
    leading: (@Composable () -> Unit)? = null,
    accentColor: Color? = null,
    selectedCount: Int = 0,
    badges: (@Composable FlowRowScope.() -> Unit)? = null
) {

    // Held while the badge fades out, so the count does not blink to zero on its way off
    val lastSelectedCount = remember { mutableIntStateOf(selectedCount) }
    if (selectedCount > 0) lastSelectedCount.intValue = selectedCount
    val shownSelectedCount = lastSelectedCount.intValue
    val fill = appAccentCardFill(accentColor)

    // Handed to the badges in the row, so they wear the block's color, or none, as its fill does
    ProvideCardAccent(accentColor, fill ?: GlassButtonDefaults.containerColor()) {
        GlassCategoryRow(
            title = title,
            count = pluralStringResource(R.plurals.patch_count, count, count.toString()),
            onClick = onToggle,
            leading = leading ?: {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            trailing = {
                // One slot for both, so the chevron holds its place as the badge comes and goes
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AnimatedVisibility(
                        visible = selectedCount > 0,
                        enter = Animations.expandHorizFadeIn,
                        exit = Animations.shrinkHorizFadeOut
                    ) {
                        val selectedLabel = pluralStringResource(
                            R.plurals.expert_mode_selected_count,
                            shownSelectedCount,
                            shownSelectedCount.toString()
                        )
                        StatusBadge(
                            text = shownSelectedCount.toString(),
                            icon = MaterialSymbols.Rounded.Check,
                            tone = SemanticTone.Primary,
                            // The bare number is meaningless read out, and the row merges its children
                            modifier = Modifier
                                .padding(end = Defaults.SpaceSmall)
                                .clearAndSetSemantics { contentDescription = selectedLabel }
                        )
                    }
                    AnimatedVisibility(
                        visible = onToggle != null,
                        enter = Animations.expandHorizFadeIn,
                        exit = Animations.shrinkHorizFadeOut
                    ) {
                        ExpandChevron(
                            expanded = isExpanded,
                            modifier = Modifier.size(24.dp),
                            announced = true
                        )
                    }
                }
            },
            shape = shape,
            color = fill,
            borderColor = accentColor?.let { appAccentBorder(it) },
            below = badges?.let { content ->
                {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall),
                        verticalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall),
                        content = content
                    )
                }
            },
            modifier = modifier
        )
    }
}

/**
 * Header gathering the groups of [patchGroupRows] into one block, such as the app a section of a
 * longer list is for. Universal patches are for no app or version in particular, so they stay a
 * block of their own after it. [content] draws it in the place it is handed, and a [folded] one stands alone.
 */
internal class PatchBlockHead(
    val key: Any,
    val folded: Boolean,
    val content: @Composable LazyItemScope.(ListSegment) -> Unit
)

/** One row of a block as [patchGroupRows] lays it out. */
private sealed interface PatchBlockRow<out T> {
    data object Head : PatchBlockRow<Nothing>
    class GroupHeader<T>(val group: PatchGroup<T>, val expanded: Boolean) : PatchBlockRow<T>
    class Patch<T>(val item: T) : PatchBlockRow<T>
}

/**
 * Rows of one patch list, block by block, as Material's segmented lists stand rows together. A
 * [head] gathers the groups under it into one block, their own headers then running on as its
 * middle rows. Without one, each group is a block of its own under its header.
 *
 * There is nothing worth folding away when the list is a single block, and a filter already
 * narrows it far enough that a fold would only hide results, so both keep every block open.
 * [foldable] says otherwise for a lone block that stands beside the list rather than being it.
 *
 * [row] draws one patch in the [ListSegment] it is handed and stays with the caller, since the
 * lists differ in what a row carries and in what it can be toggled into.
 *
 * [folds] is a plain snapshot rather than the state holder itself: this builder runs while the
 * lazy list assembles its items, so a fold has to reach it as a value the screen already read.
 */
internal fun <T> LazyListScope.patchGroupRows(
    sectionKey: Any,
    groups: List<PatchGroup<T>>,
    key: (T) -> Any,
    isFiltering: Boolean,
    folds: PatchFolds,
    onToggle: (PatchGroup<T>) -> Unit,
    accentColor: Color? = null,
    head: PatchBlockHead? = null,
    foldable: Boolean = groups.size > 1,
    row: @Composable LazyItemScope.(T, ListSegment) -> Unit
) {
    val alwaysOpen = isFiltering || !foldable
    val groupRows = { group: PatchGroup<T> ->
        val expanded = group.title == null || alwaysOpen || folds.isExpanded(sectionKey, group)
        buildList {
            if (group.title != null) add(PatchBlockRow.GroupHeader(group, expanded))
            if (expanded) group.items.forEach { add(PatchBlockRow.Patch(it)) }
        }
    }
    val blocks = when {
        head == null -> groups.map(groupRows)
        head.folded -> listOf(listOf(PatchBlockRow.Head))
        else -> {
            val [universal, headed] = groups.partition { it.key == UNIVERSAL_GROUP_KEY }
            listOf(listOf(PatchBlockRow.Head) + headed.flatMap(groupRows)) + universal.map(groupRows)
        }
    }

    blocks.forEach { block ->
        block.forEachIndexed { index, blockRow ->
            val segment = ListSegment.of(index, block.size)
            when (blockRow) {
                PatchBlockRow.Head -> if (head != null) item(key = head.key) { head.content(this, segment) }

                is PatchBlockRow.GroupHeader -> item(key = "group_${sectionKey}_${blockRow.group.key}") {
                    val group = blockRow.group
                    PatchGroupHeader(
                        title = group.title.orEmpty(),
                        count = group.items.size,
                        isExpanded = blockRow.expanded,
                        onToggle = if (alwaysOpen) null else ({ onToggle(group) }),
                        icon = group.icon,
                        // Universal patches are for no app in particular, so they do not wear its color
                        accentColor = accentColor.takeUnless { group.key == UNIVERSAL_GROUP_KEY },
                        selectedCount = group.selectedCount,
                        shape = segment.shape,
                        modifier = Modifier
                            .animatedListItem(this)
                            .endsBlock(segment.endsBlock)
                    )
                }

                is PatchBlockRow.Patch -> item(key = key(blockRow.item)) { row(blockRow.item, segment) }
            }
        }
    }
}

/**
 * Name and description of a patch, the part every patch card shares, so a patch reads the same in
 * each list it shows up in. [badges] follow the name on its line.
 *
 * @param dimmed For a patch that is off, which fades back behind the ones that are on.
 */
@Composable
internal fun PatchCardText(
    name: String,
    description: String?,
    modifier: Modifier = Modifier,
    dimmed: Boolean = false,
    badges: @Composable RowScope.() -> Unit = {}
) {
    CardHeadingText(
        name = name,
        description = description?.takeIf { it.isNotBlank() }?.let { rememberTranslated(it) },
        modifier = modifier,
        dimmed = dimmed,
        badges = badges
    )
}

/**
 * "No results" empty state used when search or filter yields no patches.
 */
@Composable
internal fun PatchesListEmptyState(modifier: Modifier = Modifier) {
    EmptyState(
        message = stringResource(R.string.expert_mode_no_results),
        icon = MaterialSymbols.Rounded.Search_off,
        modifier = modifier
    )
}

/**
 * The folds of a patch list, as a value a screen can read and hand to the list builder.
 *
 * Only explicit toggles are stored, so a block the user never touched follows its own default.
 */
@Immutable
internal data class PatchFolds(val overrides: Map<String, Boolean> = emptyMap()) {
    fun isExpanded(sectionKey: Any, group: PatchGroup<*>) =
        overrides[foldKey(sectionKey, group.key)] ?: group.defaultExpanded

    internal fun with(sectionKey: Any, groupKey: String, expanded: Boolean) =
        PatchFolds(overrides + (foldKey(sectionKey, groupKey) to expanded))
}

private fun foldKey(sectionKey: Any, groupKey: String) = "$sectionKey:$groupKey"

/**
 * Which blocks of a patch list the user has folded open or shut.
 *
 * The state belongs to the screen rather than to the block, since "enable all" has to open a
 * block on the tap that finally reaches its universal patches. Screens read [folds] in
 * composition, so a toggle rebuilds the list the ordinary way instead of relying on the lazy
 * list to observe a read made while it was assembling its items.
 */
@Stable
internal class PatchSectionState(folds: PatchFolds = PatchFolds()) {
    var folds by mutableStateOf(folds)
        private set

    fun toggle(sectionKey: Any, group: PatchGroup<*>) {
        setExpanded(sectionKey, group.key, !folds.isExpanded(sectionKey, group))
    }

    fun setExpanded(sectionKey: Any, groupKey: String, expanded: Boolean) {
        folds = folds.with(sectionKey, groupKey, expanded)
    }
}

private val PatchSectionStateSaver = Saver<PatchSectionState, Map<String, Boolean>>(
    save = { HashMap(it.folds.overrides) },
    restore = { PatchSectionState(PatchFolds(it)) }
)

@Composable
internal fun rememberPatchSectionState() = rememberSaveable(saver = PatchSectionStateSaver) { PatchSectionState() }
