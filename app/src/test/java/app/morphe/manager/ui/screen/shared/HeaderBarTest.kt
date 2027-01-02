/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.morphe.manager.domain.manager.PreferencesManager
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** The header of a page over its list, and what back does to it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w411dp-h867dp")
class HeaderBarTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var search: SearchFieldState
    private lateinit var selection: SelectionState<Int>
    private var pageBacks = 0

    // The page reads from the settings whether its buttons fold
    @Before
    fun provideSettings() {
        startKoin { modules(module { single { PreferencesManager(RuntimeEnvironment.getApplication()) } }) }
    }

    @After
    fun tearDown() = stopKoin()

    private fun showPage() = rule.setContent {
        search = rememberSearchFieldState()
        selection = rememberSelectionState()
        BackHandler { pageBacks++ }
        MaterialTheme {
            PageScaffold(
                header = {
                    PageHeader(
                        title = "Apps",
                        search = search,
                        takeover = if (selection.isActive) ListSelection(selection, scope = listOf(1, 2)) else null
                    )
                }
            ) {}
        }
    }

    private fun goBack() = rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }

    @Test
    fun `back closes the search before it does anything else on the page`() {
        showPage()
        rule.runOnIdle { search.toggle() }

        goBack()
        rule.runOnIdle {
            assertFalse(search.visible)
            assertEquals(0, pageBacks)
        }

        goBack()
        rule.runOnIdle { assertEquals(1, pageBacks) }
    }

    @Test
    fun `a selection heads the page with its count until back ends it`() {
        showPage()
        rule.runOnIdle { selection.pick(1) }
        rule.onNodeWithText("1 selected").assertIsDisplayed()
        rule.onNodeWithText("Apps").assertDoesNotExist()

        goBack()
        rule.onNodeWithText("Apps").assertIsDisplayed()
        rule.runOnIdle {
            assertFalse(selection.isActive)
            assertEquals(0, pageBacks)
        }
    }

    @Test
    fun `a search under way makes room for the count and can be taken up again`() {
        showPage()
        rule.runOnIdle { search.toggle() }
        rule.runOnIdle { search.textField.setTextAndPlaceCursorAtEnd("yo") }
        rule.runOnIdle { selection.pick(1) }
        rule.onNodeWithText("1 selected").assertIsDisplayed()
        rule.runOnIdle { assertEquals("yo", search.query) }

        rule.onNode(hasContentDescription("Search") and hasClickAction()).performClick()
        rule.onNodeWithText("1 selected").assertDoesNotExist()

        // The field was opened last, so it is the one back closes first
        goBack()
        rule.onNodeWithText("1 selected").assertIsDisplayed()
        rule.runOnIdle { assertFalse(search.visible) }

        goBack()
        rule.runOnIdle {
            assertFalse(selection.isActive)
            assertEquals(0, pageBacks)
        }
    }

    @Test
    fun `select all leaves what is picked out of sight as it is`() {
        showPage()
        rule.runOnIdle { selection.pick(9) }

        rule.onNodeWithContentDescription("Select all").performClick()
        rule.runOnIdle { assertEquals(setOf(1, 2, 9), selection.keys.toSet()) }

        rule.onNodeWithContentDescription("Deselect all").performClick()
        rule.runOnIdle { assertEquals(listOf(9), selection.keys.toList()) }
    }
}
