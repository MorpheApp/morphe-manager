/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.manager

import android.app.Application
import app.morphe.manager.domain.backup.SettingsExporter
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class GlassStyleTest {
    private val prefs = PreferencesManager(RuntimeEnvironment.getApplication())

    private fun import(settings: String): GlassStyle = runBlocking {
        prefs.importSettings(SettingsExporter.settingsJson.decodeFromString(settings))
        prefs.glassStyle.get()
    }

    @Test
    fun `a style the platform cannot draw falls back to the richest one it can`() {
        assertEquals(GlassStyle.SOLID, GlassStyle.LIQUID.supportedOn(sdk = 31))
        assertEquals(GlassStyle.FROSTED, GlassStyle.LIQUID.supportedOn(sdk = 32))
        assertEquals(GlassStyle.LIQUID, GlassStyle.LIQUID.supportedOn(sdk = 33))
        assertEquals(GlassStyle.SOLID, GlassStyle.SOLID.supportedOn(sdk = 33))
    }

    @Test
    fun `only the styles the platform can draw are offered`() {
        assertEquals(listOf(GlassStyle.SOLID), GlassStyle.availableOn(sdk = 31))
        assertEquals(listOf(GlassStyle.SOLID, GlassStyle.FROSTED), GlassStyle.availableOn(sdk = 32))
        assertEquals(GlassStyle.entries, GlassStyle.availableOn(sdk = 33))
    }

    @Test
    fun `backups from the time of the blur switch keep what it stood for`() {
        assertEquals(GlassStyle.SOLID, import("""{"blur": false}"""))
        assertEquals(GlassStyle.FROSTED, import("""{"blur": true}"""))
        assertEquals(GlassStyle.LIQUID, import("""{"glassStyle": "LIQUID", "blur": false}"""))
    }

    @Test
    fun `blur is kept to the percentages that can be picked`() {
        assertEquals(0, (-20f).toGlassBlur())
        assertEquals(15, 13f.toGlassBlur())
        assertEquals(100, 400f.toGlassBlur())
    }

    @Test
    fun `exports carry the style without the switch`() = runBlocking {
        prefs.glassStyle.update(GlassStyle.LIQUID)
        prefs.glassBlur.update(25)

        val exported = prefs.exportSettings()

        assertEquals(GlassStyle.LIQUID, exported.glassStyle)
        assertEquals(25, exported.glassBlur)
        assertFalse("\"blur\"" in SettingsExporter.settingsJson.encodeToString(exported))
    }
}
