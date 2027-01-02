/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import app.morphe.manager.domain.manager.Category
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.util.AppCoroutineScope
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

private const val TITLE = "Video"

/** What a long press on the header of a group offers. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h640dp")
class CategoryHeaderTest {
    @get:Rule
    val rule = createComposeRule()

    private val dialogs = CategoryDialogsState()
    private var reordering = false

    @Before
    fun provideMessages() {
        startKoin { modules(module { single { UserMessages(RuntimeEnvironment.getApplication(), AppCoroutineScope()) } }) }
    }

    @After
    fun tearDown() = stopKoin()

    private fun longPressHeader(category: Category?) {
        rule.setContent {
            MaterialTheme {
                CategoryHeader(
                    title = TITLE,
                    count = "2 apps",
                    collapsed = false,
                    onToggle = {},
                    actions = groupActions(category, dialogs, onReorder = { reordering = true })
                )
            }
        }
        rule.onNodeWithText(TITLE).performTouchInput { longClick() }
    }

    @Test
    fun `a category is renamed from the menu, which closes`() {
        val category = Category("a", TITLE)
        longPressHeader(category)
        rule.onNodeWithText("Delete").assertExists()
        rule.onNodeWithText("Rename").performClick()

        assertEquals(category, dialogs.renaming)
        rule.onNodeWithText("Rename").assertDoesNotExist()
    }

    @Test
    fun `a group of no category only has its place to change`() {
        longPressHeader(category = null)
        rule.onNodeWithText("Rename").assertDoesNotExist()
        rule.onNodeWithText("Delete").assertDoesNotExist()
        rule.onNodeWithText("Reorder list").performClick()

        assertEquals(true, reordering)
    }
}
