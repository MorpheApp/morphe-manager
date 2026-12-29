/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import app.morphe.manager.R
import app.morphe.manager.domain.apk.KeyConflict
import app.morphe.manager.util.shortFingerprint
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.Key

/** Two values read against each other, the tone telling the [expected] one from the [actual]. A null one is left out. */
@Composable
fun ValueComparison(
    icon: ImageVector,
    expectedLabel: String,
    expected: String?,
    actualLabel: String,
    actual: String?,
    modifier: Modifier = Modifier
) {
    InfoPanel(modifier = modifier) {
        expected?.let { ComparedValue(icon, expectedLabel, it, SemanticTone.Success) }
        if (expected != null && actual != null) SettingsDivider()
        actual?.let { ComparedValue(icon, actualLabel, it, SemanticTone.Error) }
    }
}

/** [ValueComparison] of the certificates two APKs are signed with, each a set of SHA-256 fingerprints. */
@Composable
fun KeyComparison(
    expectedLabel: String,
    expected: Set<String>,
    actualLabel: String,
    actual: Set<String>,
    modifier: Modifier = Modifier
) = ValueComparison(
    icon = MaterialSymbols.Rounded.Key,
    expectedLabel = expectedLabel,
    expected = expected.joinToString("\n", transform = ::shortFingerprint),
    actualLabel = actualLabel,
    actual = actual.joinToString("\n", transform = ::shortFingerprint)
        .ifEmpty { stringResource(R.string.home_invalid_signature_none) },
    modifier = modifier
)

/** [KeyComparison] of the [keys] that keep an APK from being installed over the installed app. */
@Composable
fun KeyComparison(keys: KeyConflict, modifier: Modifier = Modifier) = KeyComparison(
    expectedLabel = stringResource(R.string.sources_signing_key_new),
    expected = keys.apk,
    actualLabel = stringResource(R.string.patcher_conflict_key_installed),
    actual = keys.installed,
    modifier = modifier
)

@Composable
private fun ComparedValue(icon: ImageVector, label: String, value: String, tone: SemanticTone) = InfoRow(
    icon = icon,
    label = label,
    value = value,
    valueColor = tone.accent,
    valueStyle = MaterialTheme.typography.bodyMedium.copy(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold
    )
)
