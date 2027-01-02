/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import app.morphe.manager.R
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.Search
import com.composables.icons.materialsymbols.rounded.Search_off
import kotlin.math.roundToInt

/**
 * The top line every header shares: a way back where there is one, the [title], its [actions] and
 * the toggle of its [search] last.
 *
 * Opening the search draws the toggle out into the field along the same line, covering the title
 * and pushing everything ahead of it off the screen, so only the toggle stays to close it again.
 * Back closes it too, before it does anything else on the page.
 *
 * @param searchLabel What the field searches, as its placeholder and the toggle's description.
 * @param searchEnabled Whether there is anything to search yet. The toggle stays in place while
 *   there is not, so the title does not reflow when a loading list fills in.
 * @param takeover Stands in for the way back and the [actions] while there is one. A search is not
 *   offered then, while one under way is put away and can be taken up again from its toggle.
 */
@Composable
fun HeaderBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigation: (@Composable () -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    search: SearchFieldState? = null,
    searchLabel: String? = null,
    searchEnabled: Boolean = true,
    takeover: HeaderTakeover? = null
) {
    val label = searchLabel ?: stringResource(R.string.search)
    val taken = takeover != null
    // Put away the field leaves the header to the takeover, with its query still narrowing the list
    var putAway by remember(taken) { mutableStateOf(taken) }
    val open = search?.visible == true && !putAway
    // Registered as the field opens, so it is asked ahead of whatever else back does on the page
    if (open) BackHandler(onBack = search::collapse)
    // Only a field opened from its toggle takes the keyboard, not one that stands open as the page
    // comes back or as a takeover ends
    var openedByHand by remember { mutableStateOf(false) }
    val progress = remember { Animatable(if (open) 1f else 0f) }
    val focusManager = LocalFocusManager.current
    // Cleared only off the field itself: a header composed closed, as a page turned to is, would
    // otherwise take the focus a remote holds elsewhere, and the pager turns back after it
    var fieldFocused by remember { mutableStateOf(false) }
    LaunchedEffect(open) {
        // The keyboard goes as the field starts to close, so what it leaves room for settles alongside
        // rather than jumping once the field is gone
        if (!open) {
            openedByHand = false
            if (fieldFocused) focusManager.clearFocus()
        }
        progress.animateTo(if (open) 1f else 0f, SearchMorphSpec)
    }
    // Composed only while any of it shows, so a closed field holds no focus and takes no taps
    val fieldShown = remember { derivedStateOf { progress.value > 0f } }
    // What the open field covers is left out of what a screen reader goes through
    val covered = if (open) Modifier.clearAndSetSemantics {} else Modifier

    Layout(
        contents = listOf(
            {
                if (navigation != null) {
                    AnimatedVisibility(
                        visible = !taken,
                        enter = Animations.headerActionEnter,
                        exit = Animations.headerActionExit
                    ) {
                        // With its gap, for the title to slide into all of the room it leaves
                        Box(covered.padding(end = GroupGap)) { navigation() }
                    }
                }
            },
            { Box(covered) { title() } },
            {
                if (takeover != null || actions != null) {
                    Row(
                        modifier = covered,
                        horizontalArrangement = Arrangement.spacedBy(ControlGap),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (takeover != null) takeover.Actions() else actions?.invoke(this)
                    }
                }
            },
            {
                if (search != null && fieldShown.value) {
                    ListSearchField(
                        state = search.textField,
                        label = label,
                        requestFocus = openedByHand,
                        // Drawn out of the toggle's circle and back into it, fading as it nears the
                        // toggle so the two never show as one darker circle
                        modifier = Modifier.onFocusChanged { fieldFocused = it.hasFocus }.graphicsLayer {
                            shape = ToggleMorphPill(
                                toggleSize = HeaderControlDefaults.Size.toPx(),
                                gap = ControlGap.toPx(),
                                progress = progress.value
                            )
                            clip = true
                            alpha = (progress.value / MORPH_FADE).coerceAtMost(1f)
                        },
                        trailing = { Spacer(Modifier.width(HeaderControlDefaults.Size + ControlGap)) }
                    )
                }
            },
            {
                if (search != null && (takeover == null || search.visible)) {
                    TitleAction(
                        icon = if (open) MaterialSymbols.Rounded.Search_off else MaterialSymbols.Rounded.Search,
                        contentDescription = label,
                        onClick = {
                            openedByHand = !open
                            if (putAway) putAway = false else search.toggle()
                        },
                        style = TitleActionStyle.Toggle,
                        active = search.visible,
                        enabled = searchEnabled
                    )
                }
            }
        ),
        modifier = modifier.heightIn(min = minHeight)
    ) { [navigationM, titleM, actionsM, fieldM, toggleM], constraints ->
        val width = constraints.maxWidth
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val groupGap = GroupGap.roundToPx()
        val controlGap = ControlGap.roundToPx()

        val navigationP = navigationM.firstOrNull()?.measure(loose)
        val actionsP = actionsM.firstOrNull()?.measure(loose)
        val toggleP = toggleM.firstOrNull()?.measure(loose)

        val navigationWidth = navigationP?.width ?: 0
        val toggleWidth = toggleP?.width ?: 0
        val controlsWidth = (actionsP?.width ?: 0) +
                (if (actionsP != null && toggleP != null) controlGap else 0) + toggleWidth
        val titleWidth = (width - navigationWidth - if (controlsWidth > 0) controlsWidth + groupGap else 0)
            .coerceAtLeast(0)
        val titleP = titleM.firstOrNull()?.measure(Constraints.fixedWidth(titleWidth).copy(maxHeight = constraints.maxHeight))
        val fieldP = fieldM.firstOrNull()?.measure(Constraints.fixedWidth(width).copy(maxHeight = constraints.maxHeight))

        val height = listOfNotNull(navigationP, titleP, actionsP, toggleP, fieldP)
            .maxOfOrNull { it.height }
            ?.coerceIn(constraints.minHeight, constraints.maxHeight) ?: constraints.minHeight

        layout(width, height) {
            val p = progress.value
            // Everything ahead of the toggle moves as one, pushed by the field's edge until it is off the screen
            val shift = -(p * (width - toggleWidth)).roundToInt()
            val fade = 1f - p
            fun centered(h: Int) = (height - h) / 2

            navigationP?.placeRelativeWithLayer(shift, centered(navigationP.height)) { alpha = fade }
            titleP?.placeRelativeWithLayer(navigationWidth + shift, centered(titleP.height)) {
                alpha = fade
                // A buffer of the title's own size would cut off what it draws past its bounds
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
            actionsP?.placeRelativeWithLayer(
                width - controlsWidth + shift,
                centered(actionsP.height)
            ) { alpha = fade }
            fieldP?.placeRelative(0, centered(fieldP.height))
            toggleP?.placeRelative(width - toggleWidth, centered(toggleP.height))
        }
    }
}

/** Height of a title over a subtitle, kept without one too, so the controls stand level from page to page. */
private val minHeight: Dp
    @Composable get() = with(LocalDensity.current) {
        MaterialTheme.typography.run { headlineSmall.lineHeight.toDp() + bodyMedium.lineHeight.toDp() }
    }

/** Gap between the way back, the title and the controls of a [HeaderBar]. */
private val GroupGap = Defaults.SpaceMedium

/** Gap between the controls of a [HeaderBar], as a row of title actions keeps. */
private val ControlGap = Defaults.SpaceSmall

private val SearchMorphSpec = spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)

/** Share of the morph, at its toggle end, over which the field fades into the toggle. */
private const val MORPH_FADE = 0.25f

/**
 * The search field's pill [progress] of the way out of the toggle's circle, [toggleSize] wide at the
 * field's end, to the whole field, which then stops [gap] short of the toggle. Never narrower than
 * the circle, so it draws back into the toggle rather than thinning out.
 */
private class ToggleMorphPill(
    private val toggleSize: Float,
    private val gap: Float,
    private val progress: Float
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        // Measured from the field's end, where the toggle stands
        val rtl = layoutDirection.isRtl
        val farX = endEdgeX(size.width, rtl, inset = toggleSize + (size.width - toggleSize) * progress)
        val nearX = endEdgeX(size.width, rtl, inset = (toggleSize + gap) * progress)
        return Outline.Rounded(
            RoundRect(
                left = minOf(farX, nearX),
                top = 0f,
                right = maxOf(farX, nearX),
                bottom = size.height,
                cornerRadius = CornerRadius(size.height / 2)
            )
        )
    }
}
