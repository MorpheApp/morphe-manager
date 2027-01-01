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
import app.morphe.manager.R
import app.morphe.manager.domain.manager.SigningKeyInfo
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.theme.ThemeTraitsDefaults
import app.morphe.manager.ui.viewmodel.AppSigningKeyViewModel
import app.morphe.manager.util.KEYSTORE_MIMETYPE
import app.morphe.manager.util.KEYSTORE_MIME_TYPES
import app.morphe.manager.util.WILDCARD_MIMETYPE
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import org.koin.androidx.compose.koinViewModel

/** Bytes per line of the full fingerprint, which keeps it to four even lines of an SHA-256. */
private const val FINGERPRINT_BYTES_PER_LINE = 8

/** How the day the key was made is written, always with its year. */
private const val CREATED_DATE_FORMAT = DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or
        DateUtils.FORMAT_ABBREV_MONTH

/**
 * The key patched apps are signed with, shown for what it is before it is moved. It stays open
 * after an import, so the key that came in shows up in place of the old one.
 */
@Composable
fun AppSigningKeyScreen(onBack: () -> Unit, viewModel: AppSigningKeyViewModel = koinViewModel()) {
    val key = viewModel.key
    val import = rememberAdaptiveFilePicker(
        mimeTypes = arrayOf(WILDCARD_MIMETYPE),
        customPickerMimeTypes = KEYSTORE_MIME_TYPES,
        onResult = { uri -> uri?.let(viewModel::import) }
    )
    val export = rememberDocumentSaver(KEYSTORE_MIMETYPE, viewModel::export)

    SubpageScaffold(
        title = stringResource(R.string.settings_system_signing_key),
        onBack = onBack,
        contentAlignment = Alignment.CenterVertically,
        loading = viewModel.isLoading,
        footer = {
            ImportExportFooter(
                onImport = import,
                onExport = { export("Morphe.p12") }.takeIf { key != null },
                exportLeads = true
            )
        }
    ) {
        PageDescription(stringResource(R.string.settings_system_signing_key_dialog_description))
        if (key != null) {
            SigningKeyCard(key)
        } else {
            Notice(
                text = stringResource(R.string.settings_system_signing_key_missing),
                icon = MaterialSymbols.Rounded.Key
            )
        }
    }

    if (viewModel.needsCredentials) {
        KeystoreCredentialsDialog(
            refused = viewModel.refusedCredentials,
            onDismiss = viewModel::cancelImport,
            onSubmit = viewModel::importWith
        )
    }
}

/**
 * Card identifying the signing key: its alias and creation date beside a badge tinted from the
 * fingerprint, so two different keys look different before a single hex digit is read.
 */
@Composable
private fun SigningKeyCard(key: SigningKeyInfo) {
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
