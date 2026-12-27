/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import android.app.Application
import android.content.Context
import app.morphe.manager.domain.manager.CategoryStore
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CategoryActionsTest {
    private val store = CategoryStore(
        RuntimeEnvironment.getApplication().getSharedPreferences("actions", Context.MODE_PRIVATE)
    )
    private val actions = CategoryActions(store, Int::toString)

    @Test
    fun `a selection is moved into a new category and out of it`() {
        actions.moveToNew(setOf(1, 2), "Video")
        val video = store.state.value.categories.single()
        assertEquals("Video", video.name)
        assertEquals(mapOf("1" to video.id, "2" to video.id), store.state.value.assignments)

        actions.move(setOf(1), null)
        assertEquals(mapOf("2" to video.id), store.state.value.assignments)
    }

    @Test
    fun `a blank name moves nothing`() {
        actions.moveToNew(setOf(1), "Video")
        val before = store.state.value
        actions.moveToNew(setOf(1), "  ")
        assertEquals(before, store.state.value)
    }
}
