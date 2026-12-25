/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.patcher.patch.CompatiblePackage
import app.morphe.manager.ui.model.AppPatchSource
import app.morphe.manager.ui.model.HomeAppItem
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.theme.appColorFor
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.Open_in_new

/**
 * Dialog that shows available patches for a specific app, a tab and a page for each source they
 * come from. Shown when the user swipes right on a home app card.
 *
 * @param sources The sources in the order of their tabs, null until they are read.
 * @param onOpenApp Opens the app on the device, null when it is not installed or has no launcher.
 */
@Composable
internal fun DialogHostScope.AppPatchesDialog(
    item: HomeAppItem,
    sources: List<AppPatchSource>?,
    onDismiss: () -> Unit,
    onOpenApp: (() -> Unit)? = null
) {
    val packageName = item.packageName
    val saveStateKey = "app_patches_${item.id}"
    val search = rememberSearchFieldState()
    val patchSections = rememberPatchSectionState()
    val sourcesByUid = rememberSourcesByUid()

    val allPatches = remember(sources) { sources.orEmpty().flatMap { it.patches } }
    val brandColor = remember(allPatches, packageName) { allPatches.asSequence().appColorFor(packageName) }
    // Read from the whole source, so a search does not change the versions it names
    val commonTargets = remember(sources, packageName) {
        sources.orEmpty().associate { it.uid to commonTargetOf(it.patches, packageName) }
    }

    // A source the search left without rows is only an empty page to swipe past
    val matchesPatch = rememberPatchMatcher(search.query, allPatches)
    val shownSources = remember(sources, matchesPatch) {
        sources.orEmpty().mapNotNull { source ->
            val matches = source.patches.withIndex().filter { (_, patch) -> matchesPatch(patch) }
            if (matches.isEmpty()) null else source to matches
        }
    }
    val pagerState = rememberSourcePagerState(shownSources.map { (source, _) -> source.uid })

    ListDialog(
        onDismissRequest = onDismiss,
        accentColor = brandColor,
        header = {
            ListDialogHeader(
                icon = { modifier ->
                    AppIcon(
                        packageInfo = item.packageInfo,
                        packageName = if (item.packageInfo == null) packageName else null,
                        contentDescription = null,
                        placeholderGradientColors = item.gradientColors,
                        modifier = modifier
                    )
                },
                title = item.displayName,
                subtitle = pluralStringResource(R.plurals.patch_count, allPatches.size, allPatches.size.toString()),
                subtitleLoading = sources == null,
                search = search,
                searchLabel = stringResource(R.string.expert_mode_search),
                content = if (shownSources.isNotEmpty() && sources.orEmpty().size > 1) {
                    {
                        SourceTabRow(pagerState, modifier = Modifier.padding(top = Defaults.SpaceSmall)) { index, selected, onClick ->
                            val (source, matches) = shownSources.getOrNull(index) ?: return@SourceTabRow
                            SourceTab(
                                source = sourcesByUid[source.uid],
                                name = source.name,
                                detail = pluralStringResource(R.plurals.patch_count, matches.size, matches.size.toString()),
                                selected = selected,
                                onClick = onClick,
                                universalOnly = source.specificCount == 0
                            )
                        }
                    }
                } else null
            ) {
                if (onOpenApp != null) {
                    TitleAction(
                        icon = MaterialSymbols.Rounded.Open_in_new.autoMirrored,
                        contentDescription = stringResource(R.string.open),
                        onClick = onOpenApp,
                        style = TitleActionStyle.Neutral
                    )
                }
            }
        },
        footer = { PatchListFooter(onClose = onDismiss) },
        hideFooterWhileTyping = true
    ) {
        SearchFieldBackHandler(search)

        PatchListBody(isLoading = sources == null) {
            if (shownSources.isEmpty()) {
                PatchesListEmptyState(modifier = Modifier.padding(LocalDialogBarInsets.current))
                return@PatchListBody
            }

            SourcePager(state = pagerState, modifier = Modifier.fillMaxSize()) { index, listState, modifier ->
                val (source, matches) = shownSources.getOrNull(index) ?: return@SourcePager
                val groups = rememberPatchGroups(matches, infoOf = { it.value })
                val folds = patchSections.folds
                val target = commonTargets[source.uid]
                val sectionKey = source.uid.toString()

                DialogLazyList(
                    modifier = modifier,
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(SegmentGap),
                    showIndicators = false
                ) {
                    // A search may leave only universal patches, which these versions are not about
                    val versionsHead = target?.takeIf { groups.any { it.key != UNIVERSAL_GROUP_KEY } }?.let {
                        PatchBlockHead(key = "versions", folded = false) { segment ->
                            CompatibleVersionsRow(
                                target = it,
                                shape = segment.shape,
                                modifier = Modifier
                                    .animatedListItem(this)
                                    .endsBlock(segment.endsBlock)
                            )
                        }
                    }
                    patchInfoRows(
                        sectionKey = sectionKey,
                        groups = groups,
                        packageName = packageName,
                        commonVersions = target?.versions,
                        saveStateKey = saveStateKey,
                        isFiltering = search.isFiltering,
                        folds = folds,
                        onToggle = { group -> patchSections.toggle(sectionKey, group) },
                        head = versionsHead
                    )
                }
            }
        }
    }
}

/**
 * Heads a source's patches for the app with the versions most of them are made for. All of them
 * stand open, as the first is often an experimental one that would hide the version to pick.
 */
@Composable
private fun CompatibleVersionsRow(
    target: CompatiblePackage,
    shape: CornerBasedShape,
    modifier: Modifier = Modifier
) {
    GlassCategoryRow(
        title = stringResource(R.string.app_patches_compatible_versions),
        modifier = modifier,
        shape = shape,
        below = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall),
                verticalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)
            ) {
                target.versions.orEmpty().forEach { version ->
                    PatchVersionBadge(
                        version = version,
                        isExperimental = version in target.experimentalVersions.orEmpty(),
                        accentColor = LocalAccent.current
                    )
                }
            }
        }
    )
}
