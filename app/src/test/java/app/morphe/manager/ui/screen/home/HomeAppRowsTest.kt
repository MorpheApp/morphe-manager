/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.morphe.manager.domain.manager.Category
import app.morphe.manager.domain.manager.CategoryState
import app.morphe.manager.domain.manager.HomeAppCategoryViewMode
import app.morphe.manager.domain.manager.HomeAppSortMode
import app.morphe.manager.domain.manager.HomeSwipeAction
import app.morphe.manager.ui.model.HomeSwipes
import app.morphe.manager.ui.model.homeAppItem
import app.morphe.manager.ui.viewmodel.HomeAppSourceGroup
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** What the apps page lists, and how much of it a selection reaches. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class HomeAppRowsTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var state: HomeAppsSectionState
    private lateinit var rows: HomeAppRows
    private var query by mutableStateOf("")

    private fun show(viewMode: HomeAppCategoryViewMode) {
        val apps = HomeAppListUi(
            visible = listOf("clips", "films", "songs", "maps").map { homeAppItem(it, it) },
            hidden = emptyList(),
            swipes = HomeSwipes(HomeSwipeAction.NONE, HomeSwipeAction.NONE),
            installedAppsLoading = false,
            showGestureHint = false,
            sortMode = HomeAppSortMode.MANUAL,
            filterMode = HomeAppFilterMode.ALL,
            categoryState = CategoryState(
                listOf(Category("video", "Video", collapsed = true), Category("music", "Music")),
                mapOf("clips" to "video", "films" to "video", "songs" to "music")
            ),
            categoryViewMode = viewMode,
            sourceGroups = listOf(
                HomeAppSourceGroup(1, "First", setOf("clips", "films", "songs"), emptyList(), false, null, null),
                HomeAppSourceGroup(2, "Second", setOf("clips", "songs"), emptyList(), false, null, null)
            )
        )
        rule.setContent {
            state = rememberHomeAppsSectionState(apps.visible.map { it.id }, hasContent = true)
            rows = rememberHomeAppRows(apps, state, query)
        }
    }

    private fun pick(id: String, groupKey: String) = rule.runOnIdle {
        state.isMultiSelectMode = true
        state.toggleInGroup(id, groupKey)
    }

    private fun selectable() = rule.runOnIdle { rows.selectable.map { it.id } }

    private fun selectionGroup() = rule.runOnIdle { rows.selectionGroup?.title }

    @Test
    fun `select all keeps to the cards listed in the group picked from`() {
        show(HomeAppCategoryViewMode.CUSTOM)
        pick("clips", "category_video")
        assertEquals("Video", selectionGroup())
        assertEquals(listOf("clips", "films"), selectable())

        query = "film"
        assertEquals(listOf("films"), selectable())
        // While the order is that of the whole group, whatever the search leaves of it
        rule.runOnIdle { assertEquals(listOf("clips", "films"), rows.selectionGroup?.items?.map { it.id }) }
    }

    @Test
    fun `a selection spread over the groups reaches the whole list and has no order to drag`() {
        show(HomeAppCategoryViewMode.CUSTOM)
        pick("clips", "category_video")
        pick("songs", "category_music")

        assertNull(selectionGroup())
        assertEquals(listOf("clips", "films", "songs", "maps"), selectable())
    }

    @Test
    fun `an app of several sources is picked in the one it was tapped in`() {
        show(HomeAppCategoryViewMode.SOURCES)
        pick("clips", "category_source_2")
        assertEquals("Second", selectionGroup())
        assertEquals(listOf("clips", "songs"), selectable())

        pick("films", "category_source_1")
        assertEquals("First", selectionGroup())
    }

    @Test
    fun `a flat list is one whole`() {
        show(HomeAppCategoryViewMode.ALL_APPS)
        rule.runOnIdle { state.selectedPackages.pick("clips") }

        assertNull(selectionGroup())
        assertEquals(listOf("clips", "films", "songs", "maps"), selectable())
    }

    @Test
    fun `the groups stand in the order they are dragged into, the uncategorized one last`() {
        show(HomeAppCategoryViewMode.CUSTOM)
        rule.runOnIdle { state.startGroupReorder(listOf("video", "music")) }
        rule.runOnIdle { state.moveGroup("video", target = "music") }

        rule.runOnIdle { assertEquals(listOf("music", "video", null), rows.groups.map { it.id }) }
    }
}
