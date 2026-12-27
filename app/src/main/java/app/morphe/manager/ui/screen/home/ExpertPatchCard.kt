/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.patcher.patch.PatchInfo
import app.morphe.manager.patcher.patch.PatchLockState
import app.morphe.manager.patcher.patch.blocksToggle
import app.morphe.manager.ui.screen.shared.*
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import org.koin.compose.koinInject

/**
 * Buttons turning every patch in view on and off, for the source the selection panel is headed
 * with. Each stays where it is and does the same thing, out of reach while there is nothing for it.
 *
 * Turning all on is staged as a run sets it up: the regular patches first, the universal ones on
 * the next tap and after a warning, as enabling every one of them is a common cause of conflicts.
 *
 * @param canEnableMore Whether a patch in view is off and free to be turned on.
 * @param canDisable Whether a patch in view is on and free to be turned off.
 * @param holdsUniversalPatches Whether turning all on leaves the universal patches for the next tap.
 * @param warnOnUniversalAll Whether this tap would turn the universal patches on.
 */
@Composable
internal fun BulkSelectActions(
    canEnableMore: Boolean,
    canDisable: Boolean,
    holdsUniversalPatches: Boolean,
    warnOnUniversalAll: Boolean,
    onSelectAll: () -> Unit,
    onDeselectAll: () -> Unit
) {
    val messages = koinInject<UserMessages>()
    val pendingUniversal = stringResource(R.string.expert_mode_enable_all_universal_pending)
    var showUniversalAllWarning by remember { mutableStateOf(false) }

    val selectAll = {
        onSelectAll()
        // Nothing on screen may change with this tap, so it says what the next one does
        if (holdsUniversalPatches) messages.show(pendingUniversal)
    }

    TitleAction(
        icon = MaterialSymbols.Rounded.Remove_done,
        contentDescription = stringResource(R.string.disable_all),
        onClick = onDeselectAll,
        style = TitleActionStyle.Neutral,
        enabled = canDisable
    )
    TitleAction(
        icon = MaterialSymbols.Rounded.Done_all,
        contentDescription = stringResource(R.string.enable_all),
        onClick = { if (warnOnUniversalAll) showUniversalAllWarning = true else selectAll() },
        style = TitleActionStyle.Neutral,
        enabled = canEnableMore
    )

    DialogHost(visible = showUniversalAllWarning) {
        ConfirmDialog(
            title = stringResource(R.string.expert_mode_universal_all_warning_title),
            message = stringResource(R.string.expert_mode_universal_all_warning_message),
            primaryText = stringResource(R.string.enable),
            isPrimaryDestructive = false,
            onDismiss = { showUniversalAllWarning = false },
            onConfirm = {
                showUniversalAllWarning = false
                selectAll()
            }
        )
    }
}

/**
 * A patch its source no longer offers, in the place a [PatchCard] would hold. Its name is all that
 * is left of it, so there is nothing to toggle or to set up.
 *
 * @param shape Its place among the rows of its block, see [ListSegment].
 */
@Composable
internal fun RemovedPatchCard(
    name: String,
    modifier: Modifier = Modifier,
    shape: CornerBasedShape? = null
) {
    val colors = MaterialTheme.colorScheme

    SettingsItemCard(
        onClick = null,
        color = colors.surfaceColorAtElevation(1.dp).copy(alpha = 0.5f),
        shape = shape,
        showBorder = true,
        borderColor = colors.outlineVariant.copy(alpha = 0.5f),
        modifier = modifier
    ) {
        PatchCardText(
            name = name,
            description = null,
            dimmed = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(Defaults.SpaceLarge)
        )
    }
}

/**
 * Individual patch card with toggle and options button.
 *
 * @param requiredBy Selected patches that apply this one although it is not selected. It stays
 *   free to toggle, as its options are only used while it is selected itself.
 * @param shape Its place among the rows of its block, see [ListSegment].
 */
