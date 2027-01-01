/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen

import android.app.Application
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertLeftPositionInRootIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEvent
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.ui.screen.shared.LocalPageSettled
import app.morphe.manager.ui.screen.shared.rememberPagerPageFocus
import app.morphe.manager.ui.screen.shared.windowSizeDp
import app.morphe.manager.ui.viewmodel.Navigator
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The main screen beside what is opened from it, and the remote going between them. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w1280dp-h800dp-land")
class HomePanesTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val navigator = Navigator(SavedStateHandle())
    private val gesture = DirectNavigationEventInput()
    private var windowWidth by mutableIntStateOf(1280)
    private lateinit var inputModes: InputModeManager
    private lateinit var focusManager: FocusManager

    private var homeOnSidePage by mutableStateOf(false)
    private var homeTimesComposed = 0
    private val homeSettled = mutableSetOf<Boolean>()

    @Before
    fun setUp() {
        rule.setContent {
            inputModes = LocalInputModeManager.current
            focusManager = LocalFocusManager.current
            val window = Configuration(LocalConfiguration.current).apply { screenWidthDp = windowWidth }
            CompositionLocalProvider(LocalConfiguration provides window) {
                ScreenDisplay(
                    entries = rememberDecoratedNavEntries(
                        backStack = navigator.screens,
                        entryDecorators = listOf(
                            rememberSaveableStateHolderNavEntryDecorator(),
                            PageSettledDecorator,
                            PageFocusDecorator
                        ),
                        entryProvider = entryProvider {
                            entry<Screen.Home> {
                                val settled = LocalPageSettled.current
                                SideEffect { homeSettled += settled }
                                DisposableEffect(Unit) {
                                    homeTimesComposed++
                                    onDispose { }
                                }
                                Box(modifier = rememberPagerPageFocus()) { Page("Home") }
                                // Composed while it is measured, as the pages of the main pager are
                                BoxWithConstraints { BackHandler(homeOnSidePage) { homeOnSidePage = false } }
                            }
                            entry<Screen.About> {
                                Box(modifier = rememberPagerPageFocus()) { Page("About") }
                            }
                            entry<Screen.Licenses> { Page("Licenses") }
                            entry<Screen.MiniGames> { Page("Games") }
                        }
                    ),
                    onBack = navigator::back,
                    strategies = listOf(rememberHomePanesStrategy(navigator))
                )
            }
        }
        rule.runOnIdle { rule.activity.navigationEventDispatcher.addInput(gesture) }
    }

    @Composable
    private fun Page(name: String) {
        var taps by rememberSaveable { mutableIntStateOf(0) }
        Column(modifier = Modifier.fillMaxSize().testTag(name)) {
            repeat(3) { BasicText("$name row $it", modifier = Modifier.clickable { taps++ }) }
            BasicText("$name tapped $taps, ${windowSizeDp().width} wide")
        }
    }

    private fun assertShown(vararg names: String) =
        listOf("Home", "About", "Licenses", "Games").forEach { name ->
            val node = rule.onNodeWithTag(name)
            if (name in names) node.assertExists() else node.assertDoesNotExist()
        }

    private fun go(move: Navigator.() -> Unit) {
        rule.runOnIdle { navigator.move() }
        rule.waitForIdle()
    }

    private fun useRemote() = rule.runOnIdle { inputModes.requestInputMode(InputMode.Keyboard) }

    private fun step(direction: FocusDirection) = rule.runOnIdle { focusManager.moveFocus(direction) }

    /** Steps through the frames of a back gesture without finishing its animations. */
    private fun dragBack() {
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { gesture.backStarted(dragged(0f)) }
        repeat(6) { rule.waitForIdle(); rule.mainClock.advanceTimeByFrame() }
        rule.runOnUiThread { gesture.backProgressed(dragged(0.5f)) }
        repeat(6) { rule.waitForIdle(); rule.mainClock.advanceTimeByFrame() }
    }

    private fun dragged(progress: Float) =
        NavigationEvent(touchX = 0f, touchY = 0f, progress = progress, swipeEdge = NavigationEvent.EDGE_LEFT)

    @Test
    fun `a page opens beside the main screen, which stays as it was`() {
        rule.onNodeWithTag("Home").assertWidthIsEqualTo(1280.dp)
        rule.onNodeWithText("Home row 0").performClick()

        go { openFromHome(Screen.About) }
        assertShown("Home", "About")
        rule.onNodeWithTag("Home").assertWidthIsEqualTo(750.dp)
        rule.onNodeWithTag("About").assertLeftPositionInRootIsEqualTo(751.dp)
        rule.onNodeWithText("Home tapped 1, 750.0.dp wide").assertExists()
        rule.onNodeWithText("About tapped 0, 530.0.dp wide").assertExists()

        go { back() }
        assertShown("Home")
        rule.onNodeWithTag("Home").assertWidthIsEqualTo(1280.dp)
        rule.onNodeWithText("Home tapped 1, 1280.0.dp wide").assertExists()
        assertEquals(1, homeTimesComposed)
        assertEquals(setOf(true), homeSettled)
    }

    @Test
    fun `the next page picked on the main screen takes the place of the last`() {
        go { openFromHome(Screen.About) }
        go { open(Screen.Licenses) }
        assertShown("Home", "Licenses")

        go { openFromHome(Screen.About) }
        assertShown("Home", "About")
        go { back() }
        assertShown("Home")
    }

    @Test
    fun `a screen that takes the whole window covers both and leads back to them`() {
        go { openFromHome(Screen.About) }
        rule.onNodeWithText("About row 0").performClick()

        go { open(Screen.MiniGames) }
        assertShown("Games")
        // What it opens takes the whole window as well
        go { open(Screen.Licenses) }
        assertShown("Licenses")

        go { back() }
        go { back() }
        assertShown("Home", "About")
        rule.onNodeWithText("About tapped 1, 530.0.dp wide").assertExists()
    }

    @Test
    fun `a window turned narrow leaves the page alone on it, as it was`() {
        go { openFromHome(Screen.About) }
        rule.onNodeWithText("About row 0").performClick()

        rule.runOnIdle { windowWidth = 800 }
        rule.waitForIdle()
        assertShown("About")
        rule.onNodeWithText("About tapped 1, 800.0.dp wide").assertExists()

        rule.runOnIdle { windowWidth = 1280 }
        rule.waitForIdle()
        assertShown("Home", "About")
        rule.onNodeWithText("About tapped 1, 530.0.dp wide").assertExists()
    }

    @Test
    fun `a back gesture moves the page and not the main screen`() {
        go { openFromHome(Screen.About) }

        dragBack()
        assertShown("Home", "About")
        rule.onNodeWithTag("Home").assertWidthIsEqualTo(750.dp)
        assertTrue(rule.onNodeWithTag("About").getUnclippedBoundsInRoot().left > 1000.dp)
        rule.runOnUiThread { gesture.backCompleted() }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertShown("Home")
        assertEquals(listOf<Screen>(Screen.Home), navigator.screens.toList())
    }

    @Test
    fun `back closes the page before it turns to anything on the main screen`() {
        go { openFromHome(Screen.About) }
        rule.runOnIdle { homeOnSidePage = true }
        // Both panes are composed anew on the way back to them
        go { open(Screen.MiniGames) }
        go { back() }

        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertShown("Home")
        assertEquals(true, homeOnSidePage)

        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.runOnIdle { assertEquals(false, homeOnSidePage) }
    }

    @Test
    fun `a remote finds the row it left, with the page over the main screen`() {
        rule.runOnIdle { windowWidth = 800 }
        assertRemoteFindsRowLeft()
    }

    @Test
    fun `a remote finds the row it left, with the page beside the main screen`() = assertRemoteFindsRowLeft()

    private fun assertRemoteFindsRowLeft() {
        useRemote()
        rule.onNodeWithText("Home row 1").requestFocus()

        go { openFromHome(Screen.About) }
        rule.onNodeWithText("About row 0").assertIsFocused()
        rule.onNodeWithText("About row 2").requestFocus()
        go { open(Screen.Licenses) }
        rule.onNodeWithText("Licenses row 0").assertIsFocused()

        go { back() }
        rule.onNodeWithText("About row 2").assertIsFocused()
        go { back() }
        rule.onNodeWithText("Home row 1").assertIsFocused()
    }

    @Test
    fun `a remote finds the row the last of the pages beside the main screen was opened from`() {
        useRemote()
        rule.onNodeWithText("Home row 1").requestFocus()
        go { openFromHome(Screen.About) }

        rule.onNodeWithText("Home row 2").requestFocus()
        go { openFromHome(Screen.Licenses) }
        go { open(Screen.MiniGames) }
        go { back() }
        rule.onNodeWithText("Licenses row 0").assertIsFocused()
        go { back() }
        rule.onNodeWithText("Home row 2").assertIsFocused()
    }

    @Test
    fun `a remote steps from the main screen onto the page beside it and back`() {
        useRemote()
        rule.onNodeWithText("Home row 1").requestFocus()
        step(FocusDirection.Right)
        rule.onNodeWithText("Home row 1").assertIsFocused()

        go { openFromHome(Screen.About) }
        rule.onNodeWithText("About row 2").requestFocus()
        step(FocusDirection.Left)
        rule.onNodeWithText("Home row 2").assertIsFocused()
        step(FocusDirection.Right)
        rule.onNodeWithText("About row 0").assertIsFocused()
    }
}
