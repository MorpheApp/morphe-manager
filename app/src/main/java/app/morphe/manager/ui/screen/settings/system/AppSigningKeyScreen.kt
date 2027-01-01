/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.system

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.R
import app.morphe.manager.domain.apk.SignedInstall
import app.morphe.manager.domain.manager.SigningKeyInfo
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.theme.ThemeTraitsDefaults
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
        // The key alone stands in the middle, its apps make the page a list to go through
        contentAlignment = if (apps.isEmpty() && otherApps.isEmpty()) Alignment.CenterVertically else Alignment.Top,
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
            SigningKeyCard(key)
            FoldingCrossfade(value = key) { CopyNotice(it.copiedAt) }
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

/**
 * Card identifying the signing key: its alias and creation date beside a badge tinted from the
 * fingerprint, so two different keys look different before a single hex digit is read.
 */
@Composable
private fun SigningKeyCard(key: SigningKeyInfo) {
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
                    key.createdAt?.let {
                        Text(
                            text = stringResource(R.string.settings_system_signing_key_created, keyDate(it)),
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

/** Whether a file holds a copy of the key, the only way to bring it back once Morphe loses its own. */
@Composable
private fun CopyNotice(copiedAt: Long?) {
    if (copiedAt != null) {
        Notice(
            text = stringResource(R.string.settings_system_signing_key_copied, keyDate(copiedAt)),
            icon = MaterialSymbols.Rounded.Check_circle,
            tone = SemanticTone.Success
        )
    } else {
        Notice(
            text = stringResource(R.string.settings_system_signing_key_not_copied),
            icon = MaterialSymbols.Rounded.Warning,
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
