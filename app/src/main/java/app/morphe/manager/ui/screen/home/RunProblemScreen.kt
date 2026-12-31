/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.ui.model.ApkProblem
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.theme.AppCardColorDefaults
import app.morphe.manager.ui.theme.gradientColors
import app.morphe.manager.util.androidVersionName
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import org.koin.compose.koinInject

/**
 * What is wrong with an APK, or with patching the app on this device, set out as every failure is.
 * It warns where the run can go on despite the [problem], and is an error where it cannot.
 *
 * @param onPickAnother Has the user pick another file.
 * @param onDownloadAnother Shows where the right APK is downloaded, or null where nothing says that.
 * @param onProceed Goes on with the APK as it is.
 */
@Composable
fun RunProblemScreen(
    problem: ApkProblem,
    onPickAnother: () -> Unit,
    onDownloadAnother: (() -> Unit)?,
    onProceed: () -> Unit,
    onBack: () -> Unit
) {
    // Neither leaves an APK to patch, and no file changes what the device runs
    val canProceed = problem !is ApkProblem.WrongPackage && problem !is ApkProblem.NoCompatibleVersions
    val takesAnother = problem !is ApkProblem.NoCompatibleVersions
    // An experimental version is one the user has the sources offer, so there is no righter one
    val downloadAnother = onDownloadAnother?.takeIf { takesAnother && problem !is ApkProblem.ExperimentalVersion }

    PageScaffold(
        header = null,
        accentColor = rememberAppColor(problem.packageName),
        footer = {
            Column(verticalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)) {
                AppDialogActions(
                    actions = listOfNotNull(
                        if (takesAnother) {
                            DialogAction(
                                text = stringResource(R.string.home_split_apk_warning_pick_another),
                                onClick = onPickAnother,
                                icon = MaterialSymbols.Rounded.Folder_open
                            )
                        } else null,
                        downloadAnother?.let {
                            DialogAction(
                                text = stringResource(R.string.home_apk_download_another),
                                onClick = it,
                                icon = MaterialSymbols.Rounded.Download,
                                emphasis = DialogActionEmphasis.Outlined
                            )
                        }
                    ),
                    layout = DialogButtonLayout.Vertical
                )
                AppDialogActions(
                    actions = listOfNotNull(
                        if (canProceed) {
                            DialogAction(
                                text = stringResource(R.string.home_dialog_unsupported_version_dialog_proceed),
                                onClick = onProceed,
                                emphasis = DialogActionEmphasis.Outlined
                            )
                        } else null,
                        DialogAction(
                            text = stringResource(if (takesAnother) android.R.string.cancel else R.string.close),
                            onClick = onBack,
                            emphasis = DialogActionEmphasis.Outlined
                        )
                    )
                )
            }
        }
    ) {
        val gradientColors = rememberAppMetadata()[problem.packageName]?.gradientColors
        FailureDetails(
            status = problem.status(),
            name = problem.appName,
            message = problem.message(),
            icon = {
                AppIcon(
                    packageName = problem.packageName,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    placeholderGradientColors = gradientColors ?: AppCardColorDefaults.defaultGradientColors
                )
            },
            tone = if (canProceed) SemanticTone.Warning else SemanticTone.Error,
            iconFraction = AppIconContentFraction,
            details = problem.details()
        )
    }
}

/** The problem in a word or two, over the app's name. */
@Composable
private fun ApkProblem.status(): String = stringResource(
    when (this) {
        is ApkProblem.NoCompatibleVersions -> R.string.home_apk_no_compatible_versions_title
        is ApkProblem.WrongPackage -> R.string.home_dialog_wrong_package_title
        is ApkProblem.SplitArchive -> R.string.home_split_apk_warning_title
        is ApkProblem.ForeignAbi -> R.string.home_foreign_abi_warning_title
        is ApkProblem.InvalidSignature -> R.string.home_invalid_signature_title
        is ApkProblem.UnsupportedVersion -> {
            if (isExperimental) R.string.home_dialog_unsupported_version_experimental_label
            else R.string.home_dialog_unsupported_version_dialog_title
        }
        is ApkProblem.ExperimentalVersion -> R.string.home_dialog_unsupported_version_experimental_label
    }
)

