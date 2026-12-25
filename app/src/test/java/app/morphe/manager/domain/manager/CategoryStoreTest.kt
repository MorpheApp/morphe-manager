/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.manager

import android.app.Application
import android.content.Context
import kotlinx.serialization.json.Json
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CategoryStoreTest {
    private val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("categories", Context.MODE_PRIVATE)
    private val store = CategoryStore(prefs)
    private val state get() = store.state.value

    @Test
    fun `everything held is read back`() {
        val video = assertNotNull(store.create("  Video \t apps "))
        val music = assertNotNull(store.create("Music"))
        store.assign(setOf("1", "2"), video)
        store.assign(setOf("2"), music)
        store.toggleCollapsed(music)
        store.toggleCollapsed(null)
        store.saveOrder(listOf(music))

        assertEquals(listOf(Category(music, "Music", collapsed = true), Category(video, "Video apps")), state.categories)
        assertEquals(mapOf("1" to video, "2" to music), state.assignments)
        assertTrue(state.uncategorizedCollapsed)
        assertEquals(state, CategoryStore(prefs).state.value)
    }

    @Test
    fun `items of a deleted or unknown category are uncategorized`() {
        val video = assertNotNull(store.create("Video"))
        store.assign(setOf("1", "2"), video)
        store.assign(setOf("1"), "gone")
        assertEquals(mapOf("2" to video), state.assignments)

        store.delete(video)
        assertEquals(CategoryState(), state)
    }

    @Test
    fun `a blank name makes no category`() {
        assertNull(store.create(" \n "))
        assertEquals(CategoryState(), state)
    }

    @Test
    fun `merging keeps what is there and adds the rest`() {
        val current = CategoryState(listOf(Category("a", "Mine")), mapOf("1" to "a"))
        val backup = CategoryState(
            listOf(Category("a", "Theirs"), Category("b", "New")),
            mapOf("1" to "b", "2" to "b"),
            uncategorizedCollapsed = true
        )

        assertEquals(
            CategoryState(listOf(Category("a", "Mine"), Category("b", "New")), mapOf("1" to "a", "2" to "b")),
            current.mergedWith(backup)
        )
    }

    @Test
    fun `items take the keys of a backup and back`() {
        val state = CategoryState(listOf(Category("a", "Mine")), mapOf("1" to "a", "2" to "a"))
        val exported = state.withItemKeys { if (it == "1") "endpoint" else it }
        assertEquals(mapOf("endpoint" to "a", "2" to "a"), exported.assignments)
        assertEquals(state, exported.withItemKeys { if (it == "endpoint") "1" else it })
    }

    @Test
    fun `categories of an older backup are read`() {
        val snapshot = Json.decodeFromString<HomeAppButtonSnapshot>(
            """{"categories":[{"id":"a","name":"Video","collapsed":true}],"assignments":{"app":"a"}}"""
        )
        assertEquals(listOf(Category("a", "Video", collapsed = true)), snapshot.categories)
    }
}
