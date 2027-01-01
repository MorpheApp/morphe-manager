/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

/** When what marks a load comes in, see [rememberLoadLasts]. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LoadLastsTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `a load is marked only once it has gone on for a while`() {
        var lasts: Boolean? = null
        rule.mainClock.autoAdvance = false
        rule.setContent { lasts = rememberLoadLasts() }

        rule.mainClock.advanceTimeBy(200)
        rule.waitForIdle()
        assertEquals(false, lasts)

        rule.mainClock.advanceTimeBy(200)
        rule.waitForIdle()
        assertEquals(true, lasts)
    }
}
