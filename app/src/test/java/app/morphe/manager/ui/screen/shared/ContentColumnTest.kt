/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.morphe.manager.ui.theme.LocalUiScale
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ContentColumnTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    /** Lays a column out on a screen [unscaledWidth] wide, which counts more dp on a smaller [scale]. */
    private fun setColumn(unscaledWidth: Dp, scale: Float) = rule.setContent {
        CompositionLocalProvider(LocalUiScale provides scale) {
            Box(Modifier.requiredWidth(unscaledWidth / scale)) {
                Box(Modifier.testTag("column").contentColumn().height(1.dp))
            }
        }
    }

    @Test
    fun `a phone the column fills unscaled is filled on a smaller interface too`() {
        setColumn(unscaledWidth = 540.dp, scale = 0.75f)
        rule.onNodeWithTag("column").assertWidthIsEqualTo(720.dp)
    }

    @Test
    fun `a wide screen keeps the column as wide as it is unscaled`() {
        setColumn(unscaledWidth = 840.dp, scale = 0.8f)
        rule.onNodeWithTag("column").assertWidthIsEqualTo(700.dp)
    }

    @Test
    fun `a larger interface leaves the limit alone`() {
        setColumn(unscaledWidth = 1000.dp, scale = 1.25f)
        rule.onNodeWithTag("column").assertWidthIsEqualTo(560.dp)
    }
}
