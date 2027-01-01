/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.advanced

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.R
import app.morphe.manager.domain.manager.PatchOptionKeys
import app.morphe.manager.domain.manager.PatchOptionsPreferencesManager.Companion.CUSTOM_HEADER_INSTRUCTION
import app.morphe.manager.domain.manager.PatchOptionsPreferencesManager.Companion.CUSTOM_ICON_INSTRUCTION
import app.morphe.manager.domain.manager.getLocalizedOrCustomText
import app.morphe.manager.patcher.patch.ExplicitOptionKind
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.OptionInfo
import app.morphe.manager.ui.viewmodel.PatchOptionsViewModel
import app.morphe.manager.ui.viewmodel.option
import app.morphe.manager.util.KnownApps
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/**
 * The name and icon the app of [packageName] is built with, with the adaptive icon creator for an
 * icon of one's own.
 */
@Composable
fun CustomBrandingScreen(
    packageName: String,
    onBack: () -> Unit,
    viewModel: PatchOptionsViewModel = sharedViewModel()
) {
    val context = LocalContext.current
    val prefs = viewModel.patchOptionsPrefs

    var appName by rememberSaveable { mutableStateOf(prefs.customAppName(packageName).getBlocking()) }
    var iconPath by rememberSaveable { mutableStateOf(prefs.customIconPath(packageName).getBlocking()) }
    var appIconStyle by rememberSaveable { mutableStateOf(prefs.appIconStyle(packageName).getBlocking()) }

    val options by viewModel.options.collectAsStateWithLifecycle()
    val branding = options?.get(packageName)?.branding
    val appNameOption = branding.option(PatchOptionKeys.CUSTOM_NAME)
    val iconOption = branding.option(PatchOptionKeys.CUSTOM_ICON)
    val appIconStyles = branding.option(PatchOptionKeys.APP_ICON)?.presets.orEmpty()

    // The custom icon style has no images of its own, so the patch fails the run without a folder
    val missingCustomIcon = appIconStyle == PatchOptionKeys.APP_ICON_CUSTOM && iconPath.isBlank()

    AppOptionsScaffold(
        packageName = packageName,
        title = stringResource(R.string.settings_advanced_patch_options_custom_branding),
        loading = options == null,
        hasOptions = appNameOption != null || iconOption != null || appIconStyles.isNotEmpty(),
        saveEnabled = !missingCustomIcon,
        onSave = {
            viewModel.saveCustomBranding(
                packageName = packageName,
                appName = appName,
                iconPath = iconPath,
                appIconStyle = appIconStyle,
                onDone = onBack
            )
        },
        onBack = onBack
    ) {
        // App name field
        if (appNameOption != null) {
            OptionCard(
                OptionHeading(
                    title = stringResource(R.string.settings_advanced_patch_options_custom_branding_app_name),
                    description = rememberTranslated(appNameOption.description),
                    required = appNameOption.required,
                    missing = appNameOption.required && appName.isBlank()
                )
            ) {
                AppTextField(
                    state = rememberSyncedTextFieldState(appName) { appName = it },
                    placeholder = { Text(stringResource(R.string.settings_advanced_patch_options_custom_branding_app_name_hint)) },
                    showClearButton = true
                )
            }
        }

        // App icon style, the icon the patched app is built with
        if (appIconStyles.isNotEmpty()) {
            OptionCard(
                OptionHeading(
                    title = stringResource(R.string.settings_advanced_patch_options_custom_branding_app_icon),
                    description = stringResource(R.string.settings_advanced_patch_options_custom_branding_app_icon_description),
                    required = false,
                    missing = missingCustomIcon
                )
            ) {
                FoldingColumn(spacing = Defaults.SpaceMedium) {
                    DropdownOptionField(
                        value = appIconStyle,
                        presets = appIconStyles,
                        // The patch builds only the icon styles it ships
                        allowCustomValue = false,
                        onValueChange = { appIconStyle = it?.toString().orEmpty() }
                    )

                    FoldingVisibility(visible = missingCustomIcon) {
                        Footnote(
                            text = stringResource(R.string.settings_advanced_patch_options_custom_branding_app_icon_needs_folder),
                            tone = SemanticTone.Error
                        )
                    }
                }
            }
        }

        // Icon folder, with the creator for an icon of one's own
        if (iconOption != null) {
            FolderOptionCard(
                heading = folderHeading(
                    option = iconOption,
                    title = stringResource(R.string.settings_advanced_patch_options_custom_branding_custom_icon),
                    value = iconPath,
                    missing = missingCustomIcon
                ),
                value = iconPath,
                typed = iconOption.explicitKind == ExplicitOptionKind.Folder,
                asset = OptionAsset.Icon,
                packageName = packageName,
                onValueChange = { iconPath = it },
                placeholder = "/storage/emulated/0/icons",
                instructions = getLocalizedOrCustomText(
                    context,
                    iconOption.description,
                    CUSTOM_ICON_INSTRUCTION,
                    R.string.settings_advanced_patch_options_custom_branding_custom_icon_instruction
                )
            )
        }
    }
}

