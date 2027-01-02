/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.Apps
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class FloatingPillBarTest {
    @get:Rule
    val rule = createComposeRule()

    private var selected by mutableStateOf(1)
    private val picks = mutableListOf<Int>()

    @Before
    fun showBar() = rule.setContent {
        MaterialTheme {
            FloatingPillBar(
                items = List(3) { index ->
                    FloatingPillItem(
                        icon = MaterialSymbols.Rounded.Apps,
                        label = "Tab $index",
                        onClick = {
                            picks += index
                            selected = index
                        },
                        selected = selected == index
                    )
                }
            )
        }
    }

    private fun tab(index: Int) = rule.onNodeWithContentDescription("Tab $index")

    /** Draws a finger from the tab at [from] by [slots] widths of a tab. */
    private fun draw(from: Int, slots: Float) = tab(from).performTouchInput {
        down(center)
        repeat(10) { moveBy(Offset(width * slots / 10, 0f)) }
        up()
    }

    @Test
    fun `the indicator picks the tab it is drawn onto`() {
        draw(from = 1, slots = 1.2f)
        tab(2).assertIsSelected()

        draw(from = 2, slots = -2.2f)
        tab(0).assertIsSelected()

        assertEquals(listOf(2, 0), picks)
    }

    @Test
    fun `an indicator let go near its tab stays there`() {
        draw(from = 1, slots = 0.3f)

        tab(1).assertIsSelected()
        assertEquals(emptyList(), picks)
    }

    @Test
    fun `only the indicator is drawn and a tap still picks`() {
        draw(from = 0, slots = 2f)
        assertEquals(emptyList(), picks)

        tab(2).performClick()
        assertEquals(listOf(2), picks)
    }
}