@Composable
private fun ApkProblem.message(): CharSequence = when (this) {
    is ApkProblem.NoCompatibleVersions -> {
        val deviceSdk = Build.VERSION.SDK_INT
        htmlStringResource(
            R.string.home_apk_no_compatible_versions_message,
            appName,
            deviceSdk.androidVersionName(),
            deviceSdk
        )
    }

    is ApkProblem.WrongPackage -> stringResource(R.string.home_dialog_wrong_package_description)

    is ApkProblem.SplitArchive -> htmlStringResource(R.string.home_split_apk_warning_message)

    is ApkProblem.ForeignAbi -> htmlStringResource(
        R.string.home_foreign_abi_warning_message,
        apkAbis.joinToString(),
        deviceAbis.joinToString()
    )

    is ApkProblem.InvalidSignature -> htmlStringResource(
        if (isBroken) R.string.home_invalid_signature_broken_message else R.string.home_invalid_signature_message,
        appName
    )

    is ApkProblem.UnsupportedVersion -> stringResource(
        when {
            isExperimental -> R.string.home_dialog_unsupported_version_experimental_description
            isBuildRefused -> R.string.home_dialog_unsupported_version_build_mismatch_description
            else -> R.string.home_dialog_unsupported_version_dialog_description
        }
    )

    is ApkProblem.ExperimentalVersion ->
        htmlStringResource(R.string.morphe_experimental_app_version_dialog_message, appName)
}

/** What the problem comes down to, such as the versions or keys it is about, null where it is said in full. */
private fun ApkProblem.details(): (@Composable () -> Unit)? = when (this) {
    is ApkProblem.WrongPackage -> {
        {
            ValueComparison(
                icon = MaterialSymbols.Rounded.Inventory_2,
                expectedLabel = stringResource(R.string.home_dialog_expected_package),
                expected = packageName,
                actualLabel = stringResource(R.string.home_dialog_selected_package),
                actual = actualPackage
            )
        }
    }

    // The certificates are shown against each other, so a file signed by someone else reads apart
    // from one whose signature does not verify
    is ApkProblem.InvalidSignature -> {
        {
            KeyComparison(
                expectedLabel = stringResource(R.string.home_invalid_signature_expected),
                expected = expectedCertificates,
                actualLabel = stringResource(R.string.home_invalid_signature_actual),
                actual = apkCertificates
            )
        }
    }

    is ApkProblem.UnsupportedVersion -> {
        { UnsupportedVersionDetails(this) }
    }

    is ApkProblem.NoCompatibleVersions,
    is ApkProblem.SplitArchive,
    is ApkProblem.ForeignAbi,
    is ApkProblem.ExperimentalVersion -> null
}

/** The version of the APK, over the ones to go for instead. */
@Composable
private fun UnsupportedVersionDetails(problem: ApkProblem.UnsupportedVersion, prefs: PreferencesManager = koinInject()) {
    val isExpertMode by prefs.useExpertMode.getAsState()

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Defaults.SpaceMedium)
    ) {
        VersionCard(
            title = stringResource(R.string.home_selected_version),
            icon = MaterialSymbols.Rounded.Check_circle,
            version = problem.version,
            tags = versionTagsOf(
                isExperimental = problem.isExperimental,
                isUnsupported = !problem.isExperimental
            ),
            buildCode = problem.versionCode
        )

        val recommended = problem.recommendedVersion
        if (isExpertMode && problem.compatibleVersions.isNotEmpty()) {
            // Expert mode: every compatible version, under the source naming it
            SourceVersionListCard(
                versions = problem.compatibleVersions,
                title = stringResource(R.string.app_patches_compatible_versions),
                icon = MaterialSymbols.Rounded.Checklist
            )
        } else if (recommended?.version != null) {
            // Simple mode or single version: the recommended one alone
            VersionCard(
                title = stringResource(R.string.home_recommended_version),
                icon = VersionTag.Recommended.icon,
                version = recommended.version,
                tags = versionTagsOf(
                    isRecommended = true,
                    isExperimental = recommended.isExperimental
                ),
                buildCode = problem.compatibleVersions.buildCodeOf(recommended.version)
            )
        }
    }
}
