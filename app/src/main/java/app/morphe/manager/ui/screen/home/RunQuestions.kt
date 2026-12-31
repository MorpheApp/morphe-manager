/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.R
import app.morphe.manager.domain.repository.PatchBundleRepository
import app.morphe.manager.ui.screen.settings.system.PrePatchInstallerDialog
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.HomeViewModel
import app.morphe.manager.ui.viewmodel.LOW_DISK_SPACE_THRESHOLD_BYTES
import app.morphe.manager.ui.viewmodel.PatchFlowQuestion
import app.morphe.manager.util.RequestInstallAppsContract
import app.morphe.manager.util.formatGigabytes
import app.morphe.manager.util.withVersionPrefix
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/**
 * What a run of one app asks before it moves on, over the screen it is at, and the wait for its APK.
 * Raised over all the screens, as a run may ask before it has opened any of its own.
 */
@Composable
fun RunQuestions(homeViewModel: HomeViewModel) {
    val flow = homeViewModel.patchFlow
    val context = LocalContext.current

    val installAppsPermissionLauncher = rememberLauncherForActivityResult(
        contract = RequestInstallAppsContract
    ) { homeViewModel.showAndroid11Dialog = false }

    // Android 11 Dialog
    DialogHost(visible = homeViewModel.showAndroid11Dialog) {
        ConfirmDialog(
            title = stringResource(R.string.android_11_bug_dialog_title),
            message = stringResource(R.string.android_11_bug_dialog_description),
            primaryText = stringResource(R.string.continue_),
            onConfirm = { installAppsPermissionLauncher.launch(context.packageName) },
            onDismiss = { homeViewModel.showAndroid11Dialog = false },
            isPrimaryDestructive = false
        )
    }

    DialogHost(target = flow.question) { question ->
        // Held, as the run is let go of while the question leaves
        val packageName = held(flow.session)?.packageName
        when (question) {
            is PatchFlowQuestion.LowDiskSpace -> LowDiskSpaceDialog(
                packageName = packageName,
                freeBytes = question.freeBytes,
                thresholdBytes = LOW_DISK_SPACE_THRESHOLD_BYTES,
                onDismiss = flow::dismissQuestion,
                onPatchAnyway = flow::patchOnLowDiskSpace
            )

            PatchFlowQuestion.OutdatedPatches -> {
                val updates by homeViewModel.patchBundleRepository.pendingUpdates.collectAsStateWithLifecycle()
                OutdatedPatchesDialog(
                    packageName = packageName,
                    updates = updates,
                    onDismiss = flow::dismissQuestion,
                    onRefreshAndPatch = flow::updateAndPatch,
                    onPatchAnyway = flow::patchWithoutUpdate
                )
            }

            // Asked on a rooted device before patching, as the patch mode decides which patches apply
            PatchFlowQuestion.InstallMode -> PrePatchInstallerDialog(
                packageName = packageName,
                onSelectMount = { flow.chooseInstallMode(useMount = true) },
                onSelectStandard = { flow.chooseInstallMode(useMount = false) },
                onDismiss = flow::dismissQuestion
            )
        }
    }

    ProcessingApkOverlay(visible = flow.isProcessingApk)
}

/** Blocks the screen while an APK given to a run is read and checked in the background. */
@Composable
fun ProcessingApkOverlay(visible: Boolean) {
    Overlay(visible = visible) {
        PulsingLogoWithCaption(caption = stringResource(R.string.processing_apk))
    }
}

/**
 * Warning dialog shown before patching starts when the device has less free storage than
 * [thresholdBytes].
 */
@Composable
fun DialogHostScope.LowDiskSpaceDialog(
    packageName: String?,
    freeBytes: Long,
    thresholdBytes: Long,
    onDismiss: () -> Unit,
    onPatchAnyway: () -> Unit
) {
    ConfirmDialog(
        title = stringResource(R.string.home_low_disk_space_dialog_title),
        message = stringResource(
            R.string.home_low_disk_space_dialog_message,
            formatGigabytes(freeBytes),
            formatGigabytes(thresholdBytes)
        ),
        primaryText = stringResource(R.string.home_dialog_unsupported_version_dialog_proceed),
        onConfirm = onPatchAnyway,
        onDismiss = onDismiss,
        accentColor = rememberAppColor(packageName),
        notice = stringResource(R.string.home_low_disk_space_dialog_warning)
    )
}

/**
 * Dialog shown when the user tries to patch while sources have an update the auto updates setting
 * left to the user to download, which it names with the versions waiting.
 *
 * @param updates The version waiting for each source, see [PatchBundleRepository.pendingUpdates].
 */
@Composable
fun DialogHostScope.OutdatedPatchesDialog(
    packageName: String?,
    updates: Map<Int, String>,
    onDismiss: () -> Unit,
    onRefreshAndPatch: () -> Unit,
    onPatchAnyway: () -> Unit
) {
    val sourcesByUid = rememberSourcesByUid()

    AppDialog(
        onDismissRequest = onDismiss,
        accentColor = rememberAppColor(packageName),
        title = stringResource(R.string.home_outdated_patches_dialog_title),
        description = stringResource(R.string.home_outdated_patches_dialog_message),
        footer = {
            AppDialogActions(
                actions = listOf(
                    DialogAction(
                        text = stringResource(R.string.home_outdated_patches_dialog_update_and_patch),
                        onClick = onRefreshAndPatch,
                        icon = MaterialSymbols.Rounded.Download
                    ),
                    DialogAction(
                        text = stringResource(R.string.home_dialog_unsupported_version_dialog_proceed),
                        onClick = onPatchAnyway,
                        isDestructive = true
                    ),
                    DialogAction(
                        text = stringResource(android.R.string.cancel),
                        onClick = onDismiss
                    )
                ),
                layout = DialogButtonLayout.Vertical
            )
        }
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Defaults.SpaceMedium)
        ) {
            InfoPanel {
                updates.forEach { [uid, latest] ->
                    // Drawn the way the source list draws it, so a source is recognized at a glance
                    val source = sourcesByUid[uid] ?: return@forEach
                    IconTextRow(
                        modifier = Modifier.padding(horizontal = Defaults.SpaceMedium, vertical = Defaults.SpaceSmall),
                        leadingContent = { BundleIcon(bundle = source, modifier = Modifier.size(32.dp)) },
                        title = source.displayTitle,
                        description = listOfNotNull(source.version?.withVersionPrefix(), latest.withVersionPrefix())
                            .joinToString(" → ")
                    )
                }
            }
            Footnote(
                text = stringResource(R.string.home_outdated_patches_dialog_warning),
                tone = SemanticTone.Warning
            )
        }
    }
}
