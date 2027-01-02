/*
 * Copyright 2027 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.appearance

import androidx.compose.runtime.Composable
import app.morphe.manager.ui.screen.shared.*

/**
 * A setting picked among a few [options] under its [title], with what the picked one does below them.
 *
 * @param texts What else a search finds the setting by, such as what its [details] set.
 * @param details What the picked option leaves to set, found along with it.
 * @param rows Settings that go with this one, each found on its own.
 */
@Composable
internal fun <T> OptionSection(
    title: String,
    options: List<IconOption<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    texts: List<String> = emptyList(),
    details: @Composable () -> Unit = {},
    rows: @Composable () -> Unit = {}
) {
    SettingsSection(title = title) {
        SearchableSetting(options.flatMap { listOf(it.label, it.description) } + texts + title) {
            FoldingColumn(spacing = Defaults.SpaceLarge) {
                IconOptionGroup(options = options, selected = selected, onSelect = onSelect)
                FoldingCrossfade(value = options.find { it.value == selected }?.description) { SettingsFooter(text = it) }
                details()
            }
        }
        rows()
    }
}
