/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.system

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.R
import app.morphe.manager.domain.installer.InstallerManager
import app.morphe.manager.domain.installer.RootInstaller
import app.morphe.manager.domain.installer.SessionInstaller
import app.morphe.manager.domain.installer.ShizukuEnvironment
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.InstallViewModel
import app.morphe.manager.ui.viewmodel.SettingsViewModel
import app.morphe.manager.util.settingsPath
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.koin.compose.koinInject

/** The installer patched apps go through, as a row of a settings group opening its page. */
@Composable
fun InstallerItem(
    settingsViewModel: SettingsViewModel,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val entry by settingsViewModel.preferredInstallerEntry.collectAsStateWithLifecycle()
    val availabilityReasonText = entry.availability.reason?.let { stringResource(it) }

    // Build supporting text from description and availability reason
    val supportingText = remember(entry, availabilityReasonText) {
        buildList {
            if (entry.token is InstallerManager.Token.Component) {
                add(listOfNotNull(entry.label, entry.activityLabel).joinToString(" • "))
            } else {
                entry.description?.takeIf { it.isNotBlank() }?.let { add(it) }
            }
            availabilityReasonText?.let { add(it) }
        }.joinToString("\n")
    }

    SettingsItem(
        onClick = onClick,
        leadingContent = {
            val iconPackageName = entry.iconPackageName
            if (iconPackageName != null) {
                InstallerAppIcon(
                    packageName = iconPackageName,
                    available = entry.availability.available,
                    size = Defaults.IconSize
                )
            } else {
                ThemedIcon(icon = MaterialSymbols.Rounded.Android)
            }
        },
        title = stringResource(R.string.settings_installation),
        subtitle = supportingText.takeIf { it.isNotEmpty() },
        modifier = modifier
    )
}

/** The default installer, as the preference holding it reads now. */
@Composable
internal fun SettingsViewModel.preferredInstallerToken(): InstallerManager.Token {
    val preference by prefs.installerPrimary.getAsState()
    return remember(preference) { parseInstallerToken(preference) }
}

/**
 * The icon of the app behind an installer, dimmed while the installer cannot be used.
 *
 * @param size As wide as what leads the rows or cards next to it, so their titles line up.
 */
@Composable
private fun InstallerAppIcon(packageName: String, available: Boolean, size: Dp) {
    AppIcon(
        packageName = packageName,
        contentDescription = null,
        modifier = Modifier
            .size(size)
            .alpha(if (available) 1f else 0.4f)
    )
}

/**
 * The installers to pick from, with Play Store mode for one that offers it. [selected] is the
 * installer in full, Play Store mode included, and so is what [onSelect] hands back. Each part
 * stands as a block of its own in what holds it, as the rows of a settings page do.
 */
