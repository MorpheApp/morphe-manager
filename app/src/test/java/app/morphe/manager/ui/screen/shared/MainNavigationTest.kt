/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.app.Application
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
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

private const val LIST = "list"
private const val TAB = "Settings"

/** The navigation over the pages of the main screen, or beside them in landscape. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w411dp-h867dp")
class MainNavigationTest {
    @get:Rule
    val rule = createComposeRule()

    private val listState = LazyListState()
    private var isCovered by mutableStateOf(false)
    private lateinit var inputModes: InputModeManager
    private lateinit var focusManager: FocusManager

    // The navigation reads from the settings whether it folds
    @Before
    fun provideSettings() {
        startKoin { modules(module { single { PreferencesManager(RuntimeEnvironment.getApplication()) } }) }
    }

    @After
    fun tearDown() = stopKoin()

    private fun showPages() = rule.setContent {
        inputModes = LocalInputModeManager.current
        focusManager = LocalFocusManager.current
        MaterialTheme {
            MainPagerScaffold(
                pagerState = rememberPagerState(MainPage.APPS.ordinal) { MainPage.entries.size },
                pageScroll = { listState },
                navigationCovered = { isCovered }
            ) { page, _ ->
                if (page == MainPage.APPS) {
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize().testTag(LIST)) {
                        items(1000) {
                            BasicText("Row $it", modifier = Modifier.fillMaxWidth().height(50.dp).focusable())
                        }
                    }
                }
            }
        }
    }

    private fun tab() = rule.onNodeWithContentDescription(TAB)

    // Starts clear of the navigation, which would take the touch
    private fun scrollOn() = rule.onNodeWithTag(LIST).performTouchInput { swipeUp(startY = centerY, durationMillis = 1000) }

    @Test
    fun `the navigation leaves as a page scrolls on`() {
        showPages()
        tab().assertIsDisplayed()

        scrollOn()
        tab().assertIsNotDisplayed()
    }

    @Test
    fun `the navigation is back once uncovered, however the page scrolled under what covered it`() {
        showPages()

        rule.runOnIdle { isCovered = true }
        scrollOn()
        tab().assertDoesNotExist()

        rule.runOnIdle { isCovered = false }
        tab().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w867dp-h411dp-land")
    fun `a remote steps off a page onto its tab and never into the next page`() {
        showPages()
        rule.runOnIdle { inputModes.requestInputMode(InputMode.Keyboard) }
        rule.onNodeWithText("Row 0").requestFocus()

        rule.runOnIdle { focusManager.moveFocus(FocusDirection.Right) }
        rule.onNodeWithText("Row 0").assertIsFocused()

        rule.runOnIdle { focusManager.moveFocus(FocusDirection.Left) }
        rule.onNodeWithText("Apps").assertIsFocused()
    }
}
