/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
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
        BackHandler { pageBacks++ }
        MaterialTheme {
            PageScaffold(header = { PageHeader(title = "Apps", search = search) }) {}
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
}
