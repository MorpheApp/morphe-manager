/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.system

import android.icu.text.DateIntervalFormat
import android.icu.util.DateInterval
import android.icu.util.ULocale
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import app.morphe.manager.domain.repository.PeopleRepository.Contribution
import app.morphe.manager.domain.repository.PeopleRepository.Person
import app.morphe.manager.ui.screen.shared.AccentAlpha
import app.morphe.manager.ui.screen.shared.Defaults
import app.morphe.manager.ui.screen.shared.FooterAction
import app.morphe.manager.ui.screen.shared.MenuShadowElevation
import app.morphe.manager.ui.screen.shared.ThemedIcon
import app.morphe.manager.ui.screen.shared.dialogSecondaryTextColor
import app.morphe.manager.ui.screen.shared.dialogTextColor
import app.morphe.manager.ui.screen.shared.icon
import app.morphe.manager.ui.screen.shared.menuBorder
import app.morphe.manager.ui.screen.shared.menuContainerColor
import app.morphe.manager.ui.screen.shared.shapedClickable
import app.morphe.manager.util.CodeHost
import app.morphe.manager.util.formatCount
import java.text.FieldPosition
import java.util.Locale

private val CardCorner = Defaults.CornerLargeIncreased
private val CardAvatarSize = 44.dp

// The arrow pointing up at the person, and how far it keeps from the sides of the card at most, so
// it never runs into a rounded corner
private val ArrowWidth = 16.dp
private val ArrowHeight = 8.dp
private val ArrowSideInset = 22.dp

private val SummaryDotSize = 6.dp

// The card grows out of its arrow, overshooting a little, as the menus of the app open, while the
// list fades it in as it does any row
private const val CARD_OPEN_MILLIS = 200
private const val CARD_OPEN_SCALE = 0.9f
private val CardOpenEasing = CubicBezierEasing(0.2f, 0.9f, 0.3f, 1.05f)

/**
 * What [person] committed in the period picked, in a card that opens under them in the list, its
 * arrow pointing up at their picture.
 *
 * @param arrowAt Where along the width of the card the person stands, from 0 at its left edge to
 *   1 at its right one.
 * @param onOpenUrl Opens a page the card links to: the person's profile or their commits.
 */
@Composable
internal fun ContributionCard(
    person: Person,
    contribution: Contribution,
    arrowAt: Float,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val locale = LocalConfiguration.current.locales[0]
    val accent = MaterialTheme.colorScheme.primary
    val textColor = dialogTextColor()
    val range = remember(contribution, locale) { monthRange(contribution, locale) }
    val commits = pluralStringResource(
        R.plurals.contributor_commits,
        contribution.commits,
        LocalContext.current.formatCount(contribution.commits.toLong())
    )

    val commitsSearchLabel = stringResource(R.string.contributor_commits_search)

    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        appear.animateTo(1f, tween(CARD_OPEN_MILLIS, easing = CardOpenEasing))
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = CARD_OPEN_SCALE + (1f - CARD_OPEN_SCALE) * appear.value
                scaleY = scaleX
                transformOrigin = TransformOrigin(pivotFractionX = arrowAt, pivotFractionY = 0f)
            }
            .cardWithArrow(
                arrowAt = arrowAt,
                color = menuContainerColor(),
                border = menuBorder()
            )
            // The strip the arrow stands in, over the card
            .padding(top = ArrowHeight)
            .semantics { paneTitle = person.name }
    ) {
        Column(modifier = Modifier.padding(Defaults.SpaceLarge)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceMedium)
            ) {
                PersonAvatar(person = person, entranceOrder = 0, size = CardAvatarSize, entrance = false)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = person.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = textColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    range?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = dialogSecondaryTextColor()
                        )
                    }
                }
                Text(
                    text = commits,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = accent,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.Top)
                        .background(accent.copy(alpha = AccentAlpha.STEP), Defaults.PillShape)
                        .shapedClickable(Defaults.PillShape, onClickLabel = commitsSearchLabel) {
                            onOpenUrl(contribution.commitSearchUrl(person.name))
                        }
                        .padding(horizontal = Defaults.SpaceSmall, vertical = Defaults.SpaceExtraSmall)
                )
            }
            if (contribution.summary.isNotEmpty()) {
                SummaryList(
                    lines = contribution.summary,
                    dotColor = accent,
                    textColor = textColor,
                    modifier = Modifier.padding(top = Defaults.SpaceMedium)
                )
            }
        }
        FooterAction(
            text = stringResource(R.string.contributor_profile),
            onClick = { onOpenUrl(person.url) },
            corner = CardCorner,
            textColor = textColor,
            dividerColor = MaterialTheme.colorScheme.outlineVariant,
            leading = { ThemedIcon(icon = CodeHost.GITHUB.icon, size = Defaults.IconSizeSmall) }
        )
    }
}

