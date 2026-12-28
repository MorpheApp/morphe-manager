/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.theme

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PanelElevationTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun elevation(darkTheme: Boolean, pureBlackTheme: Boolean): Dp {
        var elevation = Dp.Unspecified
        rule.setContent {
            ManagerTheme(darkTheme = darkTheme, dynamicColor = false, pureBlackTheme = pureBlackTheme) {
                elevation = ThemeTraitsDefaults.panelElevation(2.dp)
            }
        }
        rule.waitForIdle()
        return elevation
    }

    @Test
    fun `a panel stays black on a pure black theme`() =
        assertEquals(0.dp, elevation(darkTheme = true, pureBlackTheme = true))

    @Test
    fun `a panel is lifted off a plain dark theme`() =
        assertEquals(2.dp, elevation(darkTheme = true, pureBlackTheme = false))

    @Test
    fun `a light theme ignores pure black`() =
        assertEquals(2.dp, elevation(darkTheme = false, pureBlackTheme = true))
}
