/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What is picked in a list while another screen covers it, which only what is saved outlives. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SelectionStateTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val list = StateRestorationTester(rule)
    private lateinit var selection: SelectionState<String>

    @Before
    fun setUp() = list.setContent { selection = rememberSelectionState() }

    @Test
    fun `what is picked is still picked on the way back`() {
        rule.runOnIdle {
            selection.pick("first")
            selection.pick("second")
        }
        list.emulateSavedInstanceStateRestore()
        rule.runOnIdle {
            assertTrue(selection.isActive)
            assertEquals(listOf("first", "second"), selection.keys.toList())
        }
    }

    @Test
    fun `keys held once picking has stopped do not start it again`() {
        rule.runOnIdle {
            selection.pick("first")
            selection.isActive = false
        }
        list.emulateSavedInstanceStateRestore()
        rule.runOnIdle {
            assertFalse(selection.isActive)
            assertTrue(selection.isEmpty)
        }
    }

    @Test
    fun `picking ends once the list holds nothing picked anymore`() = rule.runOnIdle {
        selection.pick("first")
        selection.pick("second")
        selection.retain { it == "second" }
        assertTrue(selection.isActive)
        selection.retain { false }
        assertFalse(selection.isActive)
    }

    @Test
    fun `the key picked last is the latest until it is let go`() = rule.runOnIdle {
        selection.pick("first")
        selection.pick("second")
        selection.pick("first")
        assertEquals("second", selection.latest)
        selection.pick("second")
        assertNull(selection.latest)
    }

    @Test
    fun `no key is the latest once picking has ended`() = rule.runOnIdle {
        selection.pick("first")
        selection.isActive = false
        assertNull(selection.latest)
        selection.end()
        selection.isActive = true
        assertNull(selection.latest)
    }
}
