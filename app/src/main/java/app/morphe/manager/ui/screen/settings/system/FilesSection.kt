/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.system

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.ui.model.navigation.SettingsSubpage
import app.morphe.manager.ui.screen.home.OnboardingState
import app.morphe.manager.ui.screen.home.TourTarget
import app.morphe.manager.ui.screen.home.tourTarget
import app.morphe.manager.ui.screen.settings.SubpageItem
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.SettingsViewModel
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/**
 * The files the manager works with: where the APKs it patches come from and what it keeps on the
 * device, then the backups of it: the signing key, which a lost install cannot recreate, and the
 * manager's settings.
 */
@Composable
fun FilesSection(
    settingsViewModel: SettingsViewModel,
    tour: OnboardingState?,
    onOpen: (Screen) -> Unit
) {
    SettingsSection(
        title = stringResource(R.string.settings_section_local_files),
        icon = MaterialSymbols.Rounded.Folder
    ) {
        SettingsGroup {
            OriginalApkItems(settingsViewModel, tour, onOpen)
            SubpageItem(SettingsSubpage.STORAGE, onOpen)
        }
    }

    SettingsSection(
        title = stringResource(R.string.settings_section_backup),
        icon = MaterialSymbols.Rounded.Backup
    ) {
        SettingsGroup {
            SettingsItem(
                onClick = { onOpen(Screen.AppSigningKey) },
                leadingContent = { ThemedIcon(icon = MaterialSymbols.Rounded.Key) },
                title = stringResource(R.string.settings_system_signing_key),
                subtitle = stringResource(R.string.settings_system_signing_key_description),
                modifier = Modifier.tourTarget(TourTarget.SIGNING_KEY, tour)
            )
            SubpageItem(
                subpage = SettingsSubpage.SETTINGS_BACKUP,
                onOpen = onOpen,
                subtitle = settingsBackupSummary(settingsViewModel.prefs)
            )
        }
    }
}

/**
 * The ways of getting hold of the APK an app is patched from, as rows of a settings group: the
 * file picker and the download helpers installed on the device, each only where it is offered.
 */
@Composable
private fun OriginalApkItems(
    settingsViewModel: SettingsViewModel,
    tour: OnboardingState?,
    onOpen: (Screen) -> Unit
) {
    val isTV = rememberIsAndroidTv()
    val useCustomFilePicker by settingsViewModel.prefs.useCustomFilePicker.getAsState()
    val trustedApkDownloadHelpers by settingsViewModel.prefs.trustedApkDownloadHelpers.getAsState()
    // Keeps the entry hidden until a helper is installed, so it never advertises a third-party app
    val apkDownloadHelpers = rememberApkDownloadHelpers(settingsViewModel)

    // TV always uses the custom picker regardless of this toggle, so hide it to avoid confusion
    if (!isTV) {
        SettingsSwitchItem(
            checked = useCustomFilePicker,
            onToggle = { settingsViewModel.setUseCustomFilePicker(!useCustomFilePicker) },
            icon = MaterialSymbols.Rounded.Folder_open,
            title = stringResource(R.string.settings_system_custom_file_picker),
            subtitle = stringResource(R.string.settings_system_custom_file_picker_description),
            modifier = Modifier.tourTarget(TourTarget.FILE_PICKER, tour)
        )
    }

    if (apkDownloadHelpers.isNotEmpty()) {
        SettingsItem(
            onClick = { onOpen(Screen.Settings(SettingsSubpage.APK_DOWNLOAD_HELPERS)) },
            title = stringResource(R.string.settings_system_apk_download_helper),
            subtitle = stringResource(
                R.string.settings_system_apk_download_helper_trusted_count,
                apkDownloadHelpers.count { it.packageName in trustedApkDownloadHelpers },
                apkDownloadHelpers.size
            ),
            leadingContent = { ThemedIcon(icon = MaterialSymbols.Rounded.Download) }
        )
    }
}
