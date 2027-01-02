/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import app.morphe.manager.ui.theme.isDarkTheme

/**
 * Whether the page this is drawn on stands still, rather than coming in, leaving or showing from
 * under the one being gone back from. What opens over it in a window waits for that, since a window
 * moves along with none of it.
 */
val LocalPageSettled = compositionLocalOf { true }

private val DialogShape = RoundedCornerShape(Defaults.CornerExtraLarge)

/** Gap between the edge of a dialog's card and what stands in it, and between the card and the screen's edges. */
private val DialogInset = Defaults.SpaceExtraLarge

/** Narrower than the column of a page, which a question of a line or two would leave mostly empty. */
private val DialogMaxWidth = 480.dp

/** Lets the page a [BusyOverlay] covers show through enough to tell it is still there. */
private const val BUSY_COVER_ALPHA = 0.75f

/**
 * Asks or tells one thing on a card over the dimmed page, which is out of reach until it is answered.
 * What scrolls, holds a list or leads further is a page on a [PageScaffold] instead.
 *
 * @param onDismissRequest Called on back, and on a tap beside the card where [dismissOnTapBeside].
 * @param description What the dialog asks or explains, leading its content in one style for every
 *   dialog. Plain text or an [AnnotatedString] for one with emphasis.
 * @param dismissOnTapBeside Turned off where a stray tap would cost something, such as what was typed.
 * @param footer The buttons, which stay in place under a content too long for the screen.
 * @param accentColor Color of the app or source the dialog is about, see [ProvideCardAccent].
 * @param content Dialog content, one block under another, left out by a dialog its [description]
 *   says everything for. It can fold in and out, see [FoldingVisibility].
 */
@Composable
fun AppDialog(
    onDismissRequest: () -> Unit,
    title: String,
    description: CharSequence? = null,
    dismissOnTapBeside: Boolean = true,
    footer: (@Composable () -> Unit)? = null,
    accentColor: Color? = null,
    content: @Composable () -> Unit = {}
) {
    CardWindow(
        title = title,
        onDismissRequest = onDismissRequest,
        onTapBeside = onDismissRequest.takeIf { dismissOnTapBeside }
    ) {
        ProvideCardAccent(accentColor, fill = menuContainerColor()) {
            DialogContent(title, description, footer, content)
        }
    }
}

/**
 * Covers the whole app while it is busy and nothing else is to be done in it, with the pulsing logo
 * over [caption]. Neither back nor a tap gets through from the start, while the cover itself is seen
 * only once the work lasts, see [rememberLoadLasts].
 *
 * @param subtitle Names what it works on, and [counter] how far along it is, see [PulsingLogoWithCaption].
 * @param footer The way out of it, at the foot of the screen for as long as it offers one.
 */
@Composable
fun BusyOverlay(
    caption: String,
    subtitle: String? = null,
    counter: String? = null,
    footer: @Composable () -> Unit = {}
) = AppWindow(onDismissRequest = {}, title = caption, scrimAlpha = 0f, fades = true) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .shownOnceLoadLasts()
            .background(MaterialTheme.colorScheme.background.copy(alpha = BUSY_COVER_ALPHA))
            // The cover takes the whole screen, its content keeps clear of the bars and edges
            .safeDrawingPadding()
            .padding(DialogInset),
        contentAlignment = Alignment.Center
    ) {
        PulsingLogoWithCaption(
            caption = caption,
            subtitle = subtitle,
            counter = counter,
            // A screen held sideways has no room for the full one over the footer
            size = if (isCompactHeight()) CompactLogoSize else FullLogoSize
        )
        Box(modifier = Modifier.align(Alignment.BottomCenter).contentColumn(DialogMaxWidth)) { footer() }
    }
}

/**
 * Lays [content] over the whole app in a window of its own, under the system bars too, for as long as
 * the page it is raised on has settled, see [LocalPageSettled]. Nothing under it takes touch, focus or
 * back meanwhile.
 *
 * @param onDismissRequest Called on back.
 * @param title Read out as the window opens.
 * @param scrimAlpha How far the app under it is dimmed, as far as the platform dims it unless given.
 * @param fades Whether it only fades in and out rather than growing into place, for what points at
 *   something under it.
 */
