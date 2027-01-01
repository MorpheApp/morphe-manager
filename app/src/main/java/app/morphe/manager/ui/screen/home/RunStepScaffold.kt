/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.morphe.manager.ui.screen.shared.AppIcon
import app.morphe.manager.ui.screen.shared.HeroScaffold
import app.morphe.manager.ui.screen.shared.IconDisc
import app.morphe.manager.ui.screen.shared.rememberAppColor
import app.morphe.manager.ui.screen.shared.rememberAppGradient
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.Android

/** Size of the app's icon over a step, smaller than over a result to leave room for what the step asks. */
private val StepIconSize = 72.dp

/**
 * Page of a step in setting a run up, which its [title] asks under the icon and the name of the app
 * the run is for.
 *
 * @param packageName The app, null in a run for any app.
 * @param message What there is to know for the step.
 */
@Composable
internal fun RunStepScaffold(
    title: String,
    packageName: String?,
    appName: String,
    onBack: () -> Unit,
    message: CharSequence? = null,
    footer: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) = HeroScaffold(
    title = title,
    onBack = onBack,
    picture = {
        val modifier = Modifier.size(StepIconSize)
        if (packageName == null) {
            IconDisc(MaterialSymbols.Rounded.Android, modifier)
        } else {
            AppIcon(
                packageName = packageName,
                contentDescription = null,
                placeholderGradientColors = rememberAppGradient(packageName),
                modifier = modifier
            )
        }
    },
    caption = packageName?.let {
        {
            Text(
                text = appName,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    },
    message = message,
    accentColor = rememberAppColor(packageName),
    footer = footer,
    content = content
)
