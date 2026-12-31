/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.SavedStateHandle
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import app.morphe.manager.ui.model.ConflictAnswer
import app.morphe.manager.ui.model.InstallState
import app.morphe.manager.ui.model.PatchedApp
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.ui.viewmodel.Navigator
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/**
 * [AskOnScreen] over the app's own navigation: a question is raised once and answered once, however
 * its screen is left.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AskOnScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val navigator = Navigator(SavedStateHandle())
    private var conflict by mutableStateOf<InstallState.Conflict?>(null)
    private val answers = mutableListOf<ConflictAnswer?>()
    private var raised = 0

    private val question get() = navigator.screens.last() as Screen.InstallConflict

    @Before
    fun setUp() {
        rule.setContent {
            CompositionLocalProvider(LocalNavigator provides navigator) {
                NavDisplay(
                    backStack = navigator.screens,
                    onBack = navigator::back,
                    entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator()),
                    entryProvider = entryProvider {
                        entry<Screen.Home> {
                            BasicText("Page")
                            AskOnScreen(
                                subject = conflict,
                                screen = { request, subject ->
                                    raised++
                                    Screen.InstallConflict(request, PatchedApp("app", "app", "App"), subject)
                                },
                                onAnswer = {
                                    answers += it
                                    conflict = null
                                }
                            )
                        }
                        entry<Screen.InstallConflict> { BasicText("Question") }
                    }
                )
            }
        }
        rule.runOnIdle { conflict = InstallState.Conflict("app") }
        rule.onNodeWithText("Question").assertExists()
    }

    private fun assertSettledWith(answer: ConflictAnswer?) {
        rule.onNodeWithText("Page").assertExists()
        rule.runOnIdle {
            assertEquals(listOf(answer), answers)
            assertEquals(1, raised)
            assertEquals(listOf<Screen>(Screen.Home), navigator.screens.toList())
        }
    }

    @Test
    fun `a question left by back is not asked again`() {
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        assertSettledWith(null)
    }

    @Test
    fun `a question left by its own button is not asked again`() {
        rule.runOnIdle { navigator.close(question) }
        assertSettledWith(null)
    }

    @Test
    fun `an answer is handed over once`() {
        rule.runOnIdle { navigator.closeWith(question, ConflictAnswer.UNINSTALL) }
        assertSettledWith(ConflictAnswer.UNINSTALL)
    }

    @Test
    fun `the same conflict met again is asked about again`() {
        rule.runOnIdle { navigator.close(question) }
        assertSettledWith(null)

        rule.runOnIdle { conflict = InstallState.Conflict("app") }
        rule.onNodeWithText("Question").assertExists()
        rule.runOnIdle { assertEquals(2, raised) }
    }
}