@Composable
internal fun AppWindow(
    onDismissRequest: () -> Unit,
    title: String = "",
    scrimAlpha: Float = Float.NaN,
    fades: Boolean = false,
    content: @Composable () -> Unit
) {
    if (!LocalPageSettled.current) return
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            windowTitle = title,
            scrimAlpha = scrimAlpha
        )
    ) {
        AppWindowLook(fades)
        CompositionLocalProvider(
            // Over the page rather than part of it, so it neither blurs what the page does nor
            // joins the page's search and groups, and has the whole window for its room
            LocalGlassBackdrop provides null,
            LocalSettingsSearch provides null,
            LocalSegmentRegistry provides null,
            LocalWindowPane provides null
        ) {
            WithoutBringIntoViewInsets(content)
        }
    }
}

/** Where this stands on the screen, for an [AppWindow] that points at it from a window of its own. */
internal fun LayoutCoordinates.boundsOnScreen(): Rect =
    boundsInWindow().translate(positionOnScreen() - positionInWindow())

/** Has the window this is drawn in leave the system bars as they are over the app, see [AppWindow]. */
@Composable
private fun AppWindowLook(fades: Boolean) {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    val darkTheme = isDarkTheme()
    SideEffect {
        WindowCompat.enableEdgeToEdge(window)
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.isAppearanceLightStatusBars = !darkTheme
        bars.isAppearanceLightNavigationBars = !darkTheme
        if (fades) window.setWindowAnimations(android.R.style.Animation_Toast)
    }
}

/** An [AppWindow] with [content] on a card in the middle of it, above the keyboard while that is up. */
@Composable
private fun CardWindow(
    title: String,
    onDismissRequest: () -> Unit,
    onTapBeside: (() -> Unit)?,
    content: @Composable () -> Unit
) = AppWindow(onDismissRequest, title) {
    val tapBeside by rememberUpdatedState(onTapBeside)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) { detectTapGestures { tapBeside?.invoke() } }
            .safeDrawingPadding()
            .padding(DialogInset),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .contentColumn(DialogMaxWidth)
                // Takes in the taps on the card, which would count as beside it
                .pointerInput(Unit) { detectTapGestures { } }
                .windowGlass(DialogShape),
            shape = DialogShape,
            color = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onSurface,
            // No shadow, which would show through the glass as one cast under a solid card does not
            border = windowGlassBorder(),
            content = content
        )
    }
}

/** The title, description, content and footer of an [AppDialog], one under the other. */
@Composable
private fun DialogContent(
    title: String,
    description: CharSequence?,
    footer: (@Composable () -> Unit)?,
    content: @Composable () -> Unit
) {
    val scrollState = rememberScrollState()
    val scroll = Modifier.verticalScrollFade(scrollState).verticalScroll(scrollState)
    // A window too low for all of it, such as beside the keyboard in landscape, would leave the
    // content no room between the two, so they scroll along with it there
    val holdsEnds = !isCompactHeight()

    Column(modifier = (if (holdsEnds) Modifier else scroll).padding(vertical = DialogInset)) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = DialogInset)
                .semantics { heading() }
        )
        FoldingColumn(
            spacing = Defaults.SpaceLarge,
            modifier = (if (holdsEnds) Modifier.weight(1f, fill = false).then(scroll) else Modifier)
                .fillMaxWidth()
                // Inside the scroll, so its fade cuts nothing off that reaches past the content
                .padding(
                    start = DialogInset,
                    top = Defaults.SpaceLarge,
                    end = DialogInset,
                    bottom = if (footer != null) DialogInset else 0.dp
                ),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            description?.let { DialogDescription(it) }
            content()
        }
        footer?.let { Box(modifier = Modifier.padding(horizontal = DialogInset)) { it() } }
    }
}

@Composable
private fun isCompactHeight(): Boolean = rememberWindowSize().heightSizeClass == WindowHeightSizeClass.Compact

/** What an [AppDialog] asks or explains, leading its content in one style for every dialog. */
@Composable
private fun DialogDescription(description: CharSequence) {
    Text(
        text = description as? AnnotatedString ?: AnnotatedString(description.toString()),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth()
    )
}
