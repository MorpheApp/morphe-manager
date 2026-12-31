/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import app.morphe.manager.ui.screen.shared.AppIcon
import app.morphe.manager.ui.screen.shared.SubpageScaffold
import app.morphe.manager.ui.screen.shared.rememberAppColor

/**
 * Page of a step in setting a run up, headed by the app the run is for.
 *
 * @param packageName The app, null in a run for any app, whose pages are headed by the step alone.
 */
@Composable
internal fun RunStepScaffold(
    title: String,
    packageName: String?,
    appName: String,
    onBack: () -> Unit,
    footer: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) = SubpageScaffold(
    title = title,
    onBack = onBack,
    subtitle = appName.takeIf { packageName != null },
    icon = packageName?.let { app ->
        { modifier -> AppIcon(packageName = app, contentDescription = null, modifier = modifier) }
    },
    accentColor = rememberAppColor(packageName),
    footer = footer,
    content = content
)
