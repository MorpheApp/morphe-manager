/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.app.Application
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertTopPositionInRootIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

/** Where a page's list stands once its rows are searched, filtered or sorted another way. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PageScrollTest {
    @get:Rule
    val rule = createComposeRule()

    private var query by mutableStateOf("")
    private var order by mutableStateOf("name")
    private var rows by mutableStateOf((0..99).toList())
    private lateinit var list: LazyListState

    private val page: @Composable () -> Unit = {
        list = rememberLazyListState()
        MaterialTheme {
            PageLazyList(state = list, query = query, order = order, showIndicators = false) {
                items(rows, key = { it }) { Spacer(Modifier.fillMaxWidth().height(40.dp)) }
            }
        }
    }

    private fun scrollTo(row: Int, offset: Int = 0) = rule.runOnIdle { list.requestScrollToItem(row, offset) }

    private fun search(query: String) = rule.runOnIdle {
        this.query = query
        rows = (0..99).filter { query in it.toString() }
    }

    private fun assertStandsAt(row: Int, offset: Int = 0) = rule.runOnIdle {
        assertEquals(row to offset, list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset)
    }

    @Test
    fun `another order starts the list over from its top`() {
        rule.setContent(page)
        scrollTo(40)

        rule.runOnIdle {
            order = "size"
            rows = rows.reversed()
        }
        assertStandsAt(0)
    }

    @Test
    fun `rows that come and go under the same order leave it with the row that led it`() {
        rule.setContent(page)
        scrollTo(40)

        rule.runOnIdle { rows = listOf(-2, -1) + rows }
        assertStandsAt(42)
    }

    @Test
    fun `every query is read from its top and the last one leads back to where the list stood`() {
        rule.setContent(page)
        scrollTo(40, offset = 7)

        search("4")
        assertStandsAt(0)
        scrollTo(3)
        search("44")
        assertStandsAt(0)
        search("")
        assertStandsAt(40, offset = 7)
    }

    @Test
    fun `an order picked during a search leaves no place to go back to`() {
        rule.setContent(page)
        scrollTo(40)

        search("4")
        rule.runOnIdle { order = "size" }
        search("")
        assertStandsAt(0)
    }

    @Test
    fun `an order under a rule of its own takes the place away as well`() {
        var saved by mutableStateOf(false)
        rule.setContent {
            list = rememberLazyListState()
            val detour = rememberSearchDetour()
            RepositionOnNewRows(list, query, detour = detour)
            RepositionOnNewRows(list, order = order, detour = detour, enabled = !saved)
            LazyColumn(state = list) {
                items(rows, key = { it }) { Spacer(Modifier.fillMaxWidth().height(40.dp)) }
            }
        }
        scrollTo(40)

        rule.runOnIdle {
            saved = true
            order = "saved"
        }
        assertStandsAt(40)

        rule.runOnIdle { saved = false }
        search("4")
        rule.runOnIdle { order = "size" }
        search("")
        assertStandsAt(0)
    }

    @Test
    fun `a list brought back stands where it was left, a search in it included`() {
        val restoration = StateRestorationTester(rule)
        restoration.setContent(page)
        scrollTo(40)

        restoration.emulateSavedInstanceStateRestore()
        assertStandsAt(40)

        search("4")
        scrollTo(3)
        restoration.emulateSavedInstanceStateRestore()
        assertStandsAt(3)
        search("")
        assertStandsAt(40)
    }

    @Test
    fun `content laid out in full unfolds back to where it stood, its very end included`() {
        lateinit var scroll: ScrollState
        rule.setContent {
            scroll = rememberScrollState()
            MaterialTheme {
                PageScrollColumn(state = scroll, query = query) {
                    val height = if (query.isEmpty()) 4000.dp else 100.dp
                    // Bounces past its height and back under it before it settles, as the rows do
                    val unfolding = spring<IntSize>(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium)
                    Spacer(Modifier.animateContentSize(unfolding).fillMaxWidth().height(height))
                }
            }
        }
        for (place in listOf(900, scroll.maxValue)) {
            rule.runOnIdle { runBlocking { scroll.scrollTo(place) } }

            rule.runOnIdle { query = "4" }
            rule.runOnIdle { assertEquals(0, scroll.value) }
            rule.runOnIdle { query = "" }
            rule.runOnIdle { assertEquals(place, scroll.value) }
        }
    }

    @Test
    fun `what stands in for the rows keeps to the middle of the room their head leaves`() {
        var height by mutableStateOf(100.dp)
        rule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.height(400.dp)) {
                    PageLazyList(
                        showIndicators = false,
                        empty = { Spacer(Modifier.testTag("empty").fillMaxWidth().height(height)) }
                    ) {
                        item { Spacer(Modifier.testTag("head").fillMaxWidth().height(60.dp)) }
                    }
                }
            }
        }
        val head = rule.onNodeWithTag("head").getUnclippedBoundsInRoot()
        val end = 400.dp - Defaults.SpaceLarge
        val middle = rule.onNodeWithTag("empty").getUnclippedBoundsInRoot().run { (top + bottom) / 2 }
        assertEquals(((head.bottom + end) / 2).value, middle.value, absoluteTolerance = 1f)

        // Too tall for that room, it follows the head as a row would and scrolls with it
        rule.runOnIdle { height = 600.dp }
        rule.onNodeWithTag("head").assertTopPositionInRootIsEqualTo(head.top)
        rule.onNodeWithTag("empty").assertTopPositionInRootIsEqualTo(head.bottom)
    }

    private lateinit var sources: SourcePagerState
    private var uids by mutableStateOf(listOf(1, 2, 3))

    private val sourcePages: @Composable () -> Unit = {
        sources = rememberSourcePagerState(uids, query = query, order = order)
        MaterialTheme {
            SourcePager(sources) { _, listState, modifier ->
                PageLazyList(modifier = modifier, state = listState, showIndicators = false) {
                    items(rows, key = { it }) { Spacer(Modifier.fillMaxWidth().height(40.dp)) }
                }
            }
        }
    }

    private fun openUid() = rule.runOnIdle { uids[sources.openIndex] }

    @Test
    fun `every source's list follows a search and comes back, the ones out of view included`() {
        rule.setContent(sourcePages)
        fun lists() = rule.runOnIdle { uids.map { sources.listStateOf(it).firstVisibleItemIndex } }
        rule.runOnIdle { uids.forEach { sources.listStateOf(it).requestScrollToItem(it * 10) } }
        assertEquals(listOf(10, 20, 30), lists())

        rule.runOnIdle { query = "4" }
        assertEquals(listOf(0, 0, 0), lists())
        rule.runOnIdle { query = "" }
        assertEquals(listOf(10, 20, 30), lists())

        rule.runOnIdle { order = "size" }
        assertEquals(listOf(0, 0, 0), lists())
    }

    @Test
    fun `a source without matches is open again once the search is over`() {
        val restoration = StateRestorationTester(rule)
        restoration.setContent(sourcePages)
        rule.runOnIdle { sources.open(1) }
        assertEquals(2, openUid())

        rule.runOnIdle { uids = listOf(1, 3) }
        assertEquals(1, openUid())
        rule.runOnIdle { uids = listOf(3) }
        assertEquals(3, openUid())
        restoration.emulateSavedInstanceStateRestore()
        assertEquals(3, openUid())
        rule.runOnIdle { uids = listOf(1, 2, 3) }
        assertEquals(2, openUid())
    }

    @Test
    fun `a source turned to during a search stays open after it`() {
        rule.setContent(sourcePages)
        rule.runOnIdle { sources.open(1) }

        rule.runOnIdle { uids = listOf(1, 3) }
        rule.runOnIdle { sources.open(1) }
        assertEquals(3, openUid())
        rule.runOnIdle { uids = listOf(1, 2, 3) }
        assertEquals(3, openUid())
    }
}
