/*
 * Copyright 2027 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp

/** Height of a window that holds a pinned preview and still leaves the options most of its room. */
private val PinnedPreviewMinHeight = 700.dp

/**
 * A page picking how something looks or behaves, with a live [preview] of it in sight while the
 * [options] scroll: pinned under the header, or in a pane of its own where the window has the room
 * for one. In a low window it scrolls along.
 *
 * @param footer The page's actions, see [PageScaffold].
 */
@Composable
fun PreviewScaffold(
    title: String,
    onBack: () -> Unit,
    preview: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    footer: (@Composable () -> Unit)? = null,
    options: @Composable ColumnScope.() -> Unit
) {
    val split = hasRoomForPanes()
    val pinned = !split && windowSizeDp().height >= PinnedPreviewMinHeight
    val optionsPane: @Composable BoxScope.() -> Unit = {
        PageScrollColumn(verticalArrangement = Arrangement.spacedBy(Defaults.SpaceLarge)) {
            if (!split && !pinned) preview()
            options()
        }
    }

    PageScaffold(
        header = {
            PageHeader(title = title, onBack = onBack)
            if (pinned) Box(modifier = Modifier.padding(top = Defaults.SpaceLarge)) { preview() }
        },
        modifier = modifier,
        footer = footer,
        sidePane = optionsPane.takeIf { split }
    ) {
        if (split) PageScrollColumn { preview() } else optionsPane()
    }
}

/** Frame around a preview showing a part of the app, cut off at its edges. */
@Composable
fun PreviewStage(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val shape = RoundedCornerShape(Defaults.CornerExtraLarge)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .cardBorder(CardBorder.neutral, shape)
            .padding(Defaults.SpaceMedium),
        content = content
    )
}
