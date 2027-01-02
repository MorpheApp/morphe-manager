/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/**
 * What a page's header is given over to while its list is picked from, a [ListSelection], or dragged
 * into order, a [ListReorder]. The way back out of the page, its controls and its search give way to
 * [Actions], and are back as they were once it is over.
 */
@Stable
interface HeaderTakeover {
    /** Stands in for the page's title, which stays where this is null. */
    val title: String?
        @Composable get() = null

    /** Stands in for the line under the title, which stays where this is null. */
    val subtitle: String?
        @Composable get() = null

    /** The controls of what is under way, along with what back does meanwhile. */
    @Composable
    fun Actions()
}

/**
 * A list being picked from: how many of its rows are, and the controls of the [selection] itself.
 * What can be done with the rows is on a [SelectionBar] under the list.
 *
 * @param scope The rows the list shows, which are all that "select all" reaches, so nothing unseen
 *   is picked by it.
 * @param detail What the picked rows come to, such as their size.
 * @param onReorder Goes on to drag the list into order, see [ListReorder]. Null for a list with no
 *   order to drag.
 * @param canReorder Whether the picked rows share one order, unlike those of several groups.
 */
@Stable
internal class ListSelection<K : Any>(
    private val selection: SelectionState<K>,
    private val scope: List<K>,
    private val detail: String? = null,
    private val onReorder: (() -> Unit)? = null,
    private val canReorder: Boolean = true
) : HeaderTakeover {
    override val title: String
        @Composable get() = "${selection.size} ${stringResource(R.string.state_selected).lowercase()}"

    override val subtitle: String?
        @Composable get() = detail

    @Composable
    override fun Actions() {
        BackHandler(onBack = selection::end)

        if (onReorder != null) {
            TitleAction(
                icon = MaterialSymbols.Rounded.Reorder,
                contentDescription = stringResource(R.string.reorder_list),
                onClick = onReorder,
                style = TitleActionStyle.Neutral,
                enabled = canReorder && selection.isNotEmpty
            )
        }
        // The rest of what is picked may be out of sight behind a search, and is left as it is
        val allPicked = scope.isNotEmpty() && selection.keys.toSet().containsAll(scope)
        TitleAction(
            icon = if (allPicked) MaterialSymbols.Rounded.Remove_done else MaterialSymbols.Rounded.Done_all,
            contentDescription = stringResource(if (allPicked) R.string.deselect_all else R.string.select_all),
            onClick = { selection.setAll(if (allPicked) selection.keys - scope.toSet() else selection.keys + scope) },
            style = TitleActionStyle.Toggle,
            active = allPicked,
            enabled = scope.isNotEmpty()
        )
        TitleAction(
            icon = MaterialSymbols.Rounded.Close,
            contentDescription = stringResource(android.R.string.cancel),
            onClick = selection::end,
            style = TitleActionStyle.Neutral
        )
    }
}
