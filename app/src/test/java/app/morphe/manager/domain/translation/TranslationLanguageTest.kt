/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.translation

import app.morphe.manager.util.AppLocale
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TranslationLanguageTest {
    private fun automatic(app: String?, vararg device: String) = translationLanguage(
        chosen = AUTOMATIC_TRANSLATION,
        appLocale = app?.let(Locale::forLanguageTag),
        deviceLocales = device.map(Locale::forLanguageTag)
    )

    @Test
    fun `automatic goes by the app language first`() {
        assertEquals("uk", automatic("uk-UA", "id-ID"))
        assertEquals("id", automatic(null, "id-ID"))
    }

    @Test
    fun `automatic takes the device language while the app is in English`() {
        assertEquals("id", automatic("en", "id-ID"))
        assertEquals("id", automatic(null, "en-US", "id-ID"))
    }

    @Test
    fun `automatic has nothing to translate into when everything is in English`() {
        assertNull(automatic("en", "en-US"))
        assertNull(automatic(null, "en-GB", "en-US"))
    }

    @Test
    fun `automatic passes over a language the app is not in`() {
        assertEquals("id", automatic("en", "eo", "id-ID"))
        assertNull(automatic("en", "eo"))
    }

    @Test
    fun `a chosen language wins over the locales`() {
        val english = listOf(Locale.US)
        assertEquals("id", translationLanguage("id-ID", Locale.ENGLISH, english))
        assertEquals("zh-TW", translationLanguage("zh-TW", null, english))
        assertNull(translationLanguage(AppLocale.ENGLISH, Locale.forLanguageTag("uk-UA"), english))
    }
}
