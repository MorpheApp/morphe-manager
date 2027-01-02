/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.app.Application
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val LIST = "list"
private const val CLOSE = "Close"

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ScrollCollapseTest {
    @get:Rule
    val rule = createComposeRule()

    private val listState = LazyListState()
    private val stretch = RecordedStretch()
    private var enabled by mutableStateOf(true)
    private var closes = 0
    private lateinit var collapse: ScrollCollapse

    private fun showList(rows: Int) = rule.setContent {
        collapse = rememberScrollCollapse {
            enabled && listState.canScrollBackward && listState.canScrollForward
        }
        Box(modifier = Modifier.size(width = 300.dp, height = 400.dp)) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().testTag(LIST).drivesCollapse(collapse),
                overscrollEffect = stretch
            ) {
                items(rows) { Spacer(modifier = Modifier.fillMaxWidth().height(50.dp)) }
            }
            Text(
                text = CLOSE,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .slidesAwayWith(collapse)
                    .size(width = 200.dp, height = 60.dp)
                    .clickable { closes++ }
            )
        }
    }

    /** Stands in for the stretch at the list's edges, which starts with what a throw has left over. */
    private inner class RecordedStretch : OverscrollEffect {
        /** What was folded of the buttons as the stretch started, null while none has. */
        var foldedAtStart: Float? = null
            private set

        override val isInProgress = false
        override val node = object : Modifier.Node() {}

        override fun applyToScroll(
            delta: Offset,
            source: NestedScrollSource,
            performScroll: (Offset) -> Offset
        ): Offset = performScroll(delta)

        override suspend fun applyToFling(velocity: Velocity, performFling: suspend (Velocity) -> Velocity) {
            val left = velocity - performFling(velocity)
            if (left != Velocity.Zero) foldedAtStart = collapse.folded
        }
    }

    /** Draws the list by [dp], up the screen when negative, without letting it fly on. */
    private fun draw(dp: Int) = rule.onNodeWithTag(LIST).performTouchInput {
        val distance = dp.dp.toPx()
        // Clear of the buttons at the bottom, which would take the touch
        down(center.copy(y = height * 0.35f))
        repeat(10) { moveBy(Offset(0f, distance / 10), delayMillis = 50) }
        advanceEventTime(500)
        up()
    }

    private fun assertShown() = rule.onNodeWithText(CLOSE).assertIsDisplayed()
    private fun assertAway() = rule.onNodeWithText(CLOSE).assertIsNotDisplayed()

    @Test
    fun `buttons leave on the way down and return on the way up`() {
        showList(rows = 100)
        assertShown()

        draw(-200)
        assertAway()

        draw(120)
        assertShown()
    }

    @Test
    fun `a button out of sight takes no tap`() {
        showList(rows = 100)
        draw(-200)

        rule.onNodeWithTag(LIST).performTouchInput { click(bottomCenter - Offset(0f, 10f)) }
        assertEquals(0, closes)
    }

    @Test
    fun `the end of the list brings the buttons back`() {
        showList(rows = 12)
        draw(-120)
        assertAway()

        draw(-190)
        assertShown()
    }

    @Test
    fun `the end of the list stretches under a throw while the buttons are still on their way back`() {
        showList(rows = 20)
        rule.onNodeWithTag(LIST).performTouchInput {
            swipeUp(startY = height * 0.8f, endY = 0f, durationMillis = 100)
        }
        val folded = rule.runOnIdle { assertNotNull(stretch.foldedAtStart) }
        assertTrue(folded > 0f, "The stretch waited for the buttons")
        assertShown()
    }

    @Test
    fun `a jump back to the start brings the buttons back`() {
        showList(rows = 100)
        draw(-200)
        assertAway()

        rule.runOnIdle { runBlocking { listState.scrollToItem(0) } }
        assertShown()
    }

    @Test
    fun `a part within a folding part moves with it rather than on its own`() {
        rule.setContent {
            collapse = rememberScrollCollapse { true }
            Box(modifier = Modifier.size(width = 300.dp, height = 400.dp)) {
                LazyColumn(modifier = Modifier.fillMaxSize().testTag(LIST).drivesCollapse(collapse)) {
                    items(100) { Spacer(modifier = Modifier.fillMaxWidth().height(50.dp)) }
                }
                CompositionLocalProvider(LocalFooterCollapse provides collapse) {
                    FoldsOnScroll {
                        Column {
                            FoldsOnScroll { Text(text = "Translate", modifier = Modifier.height(100.dp)) }
                            Text(text = CLOSE, modifier = Modifier.height(100.dp))
                        }
                    }
                }
            }
        }
        val gap = { rule.onNodeWithText(CLOSE).getBoundsInRoot().top - rule.onNodeWithText("Translate").getBoundsInRoot().top }
        assertEquals(100.dp, gap())

        rule.onNodeWithTag(LIST).performTouchInput {
            down(center)
            repeat(5) { moveBy(Offset(0f, -12.dp.toPx()), delayMillis = 50) }
        }
        rule.runOnIdle { assertTrue(collapse.folded > 0f) }
        assertEquals(100.dp, gap())
    }

    @Test
    fun `a list that fits keeps the buttons`() {
        showList(rows = 3)
        draw(-200)
        assertShown()
    }

    @Test
    fun `buttons told to stay come back and no longer leave`() {
        showList(rows = 100)
        draw(-200)
        assertAway()

        enabled = false
        assertShown()

        draw(-200)
        assertShown()
    }
}
