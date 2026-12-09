/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.system

import android.icu.text.DateIntervalFormat
import android.icu.util.DateInterval
import android.icu.util.ULocale
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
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
import app.morphe.manager.ui.screen.shared.AnimatedModal
import app.morphe.manager.ui.screen.shared.Defaults
import app.morphe.manager.ui.screen.shared.FooterAction
import app.morphe.manager.ui.screen.shared.MenuShadowElevation
import app.morphe.manager.ui.screen.shared.ThemedIcon
import app.morphe.manager.ui.screen.shared.dialogSecondaryTextColor
import app.morphe.manager.ui.screen.shared.dialogTextColor
import app.morphe.manager.ui.screen.shared.icon
import app.morphe.manager.ui.screen.shared.menuBorder
import app.morphe.manager.ui.screen.shared.menuContainerColor
import app.morphe.manager.ui.screen.shared.rememberLatest
import app.morphe.manager.ui.screen.shared.shapedClickable
import app.morphe.manager.util.CodeHost
import app.morphe.manager.util.formatCount
import java.text.FieldPosition
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

private val CardMaxWidth = 360.dp

// Room the card keeps from the edges of the screen
private val CardScreenMargin = Defaults.SpaceMedium

private val CardCorner = Defaults.CornerLargeIncreased
private val CardAvatarSize = 44.dp

// The arrow pointing at the person, and how far it keeps from the sides of the card at most, so
// it never runs into a rounded corner
private val ArrowWidth = 16.dp
private val ArrowHeight = 8.dp
private val ArrowSideInset = 22.dp

private val SummaryDotSize = 6.dp

// The card grows out of its arrow, overshooting a little, as the menus of the app open
private const val CARD_OPEN_MILLIS = 200
private const val CARD_OPEN_SCALE = 0.9f
private val CardOpenEasing = CubicBezierEasing(0.2f, 0.9f, 0.3f, 1.05f)

// A quick fade as the card closes, shorter than it takes to open
private const val CARD_CLOSE_MILLIS = 120

/**
 * Where the card stands against the person it opened from, as worked out when it is placed: under
 * them or over them, and where along its width their picture is.
 */
private class CardPlacement {
    var below by mutableStateOf(true)

    /** From the left edge of the card, in pixels. */
    var arrowX by mutableFloatStateOf(0f)

    /** Whether the side of the person the card stands on has been picked, once, as it opened. */
    var placed = false

    /** How far the list is to scroll to bring the whole card into view, once it has been placed. */
    var scrollBy by mutableStateOf<Float?>(null)
}

/**
 * The card open for someone.
 *
 * @param anchor Bounds of the cell of the person in the window, which the card points at, or null
 *   while the cell is scrolled away.
 */
internal class OpenContribution(
    val person: Person,
    val contribution: Contribution,
    val anchor: () -> Rect?,
)

/**
 * What someone committed in the period picked, in a small card that opens from them and points at
 * their picture, in a modal over the dialog while [open]. It fades out once [open] turns null.
 *
 * The card stands in a layer over the whole screen, which takes every tap past it. Such a tap only
 * goes to [onTapOutside], with its place in the window, so a tap on someone else can open their
 * card in place of this one while a tap anywhere else does nothing but close it. A drag on the
 * layer scrolls [listState] instead, and the card moves with the person it points at.
 *
 * @param band Where in the window the card is kept, between the bars of the dialog, or null
 *   while the list is not laid out.
 * @param onDismiss Called for back.
 * @param onOpenUrl Opens a page the card links to: the person's profile or their commits.
 */
@Composable
internal fun ContributionOverlay(
    open: OpenContribution?,
    listState: LazyListState,
    band: () -> Rect?,
    onTapOutside: (Offset) -> Unit,
    onDismiss: () -> Unit,
    onOpenUrl: (String) -> Unit
) {
    // Held past the point the caller drops it, so the card has something to fade out
    val shown = rememberLatest(open)

    AnimatedModal(visible = open != null) { visibility ->
        BackHandler(enabled = open != null, onBack = onDismiss)
        if (shown != null) {
            ContributionLayer(
                shown = shown,
                visibility = visibility,
                listState = listState,
                band = band,
                onTapOutside = onTapOutside,
                onOpenUrl = onOpenUrl
            )
        }
    }
}

