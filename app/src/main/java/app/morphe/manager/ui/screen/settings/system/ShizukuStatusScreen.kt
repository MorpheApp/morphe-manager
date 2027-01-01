/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.system

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.R
import app.morphe.manager.domain.installer.DhizukuStatus
import app.morphe.manager.domain.installer.InstallerManager
import app.morphe.manager.domain.installer.SessionInstaller
import app.morphe.manager.domain.installer.ShizukuEnvironment
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.DhizukuViewModel
import app.morphe.manager.ui.viewmodel.ShizukuViewModel
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import org.koin.androidx.compose.koinViewModel

/** Page about what stands between Shizuku and an install, followed while it is on screen. */
@Composable
fun ShizukuStatusScreen(onBack: () -> Unit, viewModel: ShizukuViewModel = koinViewModel()) {
    val status by viewModel.status.collectAsStateWithLifecycle()

    PageScaffold(
        header = { PageHeader(title = stringResource(R.string.installer_shizuku_status_title), onBack = onBack) },
        footer = {
            AppButtons(
                actions = listOfNotNull(
                    ButtonAction(
                        text = stringResource(R.string.installer_shizuku_request_permission),
                        onClick = viewModel::requestPermission,
                        icon = MaterialSymbols.Rounded.Key
                    ).takeIf { status?.let { it.running && !it.permissionGranted } == true },
                    ButtonAction(
                        text = stringResource(R.string.installer_action_open_shizuku),
                        onClick = viewModel::openApp,
                        icon = MaterialSymbols.Rounded.Open_in_new.autoMirrored
                    )
                ),
                layout = ButtonLayout.Vertical
            )
        }
    ) {
        PageBody(loading = status == null) {
            status?.let { ShizukuStatusDetails(it) }
        }
    }
}

/**
 * What stands between Shizuku and an install, followed only where [installer] goes through it and
 * null until read.
 */
@Composable
internal fun ShizukuViewModel.statusFor(installer: InstallerManager.Token): SessionInstaller.ShizukuStatus? =
    if (installer.usesShizuku) status.collectAsStateWithLifecycle().value else null

/**
 * What stands between Dhizuku and an install, as [ShizukuViewModel.statusFor]. Read again on every
 * return to Morphe, since Dhizuku is activated and grants access on screens of its own.
 */
@Composable
internal fun DhizukuViewModel.statusFor(installer: InstallerManager.Token): DhizukuStatus? {
    if (installer != InstallerManager.Token.Dhizuku) return null
    LifecycleResumeEffect(this) {
        recheck()
        onPauseOrDispose { }
    }
    return status.collectAsStateWithLifecycle().value
}

/**
 * How an installer is doing, under the icon of [iconPackageName], the app it goes through, or a
 * generic one where it has none.
 */
@Composable
internal fun InstallerDetails(
    status: String,
    name: String,
    message: String,
    tone: SemanticTone,
    iconPackageName: String?,
    details: (@Composable () -> Unit)? = null
) = FailureDetails(
    status = status,
    name = name,
    message = message,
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
    tone = tone,
    iconFraction = if (iconPackageName != null) AppIconContentFraction else 1f,
    details = details
)

@Composable
private fun ShizukuStatusDetails(status: SessionInstaller.ShizukuStatus) {
    val isReady = status.availability.available
    InstallerDetails(
        status = stringResource(
            if (isReady) R.string.installer_shizuku_status_ready else R.string.installer_shizuku_status_issue
        ),
        name = when (status.flavor) {
            ShizukuEnvironment.Flavor.Shizuku -> stringResource(R.string.home_app_info_install_type_shizuku)
            ShizukuEnvironment.Flavor.ShizukuPlus -> "Shizuku+"
            ShizukuEnvironment.Flavor.Sui -> "Sui"
        },
        message = stringResource(status.availability.reason ?: R.string.installer_shizuku_description),
        tone = if (isReady) SemanticTone.Success else SemanticTone.Warning,
        iconPackageName = status.packageName,
        details = if (status.installed) { { ShizukuChecks(status) } } else null
    )
}

/** What an install through Shizuku depends on, and whether each of them is there. */
@Composable
private fun ShizukuChecks(status: SessionInstaller.ShizukuStatus) {
    InfoPanel {
        InfoRow(
            icon = MaterialSymbols.Rounded.Verified,
            label = stringResource(R.string.installer_shizuku_status_supported),
            value = yesNo(status.supported)
        )
        SettingsDivider()
        InfoRow(
            icon = MaterialSymbols.Rounded.Play_circle,
            label = stringResource(R.string.installer_shizuku_status_running),
            value = yesNo(status.running)
        )
        SettingsDivider()
        InfoRow(
            icon = MaterialSymbols.Rounded.Key,
            label = stringResource(R.string.installer_shizuku_status_permission),
            value = stringResource(
                if (status.permissionGranted) R.string.installer_shizuku_status_granted
                else R.string.installer_shizuku_status_missing
            )
        )
        status.packageName?.let { provider ->
            SettingsDivider()
            InfoRow(
                icon = MaterialSymbols.Rounded.Widgets,
                label = stringResource(R.string.installer_shizuku_status_provider),
                value = provider
            )
        }
    }
}

@Composable
private fun yesNo(value: Boolean): String = stringResource(if (value) R.string.yes else R.string.no)
