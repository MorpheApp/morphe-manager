/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.InstalledAppPickerItem
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

private enum class AppFilter { All, UserOnly, SystemOnly }

/**
 * Page of all the installed apps to patch one of with universal patches. The app picked has its APK
 * extracted and sent through the patch pipeline.
 */
@Composable
fun DialogHostScope.InstalledAppPickerDialog(
    items: List<InstalledAppPickerItem>,
    isLoading: Boolean,
    onDismiss: () -> Unit,
    onSelect: (InstalledAppPickerItem) -> Unit
) {
    val search = rememberSearchFieldState()
    var appFilter by remember { mutableStateOf(AppFilter.UserOnly) }
    val filtered = remember(items, search.query, appFilter) {
        val query = search.query
        items.filter { item ->
            val passes = when (appFilter) {
                AppFilter.UserOnly -> !item.isSystemApp
                AppFilter.SystemOnly -> item.isSystemApp
                AppFilter.All -> true
            }
            passes && (item.label.contains(query, ignoreCase = true) || item.packageName.contains(query, ignoreCase = true))
        }
    }
    // Picked from a menu as every list's filter is, in the order the filters narrow the list
    val filterOptions = listOf(
        SortModeOption(AppFilter.All, stringResource(R.string.home_category_all_apps)),
        SortModeOption(AppFilter.UserOnly, stringResource(R.string.home_installed_app_picker_filter_user)),
        SortModeOption(AppFilter.SystemOnly, stringResource(R.string.home_installed_app_picker_filter_system))
    )
    val filterLabel = filterOptions.first { it.value == appFilter }.title
    DialogShell(onDismissRequest = onDismiss) {
        PageScaffold(
            header = {
                PageHeader(
                    title = stringResource(R.string.home_installed_app_picker_title),
                    // The filter names itself here, so switching it says what the list now holds
                    subtitle = listOf(
                        pluralStringResource(R.plurals.home_category_app_count, filtered.size, filtered.size.toString()),
                        filterLabel
                    ).joinToString(" · "),
                    subtitleLoading = isLoading,
                    onBack = onDismiss,
                    search = search,
                    searchLabel = stringResource(R.string.home_search_apps),
                    searchEnabled = !isLoading
                ) {
                    SortModeAction(
                        icon = MaterialSymbols.Rounded.Filter_list,
                        contentDescription = stringResource(R.string.filter),
                        current = appFilter,
                        default = AppFilter.UserOnly,
                        options = filterOptions,
                        onSelect = { appFilter = it }
                    )
                }
            }
        ) {
            SearchFieldBackHandler(search)

            PageLazyList(
                query = search.query,
                order = appFilter,
                verticalArrangement = Arrangement.spacedBy(CompactCardSpacing),
                userScrollEnabled = !isLoading
            ) {
                if (isLoading) {
                    items(10) { ShimmerCompactListCard(descriptionLines = 2) }
                } else {
                    if (filtered.isEmpty()) {
                        item(key = "empty_state") {
                            EmptyState(
                                message = stringResource(R.string.home_installed_app_picker_empty),
                                icon = MaterialSymbols.Rounded.Search_off,
                                modifier = Modifier.animateItem()
                            )
                        }
                    }

                    // Carded like the file picker's entries, the other long list this is picked from
                    items(filtered, key = { it.packageName }) { item ->
                        CompactListCard(
                            onClick = { onSelect(item) },
                            modifier = Modifier.animateItem()
                        ) {
                            AppIcon(
                                packageInfo = item.packageInfo,
                                contentDescription = null,
                                modifier = Modifier.size(CompactCardIconSize)
                            )
                            CardHeadingText(
                                name = item.label,
                                // Universal patches name no version, so nothing here checks the build
                                // code and nothing would act on it
                                description = "${item.packageName}\nv${item.info.version}",
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }
}
