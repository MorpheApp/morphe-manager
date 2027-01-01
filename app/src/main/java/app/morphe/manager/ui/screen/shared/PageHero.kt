/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow

/**
 * What a page asks or tells, at the head of its content: a [picture] of what it is about, the
 * [title] and the [message] on it. A window with little height leaves the picture out.
 *
 * @param caption Stands between the [picture] and the [title], such as a [StatusBadge] on what is pictured.
 * @param subtitle Places what the [title] names, such as where a source comes from.
 * @param message Plain or an [AnnotatedString].
 */
@Composable
fun PageHero(
    title: String,
    modifier: Modifier = Modifier,
    picture: (@Composable () -> Unit)? = null,
    caption: (@Composable () -> Unit)? = null,
    subtitle: String? = null,
    message: CharSequence? = null,
    titleStyle: TextStyle = MaterialTheme.typography.headlineMedium
) {
    val showsPicture = rememberWindowSize().heightSizeClass != WindowHeightSizeClass.Compact

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)
    ) {
        if (picture != null && showsPicture) {
            Box(modifier = Modifier.padding(bottom = Defaults.SpaceSmall)) { picture() }
        }
        caption?.invoke()
        Text(
            text = title,
            style = titleStyle.copy(lineBreak = LineBreak.Heading),
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() }
        )
        if (subtitle != null) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (message != null) {
            Text(
                text = message as? AnnotatedString ?: AnnotatedString(message.toString()),
                style = MaterialTheme.typography.bodyLarge.copy(lineBreak = LineBreak.Heading),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

/**
 * A page that asks or tells one thing rather than being a place to look around: its [title] heads the
 * [content] as a [PageHero], the two held in the middle while they are shorter than the page. The
 * header names the [subject].
 *
 * @param subject What the [title] is asked of, such as the app a run is for.
 * @param subjectPackage The app the [subject] names, whose icon stands beside it. Null where it is no one app.
 * @param loading Holds the [content] back until what it shows is read, see [PageBody].
 * @param footer The page's actions, see [PageScaffold].
 */
@Composable
fun HeroScaffold(
    title: String,
    subject: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subjectPackage: String? = null,
    message: CharSequence? = null,
    accentColor: Color? = null,
    loading: Boolean = false,
    footer: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    PageScaffold(
        header = {
            PageHeader(
                title = subject,
                icon = subjectPackage?.let { packageName ->
                    { modifier ->
                        AppIcon(
                            packageName = packageName,
                            contentDescription = null,
                            placeholderGradientColors = rememberAppGradient(packageName),
                            modifier = modifier
                        )
                    }
                },
                onBack = onBack
            )
        },
        modifier = modifier,
        accentColor = accentColor,
        footer = footer
    ) {
        PageBody(loading) {
            PageScrollColumn(
                verticalArrangement = Arrangement.spacedBy(Defaults.SpaceLarge, Alignment.CenterVertically)
            ) {
                PageHero(
                    title = title,
                    message = message,
                    titleStyle = MaterialTheme.typography.headlineSmall
                )
                content()
            }
        }
    }
}