/** [lines] as a list, each after a small dot in [dotColor] centered on its first line. */
@Composable
private fun SummaryList(lines: List<String>, dotColor: Color, textColor: Color, modifier: Modifier = Modifier) {
    val style = MaterialTheme.typography.bodyMedium
    val dotTop = with(LocalDensity.current) { (style.lineHeight.toDp() - SummaryDotSize) / 2 }.coerceAtLeast(0.dp)
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)
    ) {
        lines.forEach { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall + Defaults.SpaceExtraSmall / 2)) {
                Box(
                    modifier = Modifier
                        .padding(top = dotTop, start = Defaults.SpaceExtraSmall / 2)
                        .size(SummaryDotSize)
                        .background(dotColor, CircleShape)
                )
                Text(text = line, style = style, color = textColor)
            }
        }
    }
}

/**
 * The months of the first and the latest commit of [contribution], such as "Mar - Nov 2026" in
 * the way of [locale], or null if the API does not say.
 */
private fun monthRange(contribution: Contribution, locale: Locale): String? {
    val first = contribution.first ?: return null
    val latest = contribution.latest ?: return null
    val format = DateIntervalFormat.getInstance("yMMM", ULocale.forLocale(locale))
    return format.format(
        DateInterval(first.toEpochMilli(), latest.toEpochMilli()),
        StringBuffer(),
        FieldPosition(0)
    ).toString()
}

/**
 * Fills the card in [color] with an edge of [border], its arrow sticking up out of it at [arrowAt]
 * of its width. The card stands [ArrowHeight] in from the top, the room the arrow takes.
 */
private fun Modifier.cardWithArrow(arrowAt: Float, color: Color, border: BorderStroke?): Modifier =
    this
        // Cast by the body alone, which keeps the outline convex as older versions of Android need
        .shadow(MenuShadowElevation, CardBodyShape, clip = false)
        .drawWithCache {
            val strokeWidth = border?.width?.toPx() ?: 0f
            val path = cardPath(size, arrowAt, strokeWidth / 2)
            onDrawBehind {
                drawPath(path, color)
                if (border != null) drawPath(path, border.brush, style = Stroke(strokeWidth))
            }
        }

/** The card without its arrow, see [cardWithArrow]. */
private val CardBodyShape = object : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val arrowHeight = with(density) { ArrowHeight.toPx() }
        val corner = with(density) { CardCorner.toPx() }
        return Outline.Rounded(RoundRect(0f, arrowHeight, size.width, size.height, CornerRadius(corner)))
    }
}

/**
 * The outline of the card and its arrow as one path, drawn [inset] in from the edges so a border
 * along it stays inside the card.
 */
private fun Density.cardPath(size: Size, arrowAt: Float, inset: Float): Path {
    val halfArrow = ArrowWidth.toPx() / 2
    val sideInset = ArrowSideInset.toPx()
    val corner = CardCorner.toPx() - inset
    val top = ArrowHeight.toPx() + inset
    val body = Path().apply {
        addRoundRect(RoundRect(inset, top, size.width - inset, size.height - inset, CornerRadius(corner)))
    }

    val wanted = arrowAt * size.width
    val arrowX = if (size.width > sideInset * 2) wanted.coerceIn(sideInset, size.width - sideInset) else size.width / 2
    // The base of the arrow reaches a little into the body, so the two join without a seam
    val overlap = inset + 1f
    val arrow = Path().apply {
        moveTo(arrowX - halfArrow, top + overlap)
        lineTo(arrowX, inset)
        lineTo(arrowX + halfArrow, top + overlap)
        close()
    }
    return Path.combine(PathOperation.Union, body, arrow)
}
