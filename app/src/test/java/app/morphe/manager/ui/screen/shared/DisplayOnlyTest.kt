/*
 * Copyright 2027 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.app.Application
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

private const val PAGE = "page"

/** A preview standing among the rows of a page, made of rows like them. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w411dp-h867dp")
class DisplayOnlyTest {
    @get:Rule
    val rule = createComposeRule()

    private val clicked = mutableListOf<String>()
    private lateinit var inputModes: InputModeManager
    private lateinit var focusManager: FocusManager

    @Composable
    private fun Row(text: String) =
        BasicText(text, modifier = Modifier.fillMaxWidth().height(50.dp).clickable { clicked += text })

    private fun showPage() = rule.setContent {
        inputModes = LocalInputModeManager.current
        focusManager = LocalFocusManager.current
        Column(modifier = Modifier.testTag(PAGE)) {
            Row("Above")
            DisplayOnly { Row("Shown") }
            Row("Below")
        }
    }

    @Test
    fun `a remote steps over what is only shown`() {
        showPage()
        rule.runOnIdle { inputModes.requestInputMode(InputMode.Keyboard) }
        rule.onNodeWithText("Above").requestFocus()

        rule.runOnIdle { focusManager.moveFocus(FocusDirection.Down) }

        rule.onNodeWithText("Below").assertIsFocused()
    }

    @Test
    fun `a touch does nothing to what is only shown`() {
        showPage()

        rule.onNodeWithTag(PAGE).performTouchInput { click() }
        rule.runOnIdle { assertEquals(emptyList(), clicked) }

        rule.onNodeWithText("Below").performTouchInput { click() }
        rule.runOnIdle { assertEquals(listOf("Below"), clicked) }
    }
}
