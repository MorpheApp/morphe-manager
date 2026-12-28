/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import app.morphe.manager.notification.Message
import app.morphe.manager.notification.UserMessages
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.Close
import org.koin.compose.koinInject

/** How far a message floats above the navigation bar or the keyboard, clear of the screen's bottom edge. */
private val MessageBottomInset = 64.dp

// Denser than other glass, as its color is the inverse of the page's and has to stand out from it
private const val MessageTintAlpha = 0.85f

/**
 * [content] with the app's messages shown over its bottom edge, over its dialogs too. The snackbar
 * keeps one place on every screen, just clear of the navigation bar or the keyboard. It sits over
 * whatever bar the screen has there rather than moving with the bars of each, and is only as wide
 * as its text needs.
 *
 * A message only fades as it comes up and as it goes, so it stands still while the screen under
 * it changes. It blurs that screen, which the menus opened from it do too, see [LocalAppBackdrop].
 */
@Composable
fun MessageHost(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val messages = koinInject<UserMessages>()
    DisposableEffect(messages) {
        messages.attach()
        onDispose { messages.detach() }
    }
    val shown by messages.playing.collectAsState()

    val backdrop = rememberGlassBackdrop()

    Box(modifier = modifier) {
        CompositionLocalProvider(LocalAppBackdrop provides backdrop) {
            Box(modifier = Modifier.fillMaxSize().backdropSource(backdrop), content = content)
        }
        AnimatedContent(
            targetState = shown,
            // Faded only, as the room it takes growing up from the bottom edge would read as a slide
            transitionSpec = {
                val enter = if (targetState != null) fadeIn(tween(MessageFadeDuration)) else EnterTransition.None
                val exit = if (initialState != null) fadeOut(tween(MessageFadeDuration)) else ExitTransition.None
                (enter togetherWith exit).using(null)
            },
            contentAlignment = Alignment.BottomCenter,
            label = "message",
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.ime))
                .widthIn(max = Defaults.ContentMaxWidth)
                .padding(
                    start = Defaults.SpaceLarge,
                    top = Defaults.SpaceSmall,
                    end = Defaults.SpaceLarge,
                    bottom = MessageBottomInset
                )
                .semantics { liveRegion = LiveRegionMode.Polite }
        ) { message ->
            if (message != null) {
                key(message) { MessageBubble(message, messages, backdrop) }
            }
        }
    }
}

/**
 * [message] as a pill as wide as what it holds, in the colors Material gives a snackbar. Drawn here
 * rather than as a Material [androidx.compose.material3.Snackbar], which always takes the whole
 * width it is offered.
 */
@Composable
private fun MessageBubble(message: Message, messages: UserMessages, backdrop: GlassBackdrop) {
    val hasControls = message.action != null || message.long
    // Swiped off either side, as a message on a phone can be, the button staying for whoever does
    // not swipe
    SwipeToDismissBox(
        state = rememberSwipeToDismissBoxState(),
        backgroundContent = {},
        onDismiss = { messages.dismiss(message) }
    ) {
        Surface(
            // Rounded off whole, as the pill floating over the screens is
            modifier = Modifier.glassFill(SnackbarDefaults.color, CircleShape, backdrop, MessageTintAlpha),
            shape = CircleShape,
            color = Color.Transparent,
            contentColor = SnackbarDefaults.contentColor
        ) {
            Row(
                modifier = Modifier
                    .heightIn(min = MessageMinHeight)
                    .padding(
                        start = Defaults.SpaceLarge,
                        // The buttons bring their own room, as they do in a Material snackbar
                        end = if (hasControls) Defaults.SpaceExtraSmall else Defaults.SpaceLarge
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = message.text(LocalContext.current),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .padding(vertical = Defaults.SpaceMedium)
                )
                message.action?.let { action ->
                    TextButton(
                        onClick = { messages.perform(message) },
                        colors = ButtonDefaults.textButtonColors(contentColor = SnackbarDefaults.actionColor)
                    ) { Text(stringResource(action.label)) }
                }
                // One that stays up a while can be closed once read, a short one goes before a
                // close button would be reached
                if (message.long) {
                    TooltipIconButton(
                        onClick = { messages.dismiss(message) },
                        icon = MaterialSymbols.Rounded.Close,
                        contentDescription = stringResource(R.string.close),
                        tint = SnackbarDefaults.dismissActionContentColor
                    )
                }
            }
        }
    }
}

private const val MessageFadeDuration = 200

/** The height Material gives a snackbar, kept by the pill drawn in its place. */
private val MessageMinHeight = 48.dp