@Composable
internal fun InstallerChoice(
    options: List<InstallerManager.Entry>,
    selected: InstallerManager.Token,
    onSelect: (InstallerManager.Token) -> Unit,
    onOpenShizuku: (() -> Boolean)?,
    shizukuStatus: Flow<SessionInstaller.ShizukuStatus>?,
    onRequestShizukuPermission: (() -> Boolean)?
) {
    val shizukuPromptReasons = remember {
        setOf(
            R.string.installer_status_shizuku_not_running,
            R.string.installer_status_shizuku_permission
        )
    }

    // One block per app, as a single app can offer several activities to install with
    val optionsByApp = remember(options) {
        options.filterNot { it.token.isPlayStoreVariant }
            .groupBy { (it.token as? InstallerManager.Token.Component)?.componentName?.packageName ?: it.token }
    }
    val selectedToken = selected.withoutPlayStore
    val installAsPlayStore = selected.isPlayStoreVariant
    var pendingPlayStoreSelection by remember { mutableStateOf<InstallerManager.Token?>(null) }
    val select: (InstallerManager.Token) -> Unit = { token ->
        if (token.isPlayStoreVariant && !installAsPlayStore) {
            pendingPlayStoreSelection = token
        } else {
            onSelect(token)
        }
    }
    var showShizukuStatus by remember { mutableStateOf(false) }

    // Followed only while Shizuku is the installer picked, the one its card and dialog speak of,
    // and null again once it is not
    val watchesShizuku = selectedToken.usesShizuku || showShizukuStatus
    val inlineShizukuStatus = remember(shizukuStatus, watchesShizuku) {
        shizukuStatus?.takeIf { watchesShizuku } ?: flowOf(null)
    }.collectAsStateWithLifecycle(initialValue = null).value

    SettingsGroup {
        optionsByApp.forEach { (app, appOptions) ->
            if (appOptions.size > 1) {
                key(app) {
                    InstallerActivitiesItem(options = appOptions, selected = selectedToken, onSelect = select)
                }
                return@forEach
            }
            val option = appOptions.single()
            val isSelected = selectedToken == option.token
            val isShizukuOption = option.token.usesShizuku
            val showShizukuAction = isShizukuOption &&
                    option.availability.reason in shizukuPromptReasons &&
                    onOpenShizuku != null

            val shizukuFooterText = if (isSelected &&
                isShizukuOption &&
                inlineShizukuStatus != null &&
                !inlineShizukuStatus.availability.available
            ) {
                inlineShizukuStatus.availability.reason?.let { stringResource(it) }
                    ?: stringResource(R.string.installer_shizuku_status_issue)
            } else null

            val showStatusAction =
                isSelected && isShizukuOption && shizukuStatus != null
            val openLabel = stringResource(R.string.installer_action_open_shizuku)
            val statusLabel = stringResource(R.string.installer_shizuku_status_action)

            SearchableSetting(listOf(option.label, option.description)) {
                InstallerOptionItem(
                    option = option,
                    selected = isSelected,
                    // Play Store mode carries over to another installer that offers it
                    onSelect = { select(option.token.withPlayStoreMode(installAsPlayStore)) },
                    footerText = shizukuFooterText,
                    // Shizuku's fixes sit in its own card, under what is wrong with it
                    footerActions = listOfNotNull(
                        CardAction(
                            icon = MaterialSymbols.Rounded.Open_in_new.autoMirrored,
                            label = openLabel,
                            onClick = { runCatching { onOpenShizuku?.invoke() } },
                            primary = true
                        ).takeIf { showShizukuAction },
                        CardAction(
                            icon = MaterialSymbols.Rounded.Info,
                            label = statusLabel,
                            onClick = { showShizukuStatus = true }
                        ).takeIf { showStatusAction }
                    )
                )
            }
        }
    }

    val showPlayStoreToggle = selectedToken.playStoreVariant.let { variant ->
        variant != null && options.any { it.token == variant }
    }
    FoldingVisibility(visible = showPlayStoreToggle) {
        SettingsGroup {
            SettingsSwitchItem(
                checked = installAsPlayStore,
                onToggle = { select(selectedToken.withPlayStoreMode(!installAsPlayStore)) },
                leadingContent = { ThemedIcon(icon = MaterialSymbols.Rounded.Storefront, size = 28.dp) },
                title = stringResource(R.string.installer_play_store_mode),
                subtitle = stringResource(R.string.installer_play_store_mode_description)
            )
        }
    }

    DialogHost(target = pendingPlayStoreSelection) { token ->
        ConfirmDialog(
            title = stringResource(R.string.installer_play_store_warning_title),
            message = stringResource(R.string.installer_play_store_warning_message),
            primaryText = stringResource(R.string.installer_play_store_warning_continue),
            isPrimaryDestructive = false,
            // A risk the user can avoid by turning off updates, not a failure
            notice = stringResource(R.string.installer_play_store_warning_risk),
            onConfirm = {
                pendingPlayStoreSelection = null
                onSelect(token)
            },
            onDismiss = { pendingPlayStoreSelection = null }
        )
    }

    DialogHost(visible = showShizukuStatus) {
        ShizukuStatusDialog(
            status = inlineShizukuStatus,
            onOpenShizuku = onOpenShizuku,
            onRequestPermission = onRequestShizukuPermission,
            onDismiss = { showShizukuStatus = false }
        )
    }
}

/**
 * Dialog for picking the installer a single install goes through, the default one preselected.
 */
