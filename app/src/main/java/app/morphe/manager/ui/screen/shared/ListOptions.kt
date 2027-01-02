/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import app.morphe.manager.domain.manager.SortModeSpec
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/** One option of a [ListOptionSection]. */
data class ListOption<T>(val value: T, val title: String)

/**
 * One way a list is arranged, such as its order, with what a [ListOptionsAction] offers for it.
 *
 * @param narrows Whether the [current] option hides part of the list, as a filter does off its default.
 */
class ListOptionSection<T>(
    @param:StringRes val titleRes: Int,
    val current: T,
    val options: List<ListOption<T>>,
    val narrows: Boolean = false,
    val onSelect: (T) -> Unit
) {
    val currentTitle: String? get() = options.find { it.value == current }?.title
}

/**
 * A [ListOptionSection] offering every mode of [T]: the [default] first, as what the list comes back
 * to, then the rest alphabetically rather than in declaration order. Every menu then agrees on where
 * an option sits, including the ones the enums share.
 */
@Composable
inline fun <reified T> listOptionSection(
    @StringRes titleRes: Int,
    current: T,
    default: T,
    narrows: Boolean = false,
    noinline onSelect: (T) -> Unit
): ListOptionSection<T> where T : Enum<T>, T : SortModeSpec {
    val options = enumValues<T>()
        .map { mode -> ListOption(value = mode, title = stringResource(mode.labelRes)) }
        .sortedWith(
            compareBy<ListOption<T>> { it.value != default }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title }
        )
    return ListOptionSection(titleRes, current, options, narrows, onSelect)
}

/**
 * Header button opening a menu of how a list is arranged. The options of the first of the [sections]
 * are in it at once, as the ones changed most. Each other section is an entry naming its option in
 * effect, which opens a menu of its own in place of this one. Picking an option closes either.
 *
 * Only a section that narrows the list marks the button: an order or a grouping is kept for good, so
 * a mark for it would never go away.
 *
 * @param more Further entries at the end of the menu, told how to close it.
 */
@Composable
fun ListOptionsAction(
    sections: List<ListOptionSection<*>>,
    modifier: Modifier = Modifier,
    icon: ImageVector = MaterialSymbols.Rounded.Sort.autoMirrored,
    enabled: Boolean = true,
    more: (@Composable (close: () -> Unit) -> Unit)? = null
) {
    // Index of the section whose options are open, null while no menu is
    var openSection by remember { mutableStateOf<Int?>(null) }
    val close = { openSection = null }
    val state = optionsInEffect(sections)
    // A menu keeps showing the option it opened on, as moving the check would resize it while it fades
    val shown = rememberWhileVisible(openSection != null, sections)

    // The menus hang off the button, so they open under the header's end
    Box(modifier = modifier) {
        TitleAction(
            icon = icon,
            contentDescription = stringResource(sections.first().titleRes),
            onClick = { openSection = 0 },
            modifier = Modifier.semantics { state?.let { stateDescription = it } },
            style = TitleActionStyle.Toggle,
            active = openSection != null,
            marked = sections.any { it.narrows },
            enabled = enabled
        )
        shown.forEachIndexed { index, section ->
            AppDropdownMenu(expanded = openSection == index, onDismissRequest = close) {
                if (index > 0) {
                    WayBackEntry(title = stringResource(section.titleRes), onClick = { openSection = 0 })
                    MenuDivider()
                }
                OptionEntries(section, onPicked = close)
                if (index == 0) {
                    if (shown.size > 1) MenuDivider()
                    shown.drop(1).forEachIndexed { other, leading ->
                        LeadingEntry(section = leading, onClick = { openSection = other + 1 })
                    }
                    if (more != null) {
                        MenuDivider()
                        more(close)
                    }
                }
            }
        }
    }
}

/** The order of a list as its button reads it out, along with the filter while one narrows the list. */
@Composable
private fun optionsInEffect(sections: List<ListOptionSection<*>>): String? {
    val order = sections.first().currentTitle
    val filter = sections.drop(1).find { it.narrows }?.currentTitle
    return if (order != null && filter != null) {
        stringResource(R.string.list_options_state_description, order, filter)
    } else {
        order
    }
}

/** The options of [section], the one in effect checked. */
@Composable
private fun <T> OptionEntries(section: ListOptionSection<T>, onPicked: () -> Unit) {
    section.options.forEach { option ->
        AppDropdownMenuItem(
            text = option.title,
            onClick = {
                section.onSelect(option.value)
                onPicked()
            },
            selected = option.value == section.current
        )
    }
}

/** Names [section] with its option in effect, leading to the rest of them. */
@Composable
private fun LeadingEntry(section: ListOptionSection<*>, onClick: () -> Unit) {
    AppDropdownMenuItem(
        text = stringResource(section.titleRes),
        onClick = onClick,
        value = section.currentTitle,
        trailing = {
            Icon(
                imageVector = MaterialSymbols.Rounded.Chevron_right.autoMirrored,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    )
}

/** Heads the menu of a section with its [title], which leads back to the menu it was opened from. */
@Composable
private fun WayBackEntry(title: String, onClick: () -> Unit) {
    val description = "${stringResource(R.string.back)}, $title"
    AppDropdownMenuItem(
        text = title,
        onClick = onClick,
        modifier = Modifier.semantics { contentDescription = description },
        leadingIcon = MaterialSymbols.Rounded.Arrow_back.autoMirrored
    )
}
