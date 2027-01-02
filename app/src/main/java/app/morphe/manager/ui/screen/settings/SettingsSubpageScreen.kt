/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.ui.model.navigation.SettingsSubpage
import app.morphe.manager.ui.screen.settings.advanced.AutoUpdatesSettings
import app.morphe.manager.ui.screen.settings.advanced.PatchOptionsSection
import app.morphe.manager.ui.screen.settings.advanced.PatcherSettings
import app.morphe.manager.ui.screen.settings.appearance.EffectsPreview
import app.morphe.manager.ui.screen.settings.appearance.EffectsSettings
import app.morphe.manager.ui.screen.settings.appearance.ThemePreview
import app.morphe.manager.ui.screen.settings.appearance.ThemeSettings
import app.morphe.manager.ui.screen.settings.system.AboutSettings
import app.morphe.manager.ui.screen.settings.system.ApkDownloadHelpersSettings
import app.morphe.manager.ui.screen.settings.system.InstallerSettings
import app.morphe.manager.ui.screen.settings.system.NotificationsSettings
import app.morphe.manager.ui.screen.settings.system.SettingsBackupSettings
import app.morphe.manager.ui.screen.settings.system.StorageSettings
import app.morphe.manager.ui.screen.shared.PreviewScaffold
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
    val title = stringResource(subpage.titleRes)
    val content: @Composable ColumnScope.() -> Unit = {
        SettingsSubpageContent(subpage, homeViewModel, onOpen, onStartTour)
    }
    val preview = subpage.preview
    if (preview == null) {
        SubpageScaffold(title = title, onBack = onBack, content = content)
    } else {
        PreviewScaffold(title = title, onBack = onBack, preview = preview, options = content)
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
        SettingsSubpage.THEME -> ThemeSettings()
        SettingsSubpage.EFFECTS -> EffectsSettings()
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

/** What the settings of a subpage do to the app, kept in sight over them where they pick its look. */
private val SettingsSubpage.preview: (@Composable () -> Unit)?
    get() = when (this) {
        SettingsSubpage.THEME -> { { ThemePreview() } }
        SettingsSubpage.EFFECTS -> { { EffectsPreview() } }
        else -> null
    }

/** Marks the row that opens it and what a search finds in it. */
internal val SettingsSubpage.icon: ImageVector
    get() = when (this) {
        SettingsSubpage.PATCH_OPTIONS -> MaterialSymbols.Rounded.Tune
        SettingsSubpage.APPEARANCE, SettingsSubpage.THEME -> MaterialSymbols.Rounded.Palette
        SettingsSubpage.EFFECTS -> MaterialSymbols.Rounded.Auto_awesome
        SettingsSubpage.NOTIFICATIONS -> MaterialSymbols.Rounded.Notifications_active
        SettingsSubpage.INSTALLER -> MaterialSymbols.Rounded.Install_mobile
        SettingsSubpage.PATCHER -> MaterialSymbols.Rounded.Memory
        SettingsSubpage.AUTO_UPDATES -> MaterialSymbols.Rounded.Sync
        SettingsSubpage.STORAGE -> MaterialSymbols.Rounded.Storage
        SettingsSubpage.SETTINGS_BACKUP -> MaterialSymbols.Rounded.Settings
        SettingsSubpage.APK_DOWNLOAD_HELPERS -> MaterialSymbols.Rounded.Download
        SettingsSubpage.ABOUT -> MaterialSymbols.Rounded.Help.autoMirrored
    }
