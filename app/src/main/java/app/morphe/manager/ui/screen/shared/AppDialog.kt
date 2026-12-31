/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign

/**
 * Shows the dialog in [content], such as an [AppDialog], over the screen it is raised from while
 * [visible], see [ModalLayer]. It comes in and is kept until it has animated out, so the dialog
 * never drops out from under the screen at once. Being part of that screen, it moves with it as
 * another opens over it or as the user goes back to it.
 *
 * @param content Reads what goes away with the dialog through [DialogHostScope.held].
 */
@Composable
fun DialogHost(
    visible: Boolean,
    content: @Composable DialogHostScope.() -> Unit
) {
    DialogHost(visible = visible, onGone = null, content = content)
}

/**
 * [DialogHost] that calls [onGone] once it is no longer [visible] and has finished leaving, so
 * whatever keeps it composed for its way out can let it go.
 */
@Composable
private fun DialogHost(
    visible: Boolean,
    onGone: (() -> Unit)?,
    content: @Composable DialogHostScope.() -> Unit
) {
    AnimatedModal(visible, onGone) { state ->
        val scope = remember(visible) { DialogHostScope(visible) }
        DialogSurface(state) { scope.content() }
    }
}

/**
 * Shows each of [entries] in a [DialogHost] of its own, stacked in the order of the list. An entry
 * taken out keeps its place while it animates out, under those still open, which cover it from
 * their first frame.
 *
 * @param entries The dialogs open, bottom first, each told apart from the others by equality.
 */
@Composable
fun <T : Any> DialogStack(
    entries: List<T>,
    content: @Composable DialogHostScope.(T) -> Unit
) {
    val order = remember { DialogStackOrder(entries) }
    order.update(entries).forEach { entry ->
        key(entry) {
            DialogHost(
                visible = entry in entries,
                onGone = { order.markGone(entry) }
            ) {
                content(entry)
            }
        }
    }
}

/**
 * The order a [DialogStack] draws its entries in: those already there keep their place, the ones
 * still leaving included, and new ones go on top. An entry that has finished leaving is dropped, so
 * opening it again puts it on top rather than back where it once stood.
 */
private class DialogStackOrder<T>(initial: List<T>) {
    private var order = initial
    private val gone = mutableSetOf<T>()

    /** Read as the stack recomposes for new [entries], so plain fields are enough. */
    fun update(entries: List<T>): List<T> {
        val kept = order.filter { it !in gone }
        gone.clear()
        order = kept + entries.filter { it !in kept }
        return order
    }

    fun markGone(entry: T) {
        gone += entry
    }
}

/**
 * [DialogHost] shown while there is a [target] to show it for, which it still holds while the
 * dialog animates out after the target is cleared.
 */
@Composable
fun <T : Any> DialogHost(
    target: T?,
    content: @Composable DialogHostScope.(T) -> Unit
) {
    DialogHost(visible = target != null) {
        held(target)?.let { content(it) }
    }
}

/**
 * The content of a [DialogHost], which a dialog is laid out in and may outlive what it shows as it
 * animates out.
 */
@Immutable
class DialogHostScope internal constructor(private val visible: Boolean) {
    /**
     * [value] while the dialog is visible, and the last of it as the dialog animates out, so the
     * dialog leaves as it stood even when what it shows is cleared as it closes.
     */
    @Composable
    fun <T> held(value: T): T {
        val last = remember { HeldValue(value) }
        if (visible) last.value = value
        return last.value
    }
}

/** A value a [DialogHostScope] holds, read only as the dialog recomposes anyway. */
private class HeldValue<T>(var value: T)

/**
 * The surface of a [DialogHost]: the theme's background, and the entrance and exit. The dialog on it
 * takes back presses itself, and no touch passes through it to the screen under it, not even as it
 * leaves.
 */