@Composable
private fun ContributionLayer(
    shown: OpenContribution,
    visibility: MutableTransitionState<Boolean>,
    listState: LazyListState,
    band: () -> Rect?,
    onTapOutside: (Offset) -> Unit,
    onOpenUrl: (String) -> Unit
) {
    val margin = with(LocalDensity.current) { CardScreenMargin.toPx() }
    val tapOutside by rememberUpdatedState(onTapOutside)
    // Placed anew for each person, who may well stand somewhere else in the list
    val placement = remember(shown.person.name) { CardPlacement() }
    val layer = remember { LayerState() }
    LaunchedEffect(placement) {
        val distance = snapshotFlow { placement.scrollBy }.filterNotNull().first()
        listState.animateScrollBy(distance)
    }
    Layout(
        content = {
            AnimatedVisibility(
                visibleState = visibility,
                // The card grows in by itself, out of its arrow
                enter = EnterTransition.None,
                exit = fadeOut(tween(CARD_CLOSE_MILLIS))
            ) {
                // Opened anew for someone else, so their card grows in as well
                key(shown.person.name) {
                    ContributionCard(
                        person = shown.person,
                        contribution = shown.contribution,
                        placement = placement,
                        onOpenUrl = onOpenUrl
                    )
                }
            }
        },
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { layer.coordinates = it }
            // The list under the layer scrolls as it would without the card
            .scrollable(
                state = listState,
                orientation = Orientation.Vertical,
                reverseDirection = ScrollableDefaults.reverseDirection(
                    LocalLayoutDirection.current,
                    Orientation.Vertical,
                    reverseScrolling = false
                )
            )
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val coordinates = layer.coordinates?.takeIf { it.isAttached } ?: return@detectTapGestures
                    val point = coordinates.localToWindow(offset)
                    // The card takes its own taps; any left over on it are not taps past it
                    if (layer.card.contains(point)) return@detectTapGestures
                    tapOutside(point)
                }
            }
            // Taps and drags are taken all over the screen, while the card keeps clear of the bars and edges
            .safeDrawingPadding()
            .padding(CardScreenMargin)
    ) { measurables, constraints ->
        val card = measurables.firstOrNull()?.measure(constraints.copy(minWidth = 0, minHeight = 0))
        layout(constraints.maxWidth, constraints.maxHeight) {
            // Placed again as the list scrolls, to move with the person
            listState.firstVisibleItemIndex
            listState.firstVisibleItemScrollOffset
            layer.card = Rect.Zero
            val origin = coordinates?.takeIf { it.isAttached }?.positionInWindow() ?: return@layout
            card ?: return@layout
            val anchorInWindow = shown.anchor() ?: return@layout
            val area = Rect(0f, 0f, constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
            val kept = band()?.translate(-origin)?.intersect(area.inflate(margin)) ?: area
            val anchor = anchorInWindow.translate(-origin)
            val height = card.height.toFloat()

            if (!placement.placed) {
                placement.placed = true
                val room = listState.scrollRoom()
                placement.below = cardGoesBelow(
                    spaceBelow = kept.bottom - anchor.bottom,
                    spaceAbove = anchor.top - kept.top,
                    height = height,
                    roomBelow = room.after,
                    roomAbove = room.before
                )
                val top = if (placement.below) anchor.bottom else anchor.top - height
                placement.scrollBy = cardScroll(placement.below, top, height, kept.top, kept.bottom)
            }
            val below = placement.below
            val center = anchor.center.x
            val x = (center - card.width / 2f).coerceAtMost(area.right - card.width).coerceAtLeast(area.left)
            val y = if (below) anchor.bottom else anchor.top - height

            placement.arrowX = center - x
            layer.card = Rect(origin + Offset(x, y), Size(card.width.toFloat(), height))
            card.place(x.roundToInt(), y.roundToInt())
        }
    }
}

/** How far a list can scroll back to its start and on to its end, in pixels. */
private class ScrollRoom(val before: Float, val after: Float)

/**
 * How far the list can scroll either way, guessed for the rows not laid out from the size of the
 * ones that are.
 */
private fun LazyListState.scrollRoom(): ScrollRoom {
    val info = layoutInfo
    val items = info.visibleItemsInfo
    if (items.isEmpty()) return ScrollRoom(0f, 0f)
    val rowSize = items.sumOf { it.size }.toFloat() / items.size + info.mainAxisItemSpacing
    val first = items.first()
    val last = items.last()
    val before = if (canScrollBackward) (-first.offset).coerceAtLeast(0) + first.index * rowSize else 0f
    val after = if (canScrollForward) {
        (last.offset + last.size + info.afterContentPadding - info.viewportEndOffset).coerceAtLeast(0) +
            (info.totalItemsCount - 1 - last.index) * rowSize
    } else 0f
    return ScrollRoom(before, after)
}