@Composable
fun DialogHostScope.InstallerSelectionDialog(
    options: List<InstallerManager.Entry>,
    selected: InstallerManager.Token,
    onDismiss: () -> Unit,
    onConfirm: (InstallerManager.Token) -> Unit,
    onOpenShizuku: (() -> Boolean)?,
    shizukuStatus: Flow<SessionInstaller.ShizukuStatus>? = null,
    onRequestShizukuPermission: (() -> Boolean)? = null
) {
    var choice by remember(selected) { mutableStateOf(selected) }

    // Ensure valid selection when options change
    LaunchedEffect(options, selected) {
        // Not yet read, which says nothing about the installer picked
        if (options.isEmpty()) return@LaunchedEffect
        val visibleOptions = options.filterNot { it.token.isPlayStoreVariant }
        val tokens = visibleOptions.map { it.token }
        if (choice.withoutPlayStore !in tokens) {
            choice = visibleOptions.firstOrNull { it.availability.available }?.token
                ?: tokens.firstOrNull()
                        ?: selected.withoutPlayStore
        }
    }

    val confirmEnabled = (options.find { it.token == choice }
        ?: options.find { it.token == choice.withoutPlayStore })?.availability?.available != false

    AppDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.installer_title),
        footer = {
            AppDialogButtonRow(
                primaryText = stringResource(R.string.confirm),
                onPrimaryClick = { onConfirm(choice) },
                primaryEnabled = confirmEnabled,
                secondaryText = stringResource(android.R.string.cancel),
                onSecondaryClick = onDismiss
            )
        },
    ) {
        FoldingColumn(spacing = Defaults.SpaceMedium, modifier = Modifier.fillMaxWidth()) {
            InstallerChoice(
                options = options,
                selected = choice,
                onSelect = { choice = it },
                onOpenShizuku = onOpenShizuku,
                shizukuStatus = shizukuStatus,
                onRequestShizukuPermission = onRequestShizukuPermission
            )
        }
    }
}

private fun InstallerManager.Token.withPlayStoreMode(enabled: Boolean): InstallerManager.Token =
    if (enabled) playStoreVariant ?: this else this

/** [RootInstaller.mayHideModuleMounts], false until it is known. */
@Composable
internal fun rememberModuleUnmountRisk(): Boolean {
    val rootInstaller: RootInstaller = koinInject()
    val hasRisk by produceState(false) { value = rootInstaller.mayHideModuleMounts() }
    return hasRisk
}

