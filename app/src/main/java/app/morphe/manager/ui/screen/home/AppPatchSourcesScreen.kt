/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.R
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.AppPatchSourcesViewModel
import app.morphe.manager.ui.viewmodel.AppSource
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * Which sources the apps of [packages] are patched from.
 *
 * Asked of the apps rather than of the sources, which is the way round the question comes up: the
 * user is looking at apps, and several of them usually want the same answer. A source stays on
 * everywhere else - this only decides whether these apps are offered it.
 */
@Composable
fun AppPatchSourcesScreen(
    packages: Set<String>,
    onBack: () -> Unit,
    viewModel: AppPatchSourcesViewModel = koinViewModel { parametersOf(packages) }
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val rows = state?.rows.orEmpty()
    // A lone app heads the page by its name, as several of them only have a count in common
    val app = packages.singleOrNull()

    PageScaffold(
        header = {
            if (app != null) {
                PageHeader(
                    title = rememberAppName(app),
                    subtitle = stringResource(R.string.sources_management_title),
                    icon = { modifier -> AppIcon(packageName = app, contentDescription = null, modifier = modifier) },
                    onBack = onBack
                )
            } else {
                PageHeader(
                    title = stringResource(R.string.sources_management_title),
                    subtitle = pluralStringResource(
                        R.plurals.home_category_app_count,
                        packages.size,
                        packages.size.toString()
                    ),
                    onBack = onBack
                )
            }
        },
        accentColor = rememberAppColor(app)
    ) {
        PageBody(loading = state == null) {
            PageLazyList(verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
                item(key = "description") {
                    PageDescription(
                        text = stringResource(R.string.home_app_patch_sources_description),
                        modifier = Modifier.endsBlock()
                    )
                }

                itemsIndexed(items = rows, key = { _, row -> row.source.uid }) { index, row ->
                    AppSourceRow(
                        row = row,
                        appCount = packages.size,
                        segment = ListSegment.of(index, rows.size),
                        onToggle = { viewModel.toggle(row) },
                        modifier = Modifier.animatedListItem(this)
                    )
                }
            }
        }
    }
}

/** One source and how far it is offered to the apps asked about, [appCount] of them. */
@Composable
private fun AppSourceRow(
    row: AppSource,
    appCount: Int,
    segment: ListSegment,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val held = row.heldFrom
    val reaches = row.reaches
    // Worn the way the source list wears it, so a source reads as the same one there
    val accentColor = rememberBundleAccent(row.source)
    val state = when (held) {
        0 -> ToggleableState.On
        reaches -> ToggleableState.Off
        else -> ToggleableState.Indeterminate
    }
    val isKept = state == ToggleableState.Off

    RadioSelectionCard(
        selected = state == ToggleableState.On,
        onSelect = onToggle,
        role = Role.Checkbox,
        leadingContent = { SelectionCheckIndicator(state, accentColor = accentColor) },
        accentColor = accentColor,
        shape = segment.shape,
        modifier = modifier
            .fillMaxWidth()
            .endsBlock(segment.endsBlock)
    ) {
        IconTextRow(
            modifier = Modifier.weight(1f),
            // Drained the way a source switched off is, as for these apps it is one
            leadingContent = {
                BundleIcon(bundle = row.source, modifier = Modifier.size(40.dp), enabled = !isKept)
            },
            title = row.source.displayTitle,
            titleColor = if (isKept) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            // What the box alone cannot say: that the selected apps disagree, or that a source
            // only has patches for some of them, which is what decides how far a tap on it
            // reaches. Otherwise, how much the source has for them
            description = when {
                state == ToggleableState.Indeterminate -> stringResource(
                    R.string.home_app_patch_sources_mixed,
                    (reaches - held).toString(),
                    reaches.toString()
                )

                reaches < appCount -> stringResource(
                    R.string.home_app_patch_sources_covers,
                    reaches.toString(),
                    appCount.toString()
                )

                else -> pluralStringResource(
                    if (row.universalOnly) R.plurals.universal_patch_count else R.plurals.patch_count,
                    row.patchCount,
                    row.patchCount.toString()
                )
            }
        )
    }
}
