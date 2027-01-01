/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.app.Application
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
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
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val PANEL = "panel"

/** The row picked last in a list, over whose lower edge the selection docks its panel. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w411dp-h867dp")
class PickedRowTest {
    @get:Rule
    val rule = createComposeRule()

    private val listState = LazyListState()
    private var panelHeight by mutableStateOf(150.dp)
    private lateinit var selection: SelectionState<Int>

    // The page reads from the settings whether its buttons fold
    @Before
    fun provideSettings() {
        startKoin { modules(module { single { PreferencesManager(RuntimeEnvironment.getApplication()) } }) }
    }

    @After
    fun tearDown() = stopKoin()

    private fun showList() = rule.setContent {
        selection = rememberSelectionState()
        MaterialTheme {
            PageScaffold(
                header = null,
                bottomBar = if (selection.isActive) {
                    {
                        DockedPanel(visible = true, onBack = selection::end, modifier = Modifier.testTag(PANEL)) {
                            Spacer(modifier = Modifier.height(panelHeight))
                        }
                    }
                } else null
            ) {
                PageLazyList(state = listState) {
                    items(100) { row ->
                        BasicText(
                            text = "Row $row",
                            modifier = Modifier.fillMaxWidth().height(60.dp).risesOverPanel(selection.latest == row)
                        )
                    }
                }
            }
        }
    }

    private fun bottomOf(row: Int) = rule.onNodeWithText("Row $row").getUnclippedBoundsInRoot().bottom

    private fun panelTop() = rule.onNodeWithTag(PANEL).getUnclippedBoundsInRoot().top

    @Test
    fun `a row picked at the lower edge comes out from under the panel, a taller one too`() {
        showList()
        val row = rule.runOnIdle { listState.layoutInfo.visibleItemsInfo.last().index }
        assertTrue(bottomOf(row) > rule.onRoot().getUnclippedBoundsInRoot().bottom - panelHeight)

        rule.runOnIdle { selection.pick(row) }
        assertTrue(bottomOf(row) <= panelTop())

        panelHeight = 300.dp
        assertTrue(bottomOf(row) <= panelTop())
    }

    @Test
    fun `a picked row the list is scrolled back to stays where the scroll leaves it`() {
        showList()
        rule.runOnIdle { selection.pick(5) }
        rule.runOnIdle { listState.requestScrollToItem(50) }
        rule.runOnIdle { listState.requestScrollToItem(5, scrollOffset = 20) }
        rule.runOnIdle {
            assertEquals(5, listState.firstVisibleItemIndex)
            assertEquals(20, listState.firstVisibleItemScrollOffset)
        }
    }
}