/** The warning of [rememberModuleUnmountRisk], under a mount offered in a dialog. */
@Composable
private fun ModuleUnmountNotice() {
    FoldingVisibility(visible = rememberModuleUnmountRisk()) {
        Footnote(
            text = stringResource(R.string.root_mount_module_unmount_warning),
            tone = SemanticTone.Warning
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DialogHostScope.ShizukuStatusDialog(
    /** Null until first read. */
    status: SessionInstaller.ShizukuStatus?,
    onOpenShizuku: (() -> Boolean)?,
    onRequestPermission: (() -> Boolean)?,
    onDismiss: () -> Unit
) {
    val issueText = status?.availability?.reason?.let { stringResource(it) }

    AppDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.installer_shizuku_status_title),
        footer = {
            AppDialogActions(
                actions = buildList {
                    if (status != null &&
                        status.installed &&
                        status.running &&
                        !status.permissionGranted &&
                        onRequestPermission != null
                    ) {
                        add(
                            DialogAction(
                                text = stringResource(R.string.installer_shizuku_request_permission),
                                onClick = { runCatching { onRequestPermission.invoke() } },
                                icon = MaterialSymbols.Rounded.Key
                            )
                        )
                    }

                    if (onOpenShizuku != null) {
                        add(
                            DialogAction(
                                text = stringResource(R.string.installer_action_open_shizuku),
                                onClick = { runCatching { onOpenShizuku.invoke() } },
                                icon = MaterialSymbols.Rounded.Open_in_new.autoMirrored,
                                emphasis = DialogActionEmphasis.Outlined
                            )
                        )
                    }

                    add(
                        DialogAction(
                            text = stringResource(R.string.close),
                            onClick = onDismiss,
                            emphasis = DialogActionEmphasis.Outlined
                        )
                    )
                },
                layout = DialogButtonLayout.Vertical
            )
        }
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Defaults.SpaceMedium)
        ) {
            if (status != null) {
                Notice(
                    text = if (status.availability.available) {
                        stringResource(R.string.installer_shizuku_status_ready)
                    } else {
                        stringResource(R.string.installer_shizuku_status_issue)
                    },
                    tone = if (status.availability.available) SemanticTone.Success else SemanticTone.Warning,
                    icon = if (status.availability.available) MaterialSymbols.Rounded.Check_circle else MaterialSymbols.Rounded.Warning
                )

                if (issueText != null) {
                    Footnote(
                        text = issueText,
                        tone = SemanticTone.Primary
                    )
                }

                if (status.installed) {
                    InfoPanel {
                        InfoRow(
                            icon = MaterialSymbols.Rounded.Tune,
                            label = stringResource(R.string.installer_shizuku_status_mode),
                            value = when (status.flavor) {
                                ShizukuEnvironment.Flavor.Shizuku -> stringResource(R.string.home_app_info_install_type_shizuku)
                                ShizukuEnvironment.Flavor.ShizukuPlus -> "Shizuku+"
                                ShizukuEnvironment.Flavor.Sui -> "Sui"
                            }
                        )
                        SettingsDivider()
                        InfoRow(
                            icon = MaterialSymbols.Rounded.Verified,
                            label = stringResource(R.string.installer_shizuku_status_supported),
                            value = statusYesNo(status.supported)
                        )
                        SettingsDivider()
                        InfoRow(
                            icon = MaterialSymbols.Rounded.Play_circle,
                            label = stringResource(R.string.installer_shizuku_status_running),
                            value = statusYesNo(status.running)
                        )
                        SettingsDivider()
                        InfoRow(
                            icon = MaterialSymbols.Rounded.Key,
                            label = stringResource(R.string.installer_shizuku_status_permission),
                            value = if (status.permissionGranted) {
                                stringResource(R.string.installer_shizuku_status_granted)
                            } else {
                                stringResource(R.string.installer_shizuku_status_missing)
                            }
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
            } else {
                LoadingIndicator(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(Defaults.SpaceLarge)
                )
            }
        }
    }
}

@Composable
private fun statusYesNo(value: Boolean): String =
    if (value) {
        stringResource(R.string.yes)
    } else {
        stringResource(R.string.no)
    }

/**
 * An app offering several activities to install with, as a row unfolding them. It never picks one by
 * itself, as nothing tells which of them installs, and names the picked one while folded.
 */
@Composable
private fun InstallerActivitiesItem(
    options: List<InstallerManager.Entry>,
    selected: InstallerManager.Token,
    onSelect: (InstallerManager.Token) -> Unit
) {
    val app = options.first()
    val picked = options.find { it.token == selected }
    var unfolded by rememberSaveable { mutableStateOf(false) }
    // A search looks through the activities too, so it shows the ones it found
    val expanded = unfolded || LocalSettingsSearch.current?.isActive == true
    val activities = remember(options) {
        val namesakes = options.groupingBy { it.activityLabel }.eachCount()
        options.map { option ->
            val component = (option.token as? InstallerManager.Token.Component)?.componentName
            option.copy(
                label = option.activityLabel ?: option.label,
                // The app's row already says the rest
                description = component?.shortClassName?.takeIf { namesakes.getValue(option.activityLabel) > 1 },
                iconPackageName = null
            )
        }
    }

    SearchableSetting(listOf(app.label, app.description) + options.map { it.activityLabel }) {
        RadioSelectionCard(
            // Unfolded, the picked activity carries the mark itself
            selected = picked != null && !expanded,
            onSelect = { unfolded = !unfolded },
            role = Role.Button,
            stateDescription = stringResource(if (expanded) R.string.expanded else R.string.collapsed),
            leadingContent = app.iconPackageName?.let { iconPackageName ->
                { InstallerAppIcon(packageName = iconPackageName, available = true, size = SelectionMarkSize) }
            }
        ) {
            IconTextRow(
                modifier = Modifier.weight(1f),
                leadingContent = null,
                title = app.label,
                description = picked?.activityLabel ?: app.description,
                trailingContent = { ExpandChevron(expanded = expanded) }
            )
        }
    }
    FoldingVisibility(visible = expanded) {
        // Set in from the app's row, so they read as its own rather than as the next installers
        Column(modifier = Modifier.padding(start = Defaults.SpaceLarge)) {
            activities.forEach { activity ->
                SearchableSetting(listOf(app.label, app.description, activity.label)) {
                    InstallerOptionItem(
                        option = activity,
                        selected = activity.token == selected,
                        onSelect = {
                            onSelect(activity.token)
                            unfolded = false
                        }
                    )
                }
            }
        }
    }
}

/**
 * Single installer option item in dialog.
 */
@Composable
private fun InstallerOptionItem(
    option: InstallerManager.Entry,
    selected: Boolean,
    onSelect: () -> Unit,
    footerText: String? = null,
    footerActions: List<CardAction> = emptyList()
) {
    val colors = MaterialTheme.colorScheme
    val enabled = option.availability.available

    // Build description with availability reason for disabled items
    val description = remember(option) {
        option.description?.takeIf { it.isNotBlank() }
    }

    val reasonResId = option.availability.reason
    val reasonText = if (!enabled && reasonResId != null) stringResource(reasonResId) else null

    val selectionState = stringResource(if (selected) R.string.state_selected else R.string.state_not_selected)
    val stateDescription = if (enabled) selectionState else "$selectionState, ${stringResource(R.string.disabled)}"

    RadioSelectionCard(
        selected = selected,
        onSelect = onSelect,
        enabled = enabled,
        hasWarning = footerText != null,
        stateDescription = stateDescription,
        // Bare in place of the selection mark, as the card's own border already marks the pick
        leadingContent = option.iconPackageName?.let { iconPackageName ->
            { InstallerAppIcon(packageName = iconPackageName, available = enabled, size = SelectionMarkSize) }
        },
        footerContent = if (reasonText != null || footerText != null || footerActions.isNotEmpty()) {
            {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)
                ) {
                    (reasonText ?: footerText)?.let { text ->
                        val tint = if (footerText != null) {
                            SemanticTone.Warning.content
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceExtraSmall),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = MaterialSymbols.Rounded.Warning,
                                contentDescription = null,
                                tint = tint,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = text,
                                style = MaterialTheme.typography.labelSmall,
                                color = tint
                            )
                        }
                    }
                    if (footerActions.isNotEmpty()) CardActionRow(actions = footerActions)
                }
            }
        } else null
    ) {
        IconTextRow(
            modifier = Modifier.weight(1f),
            leadingContent = null,
            title = option.label,
            description = description,
            titleColor = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = 0.38f),
            descriptionColor = if (enabled) colors.onSurfaceVariant else colors.onSurfaceVariant.copy(alpha = 0.38f),
            trailingContent = null
        )
    }
}

