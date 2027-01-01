/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.util

import kotlin.test.Test
import kotlin.test.assertEquals

class FormatUtilsTest {
    private fun parts(text: String) = text.breakable().split('\u200B')

    @Test
    fun `a name breaks between its parts`() {
        assertEquals(listOf("com.", "google.", "android.", "youtube"), parts("com.google.android.youtube"))
        assertEquals(listOf("https://", "github.", "com/", "MorpheApp"), parts("https://github.com/MorpheApp"))
    }

    @Test
    fun `a number stays whole`() {
        listOf("v20.05.46", "1.13.0-dev.4", "84.3 MB", "01/07/2027").forEach { assertEquals(listOf(it), parts(it)) }
    }
}