@Composable
private fun DialogSurface(
    state: MutableTransitionState<Boolean>,
    content: @Composable () -> Unit
) {
    // Run where the dialog is drawn, so its animations are part of it from the frame it first shows
    val transition = rememberTransition(state, label = "dialog")

    // Counted only while it holds its place: once it starts leaving, its backdrop fades out and
    // what stands behind shows through
    if (transition.targetState) HidesBackground()

    Box(modifier = Modifier.fillMaxSize().blocksPointerInputBelow()) {
        // Opaque from the first frame, so nothing behind shows as one dialog takes over from the one
        // under it, and faded out with the content as the dialog leaves
        transition.AnimatedVisibility(
            visible = { it },
            enter = EnterTransition.None,
            exit = Animations.fadeOut,
            modifier = Modifier.fillMaxSize()
        ) {
            Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        }

        transition.AnimatedVisibility(
            visible = { it },
            enter = Animations.dialogEnter,
            exit = Animations.dialogExit,
            modifier = Modifier.fillMaxSize()
        ) {
            CompositionLocalProvider(
                // Over the page rather than part of it, so it neither blurs what the page does nor
                // joins the page's search and groups
                LocalGlassBackdrop provides null,
                LocalSettingsSearch provides null,
                LocalSegmentRegistry provides null,
                LocalContentColor provides MaterialTheme.colorScheme.onSurface,
                content = content
            )
        }
    }
}

/**
 * Dialog whose title, description, content and footer stand together as one centered block, for a
 * single question. What scrolls, holds a list or leads further is a page on a [PageScaffold] instead.
 *
 * @param onDismissRequest Called on back.
 * @param title Optional title displayed at the top.
 * @param description What the dialog asks or explains, leading its content in one style for every
 *   dialog. Plain text or an [AnnotatedString] for one with emphasis.
 * @param footer Optional footer content, under the content.
 * @param accentColor Color of the app or source the dialog is about, see [ProvideAccent].
 * @param content Dialog content, left out by a dialog its [description] says everything for.
 */
@Composable
fun DialogHostScope.AppDialog(
    onDismissRequest: () -> Unit,
    title: String? = null,
    description: CharSequence? = null,
    footer: (@Composable () -> Unit)? = null,
    accentColor: Color? = null,
    content: @Composable ColumnScope.() -> Unit = {}
) {
    ProvideAccent(accentColor) {
        DialogShell(onDismissRequest) {
            CompactDialogContent(title, description, footer, content)
        }
    }
}

/**
 * The room a dialog is laid out in, all of its [DialogHost]'s, and its dismissal by back. Holds the
 * [PageScaffold] of a page opened over the one under it, or the block of an [AppDialog].
 */
@Composable
fun DialogHostScope.DialogShell(
    onDismissRequest: () -> Unit,
    content: @Composable BoxScope.() -> Unit
) {
    BackHandler(onBack = onDismissRequest)

    // Over the page rather than in its list, so the list's insets stay behind
    WithoutBringIntoViewInsets {
        Box(modifier = Modifier.fillMaxSize(), content = content)
    }
}

/**
 * Takes in every pointer event before the content under it sees one, leaving it shown but out of
 * reach of touch.
 */
internal fun Modifier.consumesPointerInput(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
        }
    }
}

/**
 * Fullscreen semi-transparent overlay over the screen it is raised from, see [ModalLayer]. Blocks
 * all interaction behind it, back included. Handles its own fade enter/exit animation via [Animations].
 */
@Composable
fun Overlay(
    visible: Boolean,
    backgroundAlpha: Float = 0.75f,
    content: @Composable BoxScope.() -> Unit
) {
    AnimatedModal(visible) { state ->
        // Nothing under it is to be left while it stands
        BackHandler(enabled = visible) { }

        AnimatedVisibility(
            visibleState = state,
            enter = Animations.overlayEnter,
            exit = Animations.overlayExit
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background.copy(alpha = backgroundAlpha))
                    .blocksPointerInputBelow()
                    // The scrim covers the whole screen, its content keeps clear of the bars and edges
                    .safeDrawingPadding()
                    .padding(horizontal = Defaults.SpaceLarge),
                contentAlignment = Alignment.Center,
                content = content
            )
        }
    }
}

/**
 * Semi-transparent overlay within a [Box] parent. Blocks all interaction and fades in/out.
 * Must be called inside a [BoxScope] (e.g. as the last child of a Box).
 */
@Composable
fun BoxScope.ContentOverlay(
    visible: Boolean,
    backgroundAlpha: Float = 0.8f,
    content: @Composable BoxScope.() -> Unit
) {
    AnimatedVisibility(
        visible = visible,
        modifier = Modifier.matchParentSize(),
        enter = Animations.overlayEnter,
        exit = Animations.overlayExit
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface.copy(alpha = backgroundAlpha))
                .consumesPointerInput(),
            contentAlignment = Alignment.Center,
            content = content
        )
    }
}

/**
 * The title, description, content and footer of an [AppDialog], centered together on the screen,
 * or above the keyboard while it is up. Content too long for the screen scrolls on under the title
 * and footer, edge to edge, as a page's does under its bars.
 */
