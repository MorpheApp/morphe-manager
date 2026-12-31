/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.system

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import app.morphe.manager.domain.manager.SigningKeyInfo
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.ui.model.navigation.SettingsSubpage
import app.morphe.manager.ui.screen.home.OnboardingState
import app.morphe.manager.ui.screen.home.TourTarget
import app.morphe.manager.ui.screen.home.tourTarget
import app.morphe.manager.ui.screen.settings.SubpageItem
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.theme.ThemeTraitsDefaults
import app.morphe.manager.ui.viewmodel.ImportExportViewModel
import app.morphe.manager.ui.viewmodel.SettingsViewModel
import app.morphe.manager.util.KEYSTORE_MIMETYPE
import app.morphe.manager.util.KEYSTORE_MIME_TYPES
import app.morphe.manager.util.WILDCARD_MIMETYPE
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

/** Bytes per line of the full fingerprint, which keeps it to four even lines of an SHA-256. */
private const val FINGERPRINT_BYTES_PER_LINE = 8

/** How the day the key was made is written, always with its year. */
private const val CREATED_DATE_FORMAT = DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or
        DateUtils.FORMAT_ABBREV_MONTH

/**
 * The files the manager works with: where the APKs it patches come from and what it keeps on the
 * device, then the backups of it: the signing key, which a lost install cannot recreate, and the
 * page backing up the manager's settings.
 */
