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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.R
import app.morphe.manager.patcher.patch.CompatiblePackage
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.theme.appColorFor
import app.morphe.manager.ui.viewmodel.AppPatchesPreview
import app.morphe.manager.ui.viewmodel.HomeViewModel
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.Open_in_new

/**
 * The patches available for the app of the card [cardId], a tab and a page for each source they
 * come from. Opened by a swipe across the card.
 */
@Composable
fun AppPatchesScreen(cardId: String, homeViewModel: HomeViewModel, onBack: () -> Unit) {
    val homeApps by homeViewModel.apps.homeAppState.collectAsStateWithLifecycle()
    val item = rememberSubject(homeApps, onMissing = onBack) { it.card(cardId) } ?: return PendingPage(onBack)
    val packageName = item.packageName
    // Null until read, which shows as loading rather than as a list that happens to be empty
    val preview by produceState<AppPatchesPreview?>(initialValue = null, item) {
        value = homeViewModel.patchesPreview(item)
    }
    val sources = preview?.sources
    val saveStateKey = "app_patches_$cardId"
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
            val matches = source.patches.withIndex().filter { [_, patch] -> matchesPatch(patch) }
            if (matches.isEmpty()) null else source to matches
        }
    }
    val pagerState = rememberSourcePagerState(shownSources.map { [source, _] -> source.uid }, query = search.query)

    PageScaffold(
        header = {
            PageHeader(
                title = item.displayName,
                subtitle = pluralStringResource(R.plurals.patch_count, allPatches.size, allPatches.size.toString()),
                subtitleLoading = sources == null,
                icon = { modifier ->
                    AppIcon(
                        packageInfo = item.packageInfo,
                        packageName = if (item.packageInfo == null) packageName else null,
                        contentDescription = null,
                        placeholderGradientColors = item.gradientColors,
                        modifier = modifier
                    )
                },
                onBack = onBack,
                search = search,
                searchLabel = stringResource(R.string.expert_mode_search)
            ) {
                preview?.launchPackage?.let { launchPackage ->
                    TitleAction(
                        icon = MaterialSymbols.Rounded.Open_in_new.autoMirrored,
                        contentDescription = stringResource(R.string.open),
                        onClick = { homeViewModel.openApp(launchPackage) },
                        style = TitleActionStyle.Neutral
                    )
                }
            }
            if (shownSources.isNotEmpty() && sources.orEmpty().size > 1) {
                SourceTabRow(pagerState, modifier = Modifier.padding(top = Defaults.SpaceSmall)) { index, selected, onClick ->
                    val [source, matches] = shownSources.getOrNull(index) ?: return@SourceTabRow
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
        },
        accentColor = brandColor,
        footer = translateFooter(),
        hideFooterWhileTyping = true
    ) {
        SearchFieldBackHandler(search)

        PageBody(loading = sources == null) {
            if (shownSources.isEmpty()) {
                PatchesListEmptyState(modifier = Modifier.padding(LocalPageInsets.current.contentPadding))
                return@PageBody
            }

            SourcePager(state = pagerState, modifier = Modifier.fillMaxSize()) { index, listState, modifier ->
                val [source, matches] = shownSources.getOrNull(index) ?: return@SourcePager
                val groups = rememberPatchGroups(matches, infoOf = { it.value })
                val folds = patchSections.folds
                val target = commonTargets[source.uid]
                val sectionKey = source.uid.toString()

                PageLazyList(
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