/** The header the app of [packageName] is built with, with the header creator for one of one's own. */
@Composable
fun CustomHeaderScreen(
    packageName: String,
    onBack: () -> Unit,
    viewModel: PatchOptionsViewModel = sharedViewModel()
) {
    val context = LocalContext.current

    var headerPath by rememberSaveable {
        mutableStateOf(viewModel.patchOptionsPrefs.customHeaderPath(packageName).getBlocking())
    }

    val options by viewModel.options.collectAsStateWithLifecycle()
    val customOption = options?.get(packageName)?.header.option(PatchOptionKeys.CUSTOM_HEADER)

    AppOptionsScaffold(
        packageName = packageName,
        title = stringResource(R.string.settings_advanced_patch_options_custom_header),
        loading = options == null,
        hasOptions = customOption != null,
        onSave = { viewModel.saveCustomHeader(packageName, headerPath, onDone = onBack) },
        onBack = onBack
    ) {
        if (customOption != null) {
            FolderOptionCard(
                heading = folderHeading(
                    option = customOption,
                    title = stringResource(R.string.settings_advanced_patch_options_custom_header),
                    value = headerPath
                ),
                value = headerPath,
                typed = customOption.explicitKind == ExplicitOptionKind.Folder,
                asset = OptionAsset.Header,
                packageName = packageName,
                onValueChange = { headerPath = it },
                placeholder = "/storage/emulated/0/header",
                instructions = getLocalizedOrCustomText(
                    context,
                    customOption.description,
                    CUSTOM_HEADER_INSTRUCTION,
                    R.string.settings_advanced_patch_options_custom_header_instruction
                )
            )
        }
    }
}

/**
 * Heading of a folder option kept in settings, which folds its description away as instructions.
 *
 * @param missing Whether the folder is wanted even where the option itself is not required.
 */
private fun folderHeading(option: OptionInfo, title: String, value: String, missing: Boolean = false) =
    OptionHeading(
        title = title,
        description = "",
        required = option.required,
        missing = missing || (option.required && value.isBlank())
    )

/**
 * Page of the options kept in settings for one app, headed by the app as the options edited while
 * patching are, with its options as cards. Saved as a whole rather than one edit at a time, as they
 * are settings the next patch run reads.
 *
 * @param hasOptions Whether the app's patches offer any of the options, which it says instead.
 */
@Composable
private fun AppOptionsScaffold(
    packageName: String,
    title: String,
    loading: Boolean,
    hasOptions: Boolean,
    onSave: () -> Unit,
    onBack: () -> Unit,
    saveEnabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    SubpageScaffold(
        title = title,
        subtitle = KnownApps.getAppName(packageName),
        accentColor = rememberAppColor(packageName),
        alwaysShowBand = true,
        onBack = onBack,
        contentAlignment = if (hasOptions) Alignment.Top else Alignment.CenterVertically,
        loading = loading,
        footer = {
            AppButton(
                text = stringResource(R.string.save),
                icon = MaterialSymbols.Rounded.Save,
                onClick = onSave,
                enabled = saveEnabled && hasOptions,
                modifier = Modifier.fillMaxWidth()
            )
        },
        hideFooterWhileTyping = true,
        // Spaced as the options edited while patching
        spacing = Defaults.SpaceSmall
    ) {
        if (hasOptions) {
            content()
        } else {
            EmptyState(
                message = stringResource(R.string.settings_advanced_patch_options_no_available),
                icon = MaterialSymbols.Rounded.Tune
            )
        }
    }
}
