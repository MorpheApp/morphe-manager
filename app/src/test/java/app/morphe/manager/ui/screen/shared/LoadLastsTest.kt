/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.app.Application
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val PLACEHOLDER = "placeholder"
private const val READ = "read"
private const val ACTIONS = "actions"

/** When what marks a load comes in, see [rememberLoadLasts], and how what was read takes its place. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LoadLastsTest {
    @get:Rule
    val rule = createComposeRule()

    private var loading by mutableStateOf(true)

    /** Shows a placeholder, and what was read with the actions for it from [readAfter] on. */
    private fun load(readAfter: Long) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Column {
                AnimatedContent(targetState = loading, transitionSpec = rememberLoadedTransition()) { isLoading ->
                    Spacer(Modifier.testTag(if (isLoading) PLACEHOLDER else READ).size(100.dp))
                }
                LoadedVisibility(visible = !loading) { Spacer(Modifier.testTag(ACTIONS).size(100.dp)) }
            }
        }
        read(readAfter)
    }

    /** Shows a list whose one row, a red one, is read [readAfter] on, over a white page. */
    private fun loadRow(readAfter: Long) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            PageLazyList(modifier = Modifier.background(Color.White), showIndicators = false) {
                if (loading) item { Spacer(Modifier.size(100.dp)) }
                else item(key = READ) {
                    Spacer(Modifier.animatedListItem(this).testTag(READ).size(100.dp).background(Color.Red))
                }
            }
        }
        read(readAfter)
    }

    private fun read(after: Long) {
        rule.mainClock.advanceTimeBy(after)
        rule.runOnUiThread { loading = false }
        repeat(3) { rule.waitForIdle(); rule.mainClock.advanceTimeByFrame() }
        rule.waitForIdle()
    }

    private fun rowColor() = rule.onNodeWithTag(READ).captureToImage().toPixelMap()[50, 50]

    /** How much of the actions has folded out, 1 for all of them. */
    private fun actionsShown() = rule.onNodeWithTag(ACTIONS).fetchSemanticsNode().let { it.boundsInRoot.height / it.size.height }

    @Test
    fun `a load is marked only once it has gone on for a while`() {
        var lasts: Boolean? = null
        rule.mainClock.autoAdvance = false
        rule.setContent { lasts = rememberLoadLasts() }

        rule.mainClock.advanceTimeBy(200)
        rule.waitForIdle()
        assertEquals(false, lasts)

        rule.mainClock.advanceTimeBy(200)
        rule.waitForIdle()
        assertEquals(true, lasts)
    }

    @Test
    fun `what is read before its load is marked is there at once`() {
        load(readAfter = 100)

        rule.onNodeWithTag(READ).assertIsDisplayed()
        rule.onNodeWithTag(PLACEHOLDER).assertDoesNotExist()
        assertEquals(1f, actionsShown())
    }

    @Test
    fun `what is read after that eases in from its placeholder`() {
        load(readAfter = 400)

        rule.onNodeWithTag(READ).assertExists()
        rule.onNodeWithTag(PLACEHOLDER).assertExists()
        assertTrue(actionsShown() < 1f, "${actionsShown()}")
    }

    @Test
    fun `rows read before their load is marked are there at once`() {
        loadRow(readAfter = 100)
        assertEquals(Color.Red, rowColor())
    }

    @Test
    fun `rows read after that fade in`() {
        loadRow(readAfter = 400)
        assertTrue(rowColor().green > 0f, "${rowColor()}")
    }
}
