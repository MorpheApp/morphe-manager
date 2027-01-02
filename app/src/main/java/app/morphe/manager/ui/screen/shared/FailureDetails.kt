/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.roundedfilled.Check
import com.composables.icons.materialsymbols.roundedfilled.Priority_high

/**
 * Content of a page about something that went wrong with one app, set the way the result of a
 * patching run is: its [icon] marked in [tone] over the [status], its [name] and what to do
 * about it, plain or an [AnnotatedString], then the [details]. Centered between the page's bars,
 * and scrolled once it outgrows them, see [PageHero].
 *
 * @param tone Success for a problem solved while it is on screen, which marks the [icon] with a check.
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
    iconFraction: Float = 1f,
    details: (@Composable () -> Unit)? = null
) {
    PageScrollColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(Defaults.SpaceLarge, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        PageHero(
            title = name,
            picture = {
                MarkedIcon(
                    mark = if (tone == SemanticTone.Success) {
                        MaterialSymbols.RoundedFilled.Check
                    } else {
                        MaterialSymbols.RoundedFilled.Priority_high
                    },
                    markColor = tone.accent,
                    iconSize = ResultIconSize,
                    contentFraction = iconFraction,
                    modifier = Modifier.padding(bottom = IconMarkOverhang),
                    content = icon
                )
            },
            caption = { StatusBadge(text = status, tone = tone) },
            message = message
        )
        details?.invoke()
    }
}
