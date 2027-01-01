/*
 * Copyright 2027 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The room a card keeps for its description. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CardHeadingTextTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `a description still being read has its line already`() {
        rule.setContent {
            Column {
                CardHeadingText("Download", description = null, modifier = Modifier.testTag("none"))
                CardHeadingText("Download", description = null, modifier = Modifier.testTag("loading"), descriptionLoading = true)
                CardHeadingText("Download", description = "149 items", modifier = Modifier.testTag("read"))
            }
        }

        assertEquals(heightOf("read"), heightOf("loading"))
        assertTrue(heightOf("none") < heightOf("loading"))
    }

    private fun heightOf(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().size.height
}
