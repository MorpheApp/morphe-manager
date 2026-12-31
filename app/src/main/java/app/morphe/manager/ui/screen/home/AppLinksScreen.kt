/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.R
import app.morphe.manager.domain.links.AppLinksStatus
import app.morphe.manager.domain.links.LinkSelectionAccess
import app.morphe.manager.ui.model.PatchedApp
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.AppLinksViewModel
import app.morphe.manager.util.openAppOpenByDefaultSettings
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * The web links [app] declares and which of them open in it. Where Shizuku or root lets the manager
 * change that, each link is switched in place. The system screen the user picks them on is offered
 * either way.
 */
@Composable
fun AppLinksScreen(
    app: PatchedApp,
    onBack: () -> Unit,
    viewModel: AppLinksViewModel = koinViewModel { parametersOf(app.packageName) }
) {
    // The system screen is left by coming back here
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }

    val read by viewModel.status.collectAsStateWithLifecycle()
    val access by viewModel.access.collectAsStateWithLifecycle()
    val status = rememberSubject(read, onMissing = onBack) { links -> links.takeIf { it.hasSupportedLinks } }

    PageScaffold(
        header = {
            PageHeader(
                title = app.name,
                subtitle = stringResource(R.string.app_links_title),
                icon = { modifier -> PatchedAppIcon(app, modifier) },
                onBack = onBack
            )
        },
        accentColor = rememberAppColor(app.originalPackageName),
        alwaysShowBand = true,
        footer = status?.let { links ->
            { AppDialogActions(actions = appLinksActions(app.packageName, links, access, viewModel)) }
        }
    ) {
        PageBody(loading = status == null) {
            val links = status ?: return@PageBody
            PageScrollColumn(verticalArrangement = Arrangement.spacedBy(Defaults.SpaceMedium)) {
                AppLinksCard(
                    status = links,
                    pendingDomains = viewModel.pendingDomains,
                    onToggleDomain = viewModel::setSelected.takeIf { access.canChange }
                )
                AppLinksNotes(status = links, access = access)
            }
        }
    }
}

/**
 * What can be done about all links of an app at once: selecting or deselecting them where the
 * manager can, a way to let Shizuku do it while that is all that stands in the way, and the system
 * screen last.
 */
@Composable
private fun appLinksActions(
    packageName: String,
    status: AppLinksStatus,
    access: LinkSelectionAccess,
    viewModel: AppLinksViewModel
): List<DialogAction> {
    val context = LocalContext.current
    val pendingDomains = viewModel.pendingDomains
    // The first one stands out only while no link reaches the app, as a few left out can be on purpose
    val emphasis = if (status.opensInBrowser) DialogActionEmphasis.Auto else DialogActionEmphasis.Outlined

    return buildList {
        if (access.canChange) {
            BulkLinkChange.entries.forEach { bulk ->
                // Offered only while some link would change, and those links are what it marks pending
                val domains = if (bulk.selected) status.unhandledDomains else status.handledDomains
                if (domains.isEmpty()) return@forEach
                val inProgress = pendingDomains.containsAll(domains)
                add(
                    DialogAction(
                        text = stringResource(if (inProgress) bulk.progressLabel else bulk.label),
                        icon = bulk.icon,
                        onClick = {
                            viewModel.setAllSelected(
                                domains = domains.toSet(),
                                selected = bulk.selected,
                                successMessage = bulk.successMessage,
                                failureMessage = bulk.failureMessage
                            )
                        },
                        enabled = pendingDomains.isEmpty(),
                        emphasis = emphasis
                    )
                )
            }
        }
        when (access) {
            LinkSelectionAccess.SHIZUKU_PERMISSION_MISSING -> add(
                DialogAction(
                    text = stringResource(R.string.app_links_allow_shizuku),
                    icon = MaterialSymbols.Rounded.Key,
                    onClick = viewModel::requestShizukuPermission,
                    emphasis = emphasis
                )
            )
            LinkSelectionAccess.SHIZUKU_NOT_RUNNING -> add(
                DialogAction(
                    text = stringResource(R.string.installer_action_open_shizuku),
                    icon = MaterialSymbols.Rounded.Open_in_new.autoMirrored,
                    onClick = viewModel::openShizuku,
                    emphasis = emphasis
                )
            )
            else -> Unit
        }
        add(
            DialogAction(
                text = stringResource(R.string.app_links_open_settings),
                icon = MaterialSymbols.Rounded.Open_in_new.autoMirrored,
                onClick = { context.openAppOpenByDefaultSettings(packageName) },
                emphasis = emphasis
            )
        )
    }
}

