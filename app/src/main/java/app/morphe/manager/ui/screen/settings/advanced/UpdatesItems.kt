/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.advanced

import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.domain.manager.AutoUpdates
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.ui.model.navigation.SettingsSubpage
import app.morphe.manager.ui.screen.settings.SubpageItem
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.SettingsViewModel
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import org.koin.androidx.compose.koinViewModel

/**
 * Rows of a settings group for updates of the manager and its sources: pre-releases, how far
 * they update on their own and, in expert mode, the GitHub token the update checks are made with.
 */
@Composable
fun UpdatesItems(
    settingsViewModel: SettingsViewModel,
    onManagerPrereleasesToggle: () -> Unit,
    onOpen: (Screen) -> Unit
) {
    val prefs = settingsViewModel.prefs
    val useManagerPrereleases by prefs.useManagerPrereleases.getAsState()
    val autoUpdates by prefs.autoUpdates.getAsState()
    val useExpertMode by prefs.useExpertMode.getAsState()
    val showPrereleaseWarning = remember { mutableStateOf(false) }

    fun applyManagerPrereleases() {
        settingsViewModel.toggleManagerPrereleases(onCheckUpdate = onManagerPrereleasesToggle)
    }

    if (showPrereleaseWarning.value) {
        ConfirmDialog(
            title = stringResource(R.string.settings_advanced_updates_prerelease_warning_title),
            message = stringResource(R.string.settings_advanced_updates_prerelease_warning_message),
            primaryText = stringResource(R.string.enable),
            isPrimaryDestructive = false,
            onDismiss = { showPrereleaseWarning.value = false },
            onConfirm = {
                showPrereleaseWarning.value = false
                applyManagerPrereleases()
            }
        )
    }

    // Use manager prereleases toggle
    SettingsSwitchItem(
        checked = useManagerPrereleases,
        onToggle = {
            if (useManagerPrereleases) {
                applyManagerPrereleases()
            } else {
                // Explain what pre-release means, and that patches are separate, before flipping it on
                showPrereleaseWarning.value = true
            }
        },
        icon = MaterialSymbols.Rounded.Science,
        title = stringResource(R.string.settings_advanced_updates_manager_prereleases),
        subtitle = stringResource(R.string.settings_advanced_updates_manager_prereleases_description)
    )

    SubpageItem(
        subpage = SettingsSubpage.AUTO_UPDATES,
        onOpen = onOpen,
        subtitle = stringResource(autoUpdates.titleRes)
    )

    if (useExpertMode) {
        AccessTokensSettingsItem(settingsViewModel, onClick = { onOpen(Screen.AccessTokens) })
    }
}

/**
 * How far the manager and its sources update on their own, on a page of its own, see
 * [SettingsSubpage.AUTO_UPDATES].
 */
@Composable
fun AutoUpdatesSettings(settingsViewModel: SettingsViewModel = koinViewModel()) {
    val autoUpdates by settingsViewModel.prefs.autoUpdates.getAsState()

    SettingsColumn {
        PageDescription(stringResource(R.string.settings_auto_updates_description))
        ModeChoice(
            modes = AutoUpdates.entries,
            selected = autoUpdates,
            onSelect = settingsViewModel::setAutoUpdates,
            titleRes = AutoUpdates::titleRes,
            descriptionRes = AutoUpdates::descriptionRes
        )
    }
}