/**
 * Dialog shown when user's preferred installer (Shizuku/Root) is unavailable.
 */
@Composable
fun DialogHostScope.InstallerUnavailableDialog(
    state: InstallViewModel.InstallerUnavailableState,
    onOpenApp: () -> Unit,
    onRetry: () -> Unit,
    onChooseAnother: () -> Unit,
    onDismiss: () -> Unit
) {
    val installerName = when (state.installerToken) {
        InstallerManager.Token.Shizuku -> stringResource(R.string.home_app_info_install_type_shizuku)
        InstallerManager.Token.ShizukuPlayStore -> stringResource(R.string.home_app_info_install_type_shizuku_play_store)
        InstallerManager.Token.Root -> stringResource(R.string.home_app_info_install_type_root)
        InstallerManager.Token.RootPlayStore -> stringResource(R.string.home_app_info_install_type_root_play_store)
        else -> stringResource(R.string.home_app_info_install_type_system_installer)
    }

    val reasonText = state.reason?.let { stringResource(it) }

    AppDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.installer_unavailable_title, installerName),
        description = stringResource(R.string.installer_unavailable_message, installerName),
        footer = {
            AppDialogActions(
                actions = buildList {
                    // Primary action - Retry
                    add(
                        DialogAction(
                            text = stringResource(R.string.retry),
                            onClick = onRetry
                        )
                    )

                    // Secondary action - Open app (if available)
                    if (state.canOpenApp) {
                        add(
                            DialogAction(
                                text = when (state.installerToken) {
                                    InstallerManager.Token.Shizuku -> stringResource(R.string.installer_action_open_shizuku)
                                    InstallerManager.Token.ShizukuPlayStore -> stringResource(R.string.installer_action_open_shizuku)
                                    else -> stringResource(R.string.open)
                                },
                                onClick = onOpenApp,
                                emphasis = DialogActionEmphasis.Filled
                            )
                        )
                    }

                    // Any other installer for this install, the standard one among them
                    add(
                        DialogAction(
                            text = stringResource(R.string.installer_choose_another),
                            onClick = onChooseAnother
                        )
                    )

                    // Cancel
                    add(
                        DialogAction(
                            text = stringResource(android.R.string.cancel),
                            onClick = onDismiss
                        )
                    )
                },
                layout = DialogButtonLayout.Vertical
            )
        }
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Defaults.SpaceLarge)
        ) {
            // Error reason badge
            if (reasonText != null) {
                Notice(
                    text = reasonText,
                    tone = SemanticTone.Error,
                    icon = MaterialSymbols.Rounded.Warning
                )
            }

            // Shizuku-specific hint
            if (state.canOpenApp && state.installerToken.usesShizuku) {
                Footnote(
                    text = stringResource(R.string.installer_unavailable_shizuku_hint),
                    tone = SemanticTone.Primary
                )
            }
        }
    }
}

