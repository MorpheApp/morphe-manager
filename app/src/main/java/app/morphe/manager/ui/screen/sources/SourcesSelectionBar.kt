/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.sources

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.domain.bundles.PatchBundleSource
import app.morphe.manager.domain.bundles.PatchBundleSource.Extensions.hasPrereleaseChannel
import app.morphe.manager.domain.bundles.PatchBundleSource.Extensions.isDefault
import app.morphe.manager.domain.bundles.PatchBundleSource.Extensions.usesPrerelease
import app.morphe.manager.domain.bundles.RemotePatchBundle
import app.morphe.manager.ui.screen.shared.*
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/**
 * What can be done to every source of the [selection] at once.
 *
 * Each action reaches only the picked sources it applies to, so a selection mixing them still
 * offers it: a blocked source sits out updating and switching, and the default one deleting.
 * A setting a source card offers only for some sources is offered here once any source has it.
 *
 * @param sources Every source, which the picked uids are looked up in.
 * @param blocked Uids of the sources the blocklist names.
 * @param withExperimentalVersions Uids of the sources declaring experimental app versions.
 * @param experimentalVersionsEnabled Uids of the sources with experimental app versions switched on.
 * @param onMoveToCategory Opens the categories the selection can go to, or null while the list is
 *   not grouped by them.
 */
@Composable
internal fun SourcesSelectionBar(
    selection: SelectionState<Int>,
    sources: List<PatchBundleSource>,
    blocked: Set<Int>,
    withExperimentalVersions: Set<Int>,
    experimentalVersionsEnabled: Set<String>,
    onUpdate: (List<PatchBundleSource>) -> Unit,
    onToggleEnabled: (List<PatchBundleSource>) -> Unit,
    onSetPrerelease: (List<PatchBundleSource>, Boolean) -> Unit,
    onSetExperimentalVersions: (List<PatchBundleSource>, Boolean) -> Unit,
    onDelete: (List<PatchBundleSource>) -> Unit,
    onMoveToCategory: (() -> Unit)?
) {
    val selected = sources.filter { selection.contains(it.uid) }
    val switchable = selected.filter { it.uid !in blocked }
    val updatable = switchable.filterIsInstance<RemotePatchBundle>()
    // A selection holding any source that is on switches them off, so one tap never flips the rest on
    val toDisable = switchable.filter { it.enabled }
    val deletable = selected.filterNot { it.isDefault }

    val actions = listOf(
        SelectionAction(
            icon = MaterialSymbols.Rounded.Refresh,
            label = stringResource(R.string.update),
            onClick = selection.ending { onUpdate(updatable) },
            enabled = updatable.isNotEmpty(),
            tone = ActionTone.Accent
        ),
        if (toDisable.isNotEmpty()) {
            SelectionAction(
                icon = MaterialSymbols.Rounded.Block,
                label = stringResource(R.string.disable),
                onClick = selection.ending { onToggleEnabled(toDisable) }
            )
        } else {
            SelectionAction(
                icon = MaterialSymbols.Rounded.Check_circle,
                label = stringResource(R.string.enable),
                onClick = selection.ending { onToggleEnabled(switchable) },
                enabled = switchable.isNotEmpty()
            )
        },
        SelectionAction(
            icon = MaterialSymbols.Rounded.Delete,
            label = stringResource(R.string.delete),
            onClick = { onDelete(deletable) },
            enabled = deletable.isNotEmpty(),
            tone = ActionTone.Destructive
        )
    )
    val more = buildList {
        if (sources.any { it.hasPrereleaseChannel }) {
            val [on, off] = switchable.filter { it.hasPrereleaseChannel }.partition { it.usesPrerelease }
            addSettingSwitch(
                icon = MaterialSymbols.Rounded.Rocket_launch,
                enableLabel = stringResource(R.string.sources_management_prerelease_enable),
                disableLabel = stringResource(R.string.sources_management_prerelease_disable),
                // Waits on the confirmation, which the selection gives way to instead
                onEnable = { onSetPrerelease(off, true) }.takeIf { off.isNotEmpty() },
                onDisable = selection.ending { onSetPrerelease(on, false) }.takeIf { on.isNotEmpty() }
            )
        }
        if (sources.any { it.offersExperimentalVersions(withExperimentalVersions) }) {
            val [on, off] = selected.filter { it.offersExperimentalVersions(withExperimentalVersions) }
                .partition { it.uid.toString() in experimentalVersionsEnabled }
            addSettingSwitch(
                // The mark an experimental version carries wherever versions are listed
                icon = MaterialSymbols.Rounded.Science,
                enableLabel = stringResource(R.string.sources_management_experimental_versions_enable),
                disableLabel = stringResource(R.string.sources_management_experimental_versions_disable),
                onEnable = selection.ending { onSetExperimentalVersions(off, true) }.takeIf { off.isNotEmpty() },
                onDisable = selection.ending { onSetExperimentalVersions(on, false) }.takeIf { on.isNotEmpty() }
            )
        }
        if (onMoveToCategory != null) {
            add(
                SelectionAction(
                    icon = MaterialSymbols.Rounded.Folder_open,
                    label = stringResource(R.string.home_category_move_to),
                    onClick = onMoveToCategory
                )
            )
        }
    }

    SelectionBar(selection = selection, actions = actions, more = more)
}

/**
 * Adds a setting of the picked sources, switched on for those it is off on and off for those it is
 * on, so a mixed selection offers both and either reaches all of it in one tap. Each is null where
 * there is nothing to switch that way. With both null the setting is held back rather than left out.
 */
private fun MutableList<SelectionAction>.addSettingSwitch(
    icon: ImageVector,
    enableLabel: String,
    disableLabel: String,
    onEnable: (() -> Unit)?,
    onDisable: (() -> Unit)?
) {
    if (onEnable != null || onDisable == null) {
        add(SelectionAction(icon, enableLabel, onEnable ?: {}, enabled = onEnable != null))
    }
    if (onDisable != null) add(SelectionAction(icon, disableLabel, onDisable))
}