/**
 * Whether the card stands under the person rather than over them: under them if it fits there, over
 * them if it fits there instead. A card fitting neither side goes where scrolling the list can
 * bring all of it into view, the side with more room if both can, and under the person if neither
 * can, where its top stays in view. A list near its start cannot scroll far enough to show a tall
 * card over someone.
 */
private fun cardGoesBelow(spaceBelow: Float, spaceAbove: Float, height: Float, roomBelow: Float, roomAbove: Float): Boolean {
    if (spaceBelow >= height) return true
    if (spaceAbove >= height) return false
    val fitsBelow = spaceBelow + roomBelow >= height
    val fitsAbove = spaceAbove + roomAbove >= height
    return if (fitsBelow && fitsAbove) spaceBelow >= spaceAbove else fitsBelow || !fitsAbove
}

/**
 * How far to scroll the list to bring a card at [top] all into the room from [keptTop] to
 * [keptBottom], or for one taller than that, until its top is at [keptTop]. Zero for a card in view.
 */
private fun cardScroll(below: Boolean, top: Float, height: Float, keptTop: Float, keptBottom: Float): Float =
    if (below) {
        minOf(top + height - keptBottom, top - keptTop).coerceAtLeast(0f)
    } else {
        -(keptTop - top).coerceAtLeast(0f)
    }

/** Where the card and the layer under it stand in the window, for telling a tap on the card from one past it. */
private class LayerState {
    var coordinates: LayoutCoordinates? = null
    var card: Rect = Rect.Zero
}

@Composable
private fun ContributionCard(
    person: Person,
    contribution: Contribution,
    placement: CardPlacement,
    onOpenUrl: (String) -> Unit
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
        modifier = Modifier
            .widthIn(max = CardMaxWidth)
            .fillMaxWidth()
            .graphicsLayer {
                val shown = appear.value
                alpha = shown.coerceIn(0f, 1f)
                scaleX = CARD_OPEN_SCALE + (1f - CARD_OPEN_SCALE) * shown
                scaleY = scaleX
                transformOrigin = TransformOrigin(
                    pivotFractionX = if (size.width > 0f) (placement.arrowX / size.width).coerceIn(0f, 1f) else 0.5f,
                    pivotFractionY = if (placement.below) 0f else 1f
                )
            }
            .cardWithArrow(
                placement = placement,
                color = menuContainerColor(),
                border = menuBorder()
            )
            // The strips the arrow stands in, over the card or under it
            .padding(vertical = ArrowHeight)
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
 * Fills the card in [color] with an edge of [border], its arrow sticking out of it toward the
 * person, see [CardPlacement]. The card stands [ArrowHeight] in from the top and bottom, the room
 * the arrow takes on whichever side it is.
 */
private fun Modifier.cardWithArrow(placement: CardPlacement, color: Color, border: BorderStroke?): Modifier =
    this
        // Cast by the body alone, which keeps the outline convex as older versions of Android need
        .shadow(MenuShadowElevation, CardBodyShape, clip = false)
        .drawWithCache {
            val strokeWidth = border?.width?.toPx() ?: 0f
            val path = cardPath(size, placement, strokeWidth / 2)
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
        return Outline.Rounded(
            RoundRect(0f, arrowHeight, size.width, size.height - arrowHeight, CornerRadius(corner))
        )
    }
}

/**
 * The outline of the card and its arrow as one path, drawn [inset] in from the edges so a border
 * along it stays inside the card.
 */
private fun Density.cardPath(size: Size, placement: CardPlacement, inset: Float): Path {
    val arrowHeight = ArrowHeight.toPx()
    val halfArrow = ArrowWidth.toPx() / 2
    val sideInset = ArrowSideInset.toPx()
    val corner = CardCorner.toPx() - inset
    val top = arrowHeight + inset
    val bottom = size.height - arrowHeight - inset
    val body = Path().apply {
        addRoundRect(RoundRect(inset, top, size.width - inset, bottom, CornerRadius(corner)))
    }

    val arrowX = if (size.width > sideInset * 2) placement.arrowX.coerceIn(sideInset, size.width - sideInset) else size.width / 2
    // The base of the arrow reaches a little into the body, so the two join without a seam
    val overlap = inset + 1f
    val arrow = Path().apply {
        if (placement.below) {
            moveTo(arrowX - halfArrow, top + overlap)
            lineTo(arrowX, inset)
            lineTo(arrowX + halfArrow, top + overlap)
        } else {
            moveTo(arrowX - halfArrow, bottom - overlap)
            lineTo(arrowX, size.height - inset)
            lineTo(arrowX + halfArrow, bottom - overlap)
        }
        close()
    }
    return Path.combine(PathOperation.Union, body, arrow)
}