@Composable
internal fun PatchCard(
    patch: PatchInfo,
    isEnabled: Boolean,
    modifier: Modifier = Modifier,
    isNew: Boolean = false,
    buildsClone: Boolean = false,
    hasRequiredOptionsMissing: Boolean = false,
    hasCustomOptions: Boolean = false,
    lockState: PatchLockState = PatchLockState.None,
    requiredBy: List<String> = emptyList(),
    onToggle: () -> Unit,
    onConfigureOptions: () -> Unit,
    hasOptions: Boolean,
    shape: CornerBasedShape? = null
) {
    // Localized strings for accessibility
    val settings = stringResource(R.string.settings)
    val enabledState = stringResource(R.string.enabled)
    val disabledState = stringResource(R.string.disabled)
    val patchState = if (isEnabled) enabledState else disabledState
    val newLabel = stringResource(R.string.expert_mode_new_patches)
    val cloneLabel = stringResource(R.string.clone)
    val customizedLabel = stringResource(R.string.expert_mode_options_customized)
    // The card speaks for its whole contents, so the badges have to be read out here or not at all
    val badges = listOfNotNull(newLabel.takeIf { isNew }, cloneLabel.takeIf { buildsClone })
    val contentDesc = remember(patch.displayName, patchState, badges) {
        (listOf(patch.displayName, patchState) + badges).joinToString(", ")
    }

    val messages = koinInject<UserMessages>()
    val lockNote = when (lockState) {
        PatchLockState.LockedOn     -> PatchNote(
            icon = MaterialSymbols.Rounded.Lock,
            text = stringResource(R.string.expert_mode_patch_required_by_installer)
        )
        is PatchLockState.LockedOff -> PatchNote(
            icon = MaterialSymbols.Rounded.Block,
            text = lockState.neededAbis.takeIf { it.isNotEmpty() }
                ?.let { stringResource(R.string.expert_mode_patch_unavailable_for_architecture, it.joinToString()) }
                ?: stringResource(R.string.expert_mode_patch_unavailable_for_installer)
        )
        PatchLockState.None         -> null
    }
    val note = lockNote ?: requiredBy.takeIf { it.isNotEmpty() }?.let {
        PatchNote(
            icon = MaterialSymbols.Rounded.Link,
            text = stringResource(R.string.expert_mode_patch_required_by_patches, it.joinToString())
        )
    }
    val shownNote = rememberLatest(note)
    val onCardClick: () -> Unit = if (lockState.blocksToggle(isEnabled) && lockNote != null) {
        { messages.show(lockNote.text) }
    } else onToggle

    val colors = MaterialTheme.colorScheme
    val showMissingRequired = hasRequiredOptionsMissing && isEnabled
    // A missing required option blocks the run, so it outranks the tint that only reports
    // that the defaults were changed
    val showCustomOptions = hasCustomOptions && isEnabled && !showMissingRequired
    val optionsDesc = remember(patch.displayName, settings, customizedLabel, showCustomOptions) {
        listOfNotNull(patch.displayName, settings, customizedLabel.takeIf { showCustomOptions })
            .joinToString(", ")
    }
    val optionsContainer = when {
        showMissingRequired -> colors.errorContainer.copy(alpha = 0.8f)
        showCustomOptions -> HeaderControlDefaults.leadContainer()
        else -> HeaderControlDefaults.container()
    }
    val containerColor = when {
        isNew && isEnabled -> colors.tertiaryContainer.copy(alpha = 0.55f)
        isNew -> colors.tertiaryContainer.copy(alpha = 0.25f)
        isEnabled -> colors.surfaceColorAtElevation(2.dp)
        else -> colors.surfaceColorAtElevation(1.dp).copy(alpha = 0.5f)
    }

    SettingsItemCard(
        onClick = onCardClick,
        color = containerColor,
        shape = shape,
        showBorder = true,
        borderColor = when {
            showMissingRequired -> colors.error.copy(alpha = 0.6f)
            !isEnabled -> colors.outlineVariant.copy(alpha = 0.5f)
            else -> colors.outlineVariant
        },
        modifier = modifier.semantics {
            stateDescription = patchState
            contentDescription = contentDesc
        }
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(Defaults.SpaceLarge),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Dimming alone leaves the state easy to miss. The card is what toggles, and it
                // already reads the state out, so the indicator only shows it
                SelectionCheckIndicator(
                    state = ToggleableState(isEnabled),
                    enabled = !lockState.blocksToggle(isEnabled),
                    modifier = Modifier.padding(end = Defaults.SpaceMedium)
                )

                // Patch info, with the "New" badge inline
                PatchCardText(
                    name = patch.displayName,
                    description = patch.description,
                    dimmed = !isEnabled,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = if (hasOptions) 8.dp else 0.dp)
                ) {
                    if (isNew) {
                        StatusBadge(
                            text = newLabel,
                            tone = SemanticTone.Primary
                        )
                    }
                    // Read from how the patch declares its option, so it warns early without
                    // being relied on: the run itself is checked against the APK it produced
                    if (buildsClone) {
                        StatusBadge(
                            text = cloneLabel,
                            icon = MaterialSymbols.Rounded.Content_copy,
                            tone = SemanticTone.Warning
                        )
                    }
                }

                // Options button (only enabled if patch is enabled)
                if (hasOptions) {
                    // The card already names the patch, so the tooltip only says what the button opens
                    IconTooltip(text = settings) {
                        FilledTonalIconButton(
                            onClick = {
                                // Prevent click propagation to card
                                onConfigureOptions()
                            },
                            modifier = Modifier
                                .size(36.dp)
                                .semantics {
                                    contentDescription = optionsDesc
                                },
                            enabled = isEnabled,
                            // Changed options take the fill of a control that leads, in the app's
                            // color where the list has one, while missing ones stay in the error palette
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = optionsContainer,
                                contentColor = if (showMissingRequired) {
                                    colors.error
                                } else {
                                    HeaderControlDefaults.content(optionsContainer)
                                },
                                // Scaled rather than set, so a fill that is already see-through fades further
                                disabledContainerColor = optionsContainer.copy(
                                    alpha = optionsContainer.alpha * Defaults.DISABLED_ALPHA
                                ),
                                disabledContentColor = colors.onBackground.copy(alpha = Defaults.DISABLED_ALPHA)
                            )
                        ) {
                            Icon(
                                imageVector = MaterialSymbols.Rounded.Settings,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            ListRowFold(visible = note != null) {
                shownNote?.let { PatchNoteBar(it) }
            }
        }
    }
}

/** Why the patch of a [PatchCard] is applied or left out regardless of what the user picks. */
private data class PatchNote(val icon: ImageVector, val text: String)

/** The strip along the bottom of a [PatchCard] holding its [note]. */
@Composable
private fun PatchNoteBar(note: PatchNote) {
    val colors = MaterialTheme.colorScheme

    Column {
        SettingsDivider(fullWidth = true)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.onSurface.copy(alpha = 0.06f))
                .padding(
                    horizontal = Defaults.SpaceLarge,
                    vertical = Defaults.SpaceSmall,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall, Alignment.CenterHorizontally),
        ) {
            Icon(
                imageVector = note.icon,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = colors.onSurfaceVariant,
            )
            Text(
                text = note.text,
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}