@Composable
private fun CompactDialogContent(
    title: String?,
    description: CharSequence?,
    footer: (@Composable () -> Unit)?,
    content: @Composable ColumnScope.() -> Unit
) {
    val backdrop = rememberGlassBackdrop()
    // Scrolling is also what carries a focused field up into the room the keyboard leaves above it
    val scrollState = rememberScrollState()
    val folds = buttonsFoldOnScroll()
    val collapse = rememberScrollCollapse { folds && scrollState.isMidway }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.ime.only(WindowInsetsSides.Bottom)),
        contentAlignment = Alignment.Center
    ) {
        FloatingBarsLayout(
            modifier = Modifier.fillMaxWidth(),
            wrapContentHeight = true,
            topBar = {
                Box(modifier = Modifier.fillMaxWidth()) {
                    // Bare while the dialog fits, the band laid down under the status bar too once
                    // its content scrolls on under the title
                    HeaderBand(
                        glass = appAccentFill(LocalAccent.current),
                        shape = HeaderBandShape,
                        scrolledPast = { scrollState.hiddenAtStart() },
                        backdrop = backdrop
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                            .contentColumn()
                            .padding(top = Defaults.SpaceLarge)
                    ) {
                        if (title != null) DialogTitle(title)
                    }
                }
            },
            bottomBar = {
                // Blurs the content as the title does, the footer's buttons included
                CompositionLocalProvider(
                    LocalGlassBackdrop provides backdrop,
                    LocalFooterCollapse provides collapse
                ) {
                    DialogFooter(footer)
                }
            }
        ) { titleHeight, footerHeight ->
            // Without buttons under it the content still ends a step above the navigation bar
            val bottomInset = if (footer != null) footerHeight else footerHeight + Defaults.SpaceLarge
            val scrollBackdrop = rememberGlassBackdrop()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    // What the bars blur, laid from the screen's edges
                    .backdropSource(backdrop)
                    .drivesCollapse(collapse)
                    .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Horizontal)),
                contentAlignment = Alignment.TopCenter
            ) {
                Box(modifier = Modifier.contentColumn()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .backdropSource(scrollBackdrop)
                            // Ahead of the padding, so the fade spans the dialog's full width and
                            // clips nothing that reaches into the padding
                            .verticalScrollFade(scrollState)
                            .verticalScroll(scrollState)
                            .padding(start = DialogInset, top = titleHeight, end = DialogInset, bottom = bottomInset)
                    ) {
                        if (description != null) DialogDescription(description)
                        content()
                    }

                    ListScrollbar(scrollState = scrollState, modifier = Modifier.padding(top = titleHeight, bottom = bottomInset))
                    ScrollToTopButton(scrollState = scrollState, backdrop = scrollBackdrop, extraBottomPadding = bottomInset)
                }
            }
        }
    }
}

/** Gap between an [AppDialog]'s content and the edges of the screen. */
private val DialogInset = Defaults.SpaceLarge

/**
 * The title an [AppDialog] opens with. One that tracks a state, such as a download or an install,
 * swaps it in step with its content instead of snapping a new string in.
 */
@Composable
private fun DialogTitle(title: String) {
    CrossfadeText(
        text = title,
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = DialogInset, end = DialogInset, bottom = Defaults.SpaceSmall),
        label = "dialogTitle"
    )
}

/**
 * The buttons of an [AppDialog], clear of the navigation bar, which the keyboard covers while it is
 * up. Without any the room of that bar is still kept.
 */
@Composable
private fun DialogFooter(footer: (@Composable () -> Unit)?) {
    if (footer == null) {
        Spacer(Modifier.fillMaxWidth().windowInsetsBottomHeight(WindowInsets.navigationBars))
        return
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(
                WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
                    .union(WindowInsets.systemBars.only(WindowInsetsSides.Horizontal))
            )
            .padding(vertical = Defaults.SpaceLarge),
        contentAlignment = Alignment.Center
    ) {
        Box(modifier = Modifier.contentColumn().padding(horizontal = DialogInset)) {
            footer()
        }
    }
}

/** What an [AppDialog] asks or explains, leading its content in one style for every dialog. */
@Composable
private fun DialogDescription(description: CharSequence) {
    Text(
        text = description as? AnnotatedString ?: AnnotatedString(description.toString()),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = Defaults.SpaceLarge)
    )
}
