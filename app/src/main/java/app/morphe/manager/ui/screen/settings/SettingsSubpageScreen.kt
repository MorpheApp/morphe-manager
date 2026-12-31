/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.ui.model.navigation.SettingsSubpage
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
import app.morphe.manager.ui.viewmodel.PatchOptionsViewModel
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import org.koin.androidx.compose.koinViewModel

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
    SubpageScaffold(title = stringResource(subpage.titleRes), onBack = onBack) {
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
        SettingsSubpage.PATCH_OPTIONS -> PatchOptionsSettings(homeViewModel)
        SettingsSubpage.APPEARANCE -> AppearanceSettings()
        SettingsSubpage.NOTIFICATIONS -> NotificationsSettings()
        SettingsSubpage.INSTALLER -> InstallerSettings()
        SettingsSubpage.PATCHER -> PatcherSettings()
        SettingsSubpage.STORAGE -> StorageSettings()
        SettingsSubpage.SETTINGS_BACKUP -> SettingsBackupSettings()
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
        SettingsSubpage.STORAGE -> MaterialSymbols.Rounded.Storage
        SettingsSubpage.SETTINGS_BACKUP -> MaterialSymbols.Rounded.Settings
        SettingsSubpage.APK_DOWNLOAD_HELPERS -> MaterialSymbols.Rounded.Download
        SettingsSubpage.ABOUT -> MaterialSymbols.Rounded.Help.autoMirrored
    }

/** The options simple mode patches apps with, which expert mode picks patch by patch instead. */
@Composable
private fun PatchOptionsSettings(
    homeViewModel: HomeViewModel,
    patchOptionsViewModel: PatchOptionsViewModel = koinViewModel(
        viewModelStoreOwner = LocalActivity.current as ComponentActivity
    )
) {
    PatchOptionsSection(
        patchOptionsPrefs = patchOptionsViewModel.patchOptionsPrefs,
        patchOptionsViewModel = patchOptionsViewModel,
        homeViewModel = homeViewModel
    )
}
