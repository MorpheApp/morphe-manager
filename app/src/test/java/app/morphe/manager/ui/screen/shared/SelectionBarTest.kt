/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.Apps
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The bar of what can be done with the rows picked in a list, on a small phone. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h640dp")
// The names are only as wide as they are drawn with real text measurement
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SelectionBarTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var selection: SelectionState<Int>
    private val done = mutableListOf<String>()

    private fun action(label: String, tone: ActionTone = ActionTone.Neutral) =
        SelectionAction(MaterialSymbols.Rounded.Apps, label, { done += label }, tone = tone)

    private fun showBar(fontScale: Float = 1f) = rule.setContent {
        selection = rememberSelectionState()
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            MaterialTheme {
                SelectionBar(
                    selection = selection,
                    actions = listOf(action("Update"), action("Delete", ActionTone.Destructive), action("Disable")),
                    more = listOf(action("Move to category"))
                )
            }
        }
    }

    private fun slot(name: String) = rule.onNodeWithContentDescription(name)

    private fun topOf(entry: String): Dp = rule.onNodeWithText(entry).getUnclippedBoundsInRoot().top

    @Test
    fun `nothing can be done until a row is picked`() {
        showBar()
        listOf("Update", "Delete", "Disable", "More").forEach { slot(it).assertIsNotEnabled() }

        rule.runOnIdle { selection.pick(1) }
        listOf("Update", "Delete", "Disable", "More").forEach { slot(it).assertIsEnabled() }

        slot("Disable").performClick()
        assertEquals(listOf("Disable"), done)
    }

    @Test
    fun `the less common actions are in the menu at the end`() {
        showBar()
        rule.runOnIdle { selection.pick(1) }
        slot("More").performClick()
        rule.onNodeWithText("Move to category").performClick()

        assertEquals(listOf("Move to category"), done)
        rule.onNodeWithText("Move to category").assertDoesNotExist()
    }

    @Test
    fun `an action with no room for its name joins the menu, a removal at its end`() {
        showBar(fontScale = 4f)
        rule.runOnIdle { selection.pick(1) }
        slot("Update").assertExists()
        listOf("Delete", "Disable").forEach { slot(it).assertDoesNotExist() }

        slot("More").performClick()
        assertTrue(topOf("Disable") < topOf("Move to category"))
        assertTrue(topOf("Move to category") < topOf("Delete"))
    }

    @Test
    fun `as many actions stand on the bar as their names leave room for`() {
        fun fitting(vararg labels: Int, hasMore: Boolean) =
            fittingActions(labels.map { it.dp }, moreLabel = 30.dp, hasMore = hasMore, room = 316.dp)

        assertEquals(3, fitting(40, 60, 50, hasMore = true))
        assertEquals(2, fitting(95, 95, 95, hasMore = true))
        assertEquals(3, fitting(95, 95, 95, hasMore = false))
        assertEquals(1, fitting(400, 40, hasMore = false))
    }
}
