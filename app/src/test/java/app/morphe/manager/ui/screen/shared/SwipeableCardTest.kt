/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.Extension
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What a drag over a [SwipeableCardContainer] runs, and what it leaves to the pager the card lies in. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SwipeableCardTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val ran = mutableListOf<String>()
    private lateinit var pager: PagerState

    private fun action(name: String) =
        SwipeAction(SwipeActionConfig(MaterialSymbols.Rounded.Extension, name, Color.Red, Color.White)) { ran += name }

    private fun setCard(start: SwipeSide, end: SwipeSide, direction: LayoutDirection = LayoutDirection.Ltr) =
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                pager = rememberPagerState(initialPage = 1) { 3 }
                HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
                    if (page == 1) {
                        SwipeableCardContainer(start = start, end = end) {
                            Box(Modifier.fillMaxWidth().height(80.dp).testTag("card"))
                        }
                    }
                }
            }
        }

    /** Drags the card by [by] of the threshold, to the right where it is positive. */
    private fun drag(vararg by: Float) {
        rule.onNodeWithTag("card").performTouchInput {
            down(center)
            by.forEach { share ->
                repeat(10) { moveBy(Offset(share * SwipeActionThreshold.toPx() / 10, 0f), delayMillis = 30) }
            }
            up()
        }
        rule.waitForIdle()
    }

    @Test
    fun `each side runs its own action once let go past the threshold`() {
        setCard(start = action("start"), end = action("end"))
        drag(-1.5f)
        assertEquals(listOf("start"), ran)
        drag(1.5f)
        assertEquals(listOf("start", "end"), ran)
        assertEquals(1, pager.currentPage)
    }

    @Test
    fun `a card let go short of the threshold or dragged back runs nothing`() {
        setCard(start = action("start"), end = action("end"))
        drag(0.6f)
        drag(1.5f, -1.2f)
        assertTrue(ran.isEmpty())
    }

    /** Drags the card past half of the page, runs [hold] with the finger still down, and lets go. */
    private fun holdFarOut(hold: TouchInjectionScope.() -> Unit) {
        rule.onNodeWithTag("card").performTouchInput {
            down(0, centerRight)
            repeat(10) { moveBy(0, Offset(-width * 0.08f, 0f), delayMillis = 30) }
            hold()
        }
        rule.waitForIdle()
        assertEquals(0f, pager.currentPageOffsetFraction)
        rule.onNodeWithTag("card").performTouchInput { up(0) }
        rule.waitForIdle()
        assertEquals(listOf("start"), ran)
        assertEquals(1, pager.currentPage)
    }

    @Test
    fun `a held card keeps the drag as the finger wavers up and down`() {
        setCard(start = action("start"), end = action("end"))
        holdFarOut { repeat(4) { moveBy(0, Offset(0f, 2f), delayMillis = 30) } }
    }

    @Test
    fun `a held card keeps the drag as a second finger moves`() {
        setCard(start = action("start"), end = action("end"))
        holdFarOut {
            down(1, center)
            repeat(4) { moveBy(1, Offset(-2f, 0f), delayMillis = 30) }
            up(1)
        }
    }

    @Test
    fun `sides follow the layout direction`() {
        setCard(start = action("start"), end = action("end"), direction = LayoutDirection.Rtl)
        drag(-1.5f)
        assertEquals(listOf("end"), ran)
    }

    @Test
    fun `an action with nothing to do keeps the drag without running`() {
        val unavailable = SwipeAction(action("start").config, onTrigger = null)
        setCard(start = unavailable, end = SwipeSide.Still)
        drag(-3f)
        drag(3f)
        assertTrue(ran.isEmpty())
        assertEquals(1, pager.currentPage)
    }

    @Test
    fun `a side passed on turns the page while the other keeps its action`() {
        setCard(start = SwipeSide.PassedOn, end = action("end"))
        drag(1.5f)
        assertEquals(listOf("end"), ran)
        assertEquals(1, pager.currentPage)
        drag(-3f)
        assertEquals(listOf("end"), ran)
        assertEquals(2, pager.currentPage)
    }

    @Test
    fun `past the threshold the card lags behind the finger and never leaves half of it behind`() {
        assertEquals(-80f, resistedSwipeOffset(-80f, threshold = 100f))
        assertEquals(125f, resistedSwipeOffset(150f, threshold = 100f))
        assertTrue(resistedSwipeOffset(-10_000f, threshold = 100f) in -150f..-149f)
    }
}
