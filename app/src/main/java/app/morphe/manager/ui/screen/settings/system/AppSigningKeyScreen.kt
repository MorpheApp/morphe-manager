/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.system

import android.text.format.DateUtils
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.R
import app.morphe.manager.domain.apk.SignedInstall
import app.morphe.manager.domain.manager.SigningKeyInfo
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.AppSigningKeyViewModel
import app.morphe.manager.util.KEYSTORE_MIMETYPE
import app.morphe.manager.util.KEYSTORE_MIME_TYPES
import app.morphe.manager.util.WILDCARD_MIMETYPE
import app.morphe.manager.util.breakable
import app.morphe.manager.util.openAppDetailsSettings
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import org.koin.androidx.compose.koinViewModel

/** Bytes per line of the full fingerprint, which keeps it to four even lines of an SHA-256. */
private const val FINGERPRINT_BYTES_PER_LINE = 8

/** How the days of the key are written, always with their year. */
private const val KEY_DATE_FORMAT = DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or
        DateUtils.FORMAT_ABBREV_MONTH

/**
 * The key patched apps are signed with, shown for what it is before it is moved, over the apps it
 * can and cannot update. It stays open after an import, so the key that came in shows up in place of
 * the old one and tells which apps it fits.
 *
 * @param onOpenApp Opens the page of an app by its package name.
 */
@Composable
fun AppSigningKeyScreen(
    onOpenApp: (String) -> Unit,
    onBack: () -> Unit,
    viewModel: AppSigningKeyViewModel = koinViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val key = state?.key
    val apps = state?.apps.orEmpty()
    val otherApps = state?.otherApps.orEmpty()
    val import = rememberAdaptiveFilePicker(
        mimeTypes = arrayOf(WILDCARD_MIMETYPE),
        customPickerMimeTypes = KEYSTORE_MIME_TYPES,
        onResult = { uri -> uri?.let(viewModel::import) }
    )
    val export = rememberDocumentSaver(KEYSTORE_MIMETYPE, viewModel::export)

    SubpageScaffold(
        title = stringResource(R.string.settings_system_signing_key),
        onBack = onBack,
        // Without a key there is nothing to go through, only that the first patch brings one
        contentAlignment = if (key == null && otherApps.isEmpty()) Alignment.CenterVertically else Alignment.Top,
        loading = state == null,
        footer = state?.let {
            {
                ImportExportFooter(
                    onImport = import,
                    onExport = { export("Morphe.p12") }.takeIf { key != null },
                    exportLeads = true
                )
            }
        }
    ) {
        PageDescription(stringResource(R.string.settings_system_signing_key_dialog_description))
        if (key != null) {
            SigningKeyFacts(key)
            FoldingCrossfade(value = key) { CopyFooter(it.copiedAt) }
        } else {
            Notice(
                text = stringResource(R.string.settings_system_signing_key_missing),
                icon = MaterialSymbols.Rounded.Key
            )
        }

        if (apps.isNotEmpty()) {
            SettingsSection(
                title = stringResource(R.string.settings_system_signing_key_apps),
                icon = MaterialSymbols.Rounded.Key
            ) {
                SignedApps(apps, onOpenApp)
            }
        }

        if (otherApps.isNotEmpty()) {
            SettingsSection(
                title = stringResource(R.string.settings_system_signing_key_other_apps),
                icon = MaterialSymbols.Rounded.Key_off
            ) {
                SignedApps(otherApps, onOpenApp)
                SettingsFooter(
                    text = stringResource(R.string.settings_system_signing_key_other_apps_hint),
                    tone = SemanticTone.Warning
                )
            }
        }
    }

    if (viewModel.needsCredentials) {
        KeystoreCredentialsDialog(
            refused = viewModel.refusedCredentials,
            onDismiss = viewModel::cancelImport,
            onSubmit = viewModel::importWith
        )
    }

    if (viewModel.needsConsent) {
        ConfirmDialog(
            title = stringResource(R.string.settings_system_signing_key_replace_title),
            message = stringResource(R.string.settings_system_signing_key_replace_message),
            dismissOnTapBeside = false,
            primaryText = stringResource(R.string.settings_system_signing_key_replace),
            onConfirm = viewModel::replaceKey,
            onDismiss = viewModel::cancelImport
        )
    }
}

