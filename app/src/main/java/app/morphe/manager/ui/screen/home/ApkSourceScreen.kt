/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import app.morphe.manager.R
import app.morphe.manager.domain.bundles.installableOnDevice
import app.morphe.manager.domain.bundles.isCopyOf
import app.morphe.manager.domain.bundles.isPastEveryTarget
import app.morphe.manager.domain.bundles.offered
import app.morphe.manager.domain.bundles.patchableAt
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.RunSetup
import app.morphe.manager.util.withVersionPrefix
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import org.koin.compose.koinInject

/**
 * Asks where the APK of an app comes from: a copy on hand, a file the user has, or a download.
 *
 * In expert mode the version list is selectable: the user can tap any version to set it as the
 * download target. In simple mode there is only one version and no selection UI is shown.
 *
 * @param onPickFile Has the user pick the APK they have.
 */
@Composable
fun ApkSourceScreen(
    setup: RunSetup,
    onPickFile: () -> Unit,
    onBack: () -> Unit,
    prefs: PreferencesManager = koinInject()
) {
    // Held as the page leaves, by when the run may have let go of it
    val request = rememberLatest(setup.apkRequest) ?: return
    val isExpertMode by prefs.useExpertMode.getAsState()
    val appName = request.appName
    val compatibleVersions = request.compatibleVersions
    val selectedVersion = request.selectedVersion
    val savedApk = request.savedApk
    val installedApk = request.installedApk
    val installedVersion = request.installedVersion

    // Every check below still runs against the full set: an APK already on the device stays
    // usable whatever the experimental toggle says, it is only the picker that narrows
    val offeredVersions = remember(compatibleVersions) { compatibleVersions.offered() }

    // The installed APK is dropped upstream when the patches do not target it, but a saved
    // copy is offered whatever it is: it may be the only APK the user still has
    val savedApkMatchesTargets = remember(savedApk, compatibleVersions) {
        savedApk == null ||
            compatibleVersions.patchableAt(savedApk.version, savedApk.versionCode)
    }

    // The build code is worth printing only where it is the whole difference: the targets name
    // this version, and refuse this build of it. A version they do not name at all is already
    // visible in the version beside the button
    val savedApkBuildRefused = remember(savedApk, savedApkMatchesTargets, compatibleVersions) {
        savedApk != null && !savedApkMatchesTargets &&
            compatibleVersions.any { it.target.version == savedApk.version }
    }

    // When saved and installed APKs share the same version, prefer the saved copy.
    // Hide the installed button in that case to avoid showing two equivalent sources
    val preferSavedOverInstalled = savedApk != null &&
        savedApk.version == installedApk?.version

    val savedIsPicked = savedApk?.isCopyOf(selectedVersion) == true
    // Settled as the page opens, so picking another version does not move the buttons
    val savedLeads = rememberSaveable { savedIsPicked }

    // The original app keeps itself up to date, so one past every version the patches target
    // shows how far behind they are
    val newerOriginalVersion = remember(installedVersion, compatibleVersions) {
        installedVersion?.takeIf { compatibleVersions.isPastEveryTarget(it) }
    }

    // Versions whose minSdk exceeds the current device - shown greyed-out and non-selectable
    val incompatibleSdkVersions: Set<String> = remember(offeredVersions) {
        offeredVersions
            .filterNot { it.installableOnDevice() }
            .mapNotNullTo(mutableSetOf()) { it.target.version }
    }

    RunStepScaffold(
        title = stringResource(R.string.home_apk_availability_title),
        packageName = request.packageName,
        appName = appName,
        onBack = onBack,
        footer = {
            val savedAction = savedApk?.let {
                DialogAction(
                    text = stringResource(R.string.home_apk_use_saved_copy),
                    textSuffix = buildVersionSuffix(
                        it.version,
                        it.versionCode.takeIf { savedApkBuildRefused }
                    ),
                    onClick = setup::useSavedApk,
                    icon = MaterialSymbols.Rounded.History,
                    emphasis = if (savedIsPicked) DialogActionEmphasis.Filled
                    else DialogActionEmphasis.Outlined
                )
            }
            val findAction = DialogAction(
                text = stringResource(R.string.home_apk_availability_find),
                onClick = setup::openDownload,
                icon = MaterialSymbols.Rounded.Download,
                emphasis = if (savedIsPicked) DialogActionEmphasis.Outlined
                else DialogActionEmphasis.Filled
            )
            val haveAction = DialogAction(
                text = stringResource(R.string.home_apk_availability_have),
                onClick = onPickFile,
                icon = MaterialSymbols.Rounded.Check
            )
            // Installed APK button - hidden when saved mono-APK covers the same split version
            val installedAction = installedApk?.takeUnless { preferSavedOverInstalled }?.let {
                DialogAction(
                    text = stringResource(R.string.home_apk_use_installed_app),
                    // Never the wrong build: an installed APK the patches do not target is
                    // dropped before it reaches this page
                    textSuffix = it.version.withVersionPrefix(),
                    onClick = setup::useInstalledApk,
                    icon = MaterialSymbols.Rounded.Phone_android
                )
            }
            AppDialogActions(
                actions = if (savedLeads) {
                    listOfNotNull(savedAction, findAction, haveAction, installedAction)
                } else {
                    listOfNotNull(findAction, haveAction, savedAction, installedAction)
                },
                layout = DialogButtonLayout.Vertical
            )
        }
    ) {
        // A lone version leaves nothing to pick, so it is asked for in the singular and only read
        val picksVersion = isExpertMode && offeredVersions.size > 1
        Text(
            text = htmlStringResource(
                if (picksVersion) {
                    R.string.home_apk_availability_dialog_expert
                } else {
                    R.string.home_apk_availability_dialog_simple
                },
                appName
            ),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )

        if (isExpertMode && offeredVersions.isNotEmpty()) {
            SourceVersionListCard(
                versions = offeredVersions,
                selectedVersion = selectedVersion.takeIf { picksVersion },
                onVersionSelect = setup::selectVersion.takeIf { picksVersion },
                incompatibleSdkVersions = incompatibleSdkVersions,
                savedVersion = savedApk?.version,
                installedVersion = installedVersion
            )
        } else {
            // Simple mode: single static version, no selection
            val version = request.recommendedVersion?.version
            VersionCard(
                version = version,
                tags = versionTagsOf(
                    isUnpatched = true,
                    isSaved = version != null && version == savedApk?.version,
                    isInstalled = version != null && version == installedVersion
                ),
                buildCode = compatibleVersions.buildCodeOf(version)
            )
        }

        // Named as the original app, since the patched one beside it reports a version of its own
        newerOriginalVersion?.let {
            Footnote(
                text = stringResource(
                    R.string.home_apk_availability_newer_original,
                    appName,
                    it.withVersionPrefix()
                ),
                icon = MaterialSymbols.Rounded.Install_mobile
            )
        }

        // A remembered source choice is otherwise never seen again, nor where it is undone
        if (request.hiddenSources > 0) {
            Footnote(
                text = pluralStringResource(
                    R.plurals.home_apk_availability_hidden_sources,
                    request.hiddenSources,
                    request.hiddenSources.toString()
                ),
                icon = MaterialSymbols.Rounded.Visibility_off
            )
        }

        // Root mode warning - only when there is no app on the device to mount over
        if (request.lacksMountTarget) {
            Footnote(
                text = stringResource(R.string.root_install_apk_required),
                tone = SemanticTone.Warning
            )
        }

        // Taking the saved copy leads to the unsupported version warning, which is a wasted tap
        // unless the user is told here what is wrong with the copy they kept
        if (savedApk != null && !savedApkMatchesTargets) {
            Footnote(
                text = stringResource(R.string.home_apk_use_saved_unsupported),
                tone = SemanticTone.Warning
            )
        }

        // The certificate check could not run, so the installed app may already be patched.
        // Its button is left out when the saved copy stands in for it, and so is this note
        if (installedApk != null && !preferSavedOverInstalled && installedApk.patchStateUnknown) {
            Footnote(
                text = stringResource(R.string.home_apk_use_installed_unverified),
                tone = SemanticTone.Warning
            )
        }
    }
}

private fun buildVersionSuffix(version: String, versionCode: Long?): String =
    version.withVersionPrefix() + versionCode?.let { " ($it)" }.orEmpty()
