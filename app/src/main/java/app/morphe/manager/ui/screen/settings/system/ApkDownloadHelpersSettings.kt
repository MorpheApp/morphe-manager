/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.system

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.R
import app.morphe.manager.ui.model.navigation.SettingsSubpage
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.ApkDownloadHelperApp
import app.morphe.manager.ui.viewmodel.SettingsViewModel
import app.morphe.manager.util.breakable
import app.morphe.manager.util.withVersionPrefix
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import org.koin.androidx.compose.koinViewModel

/**
 * The APK download helpers installed on the device, as [SettingsViewModel] last found them, looked
 * up again each time the caller comes into composition.
 */
@Composable
fun rememberApkDownloadHelpers(settingsViewModel: SettingsViewModel): List<ApkDownloadHelperApp> {
    val helpers by settingsViewModel.apkDownloadHelpers.collectAsStateWithLifecycle()
    LaunchedEffect(settingsViewModel) { settingsViewModel.refreshApkDownloadHelpers() }
    return helpers
}

/**
 * The installed APK download helpers with where they came from, letting the user decide which of
 * them may be offered when an original APK is needed, on a page of their own, see
 * [SettingsSubpage.APK_DOWNLOAD_HELPERS]. A choice made here is saved at once.
 */
@Composable
fun ApkDownloadHelpersSettings(
    settingsViewModel: SettingsViewModel = koinViewModel()
) {
    val helpers = rememberApkDownloadHelpers(settingsViewModel)
    var pendingTrust by remember { mutableStateOf<ApkDownloadHelperApp?>(null) }
    val trustedPackages by settingsViewModel.prefs.trustedApkDownloadHelpers.getAsState()
    val openDirectly by settingsViewModel.prefs.openApkDownloadHelperDirectly.getAsState()
    val autoInBatch by settingsViewModel.prefs.autoDownloadApkHelpersInBatch.getAsState()
    val autoUnverifiable by settingsViewModel.prefs.autoDownloadUnverifiableApkHelpers.getAsState()
    val unknownInstaller = stringResource(R.string.settings_system_apk_download_helper_installed_by_unknown)

    pendingTrust?.let { helper ->
        ConfirmDialog(
            title = stringResource(R.string.settings_system_apk_download_helper_trust_title),
            message = stringResource(R.string.settings_system_apk_download_helper_warning),
            primaryText = stringResource(R.string.trust),
            isPrimaryDestructive = false,
            subject = {
                ConfirmSubject(name = helper.label) { modifier ->
                    AppIcon(packageName = helper.packageName, contentDescription = null, modifier = modifier)
                }
            },
            onConfirm = {
                settingsViewModel.setApkDownloadHelperTrusted(helper.packageName, true)
                pendingTrust = null
            },
            onDismiss = { pendingTrust = null }
        )
    }

    SettingsColumn {
        SettingsGroup {
            helpers.forEach { helper ->
                val trusted = helper.packageName in trustedPackages
                val installedBy = helper.installerLabel?.let {
                    stringResource(R.string.settings_system_apk_download_helper_installed_by, it)
                } ?: unknownInstaller

                SettingsSwitchItem(
                    checked = trusted,
                    // Trusting one is what lets its APKs in, so that waits on a confirmation
                    onToggle = {
                        if (trusted) settingsViewModel.setApkDownloadHelperTrusted(helper.packageName, false)
                        else pendingTrust = helper
                    },
                    leadingContent = {
                        AppIcon(
                            packageName = helper.packageName,
                            contentDescription = null,
                            modifier = Modifier.size(40.dp)
                        )
                    },
                    title = helper.label,
                    // One fact per line, so a long package name never drags the version into a wrap
                    subtitle = listOfNotNull(
                        helper.versionName?.withVersionPrefix(),
                        helper.packageName.breakable(),
                        installedBy
                    ).joinToString("\n")
                )
            }
        }

        // Only means something once there is a trusted helper to open
        if (helpers.any { it.packageName in trustedPackages }) {
            SettingsGroup {
                SettingsSwitchItem(
                    checked = openDirectly,
                    onToggle = { settingsViewModel.setOpenApkDownloadHelperDirectly(!openDirectly) },
                    icon = MaterialSymbols.Rounded.Download,
                    title = stringResource(R.string.settings_system_apk_download_helper_open_directly),
                    subtitle = stringResource(R.string.settings_system_apk_download_helper_open_directly_description)
                )

                SettingsSwitchItem(
                    checked = autoInBatch,
                    onToggle = { settingsViewModel.setAutoDownloadApkHelpersInBatch(!autoInBatch) },
                    icon = MaterialSymbols.Rounded.Bolt,
                    title = stringResource(R.string.settings_system_apk_download_helper_auto_batch),
                    subtitle = stringResource(R.string.settings_system_apk_download_helper_auto_batch_description)
                )

                FoldingVisibility(visible = autoInBatch) {
                    SettingsSwitchItem(
                        checked = autoUnverifiable,
                        onToggle = { settingsViewModel.setAutoDownloadUnverifiableApkHelpers(!autoUnverifiable) },
                        icon = MaterialSymbols.Rounded.Warning,
                        title = stringResource(R.string.settings_system_apk_download_helper_auto_unverifiable),
                        subtitle = stringResource(R.string.settings_system_apk_download_helper_auto_unverifiable_description)
                    )
                }
            }
        }

        SettingsFooter(text = stringResource(R.string.settings_system_apk_download_helper_dialog_description))
    }
}
