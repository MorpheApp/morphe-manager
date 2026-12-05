/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import app.morphe.manager.patcher.patch.InstalledAppPatchStatus
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.InstalledAppPickerItem
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

private enum class AppFilter { All, UserOnly, SystemOnly, HasPatches, VersionSupported }

/**
 * Dialog that shows all installed apps for the universal-patch flow.
 * User picks an app; its APK is extracted and sent through the patch pipeline.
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
        items
            .let { list ->
                when (appFilter) {
                    AppFilter.UserOnly -> list.filter { !it.isSystemApp }
                    AppFilter.SystemOnly -> list.filter { it.isSystemApp }
                    AppFilter.HasPatches -> list.filter {
                        it.availability.status != InstalledAppPatchStatus.NONE
                    }
                    AppFilter.VersionSupported -> list.filter {
                        it.availability.status == InstalledAppPatchStatus.SUPPORTED
                    }
                    AppFilter.All -> list
                }
            }
            .let { list ->
                if (search.query.isBlank()) list
                else list.filter {
                    it.label.contains(search.query, ignoreCase = true) ||
                            it.packageName.contains(search.query, ignoreCase = true)
                }
            }
    }
    // Picked from a menu as every list's filter is, in the order the filters narrow the list
    val filterOptions = listOf(
        SortModeOption(AppFilter.All, stringResource(R.string.home_category_all_apps)),
        SortModeOption(AppFilter.UserOnly, stringResource(R.string.home_installed_app_picker_filter_user)),
        SortModeOption(AppFilter.SystemOnly, stringResource(R.string.home_installed_app_picker_filter_system)),
        SortModeOption(AppFilter.HasPatches, stringResource(R.string.installed_patch_filter_has_patches)),
        SortModeOption(AppFilter.VersionSupported, stringResource(R.string.installed_patch_filter_version_supported))
    )
    val filterLabel = filterOptions.first { it.value == appFilter }.title
    val filterMenuOpen = remember { mutableStateOf(false) }
    val accent = MaterialTheme.colorScheme.primary
    ListDialog(
        onDismissRequest = onDismiss,
        dismissOnClickOutside = true,
        hideFooterWhileTyping = true,
        header = {
            ListDialogHeader(
                decorativeIcon = true,
                icon = { modifier ->
                    ListDialogHeaderIcon(icon = MaterialSymbols.Rounded.Apps, color = accent, modifier = modifier)
                },
                title = stringResource(R.string.home_installed_app_picker_title),
                // The filter names itself here, so switching it says what the list now holds. A line
                // each, as the filter's name is a phrase that would otherwise break partway
                subtitle = listOf(
                    pluralStringResource(R.plurals.home_category_app_count, filtered.size, filtered.size.toString()),
                    filterLabel
                ).joinToString("\n"),
                subtitleLoading = isLoading,
                search = search,
                searchLabel = stringResource(R.string.home_search_apps),
                searchEnabled = !isLoading,
                accentColor = accent
            ) {
                // The menu hangs off the button, so it opens under the header's end
                Box {
                    TitleAction(
                        icon = MaterialSymbols.Rounded.Filter_list,
                        contentDescription = stringResource(R.string.filter),
                        onClick = { filterMenuOpen.value = true },
                        style = TitleActionStyle.Toggle,
                        // Engaged while its menu is open, and marked once the list is off the user
                        // apps it starts on
                        active = filterMenuOpen.value,
                        marked = appFilter != AppFilter.UserOnly,
                        modifier = Modifier.semantics { stateDescription = filterLabel }
                    )
                    SortModeMenu(
                        expanded = filterMenuOpen.value,
                        onDismissRequest = { filterMenuOpen.value = false },
                        current = appFilter,
                        options = filterOptions,
                        onSelect = { appFilter = it }
                    )
                }
            }
        },
        footer = {
            AppDialogOutlinedButton(
                text = stringResource(android.R.string.cancel),
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            )
        }
    ) {
        SearchFieldBackHandler(search)

        DialogLazyList(
            modifier = Modifier.fillMaxWidth(),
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
                        PatchStatusBadge(status = item.availability.status)
                    }
                }
            }
        }
    }
}

/** Chip showing whether an installed app has patches from the enabled sources. */
@Composable
private fun PatchStatusBadge(status: InstalledAppPatchStatus) {
    val (text, color) = when (status) {
        InstalledAppPatchStatus.SUPPORTED -> stringResource(R.string.installed_patch_status_supported) to MaterialTheme.colorScheme.primary
        InstalledAppPatchStatus.EXPERIMENTAL -> stringResource(R.string.installed_patch_status_experimental) to MaterialTheme.colorScheme.secondary
        InstalledAppPatchStatus.VERSION_MISMATCH -> stringResource(R.string.installed_patch_status_version_mismatch) to MaterialTheme.colorScheme.error
        InstalledAppPatchStatus.UNIVERSAL_ONLY -> stringResource(R.string.installed_patch_status_universal_only) to MaterialTheme.colorScheme.tertiary
        InstalledAppPatchStatus.NONE -> stringResource(R.string.installed_patch_status_none) to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier = Modifier
            .background(color.copy(alpha = 0.16f), RoundedCornerShape(20.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
    }
}
