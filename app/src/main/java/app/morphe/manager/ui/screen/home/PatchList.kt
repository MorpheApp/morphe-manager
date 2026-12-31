/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import app.morphe.manager.R
import app.morphe.manager.patcher.patch.CompatiblePackage
import app.morphe.manager.patcher.patch.PatchInfo
import app.morphe.manager.ui.screen.shared.*
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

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
    // A card without a color of its own still wears the page's on its badges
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
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = rememberTranslated(option.description),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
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
internal fun VersionBadges(target: CompatiblePackage, saveStateKey: String) {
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
