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
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.DhizukuViewModel
import app.morphe.manager.ui.viewmodel.SettingsViewModel
import app.morphe.manager.ui.viewmodel.ShizukuViewModel
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import org.koin.androidx.compose.koinViewModel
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
 *
 * @param onOpenShizukuStatus Opens what stands between Shizuku and an install, see [ShizukuStatusScreen].
 */
@Composable
internal fun InstallerChoice(
    options: List<InstallerManager.Entry>,
    selected: InstallerManager.Token,
    onSelect: (InstallerManager.Token) -> Unit,
    onOpenShizukuStatus: () -> Unit,
    shizuku: ShizukuViewModel = koinViewModel(),
    dhizuku: DhizukuViewModel = koinViewModel()
) {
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
    val shizukuStatus = shizuku.statusFor(selectedToken)
    val dhizukuStatus = dhizuku.statusFor(selectedToken)

    SettingsGroup {
        optionsByApp.forEach { [app, appOptions] ->
            if (appOptions.size > 1) {
                key(app) {
                    InstallerActivitiesItem(options = appOptions, selected = selectedToken, onSelect = select)
                }
                return@forEach
            }
            val option = appOptions.single()
            val isSelected = selectedToken == option.token
            val isSelectedShizuku = isSelected && option.token.usesShizuku
            // The entry only tells whether Shizuku is installed, its status tells the rest
            val shizukuIssue = shizukuStatus?.takeIf { isSelectedShizuku && !it.availability.available }
            val shizukuFooterText = shizukuIssue?.let {
                stringResource(it.availability.reason ?: R.string.installer_shizuku_status_issue)
            }
            // Its app starts the server and grants access, but can't replace a version too old
            val showShizukuAction = shizukuIssue?.supported == true
            // The same goes for Dhizuku, which is activated in its app and can also be set there to
            // turn down requests for access without showing them
            val dhizukuIssue = dhizukuStatus?.takeIf {
                isSelected && option.token == InstallerManager.Token.Dhizuku && !it.availability.available
            }
            val dhizukuFooterText = dhizukuIssue?.availability?.reason?.let { stringResource(it) }
            val grantLabel = stringResource(R.string.installer_shizuku_request_permission)
            val openDhizukuLabel = stringResource(R.string.installer_action_open_dhizuku)
            val openLabel = stringResource(R.string.installer_action_open_shizuku)
            val statusLabel = stringResource(R.string.installer_shizuku_status_action)

            SearchableSetting(listOf(option.label, option.description)) {
                InstallerOptionItem(
                    option = option,
                    selected = isSelected,
                    // Play Store mode carries over to another installer that offers it
                    onSelect = { select(option.token.withPlayStoreMode(installAsPlayStore)) },
                    footerText = shizukuFooterText ?: dhizukuFooterText,
                    // The fixes sit in the installer's own card, under what is wrong with it
                    footerActions = listOfNotNull(
                        CardAction(
                            icon = MaterialSymbols.Rounded.Open_in_new.autoMirrored,
                            label = openLabel,
                            onClick = shizuku::openApp,
                            primary = true
                        ).takeIf { showShizukuAction },
                        CardAction(
                            icon = MaterialSymbols.Rounded.Info,
                            label = statusLabel,
                            onClick = onOpenShizukuStatus
                        ).takeIf { isSelectedShizuku },
                        CardAction(
                            icon = MaterialSymbols.Rounded.Key,
                            label = grantLabel,
                            onClick = dhizuku::requestPermission,
                            primary = true
                        ).takeIf { dhizukuIssue?.active == true },
                        CardAction(
                            icon = MaterialSymbols.Rounded.Open_in_new.autoMirrored,
                            label = openDhizukuLabel,
                            onClick = dhizuku::openApp,
                            primary = dhizukuIssue?.active != true
                        ).takeIf { dhizukuIssue?.installed == true }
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

    pendingPlayStoreSelection?.let { token ->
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

/** One installer of an [InstallerChoice]. */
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
            titleColor = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = Defaults.DISABLED_ALPHA),
            descriptionColor = if (enabled) colors.onSurfaceVariant else colors.onSurfaceVariant.copy(alpha = Defaults.DISABLED_ALPHA),
            trailingContent = null
        )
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
fun PrePatchInstallerDialog(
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
            DismissFooter(onDismiss = onDismiss, text = stringResource(android.R.string.cancel))
        }
    ) {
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
