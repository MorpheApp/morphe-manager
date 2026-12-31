/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.ui.model.PatchEntry
import app.morphe.manager.ui.model.SourcePatchEntries
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.Content_copy
import com.composables.icons.materialsymbols.rounded.Tune

/**
 * A page listing the patches of the app [appName] with their options, a tab and a page for each of
 * the [sources] they come from, which can be copied as text.
 *
 * @param icon The app's icon.
 * @param sources Null until read.
 * @param listTitle What the patches of a source are, heading them under [listIcon].
 * @param subtitle Names the list ahead of what it adds up to, such as the set it is saved as.
 */
@Composable
fun PatchListScaffold(
    appName: String,
    icon: @Composable (Modifier) -> Unit,
    accentColor: Color?,
    sources: List<SourcePatchEntries>?,
    listTitle: String,
    listIcon: ImageVector,
    onBack: () -> Unit,
    subtitle: String? = null
) {
    val copyToClipboard = rememberCopyToClipboard()
    val sourcesByUid = rememberSourcesByUid()
    val shown = sources.orEmpty()
    val pagerState = rememberSourcePagerState(shown.map { it.uid })

    PageScaffold(
        header = {
            PageHeader(
                title = appName,
                subtitle = listOfNotNull(subtitle, if (shown.isEmpty()) null else patchesSummary(shown))
                    .takeIf { it.isNotEmpty() }
                    ?.joinToString(" · "),
                subtitleLoading = sources == null,
                icon = icon,
                onBack = onBack
            )
            if (shown.size > 1) {
                SourceTabRow(pagerState, modifier = Modifier.padding(top = Defaults.SpaceSmall)) { index, selected, onClick ->
                    val source = shown.getOrNull(index) ?: return@SourceTabRow
                    SourceTab(
                        source = sourcesByUid[source.uid],
                        name = source.name,
                        detail = pluralStringResource(R.plurals.patch_count, source.patchCount, source.patchCount.toString()),
                        selected = selected,
                        onClick = onClick
                    )
                }
            }
        },
        accentColor = accentColor,
        alwaysShowBand = true,
        footer = if (shown.isNotEmpty()) {
            {
                AppDialogButton(
                    text = stringResource(R.string.copy),
                    icon = MaterialSymbols.Rounded.Content_copy,
                    onClick = { copyToClipboard(patchListText(title = appName, sources = shown)) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        } else null
    ) {
        PageBody(loading = sources == null) {
            if (shown.isEmpty()) {
                EmptyState(
                    message = stringResource(R.string.settings_system_no_patches_or_options),
                    icon = MaterialSymbols.Rounded.Tune,
                    modifier = Modifier.padding(LocalPageInsets.current.contentPadding)
                )
                return@PageBody
            }

            SourcePager(state = pagerState, modifier = Modifier.fillMaxSize()) { index, listState, modifier ->
                val source = shown.getOrNull(index) ?: return@SourcePager
                PageLazyList(modifier = modifier, state = listState, showIndicators = false) {
                    item(key = "patches") {
                        LabeledSection(title = listTitle, icon = listIcon) { PatchEntryList(source.entries) }
                    }
                }
            }
        }
    }
}

/** How many patches the [sources] add up to, and which source or how many they come from. */
@Composable
private fun patchesSummary(sources: List<SourcePatchEntries>): String {
    val patchCount = sources.sumOf { it.patchCount }
    return listOf(
        pluralStringResource(R.plurals.patch_count, patchCount, patchCount.toString()),
        sources.singleOrNull()?.name
            ?: pluralStringResource(R.plurals.source_count, sources.size, sources.size.toString())
    ).joinToString(" · ")
}

/**
 * [entries] in a [LabeledSection], parted by dividers. A patch's options hang under its name in a
 * quieter hand, so they read as a note to it rather than rows of their own.
 */
@Composable
private fun PatchEntryList(entries: List<PatchEntry>) {
    entries.forEachIndexed { index, entry ->
        if (index > 0) SettingsDivider()
        PatchEntryRow(entry)
    }
}

/** Share of an option row its key may take before it wraps. */
private const val OPTION_KEY_MAX_FRACTION = 0.4f

@Composable
private fun PatchEntryRow(entry: PatchEntry) {
    val textColor = MaterialTheme.colorScheme.onSurface

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Defaults.SpaceLarge),
        verticalArrangement = Arrangement.spacedBy(Defaults.SpaceExtraSmall)
    ) {
        Text(
            text = entry.name,
            style = MaterialTheme.typography.bodyMedium,
            color = if (entry.dimmed) textColor.copy(alpha = 0.5f) else textColor
        )
        if (entry.options.isNotEmpty()) {
            // A capped key cannot squeeze its value to a few letters a line, and the rail hangs the
            // options from their patch, whose name they would otherwise pass for
            BoxWithConstraints {
                val keyMaxWidth = (maxWidth - AccentRailWidth - Defaults.SpaceMedium) * OPTION_KEY_MAX_FRACTION
                Row(
                    modifier = Modifier.height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceMedium)
                ) {
                    AccentRail(modifier = Modifier.fillMaxHeight())
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(Defaults.SpaceExtraSmall)
                    ) {
                        entry.options.forEach { [key, value] ->
                            // Side by side on one baseline as the info panels set theirs, the value
                            // smaller so the patch name stays the lead
                            Row(horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)) {
                                ValueLabel(
                                    text = key,
                                    color = textColor,
                                    modifier = Modifier
                                        .alignByBaseline()
                                        .widthIn(max = keyMaxWidth)
                                )
                                Text(
                                    text = formatOptionValue(value),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .alignByBaseline()
                                        .weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The patches of the [sources] as plain text under [title] for the clipboard, options indented under their patch as shown. */
private fun patchListText(title: String, sources: List<SourcePatchEntries>): String =
    (listOf(title) + sources.map { source ->
        listOf(listOfNotNull(source.name, source.version).joinToString(" ")).plus(
            source.entries.flatMap { entry ->
                listOf("- ${entry.name}") + entry.options.map { [key, value] ->
                    "    $key: ${formatOptionValue(value)}"
                }
            }
        ).joinToString("\n")
    }).joinToString("\n\n")

/** A [SectionCard] headed by a [CardHeader], with [version] and [count] as badges. */
@Composable
fun LabeledSection(
    modifier: Modifier = Modifier,
    title: String? = null,
    version: String? = null,
    count: Int? = null,
    icon: ImageVector? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val effectiveVersion = version?.takeIf { it.isNotBlank() }
    // Edged in the color of the page it sits on, as the app's other cards are
    SectionCard(modifier = modifier.fillMaxWidth(), accentColor = LocalAccent.current) {
        Column {
            if (title != null || effectiveVersion != null || count != null) {
                CardHeader(
                    title = title,
                    icon = icon,
                    trailing = {
                        effectiveVersion?.let { StatusBadge(text = it) }
                        if (count != null) {
                            StatusBadge(text = count.toString(), tone = SemanticTone.Primary)
                        }
                    }
                )
            }
            Column(
                modifier = Modifier.padding(vertical = Defaults.SpaceMedium),
                verticalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)
            ) {
                content()
            }
        }
    }
}

private fun formatOptionValue(value: Any?): String = when (value) {
    null -> "null"
    is String -> value
    is Boolean -> value.toString()
    is Number -> value.toString()
    is List<*> -> if (value.isEmpty()) "[]" else value.joinToString(", ")
    else -> value.toString()
}
