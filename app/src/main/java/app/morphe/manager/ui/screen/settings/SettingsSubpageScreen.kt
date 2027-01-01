/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.ui.model.navigation.SettingsSubpage
import app.morphe.manager.ui.screen.settings.advanced.AutoUpdatesSettings
import app.morphe.manager.ui.screen.settings.advanced.PatchOptionsSection
import app.morphe.manager.ui.screen.settings.advanced.PatcherSettings
import app.morphe.manager.ui.screen.settings.system.AboutSettings
import app.morphe.manager.ui.screen.settings.system.ApkDownloadHelpersSettings
import app.morphe.manager.ui.screen.settings.system.InstallerSettings
import app.morphe.manager.ui.screen.settings.system.NotificationsSettings
import app.morphe.manager.ui.screen.settings.system.SettingsBackupSettings
import app.morphe.manager.ui.screen.settings.system.StorageSettings
import app.morphe.manager.ui.screen.shared.SubpageScaffold
import app.morphe.manager.ui.screen.shared.autoMirrored
import app.morphe.manager.ui.viewmodel.HomeViewModel
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/**
 * One [subpage] of the settings, opened from its row on the settings page.
 *
 * @param onOpen Opens another screen from this one.
 * @param onStartTour Restarts the onboarding tour.
 */
@Composable
fun SettingsSubpageScreen(
    subpage: SettingsSubpage,
    homeViewModel: HomeViewModel,
    onOpen: (Screen) -> Unit,
    onStartTour: () -> Unit,
    onBack: () -> Unit
) {
    SubpageScaffold(
        title = stringResource(subpage.titleRes),
        onBack = onBack
    ) {
        SettingsSubpageContent(subpage, homeViewModel, onOpen, onStartTour)
    }
}

/** What [subpage] holds, on its own screen or among what a search of the settings page finds. */
@Composable
internal fun SettingsSubpageContent(
    subpage: SettingsSubpage,
    homeViewModel: HomeViewModel,
    onOpen: (Screen) -> Unit,
    onStartTour: () -> Unit
) {
    when (subpage) {
        SettingsSubpage.PATCH_OPTIONS -> PatchOptionsSection(homeViewModel, onOpen)
        SettingsSubpage.APPEARANCE -> AppearanceSettings(onOpen)
        SettingsSubpage.NOTIFICATIONS -> NotificationsSettings()
        SettingsSubpage.INSTALLER -> InstallerSettings(onOpen)
        SettingsSubpage.PATCHER -> PatcherSettings()
        SettingsSubpage.AUTO_UPDATES -> AutoUpdatesSettings()
        SettingsSubpage.STORAGE -> StorageSettings(onOpen)
        SettingsSubpage.SETTINGS_BACKUP -> SettingsBackupSettings(onOpen)
        SettingsSubpage.APK_DOWNLOAD_HELPERS -> ApkDownloadHelpersSettings()
        SettingsSubpage.ABOUT -> AboutSettings(onOpen = onOpen, onStartTour = onStartTour)
    }
}

/** Marks the row that opens it and what a search finds in it. */
internal val SettingsSubpage.icon: ImageVector
    get() = when (this) {
        SettingsSubpage.PATCH_OPTIONS -> MaterialSymbols.Rounded.Tune
        SettingsSubpage.APPEARANCE -> MaterialSymbols.Rounded.Palette
        SettingsSubpage.NOTIFICATIONS -> MaterialSymbols.Rounded.Notifications_active
        SettingsSubpage.INSTALLER -> MaterialSymbols.Rounded.Install_mobile
        SettingsSubpage.PATCHER -> MaterialSymbols.Rounded.Memory
        SettingsSubpage.AUTO_UPDATES -> MaterialSymbols.Rounded.Sync
        SettingsSubpage.STORAGE -> MaterialSymbols.Rounded.Storage
        SettingsSubpage.SETTINGS_BACKUP -> MaterialSymbols.Rounded.Settings
        SettingsSubpage.APK_DOWNLOAD_HELPERS -> MaterialSymbols.Rounded.Download
        SettingsSubpage.ABOUT -> MaterialSymbols.Rounded.Help.autoMirrored
    }
