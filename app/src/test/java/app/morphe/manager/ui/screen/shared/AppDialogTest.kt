/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.SavedStateHandle
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEvent
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.ui.screen.PageSettledDecorator
import app.morphe.manager.ui.viewmodel.Navigator
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import kotlin.test.assertEquals

/**
 * [AppDialog] over the app's own navigation: it stands over the page asking it and over no other one,
 * and is closed by nothing but what is meant to close it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AppDialogTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val navigator = Navigator(SavedStateHandle())
    private val gesture = DirectNavigationEventInput()
    private var asked by mutableStateOf(false)
    private var holdsInput by mutableStateOf(false)
    private var busy by mutableStateOf(false)

    @Before
    fun setUp() {
        rule.setContent {
            NavDisplay(
                backStack = navigator.screens,
                onBack = navigator::back,
                entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), PageSettledDecorator),
                entryProvider = entryProvider {
                    entry<Screen.Home> { BasicText("Home") }
                    entry<Screen.Licenses> {
                        BasicText("Page")
                        if (asked) AppDialog({ asked = false }, "Question", dismissOnTapBeside = !holdsInput)
                        if (busy) BusyOverlay(caption = "Busy")
                    }
                    entry<Screen.MiniGames> { BasicText("Page over it") }
                }
            )
        }
        rule.runOnIdle {
            rule.activity.navigationEventDispatcher.addInput(gesture)
            navigator.open(Screen.Licenses)
        }
        rule.onNodeWithText("Page").assertExists()
    }

    private fun ask() {
        rule.runOnIdle { asked = true }
        rule.onNodeWithText("Question").assertExists()
    }

    private fun pressBack() =
        rule.runOnIdle { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }

    private fun tapBeside() = rule.onNode(isDialog()).performTouchInput { click(Offset(1f, 1f)) }

    /** Lets the frames of a gesture run without finishing its animations. */
    private fun dragBack() {
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { gesture.backStarted(dragged(0f)) }
        repeat(6) { rule.waitForIdle(); rule.mainClock.advanceTimeByFrame() }
        rule.runOnUiThread { gesture.backProgressed(dragged(0.5f)) }
        repeat(6) { rule.waitForIdle(); rule.mainClock.advanceTimeByFrame() }
    }

    private fun dragged(progress: Float) =
        NavigationEvent(touchX = 0f, touchY = 0f, progress = progress, swipeEdge = NavigationEvent.EDGE_LEFT)

    private fun letGo(finish: () -> Unit) {
        rule.runOnUiThread(finish)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
    }

    @Test
    fun `a question waits out the page that covers its own`() {
        ask()

        rule.runOnIdle { navigator.open(Screen.MiniGames) }
        rule.onNodeWithText("Page over it").assertExists()
        rule.onNodeWithText("Question").assertDoesNotExist()

        rule.runOnIdle { navigator.back() }
        rule.onNodeWithText("Question").assertExists()
    }

    @Test
    fun `a back gesture that shows the page under it does not raise its question`() {
        ask()
        rule.runOnIdle { navigator.open(Screen.MiniGames) }
        rule.waitForIdle()

        dragBack()
        rule.onNodeWithText("Page").assertExists()
        rule.onNodeWithText("Question").assertDoesNotExist()
        letGo { gesture.backCancelled() }
        rule.onNodeWithText("Question").assertDoesNotExist()

        dragBack()
        letGo { gesture.backCompleted() }
        rule.onNodeWithText("Question").assertExists()
    }

    @Test
    fun `back closes the question and leaves its page open`() {
        ask()
        pressBack()
        rule.onNodeWithText("Question").assertDoesNotExist()
        rule.runOnIdle { assertEquals(listOf(Screen.Home, Screen.Licenses), navigator.screens.toList()) }
    }

    @Test
    fun `a tap closes the question beside its card only`() {
        ask()
        rule.onNodeWithText("Question").performTouchInput { click() }
        rule.onNodeWithText("Question").assertExists()
        tapBeside()
        rule.onNodeWithText("Question").assertDoesNotExist()
    }

    @Test
    fun `a question holding input is closed by back alone`() {
        holdsInput = true
        ask()
        tapBeside()
        rule.onNodeWithText("Question").assertExists()
        pressBack()
        rule.onNodeWithText("Question").assertDoesNotExist()
    }

    @Test
    fun `nothing closes what the app is busy with`() {
        rule.runOnIdle { busy = true }
        tapBeside()
        pressBack()
        rule.onNodeWithText("Busy").assertExists()
    }
}
