/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.ui.model.HomeAppItem
import app.morphe.manager.ui.screen.shared.*
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.Visibility_off
import org.koin.compose.koinInject

/**
 * Confirmation dialog asking user whether to hide the app.
 */
@Composable
internal fun DialogHostScope.HideAppDialog(
    item: HomeAppItem,
    onDismiss: () -> Unit,
    onHide: () -> Unit
) {
    AppDialog(
        onDismissRequest = onDismiss,
        accentColor = rememberAppColor(item.packageName),
        title = stringResource(R.string.home_app_hide_title),
        description = stringResource(R.string.home_app_hide_message),
        footer = {
            AppDialogButtonRow(
                primaryText = stringResource(R.string.hide),
                primaryIcon = MaterialSymbols.Rounded.Visibility_off,
                onPrimaryClick = onHide,
                secondaryText = stringResource(android.R.string.cancel),
                onSecondaryClick = onDismiss
            )
        },
    ) {
        // Original app card preview
        AppCardLayout(
            gradientColors = item.gradientColors,
            onClick = {},
            modifier = Modifier.fillMaxWidth()
        ) {
            AppCardContent(
                packageName = item.id,
                storePackageName = item.packageName,
                packageInfo = item.packageInfo,
                displayName = item.displayName,
                subtitle = AppCardLine(stringResource(R.string.home_app_will_be_hidden))
            )
        }
    }
}

/** What hiding [apps] reports: the app by name when it is the only one, otherwise how many went. */
@Composable
internal fun appsHiddenMessage(apps: List<HomeAppItem>): String =
    appsVisibilityMessage(apps, R.string.home_app_hidden_named, R.plurals.home_apps_hidden_count)

/** Shows [item] again through [onUnhide], reporting it as [appsShownMessage] does. */
@Composable
internal fun unhideReporting(item: HomeAppItem, onUnhide: (String) -> Unit): () -> Unit =
    koinInject<UserMessages>().confirming(appsShownMessage(listOf(item))) { onUnhide(item.id) }

/** What showing [apps] again reports, as [appsHiddenMessage] does for hiding them. */
@Composable
internal fun appsShownMessage(apps: List<HomeAppItem>): String =
    appsVisibilityMessage(apps, R.string.home_app_shown_named, R.plurals.home_apps_shown_count)

@Composable
private fun appsVisibilityMessage(apps: List<HomeAppItem>, @StringRes named: Int, @PluralsRes counted: Int): String =
    apps.singleOrNull()?.let { stringResource(named, it.displayName) }
        ?: pluralStringResource(counted, apps.size, apps.size.toString())
