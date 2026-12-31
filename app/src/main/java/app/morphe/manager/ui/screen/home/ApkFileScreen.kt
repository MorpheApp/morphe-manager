/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.morphe.manager.R
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.RunSetup
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/**
 * Asks for the APK file of an app, which [RunSetup.downloadedApk] takes by itself once the browser
 * has saved it. A run for any app takes one from a file or from an app already on the device, and
 * lays the two sources out as cards.
 *
 * @param onPickInstalled Opens the apps on the device, for a run for any app.
 */
@Composable
fun ApkFileScreen(
    setup: RunSetup,
    onPickFile: () -> Unit,
    onPickInstalled: () -> Unit,
    onBack: () -> Unit
) {
    // Only while the app is in front: the page waits behind the browser while the file downloads
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(setup, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { setup.downloadedApk.watch() }
    }

    // Held as the page leaves, by when the run may have let go of it
    val request = rememberLatest(setup.apkRequest) ?: return
    val takesAnyApp = request.packageName == null

    RunStepScaffold(
        title = stringResource(R.string.home_select_apk_title),
        packageName = request.packageName,
        appName = request.appName,
        onBack = onBack,
        // The cards are the choice where there are any
        footer = if (takesAnyApp) null else {
            {
                AppDialogActions(
                    listOf(
                        DialogAction(
                            text = stringResource(R.string.home_file_picker_prompt_open_apk),
                            onClick = onPickFile,
                            icon = MaterialSymbols.Rounded.Folder_open
                        )
                    )
                )
            }
        }
    ) {
        if (takesAnyApp) {
            PageDescription(stringResource(R.string.home_select_apk_description))
            SettingsGroup {
                SettingsItem(
                    onClick = onPickInstalled,
                    title = stringResource(R.string.home_use_installed_app),
                    subtitle = stringResource(R.string.home_use_installed_app_description),
                    icon = MaterialSymbols.Rounded.Phone_android
                )
                SettingsItem(
                    onClick = onPickFile,
                    title = stringResource(R.string.home_file_picker_prompt_open_apk),
                    subtitle = stringResource(R.string.home_open_apk_file_description),
                    icon = MaterialSymbols.Rounded.Folder_open
                )
            }
        } else {
            VersionCard(
                version = request.requestedVersion,
                tags = versionTagsOf(isUnpatched = true),
                buildCode = request.compatibleVersions.buildCodeOf(request.requestedVersion)
            )
            // The title already says what to pick, so this says where it is likely to be
            Footnote(
                text = stringResource(R.string.home_file_picker_prompt_where),
                icon = MaterialSymbols.Rounded.Download
            )
        }
    }
}
