/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.sources

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.R
import app.morphe.manager.domain.manager.HomeSwipeAction
import app.morphe.manager.ui.screen.home.*
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.theme.AppCardColorDefaults
import app.morphe.manager.ui.theme.gradientColors
import app.morphe.manager.ui.viewmodel.SourceApp
import app.morphe.manager.ui.viewmodel.SourceAppsViewModel
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * Which of the apps the source [uid] brings the user wants from it.
 *
 * A source with hundreds of apps is usually added for one or two of them. An app left out here is
 * kept from this source, the same exclusion the per-app source choice records: the source is no
 * longer offered when the app is patched, and no longer brings it to the home screen. An app
 * another source still brings stays there.
 *
 * Laid out like a patch list: a ticked app is brought, a tap answers for one app and the header
 * answers for everything the search left, so the few wanted out of hundreds take one tap there and
 * a few on them. Leaving out the apps the source adds later keeps that cut as it grows.
 *
 * @param initialQuery Query to open filtered by, carried over from the search that found the source.
 * @param onOpenPatches Opens what the source patches in one app, which its card is swiped for.
 */
@Composable
fun SourceAppsScreen(
    uid: Int,
    onOpenPatches: (packageName: String) -> Unit,
    onBack: () -> Unit,
    initialQuery: String = "",
    viewModel: SourceAppsViewModel = koinViewModel { parametersOf(uid) }
) {
    val source = rememberSource(uid, onMissing = onBack) ?: return PendingPage(onBack)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val apps = state?.apps.orEmpty()
    val broughtApps = state?.brought.orEmpty()

    // Searchable until the source is read, so a query carried over is not dropped before the
    // apps it was looking for arrive
    val search = rememberSearchFieldState(searchable = state == null || apps.size > 1, initialQuery = initialQuery)
    val filtered = remember(apps, search.query) {
        apps.filter { appMatchesQuery(it.packageName, it.label, search.query) }
    }

    // Scoped to the search, so bringing or leaving out all never reaches apps out of view
    val allFilteredBrought = remember(filtered, broughtApps) {
        filtered.all { it.packageName in broughtApps }
    }

    PageScaffold(
        // Headed by the source, as its patches are
        header = {
            PageHeader(
                title = source.displayTitle,
                subtitle = pluralStringResource(
                    R.plurals.sources_apps_brought_count,
                    apps.size,
                    broughtApps.size.toString(),
                    apps.size.toString()
                ),
                subtitleLoading = state == null,
                onBack = onBack,
                search = search,
                searchLabel = stringResource(R.string.home_search_apps),
                // A lone app leaves nothing to search through
                searchEnabled = apps.size > 1
            ) {
                // Answers for everything in view at once, so keeping a few apps out of hundreds is
                // one tap here and a few on the apps wanted
                TitleAction(
                    icon = if (allFilteredBrought) MaterialSymbols.Rounded.Remove_done else MaterialSymbols.Rounded.Done_all,
                    contentDescription = stringResource(
                        if (allFilteredBrought) R.string.deselect_all else R.string.select_all
                    ),
                    // Only the apps that change, so a few left out of hundreds write a few rows
                    onClick = {
                        viewModel.bring(
                            filtered.mapNotNull { app ->
                                app.packageName.takeIf { (it in broughtApps) == allFilteredBrought }
                            },
                            brought = !allFilteredBrought
                        )
                    },
                    style = TitleActionStyle.Toggle,
                    active = allFilteredBrought,
                    enabled = filtered.isNotEmpty()
                )
            }
        },
        accentColor = rememberSourceHeaderColor(source)
    ) {
        SearchFieldBackHandler(search)

        PageBody(loading = state == null) {
            PageLazyList(
                query = search.query,
                verticalArrangement = Arrangement.spacedBy(CardSpacing),
                empty = if (filtered.isEmpty()) {
                    {
                        if (search.isFiltering) {
                            NoSearchResults()
                        } else {
                            EmptyState(
                                message = stringResource(R.string.home_no_apps_title),
                                icon = MaterialSymbols.Rounded.Apps
                            )
                        }
                    }
                } else null
            ) {
                // Scrolls with the apps, so it gives the list its room back once read
                item(key = "description") {
                    PageDescription(text = stringResource(R.string.sources_apps_description))
                }

                // Not before it is read, so the switch never shows the default before the stored answer
                state?.bringsNewApps?.let { bringsNewApps ->
                    item(key = "new_apps") {
                        SettingsSwitchItem(
                            checked = bringsNewApps,
                            onToggle = { viewModel.setBringsNewApps(!bringsNewApps) },
                            icon = MaterialSymbols.Rounded.Auto_awesome,
                            title = stringResource(R.string.sources_apps_new_apps),
                            subtitle = stringResource(R.string.sources_apps_new_apps_description),
                            showBorder = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                items(items = filtered, key = { it.packageName }) { app ->
                    val brought = app.packageName in broughtApps
                    SourceAppCard(
                        app = app,
                        brought = brought,
                        onClick = { viewModel.bring(listOf(app.packageName), brought = !brought) },
                        onOpenPatches = { onOpenPatches(app.packageName) },
                        modifier = Modifier.animatedListItem(this)
                    )
                }
            }
        }
    }
}

/** One app of a source, its mark and dimming telling whether it is [brought], so they mean nothing else. */
@Composable
private fun SourceAppCard(
    app: SourceApp,
    brought: Boolean,
    onClick: () -> Unit,
    onOpenPatches: () -> Unit,
    modifier: Modifier = Modifier
) {
    SelectableCard(
        modifier = modifier,
        isSelected = brought,
        isSelectionMode = true
    ) {
        SwipeableCardContainer(
            end = HomeSwipeAction.PATCHES.side(app.packageName, onOpenPatches)
        ) {
            AppCardLayout(
                gradientColors = app.metadata?.gradientColors ?: AppCardColorDefaults.defaultGradientColors,
                onClick = onClick,
                selected = brought,
                modifier = Modifier.fillMaxWidth()
            ) {
                AppCardContent(
                    packageName = app.packageName,
                    packageInfo = null,
                    displayName = app.label,
                    subtitle = AppCardLine(
                        listOfNotNull(
                            pluralStringResource(R.plurals.patch_count, app.patchCount, app.patchCount.toString()),
                            // Left out, it would be gone from the home screen but for its install
                            stringResource(R.string.sources_apps_stays_patched)
                                .takeIf { !brought && app.isPatched }
                        ).joinToString(" · ")
                    )
                ) {
                    FormFactorTags(app.metadata?.formFactors.orEmpty())
                    // Shown until the list is closed once, so it has to catch the eye
                    if (app.isNew) {
                        StatusBadge(
                            text = stringResource(R.string.sources_apps_new),
                            tone = SemanticTone.Primary
                        )
                    }
                }
            }
        }
    }
}

/**
 * Whether an app answers to a search query, by the name the sources give it or by its package. A
 * blank query matches every app, so a search field can be passed through unchecked.
 */
internal fun appMatchesQuery(packageName: String, label: String?, query: String): Boolean =
    query.isBlank() ||
            label?.contains(query, ignoreCase = true) == true ||
            packageName.contains(query, ignoreCase = true)
