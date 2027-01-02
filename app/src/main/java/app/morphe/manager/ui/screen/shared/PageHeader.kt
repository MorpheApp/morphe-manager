/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import app.morphe.manager.R
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.Arrow_back

/**
 * Title a page opens on, over a [subtitle] summing the page up, after a way back where the page was
 * opened from another and before its own [actions] and the toggle of its [search], see [HeaderBar].
 *
 * @param title Null until what the page is about is read, see [PendingPage].
 * @param subtitle A fact in a few words. What takes a sentence goes into the content, as a
 *   [Footnote] or a [PageDescription].
 * @param subtitleLoading Shows a shimmer in place of the [subtitle] once what it sums up is slow to load.
 * @param searchLabel What the field searches, as its label and the toggle's description.
 * @param searchEnabled Whether there is anything to search yet. The toggle stays in place while
 *   there is not, so the title does not reflow when a loading list fills in.
 * @param takeover What the header is given over to for now, such as a selection in the page's list.
 */
@Composable
fun PageHeader(
    title: String?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    subtitleLoading: Boolean = false,
    onBack: (() -> Unit)? = null,
    search: SearchFieldState? = null,
    searchLabel: String? = null,
    searchEnabled: Boolean = true,
    takeover: HeaderTakeover? = null,
    actions: (@Composable RowScope.() -> Unit)? = null
) {
    HeaderBar(
        title = {
            val transition = rememberTitleTransition()
            val takenTitle = takeover?.title
            val takenSubtitle = takeover?.subtitle
            Column {
                PageTitle(takenTitle ?: title, transition, announced = takenTitle != null)
                if (takenSubtitle != null || subtitle != null || subtitleLoading) {
                    LoadedSubtitle(takenSubtitle ?: subtitle.takeUnless { subtitleLoading }, transition)
                }
            }
        },
        modifier = modifier.fillMaxWidth(),
        navigation = onBack?.let { back ->
            {
                TitleAction(
                    icon = MaterialSymbols.Rounded.Arrow_back.autoMirrored,
                    contentDescription = stringResource(R.string.back),
                    onClick = back,
                    style = TitleActionStyle.Neutral
                )
            }
        },
        actions = actions,
        search = search,
        searchLabel = searchLabel,
        searchEnabled = searchEnabled,
        takeover = takeover
    )
}

/**
 * [rememberLoadedTransition] of the texts in a header. Faded alone, as easing the size too would
 * unfold a text out of its corner where there was none.
 */
@Composable
internal fun rememberTitleTransition(): AnimatedContentTransitionScope<*>.() -> ContentTransform {
    val loaded = rememberLoadedTransition()
    return remember(loaded) { { loaded(this) using null } }
}

/**
 * A page's title, eased from one text to the next by [transitionSpec]. Kept to one line, so every
 * page's header stands as tall beside its controls. One too long for it scrolls through and settles
 * at its start.
 *
 * @param announced Whether a screen reader says each change, such as the count of a selection, which
 *   changes with a tap elsewhere on the page.
 */
@Composable
internal fun PageTitle(
    text: String?,
    transitionSpec: AnimatedContentTransitionScope<*>.() -> ContentTransform,
    announced: Boolean = false
) {
    CrossfadeText(
        text = text,
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        transitionSpec = transitionSpec,
        modifier = Modifier
            .semantics {
                if (text != null) heading()
                if (announced) liveRegion = LiveRegionMode.Polite
            }
            .marquee()
    )
}

/**
 * [PageSubtitle] easing from one text to the next as what it sums up changes, and from a shimmer
 * while it is null, by the [transition] of the title over it.
 */
@Composable
private fun LoadedSubtitle(text: String?, transition: AnimatedContentTransitionScope<*>.() -> ContentTransform) {
    AnimatedContent(
        targetState = text,
        transitionSpec = transition,
        contentAlignment = Alignment.TopStart,
        label = "header_subtitle"
    ) { shown ->
        if (shown == null) {
            // A line's height, the size of the subtitle it stands in for
            val lineHeight = with(LocalDensity.current) { MaterialTheme.typography.bodyMedium.lineHeight.toDp() }
            ShimmerText(modifier = Modifier.shownOnceLoadLasts(), widthFraction = 0.5f, height = lineHeight)
        } else {
            PageSubtitle(shown)
        }
    }
}

/**
 * Line under a page's title, such as what the page holds or what a mode under way asks for. Kept
 * to one line as the title is, scrolling through a phrase too long for it.
 */
@Composable
fun PageSubtitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        modifier = Modifier.marquee()
    )
}

/**
 * What the whole page shares, in a row under its [PageHeader]. It folds away under the rest of the
 * header as the list scrolls on, and comes back as the list scrolls back, see [ScrollCollapse].
 *
 * @param badges Null while there are none, which folds the row out of the header.
 */
@Composable
fun HeaderBadges(badges: (@Composable FlowRowScope.() -> Unit)?) {
    // Kept while they fold away, so the header shrinks along rather than the list under it jumping up
    val shown = rememberLatest(badges)
    val collapse = LocalHeaderCollapse.current
    if (collapse != null) {
        // Leaving the header leaves no room held for them folded
        DisposableEffect(collapse) { onDispose { collapse.measured(0) } }
    }
    Column(modifier = if (collapse != null) Modifier.foldsWith(collapse) else Modifier) {
        LoadedVisibility(visible = badges != null) {
            // A row that folds its chips out resizes on the list's own spring, as the list's rows do,
            // without the settle, which would dip below the chips and clip them
            shown?.let {
                StatusBadgeRow(
                    modifier = Modifier
                        .padding(top = Defaults.SpaceSmall)
                        .animateContentSize(Animations.listSpring(dampingRatio = Spring.DampingRatioNoBouncy)),
                    content = it
                )
            }
        }
    }
}

/** Outline of a header's band, rounded off below. */
internal val HeaderBandShape = RoundedCornerShape(bottomStart = Defaults.CornerLarge, bottomEnd = Defaults.CornerLarge)

/**
 * How far content scrolls under a header before its [HeaderBand] is fully down: the room a page
 * leaves between the header and its first line, so the band is whole by the time that line meets it.
 */
private val HeaderBandFadeDistance = Defaults.SpaceMedium

/**
 * A header's band of [glass] in [shape], blurring [backdrop], laid down as the content runs on under the
 * header and gone at rest. Laid behind the header's content, filling it.
 *
 * The band follows the scroll rather than easing in on a timer, so it is down by the time the content
 * reaches it however fast that comes, and lifts as smoothly as the content is scrolled back.
 *
 * @param scrolledPast How far the content runs on under the header, read as it draws so the scroll
 *   never recomposes the band.
 */
@Composable
fun BoxScope.HeaderBand(
    glass: Color,
    shape: Shape,
    scrolledPast: () -> Float,
    backdrop: GlassBackdrop? = LocalGlassBackdrop.current
) {
    Box(
        modifier = Modifier
            .matchParentSize()
            .graphicsLayer { alpha = (scrolledPast() / HeaderBandFadeDistance.toPx()).coerceIn(0f, 1f) }
            .glassFill(glass, shape, backdrop, GlassDensity.PANEL, docked = ScreenEdge.TOP)
    )
}
