/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.patcher

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.ui.screen.shared.*
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/**
 * Shown when a patch bundle requires a newer version of morphe-patcher than the one
 * bundled in this version of the manager.
 *
 * @param onUpdate Hands over to the manager's update, which patching with this bundle waits for.
 */
@Composable
fun ManagerOutdatedScreen(
    uid: Int,
    sourceName: String,
    patcherVersion: String,
    onUpdate: () -> Unit,
    onBack: () -> Unit
) {
    val source = rememberSourcesByUid()[uid]
    PageScaffold(
        header = null,
        accentColor = source?.let { rememberBundleAccent(it) },
        footer = {
            AppDialogActions(
                actions = listOf(
                    DialogAction(
                        text = stringResource(R.string.sources_management_outdated_manager_badge),
                        onClick = onUpdate,
                        icon = MaterialSymbols.Rounded.System_update
                    ),
                    DialogAction(
                        text = stringResource(R.string.close),
                        onClick = onBack
                    )
                ),
                layout = DialogButtonLayout.Vertical
            )
        }
    ) {
        FailureDetails(
            status = stringResource(R.string.patcher_incompatible_patcher_title),
            name = sourceName,
            message = htmlStringResource(
                R.string.patcher_incompatible_patcher_description,
                sourceName,
                patcherVersion
            ),
            icon = {
                if (source != null) {
                    BundleIcon(bundle = source, modifier = Modifier.fillMaxSize())
                } else {
                    IconDisc(MaterialSymbols.Rounded.Extension)
                }
            }
        )
    }
}