/**
 * Dialog shown to root device users before patching to choose between root mount mode and
 * standard install mode.
 *
 * The patch mode is the install target patches declare their availability against, so it decides
 * which of them can run at all:
 * - **Root Mount** replaces the stock APK in-place via bind-mount, so the original Google services
 *   remain available and patches that bridge them declare themselves unavailable here.
 * - **Standard Install** produces a separate app, where those same patches are required instead.
 *
 * Because of this, the choice cannot be deferred to after patching. The user must decide now so
 * the correct set of patches is applied.
 */
@Composable
fun DialogHostScope.PrePatchInstallerDialog(
    packageName: String?,
    onSelectMount: () -> Unit,
    onSelectStandard: () -> Unit,
    onDismiss: () -> Unit,
    // The hint names the setting that raises the dialog, which is not what opened it everywhere
    showPromptHint: Boolean = true
) {
    AppDialog(
        onDismissRequest = onDismiss,
        accentColor = rememberAppColor(packageName),
        title = stringResource(R.string.root_pre_patch_installer_title),
        description = stringResource(R.string.root_pre_patch_installer_description),
        footer = {
            AppDialogOutlinedButton(
                text = stringResource(android.R.string.cancel),
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            )
        }
    ) {
        FoldingColumn(spacing = Defaults.SpaceLarge, modifier = Modifier.fillMaxWidth()) {
            SettingsGroup {
                SettingsItem(
                    onClick = onSelectMount,
                    icon = MaterialSymbols.Rounded.Link,
                    title = stringResource(R.string.root_pre_patch_installer_mount_title),
                    subtitle = stringResource(R.string.root_pre_patch_installer_mount_description)
                )
                SettingsItem(
                    onClick = onSelectStandard,
                    icon = MaterialSymbols.Rounded.Install_mobile,
                    title = stringResource(R.string.root_pre_patch_installer_standard_title),
                    subtitle = stringResource(R.string.root_pre_patch_installer_standard_description)
                )
            }

            ModuleUnmountNotice()

            // Info hint
            if (showPromptHint) {
                Footnote(
                    text = stringResource(
                        R.string.root_pre_patch_installer_hint,
                        settingsPath(R.string.settings_installation, R.string.settings_section_patch_mode),
                        stringResource(R.string.settings_patch_mode_ask)
                    ),
                    tone = SemanticTone.Primary
                )
            }
        }
    }
}
