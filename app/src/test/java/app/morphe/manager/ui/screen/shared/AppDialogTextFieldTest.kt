/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextRange
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** The fields of a dialog and the value they are for, which is kept elsewhere and set from there too. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AppDialogTextFieldTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var value by mutableStateOf("")
    private val typed = mutableListOf<String>()
    private lateinit var focus: FocusManager

    private val field get() = rule.onNode(hasSetTextAction())

    private fun onTyped(text: String) {
        typed += text
        value = text
    }

    private fun showField(onValueChange: (String) -> Unit = ::onTyped) = rule.setContent {
        AppDialogTextField(state = rememberSyncedTextFieldState(value, onValueChange))
    }

    private fun showPresets(onValueChange: (String) -> Unit = ::onTyped) = rule.setContent {
        focus = LocalFocusManager.current
        AppDialogDropdownTextField(
            value = value,
            onValueChange = onValueChange,
            dropdownItems = mapOf("Default" to "/default", "Dark" to "/dark")
        )
    }

    @Test
    fun `what is typed goes to the value, one change at a time`() {
        showField()
        field.performTextInput("a")
        field.performTextInput("b")
        rule.runOnIdle { assertEquals(listOf("a", "ab"), typed) }
    }

    @Test
    fun `typing in the middle of the text goes on from there`() {
        value = "ad"
        showField()
        field.performTextInputSelection(TextRange(1))
        field.performTextInput("b")
        field.performTextInput("c")
        rule.runOnIdle { assertEquals("abcd", value) }
    }

    @Test
    fun `a value set elsewhere replaces the text without counting as typed`() {
        value = "/old"
        showField()
        rule.runOnIdle { value = "/picked" }
        field.assertTextContains("/picked")
        field.performTextInput("/more")
        rule.runOnIdle { assertEquals(listOf("/picked/more"), typed) }
    }

    @Test
    fun `text the value does not take stays as typed`() {
        value = "ok"
        showField { typed += it }
        field.performTextReplacement("no good")
        field.assertTextContains("no good")
        rule.runOnIdle { assertEquals(listOf("no good"), typed) }
    }

    @Test
    fun `a preset is shown by its name until it is typed over`() {
        value = "/dark"
        showPresets()
        field.assertTextContains("Dark")

        field.performClick()
        field.performTextInput("/own")

        field.assertTextContains("/own")
        rule.runOnIdle { assertEquals(listOf("/own"), typed) }
    }

    @Test
    fun `a preset left as it was after focusing on it shows its name again`() {
        value = "/dark"
        showPresets()
        field.performClick()
        rule.runOnIdle { focus.clearFocus() }
        field.assertTextContains("Dark")
        rule.runOnIdle { assertEquals(emptyList(), typed) }
    }

    @Test
    fun `a value cleared into a preset leaves the field empty while it is typed in`() {
        value = "/own"
        // An option without a value goes back to the one it starts with
        showPresets { onTyped(it.ifEmpty { "/default" }) }
        field.performClick()
        field.performTextClearance()
        rule.runOnIdle { assertEquals("/default", value) }

        field.performTextInput("x")

        rule.runOnIdle { assertEquals("x", value) }
    }
}
