/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.sources

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.morphe.manager.BuildConfig
import app.morphe.manager.R
import app.morphe.manager.domain.bundles.*
import app.morphe.manager.domain.bundles.PatchBundleSource.Extensions.awaitsDownload
import app.morphe.manager.domain.bundles.PatchBundleSource.Extensions.isDefault
import app.morphe.manager.domain.bundles.PatchBundleSource.Extensions.isHeldBack
import app.morphe.manager.domain.bundles.PatchBundleSource.Extensions.sourceType
import app.morphe.manager.domain.bundles.PatchBundleSource.Extensions.usesPrerelease
import app.morphe.manager.domain.repository.BlocklistRepository
import app.morphe.manager.patcher.patch.PatchBundleIncompleteException
import app.morphe.manager.ui.screen.home.*
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.theme.compositeOpaqueOver
import app.morphe.manager.ui.theme.darken
import app.morphe.manager.ui.viewmodel.SourceAppCount
import app.morphe.manager.ui.viewmodel.SourceSearchMatches
import app.morphe.manager.util.*
import app.morphe.patcher.currentPatcherVersion
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/** What a source card reports about its source, beyond the source itself. */
internal data class SourceCardInfo(
    val patchCount: Int,
    /** What the page's search finds in the source, or null while it finds nothing there. */
    val searchMatches: SourceSearchMatches?,
    val appCount: SourceAppCount,
    val isUpdating: Boolean,
    val metadataFetchError: Throwable?,
    val blockedInfo: BlocklistRepository.BlockedEntry?,
    val useExperimentalVersions: Boolean
)

/**
 * What a source card's controls do. A null toggle, [onShare], [onExport] or [onChangeLink] leaves
 * its control out.
 */
internal class SourceCardActions(
    val onPatchesClick: () -> Unit,
    val onAppsClick: () -> Unit,
    val onVersionClick: () -> Unit,
    val onOutdatedManagerClick: () -> Unit,
    val onReviewSigningKey: () -> Unit,
    val onChangeLink: (() -> Unit)?,
    val onOpenInBrowser: () -> Unit,
    val onReportIssue: () -> Unit,
    val onShare: (() -> Unit)?,
    val onExport: (() -> Unit)?,
    val onPrereleasesToggle: ((Boolean) -> Unit)?,
    val onExperimentalVersionsToggle: ((Boolean) -> Unit)?,
    val onDisable: () -> Unit,
    val onUpdate: () -> Unit,
    val onRename: () -> Unit,
    val onDelete: () -> Unit
)

/** How far a folded card of a source switched off fades back from the ones that are on. */
private const val DISABLED_CARD_ALPHA = 0.5f

/**
 * How far a source's color is taken down for its card. It comes off the source's icon at full
 * strength, where an app's is picked for a card to begin with.
 */
private const val SOURCE_CARD_COLOR_DEPTH = 0.35f

/**
 * Card for individual bundle management.
 *
 * @param onHeaderClick What a tap on the header does, folding the card or picking it, or null
 *   while it does nothing.
 * @param onLongClick Starts or adds to a selection, or null while there is none to make.
 * @param dragHandleModifier Set while the sources are being reordered, which a handle takes the
 *   header's end for.
 * @param onMove Moves the source by that many places, set while reordering, for a screen reader
 *   to do without the drag.
 */
