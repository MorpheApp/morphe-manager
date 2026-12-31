/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.sources

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.R
import app.morphe.manager.domain.bundles.PatchBundleSignerChangedException
import app.morphe.manager.domain.bundles.RemotePatchBundle
import app.morphe.manager.domain.repository.PatchBundleRepository
import app.morphe.manager.ui.screen.shared.*
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.Key
import org.koin.compose.koinInject

/**
 * Asks before the source [uid] takes a release that is not signed by the key it trusts.
 *
 * @param onTrust Trusts the key the release is signed with.
 */
@Composable
fun SigningKeyScreen(
    uid: Int,
    onTrust: (RemotePatchBundle) -> Unit,
    onBack: () -> Unit,
    patchBundleRepository: PatchBundleRepository = koinInject()
) {
    // Both keys stay as the page shows them, since trusting the new one changes them while it leaves.
    // The release refused is only known until the app is ended, after which there is nothing to ask
    val fetchErrors by patchBundleRepository.metadataFetchErrors.collectAsStateWithLifecycle()
    val refused = rememberSubject(fetchErrors, onMissing = onBack) { errors ->
        errors[uid] as? PatchBundleSignerChangedException
    }
    val source = rememberSource(uid, onMissing = onBack) as? RemotePatchBundle
    if (refused == null || source == null) return PendingPage(onBack)
    val trustedKey = remember { source.signingKeyFingerprint }
    val newKey = refused.signerFingerprint

    PageScaffold(
        header = null,
        accentColor = rememberSourceHeaderColor(source),
        footer = {
            AppDialogActions(
                actions = listOf(
                    DialogAction(
                        text = stringResource(R.string.trust),
                        onClick = {
                            onTrust(source)
                            onBack()
                        },
                        isDestructive = true
                    ),
                    DialogAction(
                        text = stringResource(android.R.string.cancel),
                        onClick = onBack
                    )
                ),
                layout = DialogButtonLayout.Vertical
            )
        }
    ) {
        FailureDetails(
            status = stringResource(
                if (newKey != null) R.string.sources_signing_key_changed
                else R.string.sources_signing_key_missing
            ),
            name = source.displayTitle,
            message = stringResource(
                if (newKey != null) R.string.sources_signing_key_trust_message
                else R.string.sources_signing_key_trust_message_unsigned
            ),
            icon = { BundleIcon(bundle = source, modifier = Modifier.fillMaxSize()) }
        ) {
            ValueComparison(
                icon = MaterialSymbols.Rounded.Key,
                expectedLabel = stringResource(R.string.sources_signing_key_trusted),
                expected = trustedKey,
                actualLabel = stringResource(R.string.sources_signing_key_new),
                actual = newKey
            )
        }
    }
}
