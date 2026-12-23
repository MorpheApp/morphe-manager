/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import app.morphe.manager.util.rememberIsAndroidTv
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/**
 * Pull down on [content] to [onRefresh], with a tick on the release that sets it off. Where
 * whatever reloads shows its own placeholders, [isRefreshing] can stay false and the indicator
 * then springs back as soon as it is let go. On a TV [RefreshAction] stands in for the pull.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AppPullToRefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /**
     * How far down the indicator comes out from, for content drawn under a header. Read where the
     * indicator is placed, so a header that eases its height moves it without recomposing.
     */
    indicatorTop: () -> Dp = { 0.dp },
    content: @Composable BoxScope.() -> Unit
) {
    val view = LocalView.current
    val state = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = {
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onRefresh()
        },
        modifier = modifier,
        state = state,
        // A remote pulls the list a little as it moves the focus and never lets go, which would leave
        // the indicator hanging
        enabled = enabled && !rememberIsAndroidTv(),
        indicator = {
            PullToRefreshDefaults.LoadingIndicator(
                state = state,
                isRefreshing = isRefreshing,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset { IntOffset(0, indicatorTop().roundToPx()) }
            )
        },
        content = content
    )
}

/**
 * Header button standing in for the pull of an [AppPullToRefreshBox] on a TV, whose remote has no
 * way to make it. Shows nothing on other devices.
 */
@Composable
fun RefreshAction(onRefresh: () -> Unit, enabled: Boolean) {
    if (!rememberIsAndroidTv()) return
    TitleAction(
        icon = MaterialSymbols.Rounded.Refresh,
        contentDescription = stringResource(R.string.refresh),
        onClick = onRefresh,
        style = TitleActionStyle.Neutral,
        enabled = enabled
    )
}
