/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import app.morphe.manager.R
import app.morphe.manager.util.KnownApps
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/**
 * Page of a creator that makes a picture for an app to be patched with, such as its icon or its
 * header. Headed by the app as the options that open it are, with the steps below as cards and the
 * guide to them a tap away.
 *
 * @param guideTitle Heads the guide and names the action that opens it.
 * @param guide The guide's sections, each a title over what it explains.
 * @param isCreating Covers the page while the files are written, and keeps it from closing.
 */
@Composable
fun DialogHostScope.CreatorDialogFrame(
    packageName: String,
    title: String,
    guideTitle: String,
    guide: List<Pair<String, String>>,
    createEnabled: Boolean,
    isCreating: Boolean,
    onCreate: () -> Unit,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    var showGuide by remember { mutableStateOf(false) }

    val leave = { if (!isCreating) onDismiss() }
    DialogShell(onDismissRequest = leave) {
        PageScaffold(
            header = {
                PageHeader(
                    title = title,
                    subtitle = KnownApps.getAppName(packageName),
                    icon = { modifier ->
                        AppIcon(packageName = packageName, contentDescription = null, modifier = modifier)
                    },
                    onBack = leave
                ) {
                    TitleAction(
                        icon = MaterialSymbols.Rounded.Info,
                        contentDescription = guideTitle,
                        onClick = { showGuide = true },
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

        ContentOverlay(visible = isCreating) {
            PulsingLogoWithCaption(caption = stringResource(R.string.creating))
        }
    }

    DialogHost(visible = showGuide) {
        CreatorGuideDialog(title = guideTitle, sections = guide, onDismiss = { showGuide = false })
    }
}

/** One step of a creator, headed as the option cards that open it are. */
@Composable
fun CreatorCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    OptionCard(OptionHeading(title = title, description = "", required = false, missing = false), content = content)
}

/** A creator's guide, each section a title over what it explains. */
@Composable
private fun DialogHostScope.CreatorGuideDialog(
    title: String,
    sections: List<Pair<String, String>>,
    onDismiss: () -> Unit
) {
    AppDialog(
        onDismissRequest = onDismiss,
        title = title,
        footer = {
            DismissFooter(onDismiss = onDismiss)
        }
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Defaults.SpaceLarge)
        ) {
            sections.forEach { [sectionTitle, body] ->
                Column(verticalArrangement = Arrangement.spacedBy(Defaults.SpaceExtraSmall)) {
                    Text(
                        text = sectionTitle,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = body,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
