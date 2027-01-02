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
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.morphe.manager.R
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

private const val BY_NAME = "By name"
private const val BY_DATE = "By date"
private const val EVERYTHING = "Everything"
private const val ENABLED = "Enabled"

/** The menu of how a list is arranged, hanging off the button in its header. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h640dp")
class ListOptionsTest {
    @get:Rule
    val rule = createComposeRule()

    private var order by mutableStateOf(BY_NAME)
    private var filter by mutableStateOf(EVERYTHING)

    private val button get() = rule.onNodeWithContentDescription("Sort")

    private fun entry(text: String) = rule.onNodeWithText(text)

    private fun showButton() = rule.setContent {
        MaterialTheme {
            ListOptionsAction(
                sections = listOf(
                    ListOptionSection(R.string.sort, order, options(BY_NAME, BY_DATE)) { order = it },
                    ListOptionSection(
                        R.string.filter, filter, options(EVERYTHING, ENABLED), narrows = filter != EVERYTHING
                    ) { filter = it }
                )
            )
        }
    }

    private fun options(vararg titles: String) = titles.map { ListOption(it, it) }

    @Test
    fun `the order is picked from the menu at once`() {
        showButton()
        button.performClick()
        entry(BY_NAME).assertIsSelected()
        entry(BY_DATE).performClick()

        assertEquals(BY_DATE, order)
        entry(BY_NAME).assertDoesNotExist()
    }

    @Test
    fun `the filter is picked from a menu of its own, with a way back to the first`() {
        showButton()
        button.performClick()
        entry(EVERYTHING).assertIsDisplayed()

        entry("Filter").performClick()
        entry(BY_NAME).assertDoesNotExist()
        rule.onNodeWithContentDescription("Back, Filter").performClick()
        entry(BY_NAME).assertIsDisplayed()

        entry("Filter").performClick()
        entry(ENABLED).performClick()
        assertEquals(ENABLED, filter)
        entry(ENABLED).assertDoesNotExist()
    }

    @Test
    fun `the button reads out the order, and the filter once it narrows the list`() {
        showButton()
        button.assert(hasStateDescription(BY_NAME))

        rule.runOnIdle { filter = ENABLED }
        button.assert(hasStateDescription("Sorted by $BY_NAME, filtered by $ENABLED"))
    }
}
