/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.theme

import android.app.Application
import androidx.compose.ui.graphics.Color
import app.morphe.manager.domain.manager.AppCardColorMode
import app.morphe.manager.ui.theme.AppCardColorDefaults.BUNDLE_COLOR_TOKEN
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * A source with a black and white icon has no color of its own. A color picked in the settings has
 * to reach its card all the same, and only a stop that follows the source has nothing to show.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AppCardColorResolverTest {
    private fun resolve(mode: AppCardColorMode, values: AppCardColorValues, own: List<Color>) = assertNotNull(
        AppCardColorDefaults.resolver(mode, accentHex = "", accentFallback = Color.Red, values = values)
    ).resolve(own)

    @Test
    fun `picked colors do not depend on the card having its own`() {
        val values = AppCardColorValues("#FF0000", "#00FF00", "#0000FF", "#FF0000")

        listOf(AppCardColorMode.SOLID, AppCardColorMode.GRADIENT, AppCardColorMode.ACCENT).forEach { mode ->
            assertEquals(resolve(mode, values, listOf(Color.Cyan)), resolve(mode, values, emptyList()), mode.name)
        }
        assertEquals(List(3) { Color.Red }, resolve(AppCardColorMode.SOLID, values, emptyList()))
    }

    @Test
    fun `stops bound to a card without a color are left out`() {
        val bound = AppCardColorValues(BUNDLE_COLOR_TOKEN, BUNDLE_COLOR_TOKEN, BUNDLE_COLOR_TOKEN, BUNDLE_COLOR_TOKEN)

        assertEquals(emptyList(), resolve(AppCardColorMode.SOLID, bound, emptyList()))
        assertEquals(emptyList(), resolve(AppCardColorMode.GRADIENT, bound, emptyList()))
        assertEquals(
            listOf(Color.Red),
            resolve(AppCardColorMode.GRADIENT, bound.copy(startHex = "#FF0000"), emptyList())
        )
    }

    @Test
    fun `stops bound to a card follow its color`() {
        val bound = AppCardColorValues(BUNDLE_COLOR_TOKEN, BUNDLE_COLOR_TOKEN, BUNDLE_COLOR_TOKEN, BUNDLE_COLOR_TOKEN)

        assertEquals(List(3) { Color.Cyan }, resolve(AppCardColorMode.SOLID, bound, listOf(Color.Cyan)))
        assertEquals(Color.Cyan, resolve(AppCardColorMode.GRADIENT, bound, listOf(Color.Cyan)).first())
    }
}