/** Selecting or deselecting every web link of an app at once, in the order the page offers them. */
private enum class BulkLinkChange(
    val selected: Boolean,
    @param:StringRes val label: Int,
    @param:StringRes val progressLabel: Int,
    val icon: ImageVector,
    @param:StringRes val successMessage: Int,
    @param:StringRes val failureMessage: Int
) {
    ENABLE(
        selected = true,
        label = R.string.app_links_enable_auto,
        progressLabel = R.string.app_links_enable_auto_in_progress,
        icon = MaterialSymbols.Rounded.Auto_fix_high,
        successMessage = R.string.app_links_repair_success,
        failureMessage = R.string.app_links_repair_failed
    ),
    DISABLE(
        selected = false,
        label = R.string.disable_all,
        progressLabel = R.string.app_links_disable_all_in_progress,
        icon = MaterialSymbols.Rounded.Link_off,
        successMessage = R.string.app_links_disable_success,
        failureMessage = R.string.app_links_disable_failed
    )
}

/**
 * Each link the app declares and whether it opens in the app.
 *
 * @param onToggleDomain Selects or deselects one, null where the manager cannot.
 */
@Composable
private fun AppLinksCard(
    status: AppLinksStatus,
    pendingDomains: Set<String>,
    onToggleDomain: ((domain: String, selected: Boolean) -> Unit)?
) {
    // Looked up once per status rather than per row, as an app can declare hundreds of domains
    val unhandled = remember(status) { status.unhandledDomains.toSet() }
    SurfaceCard(
        cornerRadius = Defaults.CornerLarge,
        showBorder = true,
        borderColor = appAccentBorder(LocalAccent.current),
        color = cardFill(),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            status.domains.forEachIndexed { index, domain ->
                if (index > 0) SettingsDivider()
                val opensInApp = domain !in unhandled
                if (onToggleDomain != null) {
                    val pending = domain in pendingDomains
                    ToggleRow(
                        title = domain,
                        checked = opensInApp,
                        onCheckedChange = { onToggleDomain(domain, it) },
                        enabled = !pending,
                        isLoading = pending,
                        showDivider = false,
                        // With the row's own inset, level with the domains of a row that cannot be changed
                        modifier = Modifier.padding(horizontal = Defaults.SpaceMedium)
                    )
                } else {
                    DomainRow(domain = domain, isEnabled = opensInApp)
                }
            }
        }
    }
}

/** What the links add up to, and what would let Shizuku change them while that is all that stands in the way. */
@Composable
private fun AppLinksNotes(status: AppLinksStatus, access: LinkSelectionAccess) {
    when {
        status.isFullyConfigured -> Footnote(
            text = stringResource(R.string.app_links_all_verified),
            tone = SemanticTone.Success,
            icon = MaterialSymbols.Rounded.Check_circle
        )
        status.opensInBrowser -> Footnote(
            text = stringResource(R.string.app_links_description),
            tone = SemanticTone.Warning,
            icon = MaterialSymbols.Rounded.Link_off
        )
        // Apps declare service domains next to their own, so some left to the browser is a choice
        // the user makes rather than something to fix
        else -> Footnote(
            text = stringResource(R.string.app_links_description),
            icon = MaterialSymbols.Rounded.Link
        )
    }

    val accessHint = when (access) {
        LinkSelectionAccess.SHIZUKU_PERMISSION_MISSING -> R.string.app_links_shizuku_permission_hint
        LinkSelectionAccess.SHIZUKU_NOT_RUNNING -> R.string.app_links_shizuku_not_running_hint
        else -> null
    }
    // Only worth saying while some link still opens in the browser
    if (accessHint != null && status.needsAttention) {
        Footnote(text = stringResource(accessHint), icon = MaterialSymbols.Rounded.Key)
    }
}

@Composable
private fun DomainRow(domain: String, isEnabled: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Defaults.SpaceLarge, vertical = Defaults.SpaceMedium),
        horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = domain,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = stringResource(
                if (isEnabled) R.string.enabled else R.string.disabled
            ),
            style = MaterialTheme.typography.labelSmall,
            color = if (isEnabled) SemanticTone.Success.content else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .clip(RoundedCornerShape(Defaults.CornerMedium))
                .background(
                    if (isEnabled) SemanticTone.Success.container else MaterialTheme.colorScheme.surfaceVariant
                )
                .padding(horizontal = Defaults.SpaceSmall, vertical = 2.dp)
        )
    }
}
