/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.util.KnownApps
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/**
 * Page of a creator that makes a picture for an app to be patched with, such as its icon or its
 * header. Headed by the app as the options that open it are, with the steps below as cards and the
 * guide to them a tap away.
 *
 * @param guide The page explaining the steps.
 * @param isCreating Covers the page while the files are written, and keeps it from closing.
 */
@Composable
fun CreatorScaffold(
    packageName: String,
    title: String,
    guide: Screen.CreatorGuide,
    createEnabled: Boolean,
    isCreating: Boolean,
    onCreate: () -> Unit,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val navigator = LocalNavigator.current

    PageScaffold(
        header = {
            PageHeader(
                title = title,
                subtitle = KnownApps.getAppName(packageName),
                icon = { modifier ->
                    AppIcon(packageName = packageName, contentDescription = null, modifier = modifier)
                },
                onBack = onBack
            ) {
                TitleAction(
                    icon = MaterialSymbols.Rounded.Info,
                    contentDescription = stringResource(guide.titleRes),
                    onClick = { navigator.open(guide) },
                    style = TitleActionStyle.Accent
                )
            }
        },
        accentColor = rememberAppColor(packageName),
        alwaysShowBand = true,
        footer = {
            AppDialogButton(
                text = title,
                onClick = onCreate,
                enabled = createEnabled && !isCreating,
                icon = MaterialSymbols.Rounded.Save,
                modifier = Modifier.fillMaxWidth()
            )
        }
    ) {
        // Spaced as the option cards that open the creator
        PageScrollColumn(verticalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall), content = content)
    }

    if (isCreating) BusyDialog(caption = stringResource(R.string.creating))
}

/** One step of a creator, headed as the option cards that open it are. */
@Composable
fun CreatorCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    OptionCard(OptionHeading(title = title, description = "", required = false, missing = false), content = content)
}

/** A creator's guide, each of its [sections] a title over what it explains, set as the steps are. */
@Composable
fun CreatorGuideScreen(@StringRes titleRes: Int, sections: List<Pair<Int, Int>>, onBack: () -> Unit) {
    SubpageScaffold(title = stringResource(titleRes), onBack = onBack, spacing = Defaults.SpaceSmall) {
        sections.forEach { [title, body] ->
            CreatorCard(title = stringResource(title)) {
                Text(
                    text = stringResource(body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