@Composable
fun FilesSection(
    settingsViewModel: SettingsViewModel,
    tour: OnboardingState?,
    onOpen: (Screen) -> Unit,
    importExportViewModel: ImportExportViewModel = koinViewModel()
) {
    val messages = koinInject<UserMessages>()
    val scope = rememberCoroutineScope()
    val wrongCredentialsText = stringResource(R.string.settings_system_import_keystore_wrong_credentials)

    val importKeystoreLauncher = rememberAdaptiveFilePicker(
        mimeTypes = arrayOf(WILDCARD_MIMETYPE),
        customPickerMimeTypes = KEYSTORE_MIME_TYPES,
        onResult = { uri -> uri?.let { importExportViewModel.startKeystoreImport(it) } }
    )

    val exportKeystore = rememberDocumentSaver(KEYSTORE_MIMETYPE, importExportViewModel::exportKeystore)

    DialogHost(visible = importExportViewModel.showCredentialsDialog) {
        KeystoreCredentialsDialog(
            onDismiss = importExportViewModel::cancelKeystoreImport,
            onSubmit = { alias, pass ->
                scope.launch {
                    if (!importExportViewModel.tryKeystoreImport(alias, pass)) {
                        messages.show(wrongCredentialsText)
                    }
                }
            }
        )
    }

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
            SigningKeyItem(
                importExportViewModel = importExportViewModel,
                tour = tour,
                onImport = { importKeystoreLauncher() },
                onExport = { exportKeystore("Morphe.p12") }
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
 * The signing key as a row of a settings group, behind a dialog that shows which key it is before
 * moving it.
 */
@Composable
private fun SigningKeyItem(
    importExportViewModel: ImportExportViewModel,
    tour: OnboardingState?,
    onImport: () -> Unit,
    onExport: () -> Unit
) {
    // Saved, as Morphe's own picker is a screen that takes the place of this one
    var showSigningKeyDialog by rememberSaveable { mutableStateOf(false) }
    val signingKey = importExportViewModel.signingKey

    // Patching creates the key and an import replaces it, both away from this screen
    LaunchedEffect(Unit) { importExportViewModel.refreshSigningKey() }

    DialogHost(visible = showSigningKeyDialog) {
        ImportExportDialog(
            title = stringResource(R.string.settings_system_signing_key),
            description = stringResource(R.string.settings_system_signing_key_dialog_description),
            onImport = onImport,
            onExport = onExport.takeIf { signingKey != null },
            onDismiss = { showSigningKeyDialog = false }
        ) {
            if (signingKey != null) {
                SigningKeyPreview(signingKey)
            } else {
                Text(
                    text = stringResource(R.string.settings_system_signing_key_missing),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    SettingsItem(
        onClick = { showSigningKeyDialog = true },
        leadingContent = { ThemedIcon(icon = MaterialSymbols.Rounded.Key) },
        title = stringResource(R.string.settings_system_signing_key),
        subtitle = stringResource(R.string.settings_system_signing_key_description),
        modifier = Modifier.tourTarget(TourTarget.SIGNING_KEY, tour)
    )
}

/**
 * What an import or export moves, with its actions in the footer. Export leads, since a backup is
 * what the user is here for far more often than a restore.
 * Left open while a picker runs, so a key that was just imported shows up in place of the old one.
 *
 * @param onImport Null where the dialog only exports.
 * @param onExport Null while there is nothing to export yet, or where the dialog only imports.
 * @param enabled False while nothing is picked to move either way.
 */
@Composable
internal fun DialogHostScope.ImportExportDialog(
    title: String,
    description: String?,
    onImport: (() -> Unit)?,
    onExport: (() -> Unit)?,
    onDismiss: () -> Unit,
    enabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit = {}
) {
    AppDialog(
        onDismissRequest = onDismiss,
        title = title,
        description = description,
        footer = {
            ImportExportFooter(
                onImport = onImport,
                onExport = onExport,
                onClose = onDismiss,
                exportLeads = true,
                enabled = enabled
            )
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Defaults.SpaceLarge)) {
            content()
        }
    }
}

/**
 * Card identifying the signing key: its alias and creation date beside a badge tinted from the
 * fingerprint, so two different keys look different before a single hex digit is read.
 */
@Composable
private fun SigningKeyPreview(key: SigningKeyInfo) {
    val context = LocalContext.current
    val createdAt = remember(context, key.createdAt) {
        key.createdAt?.let { DateUtils.formatDateTime(context, it, CREATED_DATE_FORMAT) }
    }
    // Colon-separated uppercase bytes, the form other tools print a certificate fingerprint in
    val fingerprintBytes = remember(key.sha256) { key.sha256.uppercase().chunked(2) }
    val copyToClipboard = rememberCopyToClipboard()

    SettingsItemCard(onClick = null, showBorder = true) {
        Column(
            modifier = Modifier.padding(Defaults.SpaceLarge),
            verticalArrangement = Arrangement.spacedBy(Defaults.SpaceLarge)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceMedium),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FingerprintBadge(key.sha256)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = key.alias,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    createdAt?.let {
                        Text(
                            text = stringResource(R.string.settings_system_signing_key_created, it),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                TitleAction(
                    icon = MaterialSymbols.Rounded.Content_copy,
                    contentDescription = stringResource(R.string.copy),
                    // Copied on one line, as other tools expect to be handed a fingerprint
                    onClick = { copyToClipboard(fingerprintBytes.joinToString(":")) },
                    style = TitleActionStyle.Neutral
                )
            }

            FingerprintPanel(fingerprintBytes)
        }
    }
}

/** The full fingerprint in even lines, monospace so that it can be compared character by character. */
@Composable
private fun FingerprintPanel(bytes: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)) {
        Text(
            text = stringResource(R.string.settings_system_signing_key_fingerprint),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        InfoPanel {
            Text(
                text = bytes.chunked(FINGERPRINT_BYTES_PER_LINE).joinToString("\n") { it.joinToString(":") },
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(Defaults.SpaceLarge)
            )
        }
    }
}

/** Key icon on a gradient of two hues read off [sha256], see [fingerprintColors]. */
@Composable
private fun FingerprintBadge(sha256: String) {
    val colors = remember(sha256) { fingerprintColors(sha256) }
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(brush = ThemeTraitsDefaults.iconBackground(colors)),
        contentAlignment = Alignment.Center
    ) {
        ThemedIcon(
            icon = MaterialSymbols.Rounded.Key,
            tint = ThemeTraitsDefaults.iconTint(Color.White)
        )
    }
}

/** Two hues read off the fingerprint: always the same for one key, and rarely alike for two. */
private fun fingerprintColors(sha256: String): List<Color> {
    val first = sha256.take(4).toInt(16) / 65535f * 360f
    val second = sha256.substring(4, 8).toInt(16) / 65535f * 360f
    return listOf(
        Color.hsv(first, 0.65f, 0.75f),
        Color.hsv(second, 0.65f, 0.75f)
    )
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