/** What tells the key from another: what it is called, its age and the fingerprint other tools show. */
@Composable
private fun SigningKeyFacts(key: SigningKeyInfo) {
    // Colon-separated uppercase bytes, the form other tools print a certificate fingerprint in
    val fingerprintBytes = remember(key.sha256) { key.sha256.uppercase().chunked(2) }
    val copyToClipboard = rememberCopyToClipboard()

    SettingsGroup {
        SettingsItemCard(onClick = null) {
            IconTextRow(
                modifier = Modifier.padding(Defaults.SpaceLarge),
                leadingContent = { ThemedIcon(icon = MaterialSymbols.Rounded.Key) },
                title = key.alias,
                description = key.createdAt?.let {
                    stringResource(R.string.settings_system_signing_key_created, keyDate(it))
                }
            )
        }
        // Copied on one line, as other tools expect to be handed a fingerprint
        SettingsItemCard(onClick = { copyToClipboard(fingerprintBytes.joinToString(":")) }) {
            IconTextRow(
                modifier = Modifier.padding(Defaults.SpaceLarge),
                leadingContent = { ThemedIcon(icon = MaterialSymbols.Rounded.Fingerprint) },
                title = stringResource(R.string.settings_system_signing_key_fingerprint),
                description = remember(fingerprintBytes) { fingerprintLines(fingerprintBytes) },
                // Monospace, so two of them can be compared byte by byte
                descriptionStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                trailingContent = {
                    ThemedIcon(
                        icon = MaterialSymbols.Rounded.Content_copy,
                        contentDescription = stringResource(R.string.copy)
                    )
                }
            )
        }
    }
}

/** The [bytes] in even lines, which a font too large for them breaks in halves. */
private fun fingerprintLines(bytes: List<String>): String =
    bytes.chunked(FINGERPRINT_BYTES_PER_LINE).joinToString("\n") { line ->
        line.chunked(FINGERPRINT_BYTES_PER_LINE / 2).joinToString(":\u200B") { it.joinToString(":") }
    }

/** Whether a file holds a copy of the key, the only way to bring it back once Morphe loses its own. */
@Composable
private fun CopyFooter(copiedAt: Long?) {
    if (copiedAt != null) {
        SettingsFooter(
            text = stringResource(R.string.settings_system_signing_key_copied, keyDate(copiedAt)),
            tone = SemanticTone.Success,
            icon = MaterialSymbols.Rounded.Check_circle
        )
    } else {
        SettingsFooter(
            text = stringResource(R.string.settings_system_signing_key_not_copied),
            tone = SemanticTone.Warning
        )
    }
}

@Composable
private fun keyDate(time: Long): String {
    val context = LocalContext.current
    return remember(context, time) { DateUtils.formatDateTime(context, time, KEY_DATE_FORMAT) }
}

/** Patched apps, each leading to its page, or to the system's where Morphe has no record of it. */
@Composable
private fun SignedApps(apps: List<SignedInstall>, onOpenApp: (String) -> Unit) {
    val context = LocalContext.current
    SettingsGroup {
        apps.forEach { app ->
            SettingsItem(
                onClick = {
                    if (app.isTracked) onOpenApp(app.packageName) else context.openAppDetailsSettings(app.packageName)
                },
                leadingContent = {
                    AppIcon(
                        packageName = app.packageName,
                        contentDescription = null,
                        modifier = Modifier.size(40.dp)
                    )
                },
                title = app.name,
                subtitle = app.packageName.breakable(),
                trailingContent = {
                    if (app.isTracked) ForwardChevronIcon()
                    // Leaves for the system settings rather than going on within the manager
                    else ThemedIcon(icon = MaterialSymbols.Rounded.Open_in_new.autoMirrored)
                }
            )
        }
    }
}
