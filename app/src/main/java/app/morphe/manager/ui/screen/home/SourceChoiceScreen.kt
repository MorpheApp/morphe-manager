/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import app.morphe.manager.domain.bundles.BundleSourceType
import app.morphe.manager.domain.bundles.PatchBundleSource.Extensions.sourceType
import app.morphe.manager.domain.bundles.recommended
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.RunSetup
import app.morphe.manager.util.withVersionPrefix

/**
 * Asks simple mode which source to patch an app from, where several have patches for it.
 *
 * The remember option settles the question for this app rather than only for this run, as the app
 * is then kept from the sources that were turned down.
 */
@Composable
fun SourceChoiceScreen(setup: RunSetup, onBack: () -> Unit) {
    // Held as the page leaves, by when the run may have let go of it
    val question = rememberLatest(setup.sourceQuestion) ?: return
    val offered = question.choices.map { [bundle, _] -> bundle.uid }
    // Asked again of the same run once its APK is known, which starts over rather than offer a
    // source without patches for it
    var selected by rememberSaveable(question) {
        mutableStateOf(question.picked?.takeIf { it in offered } ?: offered.firstOrNull())
    }
    var rememberChoice by rememberSaveable(question) { mutableStateOf(false) }
    val sourcesByUid = rememberSourcesByUid()
    val versionsBySource = remember(question) { question.versions.groupBy { it.bundleUid } }

    HeroScaffold(
        title = stringResource(R.string.home_simple_bundle_select_title),
        subject = question.appName,
        subjectPackage = question.packageName,
        onBack = onBack,
        accentColor = rememberAppColor(question.packageName),
        footer = {
            AppButtons(
                listOf(
                    ButtonAction(
                        text = stringResource(R.string.continue_),
                        onClick = { selected?.let { setup.chooseSource(it, rememberChoice) } },
                        enabled = selected != null
                    )
                )
            )
        }
    ) {
        SettingsGroup(modifier = Modifier.selectableGroup()) {
            val preInstalledLabel = stringResource(R.string.sources_dialog_preinstalled)
            val remoteLabel = stringResource(R.string.sources_dialog_remote)
            val localLabel = stringResource(R.string.sources_dialog_local)
            val patchLabel = stringResource(R.string.patches)
            val recommendedVersionLabel = stringResource(R.string.home_recommended_version)
            question.choices.forEach { [bundle, patches] ->
                val isSelected = selected == bundle.uid
                // Drawn and colored the way the source list draws it, so the source is recognized
                // at a glance
                val source = sourcesByUid[bundle.uid]
                val accentColor = source?.let { rememberBundleAccent(it) }
                val displayTitle = source?.displayTitle ?: bundle.name
                val sourceType = source?.sourceType
                val patchCountText = pluralStringResource(
                    R.plurals.patch_count,
                    patches.size,
                    patches.size.toString()
                )
                val patchVersionText = (source?.version ?: bundle.version)
                    ?.takeIf { it.isNotBlank() }
                    ?.let { "$patchLabel ${it.withVersionPrefix()}" }
                val recommendedVersionText = versionsBySource[bundle.uid].orEmpty().recommended()
                    ?.version
                    ?.let { "$recommendedVersionLabel v$it" }
                val sourceTypeLabel = sourceType?.let { type ->
                    when (type) {
                        BundleSourceType.PreInstalled -> preInstalledLabel
                        BundleSourceType.Remote -> remoteLabel
                        BundleSourceType.Local -> localLabel
                    }
                }
                val cardContentDescription = buildString {
                    append(displayTitle)
                    sourceTypeLabel?.let { append(", $it") }
                    append(", $patchCountText")
                    patchVersionText?.let { append(", $it") }
                    recommendedVersionText?.let { append(", $it") }
                }

                RadioSelectionCard(
                    selected = isSelected,
                    onSelect = { selected = bundle.uid },
                    contentDescription = cardContentDescription,
                    accentColor = accentColor
                ) {
                    if (source != null) {
                        BundleIcon(bundle = source, modifier = Modifier.size(40.dp))
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(Defaults.SpaceExtraSmall)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = displayTitle,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            sourceType?.let { type ->
                                BundleTypeBadge(type)
                            }
                        }
                        Text(
                            text = patchCountText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (patchVersionText != null) {
                            Text(
                                text = patchVersionText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (recommendedVersionText != null) {
                            Text(
                                text = recommendedVersionText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // Outside the group above, since this answers what to do with the sources that were not
        // picked rather than being one more of them. The cards above carry the same round
        // indicator, so the two kinds of choice on this page are told apart by their shape
        // rather than by two styles of box
        SelectionCheckRow(
            text = stringResource(R.string.home_simple_bundle_select_remember),
            checked = rememberChoice,
            onCheckedChange = { rememberChoice = it }
        )
    }
}
