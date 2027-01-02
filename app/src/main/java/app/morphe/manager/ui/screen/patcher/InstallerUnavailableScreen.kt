/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.patcher

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.domain.installer.InstallerManager
import app.morphe.manager.ui.model.UnavailableInstallerAnswer
import app.morphe.manager.ui.screen.settings.system.InstallerDetails
import app.morphe.manager.ui.screen.settings.system.statusFor
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.DhizukuViewModel
import app.morphe.manager.ui.viewmodel.ShizukuViewModel
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import org.koin.androidx.compose.koinViewModel

/**
 * Page shown when user's preferred installer (Shizuku/Dhizuku/Root) is unavailable. It follows
 * Shizuku and Dhizuku while it is on screen, so starting one leaves only the install to retry.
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
    shizuku: ShizukuViewModel = koinViewModel(),
    dhizuku: DhizukuViewModel = koinViewModel()
) {
    val status = shizuku.statusFor(installer.token)
    val dhizukuStatus = dhizuku.statusFor(installer.token)
    val availability = status?.availability ?: dhizukuStatus?.availability
    val isReady = availability?.available == true
    // Its app starts the server and grants access, but can't replace a version too old
    val opensApp = installer.token.usesShizuku && installer.iconPackageName != null &&
            !isReady && status?.supported != false

    PageScaffold(
        header = null,
        footer = {
            AppButtons(
                actions = listOfNotNull(
                    // Leads where it can be opened, since retrying helps only once it is running
                    if (opensApp) {
                        ButtonAction(
                            text = stringResource(R.string.installer_action_open_shizuku),
                            onClick = shizuku::openApp,
                            icon = MaterialSymbols.Rounded.Open_in_new.autoMirrored
                        )
                    } else null,
                    if (dhizukuStatus?.active == true && !isReady) {
                        ButtonAction(
                            text = stringResource(R.string.installer_shizuku_request_permission),
                            onClick = dhizuku::requestPermission,
                            icon = MaterialSymbols.Rounded.Key
                        )
                    } else null,
                    // Offered next to the request too, which Dhizuku can be set to turn down without showing it
                    if (dhizukuStatus?.installed == true && !isReady) {
                        ButtonAction(
                            text = stringResource(R.string.installer_action_open_dhizuku),
                            onClick = dhizuku::openApp,
                            icon = MaterialSymbols.Rounded.Open_in_new.autoMirrored
                        )
                    } else null,
                    ButtonAction(
                        text = stringResource(R.string.retry),
                        onClick = { onAnswer(UnavailableInstallerAnswer.RETRY) },
                        icon = MaterialSymbols.Rounded.Refresh
                    ),
                    ButtonAction(
                        text = stringResource(R.string.installer_choose_another),
                        onClick = { onAnswer(UnavailableInstallerAnswer.CHOOSE_ANOTHER) }
                    ),
                    ButtonAction(
                        text = stringResource(android.R.string.cancel),
                        onClick = onBack
                    )
                ),
                layout = ButtonLayout.Vertical
            )
        }
    ) {
        InstallerDetails(
            status = stringResource(
                if (isReady) R.string.installer_shizuku_status_ready else R.string.installer_unavailable_badge
            ),
            name = installer.label,
            message = if (isReady) {
                stringResource(R.string.installer_unavailable_ready)
            } else {
                (availability?.reason ?: reason)?.let { stringResource(it) }
                    ?: stringResource(R.string.installer_unavailable_message, installer.label)
            },
            tone = if (isReady) SemanticTone.Success else SemanticTone.Error,
            iconPackageName = installer.iconPackageName
        )
    }
}
