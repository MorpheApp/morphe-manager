/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.system

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.R
import app.morphe.manager.domain.installer.InstallerManager
import app.morphe.manager.ui.screen.shared.AppButton
import app.morphe.manager.ui.screen.shared.HeroScaffold
import app.morphe.manager.ui.screen.shared.SettingsColumn
import app.morphe.manager.ui.screen.shared.rememberAppColor
import app.morphe.manager.ui.screen.shared.rememberAppName
import app.morphe.manager.ui.viewmodel.InstallerChoiceViewModel
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.Install_mobile
import org.koin.androidx.compose.koinViewModel

/**
 * Page picking the installer the install of [packageName] goes through, which leaves the default one as it is.
 *
 * @param onInstall Told the installer to go on with the install through.
 * @param onOpenShizukuStatus Opens what stands between Shizuku and an install.
 */
@Composable
fun InstallerChoiceScreen(
    packageName: String,
    onInstall: (InstallerManager.Token) -> Unit,
    onOpenShizukuStatus: () -> Unit,
    onBack: () -> Unit,
    viewModel: InstallerChoiceViewModel = koinViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    HeroScaffold(
        title = stringResource(R.string.installer_title),
        subject = rememberAppName(packageName),
        subjectPackage = packageName,
        onBack = onBack,
        accentColor = rememberAppColor(packageName),
        loading = state == null,
        footer = {
            AppButton(
                text = stringResource(R.string.install),
                onClick = { state?.let { onInstall(it.picked) } },
                enabled = state?.isUsable == true,
                icon = MaterialSymbols.Rounded.Install_mobile,
                modifier = Modifier.fillMaxWidth()
            )
        }
    ) {
        state?.let { choice ->
            SettingsColumn {
                InstallerChoice(
                    options = choice.installers,
                    selected = choice.picked,
                    onSelect = viewModel::pick,
                    onOpenShizukuStatus = onOpenShizukuStatus
                )
            }
        }
    }
}
