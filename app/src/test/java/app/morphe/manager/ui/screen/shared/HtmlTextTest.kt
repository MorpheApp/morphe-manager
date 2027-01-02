/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import app.morphe.manager.R
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class HtmlTextTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun read(id: Int, vararg args: Any): AnnotatedString {
        lateinit var text: AnnotatedString
        rule.setContent { text = htmlStringResource(id, *args) }
        return text
    }

    private val AnnotatedString.bold get() =
        spanStyles.filter { it.item == SpanStyle(fontWeight = FontWeight.Bold) }.map { text.substring(it.start, it.end) }

    @Test
    fun `tags become styles and a name with markup stays a name`() {
        val name = """Tom & <i>Jerry</i> <a href="https://example.com">"1 < 2"</a>"""
        val text = read(R.string.home_apk_availability_dialog_simple, name)
        assertEquals("To patch $name, you need the unpatched APK version:", text.text)
        assertEquals(listOf(name), text.bold)
        assertEquals(1, text.spanStyles.size)
        assertFalse(text.hasLinkAnnotations(0, text.length))
    }

    @Test
    fun `line breaks of the string are kept`() {
        val text = read(R.string.home_foreign_abi_warning_message, "x86", "arm64-v8a")
        assertTrue("\n" in text.text)
        assertEquals(listOf("x86", "arm64-v8a"), text.bold)
    }
}
