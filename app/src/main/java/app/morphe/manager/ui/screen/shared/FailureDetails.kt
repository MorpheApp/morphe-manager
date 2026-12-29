/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.roundedfilled.Priority_high

/** The size a patching run's result gives the app's icon on a phone. */
private val FailureIconSize = 112.dp

/**
 * Content of a [ListDialog] about something that went wrong with one app, set the way the result
 * of a patching run is: its [icon] marked in [tone] over the [status], its [name] and what to do
 * about it, plain or an [AnnotatedString], then the [details]. Centered between the dialog's bars,
 * and scrolled once it outgrows them.
 *
 * @param mark What marks the [icon], for a problem solved while it is on screen.
 * @param iconFraction Share of its slot the [icon] covers, as [AppIconContentFraction] for an app's.
 */
@Composable
fun FailureDetails(
    status: String,
    name: String,
    message: CharSequence,
    icon: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    tone: SemanticTone = SemanticTone.Error,
    mark: ImageVector = MaterialSymbols.RoundedFilled.Priority_high,
    iconFraction: Float = 1f,
    details: (@Composable () -> Unit)? = null
) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        DialogScrollColumn {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Defaults.SpaceLarge)
            ) {
                MarkedIcon(
                    mark = mark,
                    markColor = tone.accent,
                    iconSize = FailureIconSize,
                    contentFraction = iconFraction,
                    modifier = Modifier.padding(bottom = IconMarkOverhang),
                    content = icon
                )
                StatusBadge(text = status, tone = tone)
                Text(
                    text = name,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = dialogTextColor(),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() }
                )
                Text(
                    text = message as? AnnotatedString ?: AnnotatedString(message.toString()),
                    style = MaterialTheme.typography.bodyLarge,
                    color = dialogSecondaryTextColor(),
                    textAlign = TextAlign.Center
                )
                details?.invoke()
            }
        }
    }
}
