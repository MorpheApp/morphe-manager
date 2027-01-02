/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.sources

import android.app.Application
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.mutableStateOf
import app.morphe.manager.domain.bundles.RemoteSourceRejection
import app.morphe.manager.domain.bundles.RemoteUrlCheck
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull

/** The links sources are added from, typed into the field or pasted. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class RemoteLinksStateTest {
    private val state = RemoteLinksState(::check, mutableStateOf(emptyList()), TextFieldState())
    private val listed get() = state.entries.map { it.link }

    /** Takes what is on GitHub, however it is written. */
    private fun check(link: String): RemoteUrlCheck {
        val endpoint = link.bareLink().trimEnd('/')
        return if (endpoint.startsWith("github.com/")) RemoteUrlCheck.Accepted(endpoint)
        else RemoteUrlCheck.Rejected(RemoteSourceRejection.Invalid)
    }

    private fun type(text: String) = state.input.setTextAndPlaceCursorAtEnd(text)

    @Test
    fun `a link still in the field is added as well`() {
        state.paste("github.com/a/one")
        type("github.com/b/two")

        assertEquals(listOf("github.com/a/one"), listed)
        assertEquals(listOf("github.com/a/one", "github.com/b/two"), state.readyLinks)
    }

    @Test
    fun `links are found in whatever text they come in`() {
        state.paste("Try https://github.com/a/one, or [this](github.com/b/two).\n- http://patches.local:8080/list.json")

        assertEquals(
            listOf("https://github.com/a/one", "github.com/b/two", "http://patches.local:8080/list.json"),
            listed
        )
    }

    @Test
    fun `a source is listed once however its link is written`() {
        state.paste("github.com/a/one")
        type("https://www.GitHub.com/a/one/".lowercase())

        assertEquals(1, state.readyLinks.size)
        state.commitInput()
        assertEquals(listOf("github.com/a/one"), listed)
        assertEquals("", state.input.text.toString())
    }

    @Test
    fun `a link turned down is listed and left out of what is added`() {
        state.paste("example.com/page github.com/a/one")

        assertEquals(2, listed.size)
        assertEquals(listOf("github.com/a/one"), state.readyLinks)
    }

    @Test
    fun `text without a link says why and stays in the field`() {
        assertNull(state.inputCheck)
        type("my patches")

        assertIs<RemoteUrlCheck.Rejected>(state.inputCheck)
        state.commitInput()
        assertEquals("my patches", state.input.text.toString())
        assertFalse(state.paste("nothing here"))
    }
}
