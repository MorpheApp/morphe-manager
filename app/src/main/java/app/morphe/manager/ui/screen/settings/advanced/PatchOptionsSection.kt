/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.advanced

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.R
import app.morphe.manager.domain.manager.PatchOptionKeys
import app.morphe.manager.domain.manager.PatchOptionsPreferencesManager.Companion.HIDE_SHORTS_APP_SHORTCUT_DESC
import app.morphe.manager.domain.manager.PatchOptionsPreferencesManager.Companion.HIDE_SHORTS_APP_SHORTCUT_TITLE
import app.morphe.manager.domain.manager.PatchOptionsPreferencesManager.Companion.HIDE_SHORTS_WIDGET_DESC
import app.morphe.manager.domain.manager.PatchOptionsPreferencesManager.Companion.HIDE_SHORTS_WIDGET_TITLE
import app.morphe.manager.domain.manager.getLocalizedOrCustomText
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.AppPatchOptions
import app.morphe.manager.ui.viewmodel.HomeViewModel
import app.morphe.manager.ui.viewmodel.OptionInfo
import app.morphe.manager.ui.viewmodel.PatchOptionsViewModel
import app.morphe.manager.ui.viewmodel.option
import app.morphe.manager.util.KnownApps
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/**
 * The options simple mode patches apps with, which expert mode picks patch by patch instead. They
 * come from the default source, so there are none until it is loaded.
 *
 * @param onOpen Opens the options of one app that take more than a switch.
 */
@Composable
fun PatchOptionsSection(
    homeViewModel: HomeViewModel,
    onOpen: (Screen) -> Unit,
    viewModel: PatchOptionsViewModel = sharedViewModel()
) {
    val options by viewModel.options.collectAsStateWithLifecycle()
    val isUpdating by homeViewModel.patchBundleRepository.isUpdatingBundles.collectAsStateWithLifecycle()
    // Only the options themselves are what a search of the settings finds here
    val searching = LocalSettingsSearch.current?.isActive == true

    SettingsColumn {
        val loaded = options
        when {
            searching -> loaded?.forEach { [packageName, appOptions] ->
                AppPatchOptionsSection(packageName, appOptions, viewModel, onOpen)
            }

            loaded == null || isUpdating -> PulsingLogoWithCaption(
                caption = stringResource(R.string.settings_advanced_patch_options_loading),
                modifier = Modifier.padding(vertical = Defaults.SpaceLarge),
                size = CompactLogoSize,
                spacing = Defaults.SpaceSmall
            )

            loaded.isEmpty() -> EmptyState(
                message = stringResource(R.string.settings_advanced_patch_options_waiting_for_source),
                icon = MaterialSymbols.Rounded.Hourglass_empty,
                action = CardAction(
                    icon = MaterialSymbols.Rounded.Refresh,
                    label = stringResource(R.string.retry),
                    onClick = homeViewModel::refresh
                )
            )

            else -> {
                loaded.forEach { [packageName, appOptions] ->
                    AppPatchOptionsSection(packageName, appOptions, viewModel, onOpen)
                }
                SettingsFooter(text = stringResource(R.string.settings_advanced_patch_options_restart_message))
            }
        }
    }
}

/** The patch options one app offers, as a section headed by the app: its branding and header, then its Shorts. */
@Composable
private fun AppPatchOptionsSection(
    packageName: String,
    options: AppPatchOptions,
    viewModel: PatchOptionsViewModel,
    onOpen: (Screen) -> Unit
) {
    SettingsSection(
        title = KnownApps.getAppName(packageName),
        icon = when (packageName) {
            KnownApps.YOUTUBE_MUSIC -> MaterialSymbols.Rounded.Library_music
            else -> MaterialSymbols.Rounded.Video_library
        }
    ) {
        SettingsGroup {
            // Custom Branding
            if (options.branding != null) {
                SettingsItem(
                    icon = MaterialSymbols.Rounded.Style,
                    title = stringResource(R.string.settings_advanced_patch_options_custom_branding),
                    subtitle = stringResource(R.string.settings_advanced_patch_options_custom_branding_description),
                    onClick = { onOpen(Screen.CustomBranding(packageName)) }
                )
            }

            // Custom Header
            if (options.header != null) {
                SettingsItem(
                    icon = MaterialSymbols.Rounded.Image,
                    title = stringResource(R.string.settings_advanced_patch_options_custom_header),
                    subtitle = stringResource(R.string.settings_advanced_patch_options_custom_header_description),
                    onClick = { onOpen(Screen.CustomHeader(packageName)) }
                )
            }

            // Show message if no options available for this app
            if (options.branding == null && options.header == null) {
                SettingsItemCard(onClick = null) {
                    Text(
                        text = stringResource(R.string.settings_advanced_patch_options_no_available),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(Defaults.SpaceLarge)
                    )
                }
            }
        }
        options.hideShorts?.let { HideShortsGroup(options = it, viewModel = viewModel) }
    }
}

/** The Shorts entry points YouTube's patches can hide, a group of their own under its options. */
@Composable
private fun HideShortsGroup(options: List<OptionInfo>, viewModel: PatchOptionsViewModel) {
    val context = LocalContext.current
    val prefs = viewModel.patchOptionsPrefs
    val appShortcutOption = options.option(PatchOptionKeys.HIDE_SHORTS_APP_SHORTCUT)
    val widgetOption = options.option(PatchOptionKeys.HIDE_SHORTS_WIDGET)

    if (appShortcutOption == null && widgetOption == null) return

    SettingsGroup {
        // Hide App Shortcut
        if (appShortcutOption != null) {
            val hideShortsAppShortcut by prefs.hideShortsAppShortcut.getAsState()
            val title = getLocalizedOrCustomText(
                context,
                appShortcutOption.title,
                HIDE_SHORTS_APP_SHORTCUT_TITLE,
                R.string.settings_advanced_patch_options_hide_shorts_app_shortcut
            )
            val description = getLocalizedOrCustomText(
                context,
                appShortcutOption.description,
                HIDE_SHORTS_APP_SHORTCUT_DESC,
                R.string.settings_advanced_patch_options_hide_shorts_app_shortcut_description
            )

            SettingsSwitchItem(
                checked = hideShortsAppShortcut,
                onToggle = { viewModel.toggleHideShortsAppShortcut(hideShortsAppShortcut) },
                icon = MaterialSymbols.Rounded.App_shortcut,
                title = title,
                subtitle = description
            )
        }

        // Hide Widget
        if (widgetOption != null) {
            val hideShortsWidget by prefs.hideShortsWidget.getAsState()
            val title = getLocalizedOrCustomText(
                context,
                widgetOption.title,
                HIDE_SHORTS_WIDGET_TITLE,
                R.string.settings_advanced_patch_options_hide_shorts_widget
            )
            val description = getLocalizedOrCustomText(
                context,
                widgetOption.description,
                HIDE_SHORTS_WIDGET_DESC,
                R.string.settings_advanced_patch_options_hide_shorts_widget_description
            )

            SettingsSwitchItem(
                checked = hideShortsWidget,
                onToggle = { viewModel.toggleHideShortsWidget(hideShortsWidget) },
                icon = MaterialSymbols.Rounded.Widgets,
                title = title,
                subtitle = description
            )
        }
    }
}
