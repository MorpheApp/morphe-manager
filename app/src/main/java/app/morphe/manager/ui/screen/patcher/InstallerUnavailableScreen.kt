/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.patcher

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.R
import app.morphe.manager.domain.installer.InstallerManager
import app.morphe.manager.ui.model.UnavailableInstallerAnswer
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.InstallerUnavailableViewModel
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import com.composables.icons.materialsymbols.roundedfilled.Check
import com.composables.icons.materialsymbols.roundedfilled.Priority_high
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * Page shown when user's preferred installer (Shizuku/Root) is unavailable. It follows Shizuku
 * while it is on screen, so starting it leaves only the install to retry.
 *
 * @param reason Why it could not be used when the install asked for it, null where that is not known.
 * @param onAnswer Told how the user picks to go on.
 */
@Composable
fun InstallerUnavailableScreen(
    installer: InstallerManager.Entry,
    @StringRes reason: Int?,
    onAnswer: (UnavailableInstallerAnswer) -> Unit,
    onBack: () -> Unit,
    viewModel: InstallerUnavailableViewModel = koinViewModel { parametersOf(installer.token) }
) {
    val status by viewModel.shizukuStatus.collectAsStateWithLifecycle()
    val isReady = status?.availability?.available == true
    // Its app starts the server and grants access, but can't replace a version too old
    val opensApp = installer.token.usesShizuku && installer.iconPackageName != null &&
            !isReady && status?.supported != false

    PageScaffold(
        header = null,
        footer = {
            AppDialogActions(
                actions = listOfNotNull(
                    // Leads where it can be opened, since retrying helps only once it is running
                    if (opensApp) {
                        DialogAction(
                            text = stringResource(R.string.installer_action_open_shizuku),
                            onClick = viewModel::openShizuku,
                            icon = MaterialSymbols.Rounded.Open_in_new.autoMirrored
                        )
                    } else null,
                    DialogAction(
                        text = stringResource(R.string.retry),
                        onClick = { onAnswer(UnavailableInstallerAnswer.RETRY) },
                        icon = MaterialSymbols.Rounded.Refresh
                    ),
                    DialogAction(
                        text = stringResource(R.string.installer_choose_another),
                        onClick = { onAnswer(UnavailableInstallerAnswer.CHOOSE_ANOTHER) }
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
        val iconPackageName = installer.iconPackageName
        FailureDetails(
            status = stringResource(
                if (isReady) R.string.installer_shizuku_status_ready else R.string.installer_unavailable_badge
            ),
            name = installer.label,
            message = if (isReady) {
                stringResource(R.string.installer_unavailable_ready)
            } else {
                (status?.availability?.reason ?: reason)?.let { stringResource(it) }
                    ?: stringResource(R.string.installer_unavailable_message, installer.label)
            },
            tone = if (isReady) SemanticTone.Success else SemanticTone.Error,
            mark = if (isReady) MaterialSymbols.RoundedFilled.Check else MaterialSymbols.RoundedFilled.Priority_high,
            icon = {
                if (iconPackageName != null) {
                    AppIcon(
                        packageName = iconPackageName,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    IconDisc(MaterialSymbols.Rounded.Android)
                }
            },
            iconFraction = if (iconPackageName != null) AppIconContentFraction else 1f
        )
    }
}
