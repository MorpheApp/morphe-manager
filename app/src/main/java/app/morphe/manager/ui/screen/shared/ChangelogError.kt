/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.data.platform.NetworkInfo
import app.morphe.manager.util.simpleMessage
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import org.koin.compose.koinInject

/**
 * Takes the place of a changelog that could not be loaded, with a way to try again. Without a
 * connection it says so in plain words, since the error behind it is only a host that could not be
 * resolved.
 */
@Composable
fun ChangelogError(
    error: Throwable,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    networkInfo: NetworkInfo = koinInject()
) {
    // Read once per failure, so the text does not change under the user while they retry
    val offline = remember(error) { !networkInfo.isConnected() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(LocalPageInsets.current.contentPadding),
        contentAlignment = Alignment.Center
    ) {
        EmptyState(
            message = if (offline) {
                stringResource(R.string.no_network_toast)
            } else {
                stringResource(R.string.changelog_download_fail, error.simpleMessage().orEmpty())
            },
            icon = if (offline) MaterialSymbols.Rounded.Cloud_off else MaterialSymbols.Rounded.Error,
            action = CardAction(
                icon = MaterialSymbols.Rounded.Refresh,
                label = stringResource(R.string.retry),
                onClick = onRetry
            )
        )
    }
}