@Composable
internal fun BundleManagementCard(
    bundle: PatchBundleSource,
    info: SourceCardInfo,
    actions: SourceCardActions,
    expanded: Boolean,
    onHeaderClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    forceExpanded: Boolean = false,
    isDragging: Boolean = false,
    dragHandleModifier: Modifier? = null,
    onMove: ((Int) -> Unit)? = null,
    // Set on the card the tour points into
    tour: OnboardingState? = null
) {
    // Localized strings for accessibility
    val expandedState = stringResource(R.string.expanded)
    val collapsedState = stringResource(R.string.collapsed)
    val enabledState = stringResource(R.string.enabled)
    val disabledState = stringResource(R.string.disabled)
    val openInBrowser = stringResource(R.string.sources_management_open_in_browser)
    val reportIssue = stringResource(R.string.sources_management_report_issue)
    val share = stringResource(R.string.share)
    val exportPatches = stringResource(R.string.sources_management_export_patches)
    val copy = stringResource(R.string.copy)
    val copyToClipboard = rememberCopyToClipboard()
    // The badge leads to the list holding what it counts, the apps when the search names any
    val matchedApps = (info.searchMatches?.apps ?: 0) > 0
    val searchMatchesLabel = stringResource(if (matchedApps) R.string.sources_apps else R.string.patches)
    val onShowSearchMatches = if (matchedApps) actions.onAppsClick else actions.onPatchesClick
    val selectLabel = stringResource(R.string.accessibility_select_source)
    val moveUpLabel = stringResource(R.string.accessibility_move_up)
    val moveDownLabel = stringResource(R.string.accessibility_move_down)

    val isBlocked = info.blockedInfo != null
    val isEnabled = bundle.enabled && !isBlocked
    val isMissing = bundle.state is PatchBundleSource.State.Missing
    val awaitsDownload = bundle.awaitsDownload(info.metadataFetchError)
    val isUnavailable = info.metadataFetchError != null || isMissing && !awaitsDownload
    val signingKeyChanged = info.metadataFetchError is PatchBundleSignerChangedException
    val releaseIncomplete = info.metadataFetchError is PatchBundleIncompleteException

    val problem = sourceProblem(bundle, isBlocked, signingKeyChanged, releaseIncomplete, awaitsDownload, isUnavailable)

    // A glass card like an app's on the home screen, in one color rather than a gradient: the
    // source's own while it works, after the card colors the appearance settings pick, the
    // problem's while it does not, and none once switched off. A problem fills the card with its
    // tone's container, the shade the theme pairs with surfaces rather than with text
    val accentColor = usableAppAccent(rememberBundleAccent(bundle).takeIf { isEnabled && problem == null })
    val baseStyle = glassCardStyle()
    val problemFill = problem?.tone?.container
    val tint = when {
        problemFill != null -> problemFill
        isEnabled -> baseStyle.flatColor(accentColor?.darken(SOURCE_CARD_COLOR_DEPTH))
        else -> null
    }
    val cardStyle = baseStyle.onFill(tint)
    // A container is already the shade meant to lie under content, and see-through it washes out
    // on a light background, so a problem's is laid down whole rather than as glass
    val cardColor = problemFill?.takeUnless { cardStyle.monochrome } ?: cardStyle.flatFill(tint)
    val animatedColor by animateColorAsState(cardColor, label = "bundle_card_color")
    // The color stays on the header, laid down opaque as it shows over the page, and the card
    // under it is plain, where the panels and controls opening in it were drawn to stand out. The
    // plain fill is the card's own rather than the opening body's, which fades in while the card
    // is already growing and would let the color through until it had
    val headerColor = animatedColor.compositeOpaqueOver(MaterialTheme.colorScheme.background)
    val bodyColor = cardFill()
    // The edge as it shows along the header, so it runs on past the body in the same color
    val edgeColor = cardStyle.flatEdgeColor.compositeOpaqueOver(headerColor)

    // A source switched off steps back from the list, and comes forward again while opened to be
    // worked on, which its switch back on is part of
    val cardAlpha by animateFloatAsState(
        targetValue = if (!bundle.enabled && !expanded) DISABLED_CARD_ALPHA else 1f,
        label = "bundle_card_alpha"
    )

    // Whether a tap on the header folds the card, rather than picks it or does nothing mid-reorder
    val folds = !forceExpanded && !isSelectionMode && dragHandleModifier == null
    val headerInteraction = remember { MutableInteractionSource() }

    val scale by animateFloatAsState(
        targetValue = if (isDragging) 1.03f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "bundle_card_scale"
    )

    SelectableCard(
        modifier = modifier,
        isSelected = isSelected,
        isSelectionMode = isSelectionMode
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { scaleX = scale; scaleY = scale; alpha = cardAlpha },
            shape = RoundedCornerShape(cardStyle.cardRadius),
            color = bodyColor,
            // The header draws in the card style's colors, and the body on its plain fill
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = CardBorder.of(edgeColor)
        ) {
            ProvideCardAccent(accentColor, bodyColor) {
                // Build content description
                val contentDesc = remember(bundle.displayTitle, isEnabled, expanded, folds) {
                    buildString {
                        append(bundle.displayTitle)
                        append(", ")
                        if (isEnabled) {
                            append(enabledState)
                        } else {
                            append(disabledState)
                        }
                        if (folds) {
                            append(", ")
                            append(if (expanded) expandedState else collapsedState)
                        }
                    }
                }

                Column {
                    // Click target only on the header so expanded children stay independently focusable for screen readers
                    // What the header holds keeps apart from the header's own fill rather than the body's
                    CompositionLocalProvider(LocalCardBackground provides headerColor) {
                        BundleCardHeader(
                            bundle = bundle,
                            cardStyle = cardStyle,
                            expanded = expanded,
                            showChevron = !forceExpanded,
                            selected = isSelected.takeIf { isSelectionMode },
                            dragHandleModifier = dragHandleModifier,
                            enabled = isEnabled,
                            metadataFetchError = info.metadataFetchError,
                            problem = problem,
                            blockedInfo = info.blockedInfo,
                            searchMatches = info.searchMatches,
                            onShowSearchMatches = onShowSearchMatches,
                            modifier = Modifier
                                .background(headerColor)
                                .padding(horizontal = cardStyle.contentPadding)
                                .then(
                                    if (onHeaderClick != null || onLongClick != null) {
                                        Modifier.combinedClickable(
                                            // The card answers a tap by folding
                                            indication = shapedIndication(
                                                RoundedCornerShape(Defaults.CornerMedium),
                                                press = false
                                            ),
                                            interactionSource = headerInteraction,
                                            onClick = { onHeaderClick?.invoke() },
                                            onLongClick = onLongClick
                                        )
                                    } else {
                                        Modifier
                                    }
                                )
                                .semantics(mergeDescendants = true) {
                                    if (isSelectionMode) {
                                        selected = isSelected
                                    } else if (folds) {
                                        role = Role.Button
                                        stateDescription = if (expanded) expandedState else collapsedState
                                    }
                                    this.contentDescription = contentDesc
                                    customActions = buildList {
                                        // The match badge is a tap target the merged node swallows otherwise
                                        if (info.searchMatches != null) {
                                            add(CustomAccessibilityAction(searchMatchesLabel) { onShowSearchMatches(); true })
                                        }
                                        // A long press is the only way into a selection, which a
                                        // screen reader cannot announce on its own
                                        if (onLongClick != null && !isSelectionMode) {
                                            add(CustomAccessibilityAction(selectLabel) { onLongClick(); true })
                                        }
                                        if (onMove != null) {
                                            add(CustomAccessibilityAction(moveUpLabel) { onMove(-1); true })
                                            add(CustomAccessibilityAction(moveDownLabel) { onMove(1); true })
                                        }
                                    }
                                }
                        )
                    }

                    // Expanded content
                    ListRowFold(visible = expanded) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(cardStyle.contentPadding),
                            verticalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)
                        ) {
                            Column {
                                // Blocked source banner (shown when the source appears on the remote blocklist)
                                val blockedLabel = stringResource(R.string.sources_management_source_blocked_badge)
                                val blockedReason = info.blockedInfo?.reason?.trim()?.takeIf { it.isNotEmpty() }
                                    ?.replaceFirstChar { it.uppercaseChar() }
                                CardNotice(
                                    visible = info.blockedInfo != null,
                                    text = if (blockedReason != null) "$blockedLabel: $blockedReason" else blockedLabel,
                                    icon = SourceProblem.Blocked.icon
                                )

                                // Metadata unavailable hint (shown when patches-bundle.json / remote fetch failed)
                                CardNotice(
                                    visible = isUnavailable && !signingKeyChanged && !releaseIncomplete,
                                    text = stringResource(
                                        when {
                                            actions.onChangeLink != null -> R.string.sources_management_metadata_unavailable_hint_missing_editable
                                            isMissing -> R.string.sources_management_metadata_unavailable_hint_missing
                                            else -> R.string.sources_management_metadata_unavailable_hint
                                        }
                                    ),
                                    icon = if (isMissing) SourceProblem.Missing.icon else SourceProblem.Unavailable.icon,
                                    onClick = actions.onChangeLink
                                )

                                // Not downloaded hint (shown while nothing has been tried or gone wrong yet)
                                CardNotice(
                                    visible = awaitsDownload && !isBlocked && !info.isUpdating,
                                    text = stringResource(R.string.sources_management_awaits_download_hint),
                                    icon = SourceProblem.AwaitsDownload.icon,
                                    tone = SourceProblem.AwaitsDownload.tone,
                                    onClick = actions.onUpdate
                                )

                                // Signing key hint (shown when an update was refused for its signer)
                                CardNotice(
                                    visible = signingKeyChanged,
                                    text = stringResource(R.string.sources_management_signing_key_changed_hint),
                                    icon = SourceProblem.SigningKeyChanged.icon,
                                    onClick = actions.onReviewSigningKey
                                )

                                // Incomplete release hint (shown when an update was refused for having no dex)
                                CardNotice(
                                    visible = releaseIncomplete,
                                    text = stringResource(R.string.sources_management_release_incomplete_hint),
                                    icon = SourceProblem.ReleaseIncomplete.icon
                                )

                                // Held back hint (shown when reading the source killed the process)
                                CardNotice(
                                    visible = bundle.isHeldBack,
                                    text = stringResource(R.string.sources_management_held_back_hint),
                                    icon = SourceProblem.HeldBack.icon
                                )

                                // Outdated manager hint
                                CardNotice(
                                    visible = bundle.requiresManagerUpdate,
                                    text = stringResource(
                                        R.string.sources_management_outdated_manager_hint,
                                        bundle.requiredPatcherVersion.orEmpty(),
                                        BuildConfig.VERSION_NAME,
                                        currentPatcherVersion.orEmpty()
                                    ),
                                    icon = SourceProblem.OutdatedManager.icon,
                                    onClick = actions.onOutdatedManagerClick
                                )

                                // What the source holds, in one panel the way the app details list theirs
                                InfoPanel {
                                    InfoRow(
                                        modifier = Modifier.tourTarget(TourTarget.SOURCE_PATCHES, tour),
                                        icon = MaterialSymbols.Rounded.Info,
                                        label = stringResource(R.string.patches),
                                        value = info.searchMatches?.patches?.takeIf { it > 0 }
                                            ?.let { matched -> "$matched/${info.patchCount}" }
                                            ?: info.patchCount.toString(),
                                        onClick = actions.onPatchesClick,
                                        // A disabled source still lists what it holds, which is what the
                                        // decision to switch it back on is made on. A blocked one does not,
                                        // and neither does one whose patches never loaded
                                        enabled = !isBlocked && !info.isUpdating && info.patchCount > 0
                                    )

                                    SettingsDivider()

                                    InfoRow(
                                        modifier = Modifier.tourTarget(TourTarget.SOURCE_VERSION, tour),
                                        icon = MaterialSymbols.Rounded.Update,
                                        label = stringResource(R.string.version),
                                        value = bundle.version?.normalizeVersion()?.isolateLtr() ?: "N/A",
                                        onClick = actions.onVersionClick,
                                        enabled = !info.isUpdating,
                                        copyText = bundle.version?.normalizeVersion()
                                    )

                                    bundle.signingKeyFingerprint?.let { fingerprint ->
                                        SettingsDivider()

                                        InfoRow(
                                            icon = MaterialSymbols.Rounded.Verified,
                                            label = stringResource(R.string.sources_management_signed_by),
                                            value = fingerprint,
                                            // The whole key, which is what a developer publishes to compare against
                                            onClick = { bundle.signingKey?.let(copyToClipboard) },
                                            trailing = {
                                                Icon(
                                                    imageVector = MaterialSymbols.Rounded.Content_copy,
                                                    contentDescription = copy,
                                                    modifier = Modifier.size(Defaults.IconSizeSmall),
                                                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                                                )
                                            }
                                        )
                                    }

                                    // Apps, for any source naming some. It is also the one way back from an
                                    // app kept from the source that does not depend on which mode the user
                                    // patches in
                                    val [broughtApps, listedApps, unseenApps] = info.appCount
                                    if (listedApps > 0) {
                                        SettingsDivider()

                                        val count = if (broughtApps < listedApps) {
                                            "$broughtApps/$listedApps"
                                        } else {
                                            listedApps.toString()
                                        }
                                        InfoRow(
                                            modifier = Modifier.tourTarget(TourTarget.SOURCE_APPS, tour),
                                            icon = MaterialSymbols.Rounded.Apps,
                                            label = stringResource(R.string.sources_apps),
                                            value = if (unseenApps > 0) {
                                                pluralStringResource(R.plurals.sources_apps_count_with_new, unseenApps, count, unseenApps)
                                            } else {
                                                count
                                            },
                                            onClick = actions.onAppsClick,
                                            enabled = !info.isUpdating
                                        )
                                    }
                                }
                            }

                            // Repository actions, as wide as the four pill action bar below. Connected,
                            // since every one of them leads out to the repository or keeps what it published
                            if (bundle is RemotePatchBundle) {
                                ActionPillRow(
                                    modifier = Modifier.padding(vertical = Defaults.SpaceExtraSmall),
                                    spacing = ButtonGroupDefaults.ConnectedSpaceBetween,
                                    stretchLabelsTo = 4
                                ) {
                                    ActionPillButton(
                                        onClick = actions.onOpenInBrowser,
                                        icon = MaterialSymbols.Rounded.Open_in_new.autoMirrored,
                                        contentDescription = openInBrowser + " " + bundle.displayTitle,
                                        label = openInBrowser,
                                        shape = ConnectedShapes.Pill.leading
                                    )

                                    if (actions.onShare != null) {
                                        ActionPillButton(
                                            onClick = actions.onShare,
                                            icon = MaterialSymbols.Rounded.Share,
                                            contentDescription = share + " " + bundle.displayTitle,
                                            tooltip = share,
                                            shape = ConnectedShapes.Pill.middle
                                        )
                                    }

                                    if (actions.onExport != null) {
                                        ActionPillButton(
                                            onClick = actions.onExport,
                                            icon = MaterialSymbols.Rounded.Save,
                                            contentDescription = exportPatches + " " + bundle.displayTitle,
                                            tooltip = exportPatches,
                                            // An update swaps the file out from under the copy
                                            enabled = !info.isUpdating,
                                            shape = ConnectedShapes.Pill.middle
                                        )
                                    }

                                    ActionPillButton(
                                        onClick = actions.onReportIssue,
                                        icon = MaterialSymbols.Rounded.Bug_report,
                                        contentDescription = reportIssue + " " + bundle.displayTitle,
                                        tooltip = reportIssue,
                                        shape = ConnectedShapes.Pill.trailing
                                    )
                                }
                            }

                            SettingsDivider(fullWidth = true)

                            if (actions.onPrereleasesToggle != null || actions.onExperimentalVersionsToggle != null) {
                                // Grouped apart from the card's spaced column, so the experimental toggle
                                // brings its gap along as it folds in rather than the column opening it at once
                                Column {
                                    // Pre-release toggle, for a source with a pre-release channel
                                    if (actions.onPrereleasesToggle != null) {
                                        ToggleRow(
                                            title = stringResource(R.string.sources_management_prerelease_toggle),
                                            description = stringResource(R.string.sources_management_prerelease_toggle_description),
                                            checked = bundle.usesPrerelease,
                                            onCheckedChange = actions.onPrereleasesToggle,
                                            enabled = !info.isUpdating,
                                            isLoading = info.isUpdating,
                                            showDivider = false,
                                            rowModifier = Modifier.tourTarget(TourTarget.SOURCE_PRERELEASE, tour)
                                        )
                                    }

                                    // Experimental versions toggle, see offersExperimentalVersions
                                    ListRowFold(visible = actions.onExperimentalVersionsToggle != null) {
                                        ToggleRow(
                                            title = stringResource(R.string.sources_management_experimental_versions_toggle),
                                            description = stringResource(R.string.sources_management_experimental_versions_toggle_description),
                                            checked = info.useExperimentalVersions,
                                            onCheckedChange = { actions.onExperimentalVersionsToggle?.invoke(it) },
                                            modifier = Modifier.padding(
                                                top = if (actions.onPrereleasesToggle != null) Defaults.SpaceSmall else 0.dp
                                            ),
                                            showDivider = false
                                        )
                                    }
                                }

                                SettingsDivider(fullWidth = true)
                            }

                            // Action bar
                            ActionPillRow(modifier = Modifier.padding(top = Defaults.SpaceExtraSmall)) {
                                if (!forceExpanded) {
                                    val disableEnableVerb = stringResource(
                                        if (bundle.enabled) R.string.disable else R.string.enable
                                    )
                                    val disableEnableDesc = disableEnableVerb + " " + bundle.displayTitle
                                    val disableDone = stringResource(
                                        if (bundle.enabled) R.string.sources_management_source_disabled
                                        else R.string.sources_management_source_enabled
                                    )

                                    // Disable button
                                    ActionPillButton(
                                        onClick = actions.onDisable,
                                        icon = if (bundle.enabled) MaterialSymbols.Rounded.Block else MaterialSymbols.Rounded.Check_circle,
                                        contentDescription = disableEnableDesc,
                                        tooltip = disableEnableVerb,
                                        confirmation = disableDone,
                                        enabled = !isBlocked
                                    )
                                }

                                val isLocal = bundle is LocalPatchBundle
                                if (bundle is RemotePatchBundle || isLocal) {
                                    val updateVerb = stringResource(R.string.update)
                                    val updateDesc = updateVerb + " " + bundle.displayTitle
                                    val updateStarted = stringResource(R.string.sources_management_source_updating)
                                    // Update button. A local source has nothing to fetch from, so it asks
                                    // for a replacement file instead and reports progress once one is picked
                                    ActionPillButton(
                                        onClick = actions.onUpdate,
                                        icon = MaterialSymbols.Rounded.Refresh,
                                        contentDescription = updateDesc,
                                        tooltip = updateVerb,
                                        confirmation = updateStarted.takeUnless { isLocal },
                                        enabled = !isBlocked
                                    )
                                }

                                if (!bundle.isDefault) {
                                    val renameVerb = stringResource(R.string.rename)
                                    val deleteVerb = stringResource(R.string.delete)
                                    val renameDesc = renameVerb + " " + bundle.displayTitle
                                    val deleteDesc = deleteVerb + " " + bundle.displayTitle
                                    // Rename button
                                    ActionPillButton(
                                        onClick = actions.onRename,
                                        icon = MaterialSymbols.Rounded.Edit,
                                        contentDescription = renameDesc,
                                        tooltip = renameVerb
                                    )

                                    // Delete button
                                    ActionPillButton(
                                        onClick = actions.onDelete,
                                        icon = MaterialSymbols.Rounded.Delete,
                                        contentDescription = deleteDesc,
                                        tooltip = deleteVerb,
                                        destructive = true
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BundleCardHeader(
    bundle: PatchBundleSource,
    cardStyle: GlassCardStyle,
    expanded: Boolean,
    showChevron: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    metadataFetchError: Throwable? = null,
    /** The most pressing problem with the source, named while the card is folded. */
    problem: SourceProblem? = null,
    blockedInfo: BlocklistRepository.BlockedEntry? = null,
    searchMatches: SourceSearchMatches? = null,
    onShowSearchMatches: (() -> Unit)? = null,
    // Whether the card is picked, null outside a selection. Marked where the chevron sits
    selected: Boolean? = null,
    // Set while reordering, which puts the drag handle where the chevron sits
    dragHandleModifier: Modifier? = null,
) {
    // Version • date
    // When showChevron=false (single bundle): show only date, no version.
    // When showChevron=true (multiple bundles): show version • date.
    val timestamp = bundle.releasedAt
    val versionText = if (showChevron) bundle.version?.normalizeVersion() else null
    val subtitle = remember(versionText, timestamp) {
        listOfNotNull(versionText, timestamp?.let { getRelativeTimeString(it) }).joinToString(" • ")
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = cardStyle.cardHeight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(cardStyle.contentSpacing)
    ) {
        // The corner says where the source comes from, or that it is switched off while its card is
        // folded and faded back. Opened, the switch says that, so the corner goes back to the origin.
        // A lone source, whose card stays open, has no other to be told apart from, so it goes bare
        val switchedOff = !enabled && !expanded && blockedInfo == null
        MarkedIcon(
            mark = when {
                switchedOff -> MaterialSymbols.Rounded.Power_settings_new
                showChevron -> bundle.sourceType.icon
                else -> null
            },
            markColor = cardStyle.markContainerColor,
            markSize = cardStyle.markSize,
            markContentColor = cardStyle.chipContentColor,
            iconSize = cardStyle.iconSize,
            contentFraction = AppIconContentFraction
        ) {
            // As large as an app's icon on its card, which leaves the same margin to its square
            BundleIcon(
                bundle = bundle,
                enabled = enabled,
                metadataFetchError = metadataFetchError,
                modifier = Modifier
                    .wrapContentSize()
                    .fillMaxSize(AppIconContentFraction)
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(cardStyle.textSpacing)
        ) {
            // A name or version too long for the card scrolls through once the card is opened, so
            // it can be read in full there, and stays cut short in the list
            Text(
                text = bundle.displayTitle,
                style = cardStyle.titleStyle,
                color = cardStyle.titleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.marquee(enabled = expanded)
            )

            // Opened, the card tells each problem in a notice of its own, so the badge leaves it to them
            val shownProblem = problem.takeUnless { expanded }

            // Badge height is reserved whether a badge is showing, so the name above stays put
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(statusBadgeHeight),
                horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // A folded card naming a problem gives it the version's place, faded through where
                // the version was rather than grown over it. The version and date are back in the
                // header and the body once the card is opened
                AnimatedContent(
                    targetState = shownProblem,
                    modifier = Modifier.weight(1f),
                    transitionSpec = Animations.fadeThrough(),
                    contentAlignment = Alignment.CenterStart,
                    label = "bundle_subtitle_problem"
                ) { shown ->
                    if (shown == null) {
                        // A search badge squeezes it in the list too, so it scrolls through there as well
                        Text(
                            text = subtitle,
                            style = cardStyle.subtitleStyle,
                            color = cardStyle.subtitleColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.marquee(enabled = expanded || searchMatches != null)
                        )
                    } else {
                        // As wide as its label, rather than the whole place it stands in
                        StatusBadge(
                            text = stringResource(shown.label),
                            modifier = Modifier.wrapContentWidth(Alignment.Start),
                            icon = shown.icon,
                            containerColor = cardStyle.chipContainerColor,
                            contentColor = cardStyle.chipContentColor
                        )
                    }
                }

                // What the search found inside the source, pinned to the card edge like on an app
                // card. Matching apps win over patches, as they answer the query more directly. It
                // swaps in without an animation of its own, since the list behind it is already
                // re-ordering on every keystroke
                if (searchMatches != null) {
                    val [count, plural] = if (searchMatches.apps > 0) {
                        searchMatches.apps to R.plurals.home_category_app_count
                    } else {
                        searchMatches.patches to R.plurals.patch_count
                    }
                    StatusBadge(
                        text = pluralStringResource(plural, count, count.toString()),
                        icon = MaterialSymbols.Rounded.Search,
                        containerColor = cardStyle.chipContainerColor,
                        contentColor = cardStyle.chipContentColor,
                        onClick = onShowSearchMatches
                    )
                }
            }
        }

        if (dragHandleModifier != null) {
            DragHandle(modifier = dragHandleModifier, tint = cardStyle.subtitleColor)
        } else {
            // The chevron gives way to the mark while the card is picked rather than folded
            SelectionMark(
                selected = selected,
                ink = cardStyle.titleColor.takeIf { !cardStyle.monochrome },
                idle = if (showChevron) {
                    { ExpandChevron(expanded = expanded, tint = cardStyle.subtitleColor) }
                } else null
            )
        }
    }
}

/**
 * Problems a source card names in its header and takes the tone of, one at a time, most pressing
 * first: those that stop the source for good before those a user or an update settles. Its icon is
 * shared by the badge on the card and the notice inside it, so a problem is told by the same
 * picture in both.
 */
private enum class SourceProblem(@StringRes val label: Int, val tone: SemanticTone, val icon: ImageVector) {
    Blocked(
        R.string.sources_management_source_blocked_badge,
        SemanticTone.Error,
        MaterialSymbols.Rounded.Block
    ),
    HeldBack(
        R.string.sources_management_held_back_badge,
        SemanticTone.Error,
        MaterialSymbols.Rounded.Error
    ),
    SigningKeyChanged(
        R.string.sources_management_signing_key_changed_badge,
        SemanticTone.Warning,
        MaterialSymbols.Rounded.Gpp_bad
    ),
    ReleaseIncomplete(
        R.string.sources_management_release_incomplete_badge,
        SemanticTone.Warning,
        MaterialSymbols.Rounded.Deployed_code_alert
    ),
    AwaitsDownload(
        R.string.sources_management_bundle_missing_badge,
        SemanticTone.Warning,
        MaterialSymbols.Rounded.Download
    ),
    Missing(
        R.string.sources_management_bundle_missing_badge,
        SemanticTone.Warning,
        MaterialSymbols.Rounded.Link_off
    ),
    Unavailable(
        R.string.sources_management_metadata_unavailable,
        SemanticTone.Warning,
        MaterialSymbols.Rounded.Cloud_off
    ),
    OutdatedManager(
        R.string.sources_management_outdated_manager_badge,
        SemanticTone.Warning,
        MaterialSymbols.Rounded.System_update
    )
}

/** The most pressing [SourceProblem] with [bundle], or null while it has none. */
private fun sourceProblem(
    bundle: PatchBundleSource,
    blocked: Boolean,
    signingKeyChanged: Boolean,
    releaseIncomplete: Boolean,
    awaitsDownload: Boolean,
    unavailable: Boolean
): SourceProblem? = when {
    blocked -> SourceProblem.Blocked
    bundle.isHeldBack -> SourceProblem.HeldBack
    signingKeyChanged -> SourceProblem.SigningKeyChanged
    releaseIncomplete -> SourceProblem.ReleaseIncomplete
    awaitsDownload -> SourceProblem.AwaitsDownload
    bundle.state is PatchBundleSource.State.Missing -> SourceProblem.Missing
    unavailable -> SourceProblem.Unavailable
    bundle.requiresManagerUpdate -> SourceProblem.OutdatedManager
    else -> null
}

/** Card banner for a problem with a source, folding in and out as the problem comes and goes. */
@Composable
private fun CardNotice(
    visible: Boolean,
    text: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    tone: SemanticTone = SemanticTone.Error,
    onClick: (() -> Unit)? = null
) {
    ListRowFold(visible = visible) {
        Notice(
            modifier = modifier.padding(bottom = Defaults.SpaceSmall),
            text = text,
            icon = icon,
            tone = tone,
            density = NoticeDensity.Compact,
            onClick = onClick
        )
    }
}

/**
 * Color a source's own dialogs head themselves with: its icon's, or the theme's accent where the
 * icon has none. A source that is off keeps it, since its dialogs say so in words of their own.
 */
@Composable
internal fun rememberSourceHeaderColor(bundle: PatchBundleSource): Color =
    rememberBundleAccent(bundle) ?: MaterialTheme.colorScheme.primary
