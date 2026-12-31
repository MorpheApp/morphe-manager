/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FilePickerLocationTest {
    @get:Rule
    val storage = TemporaryFolder()

    private val downloads by lazy { storage.newFolder("Download") }
    private val card by lazy { File(storage.root, "card") }

    @Test
    fun `opens in the saved folder`() {
        card.mkdir()
        assertEquals(card, FilePickerLocation(card, downloads).current)
        assertEquals(downloads, FilePickerLocation(null, downloads).current)
    }

    @Test
    fun `a fallback is not saved, a folder the user opens is`() {
        val location = FilePickerLocation(card, downloads)
        assertEquals(downloads, location.current)
        assertFalse(location.isChosen(downloads))

        location.open(downloads)
        assertTrue(location.isChosen(downloads))
    }

    @Test
    fun `a folder the user already left is not saved`() {
        val location = FilePickerLocation(null, downloads)
        location.open(card)
        assertFalse(location.isChosen(downloads))
        assertTrue(location.isChosen(card))
    }

    @Test
    fun `moves to a saved folder that turns up late`() = runBlocking {
        val location = FilePickerLocation(card, downloads)
        launch { card.mkdir() }

        assertTrue(location.awaitSaved())
        assertEquals(card, location.current)
        assertFalse(location.isChosen(card))
    }

    @Test
    fun `stays where the user went while the saved folder was away`() = runBlocking {
        val location = FilePickerLocation(card, downloads)
        val inner = File(downloads, "inner")
        launch {
            yield()
            location.open(inner)
            card.mkdir()
        }

        assertFalse(location.awaitSaved())
        assertEquals(inner, location.current)
    }

    @Test
    fun `a refresh can restore the saved folder after the initial checks run out`() = runBlocking {
        val location = FilePickerLocation(card, downloads)
        assertFalse(location.awaitSaved())
        assertEquals(downloads, location.current)
        assertFalse(location.isChosen(downloads))

        card.mkdir()
        assertTrue(location.awaitSaved())
        assertEquals(card, location.current)
        assertFalse(location.isChosen(card))
        assertFalse(location.awaitSaved())
    }

    @Test
    fun `a refresh never leaves the storage list the user opened`() = runBlocking {
        val location = FilePickerLocation(card, downloads)
        location.open(null)
        card.mkdir()

        assertFalse(location.awaitSaved())
        assertEquals(null, location.current)
    }

    @Test
    fun `stays in the fallback if the user starts a search while waiting`() = runBlocking {
        val location = FilePickerLocation(card, downloads)
        var searching = false
        launch {
            searching = true
            card.mkdir()
        }

        assertFalse(location.awaitSaved { !searching })
        assertEquals(downloads, location.current)
        assertFalse(location.isChosen(downloads))
    }
}
