/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.SavedStateHandle
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEvent
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.ui.viewmodel.Navigator
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val WholeScreen = Rect(0f, 0f, 400f, 800f)

/** The screens pushing each other aside, by themselves and under a back gesture. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h800dp-mdpi")
class ScreenDisplayTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val navigator = Navigator(SavedStateHandle())
    private val gesture = DirectNavigationEventInput()
    private var direction by mutableStateOf(LayoutDirection.Ltr)

    @Before
    fun setUp() {
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                ScreenDisplay(
                    entries = rememberDecoratedNavEntries(
                        backStack = navigator.screens,
                        entryProvider = entryProvider {
                            entry<Screen.Home> { Box(Modifier.fillMaxSize().testTag("Home")) }
                            entry<Screen.About> { Box(Modifier.fillMaxSize().testTag("About")) }
                        }
                    ),
                    onBack = navigator::back
                )
            }
        }
        rule.runOnIdle { rule.activity.navigationEventDispatcher.addInput(gesture) }
    }

    /** Where the page is drawn, what is out of the screen included. */
    private fun bounds(name: String): Rect {
        val page = rule.onNodeWithTag(name).fetchSemanticsNode().layoutInfo.coordinates
        return page.findRootCoordinates().localBoundingBoxOf(page, clipBounds = false)
    }

    private fun open() = rule.runOnIdle { navigator.open(Screen.About) }

    private fun frames() = repeat(4) { rule.waitForIdle(); rule.mainClock.advanceTimeByFrame() }

    /** Opens the page and holds a back gesture from [edge] on it. */
    private fun hold(progress: Float, edge: Int = NavigationEvent.EDGE_LEFT) {
        open()
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        fun at(progress: Float) = NavigationEvent(swipeEdge = edge, progress = progress)
        rule.runOnUiThread { gesture.backStarted(at(0f)) }
        frames()
        rule.runOnUiThread { gesture.backProgressed(at(progress)) }
        frames()
    }

    /**
     * Has the pages move to where they stand, and the one not shown gone without having been under the other.
     * Returns how many frames that took.
     */
    private fun assertNeverOverlap(): Int {
        val pages = listOf("Home", "About")
        fun shown() = pages.filter { rule.onAllNodesWithTag(it).fetchSemanticsNodes().isNotEmpty() }
        var together = 0
        repeat(40) {
            rule.waitForIdle()
            rule.mainClock.advanceTimeByFrame()
            if (shown() == pages) {
                together++
                val overlap = bounds("Home").intersect(bounds("About"))
                // Each is set on a whole pixel of its own
                assertTrue(overlap.width <= 1f, "Frame $it: $overlap")
            }
        }
        assertTrue(together > 0)
        assertEquals(1, shown().size)
        return together
    }

    @Test
    fun `a page follows the finger beside the one it goes back to`() {
        hold(progress = 0.25f)
        assertEquals(100f, bounds("About").left, 1f)
        assertEquals(100f, bounds("Home").right, 1f)

        rule.runOnUiThread { gesture.backCompleted() }
        assertNeverOverlap()
        assertEquals(WholeScreen, bounds("Home"))
    }

    @Test
    fun `a gesture from the other edge takes the page the other way`() {
        hold(progress = 0.25f, edge = NavigationEvent.EDGE_RIGHT)
        assertEquals(300f, bounds("About").right, 1f)
        assertEquals(300f, bounds("Home").left, 1f)
    }

    @Test
    fun `a canceled gesture puts the page back where it stood`() {
        hold(progress = 0.5f)
        rule.runOnUiThread { gesture.backCancelled() }
        assertNeverOverlap()
        assertEquals(WholeScreen, bounds("About"))
    }

    @Test
    fun `a page opening does not show the one before it through itself`() {
        rule.mainClock.autoAdvance = false
        open()
        assertNeverOverlap()
        assertEquals(WholeScreen, bounds("About"))

        rule.runOnUiThread { navigator.back() }
        assertNeverOverlap()
        assertEquals(WholeScreen, bounds("Home"))
    }

    @Test
    fun `back pressed is over sooner than a page opens`() {
        rule.mainClock.autoAdvance = false
        open()
        val opening = assertNeverOverlap()

        // A press of the button comes as a gesture that has not moved
        rule.runOnUiThread { gesture.backStarted(NavigationEvent()) }
        frames()
        rule.runOnUiThread { gesture.backCompleted() }
        val closing = assertNeverOverlap()
        assertTrue(closing < opening, "$closing frames back, $opening to open")
    }

    @Test
    fun `a page opens from the end of a line of text`() {
        rule.mainClock.autoAdvance = false
        open()
        frames()
        assertTrue(bounds("About").left > 0f)
        rule.mainClock.autoAdvance = true
        rule.runOnIdle { navigator.back() }

        rule.runOnIdle { direction = LayoutDirection.Rtl }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        open()
        frames()
        assertTrue(bounds("About").left < 0f)
    }
}
