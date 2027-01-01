/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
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
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val TITLE = "Need help finding the APK?"
private const val SUBJECT = "YouTube"
private const val CONTENT = "content"

/** Where the title of a page that asks one thing stands. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w411dp-h867dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PageHeroTest {
    @get:Rule
    val rule = createComposeRule()

    // The frame reads from the settings whether its buttons fold
    @Before
    fun provideSettings() {
        startKoin { modules(module { single { PreferencesManager(RuntimeEnvironment.getApplication()) } }) }
    }

    @After
    fun tearDown() = stopKoin()

    private fun showQuestion(contentHeight: Dp, subject: String? = null) = rule.setContent {
        MaterialTheme {
            HeroScaffold(title = TITLE, onBack = {}, subject = subject) {
                Spacer(modifier = Modifier.testTag(CONTENT).fillMaxWidth().height(contentHeight))
            }
        }
    }

    @Test
    fun `a question and its short answers stand in the middle of the page`() {
        showQuestion(contentHeight = 100.dp)

        val above = rule.onNodeWithText(TITLE).getUnclippedBoundsInRoot().top
        val below = rule.onRoot().getUnclippedBoundsInRoot().bottom -
                rule.onNodeWithTag(CONTENT).getUnclippedBoundsInRoot().bottom
        assertTrue(below > 300.dp, "$below left below")
        // More above it, as the header takes its part of that
        assertTrue(above > below, "$above above and $below below")
    }

    @Test
    fun `the header takes the title over once it has scrolled under it`() {
        showQuestion(contentHeight = 4000.dp)
        fun titles() = rule.onAllNodesWithText(TITLE)
        titles().assertCountEquals(1)

        rule.onRoot().performTouchInput { swipeUp() }
        titles().assertCountEquals(2)

        rule.onRoot().performTouchInput { swipeDown() }
        rule.onRoot().performTouchInput { swipeDown() }
        titles().assertCountEquals(1)
    }

    @Test
    fun `a header that names what the question is about keeps to it`() {
        showQuestion(contentHeight = 4000.dp, subject = SUBJECT)
        rule.onNodeWithText(SUBJECT).assertIsDisplayed()

        rule.onRoot().performTouchInput { swipeUp() }
        rule.onNodeWithText(SUBJECT).assertIsDisplayed()
        rule.onAllNodesWithText(TITLE).assertCountEquals(1)
    }

    @Test
    fun `a header is as tall with an icon or without a title, so its controls stay where they were`() {
        rule.setContent {
            MaterialTheme {
                Column {
                    PageHeader(title = TITLE, subtitle = SUBJECT, modifier = Modifier.testTag("full"), onBack = {})
                    PageHeader(title = TITLE, icon = { Spacer(it) }, modifier = Modifier.testTag("icon"), onBack = {})
                    PageHeader(title = TITLE, modifier = Modifier.testTag("title"), onBack = {})
                    PageHeader(title = null, modifier = Modifier.testTag("bare"), onBack = {})
                }
            }
        }

        val heights = listOf("full", "icon", "title", "bare").map { rule.onNodeWithTag(it).getUnclippedBoundsInRoot().height }
        assertEquals(1, heights.distinct().size, "$heights")
    }
}
