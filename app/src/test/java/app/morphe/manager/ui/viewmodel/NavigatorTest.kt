/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import android.app.Application
import android.os.Bundle
import android.os.Parcel
import androidx.lifecycle.SavedStateHandle
import app.morphe.manager.domain.apk.SelectedApp
import app.morphe.manager.domain.batch.BatchTarget
import app.morphe.manager.ui.model.ChangelogRequest
import app.morphe.manager.ui.model.PatchedApp
import app.morphe.manager.ui.model.SourceNotes
import app.morphe.manager.ui.model.navigation.PatcherInput
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.ui.model.navigation.SettingsSubpage
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class NavigatorTest {
    private val savedState = SavedStateHandle()
    private val navigator = Navigator(savedState)

    private val about = Screen.Settings(SettingsSubpage.ABOUT)
    private val appInfo = Screen.InstalledAppInfo("com.example.patched")

    private val input = PatcherInput(
        selectedApp = SelectedApp.Local("com.example", "1.2.3", file = File("/data/base.apk"), temporary = true),
        selectedPatches = mapOf(0 to setOf("Hide ads", "Theme")),
        options = mapOf(0 to mapOf("Theme" to mapOf("color" to "#000000", "sizes" to listOf(1, 2), "bold" to true, "none" to null))),
        selectedByHand = true,
        sourceScope = setOf(0, 1),
        targetPackageName = "com.example.clone"
    )

    private fun assertOpen(vararg screens: Screen, on: Navigator = navigator) =
        assertEquals(screens.toList(), on.screens.toList())

    /** What the system keeps of the app it ends, once it has been through another process. */
    private fun Bundle.throughParcel(): Bundle {
        val parcel = Parcel.obtain()
        parcel.writeBundle(this)
        parcel.setDataPosition(0)
        return checkNotNull(parcel.readBundle())
    }

    private fun startedOver(state: Bundle) = Navigator(SavedStateHandle.createHandle(state.throughParcel(), null))

    @Test
    fun `the main screen is open to begin with`() = assertOpen(Screen.Home)

    @Test
    fun `a double tap opens a screen once`() {
        navigator.open(about)
        navigator.open(about)
        assertOpen(Screen.Home, about)
    }

    @Test
    fun `a second tap on a screen leaving closes nothing under it`() {
        navigator.open(about)
        navigator.open(Screen.Licenses)
        navigator.close(Screen.Licenses)
        navigator.close(Screen.Licenses)
        assertOpen(Screen.Home, about)
    }

    @Test
    fun `back stops at the main screen`() {
        navigator.open(about)
        repeat(3) { navigator.back() }
        assertOpen(Screen.Home)
    }

    @Test
    fun `every screen over the main one closes at once`() {
        navigator.open(about)
        navigator.open(Screen.MiniGames)
        navigator.backHome()
        navigator.backHome()
        assertOpen(Screen.Home)
    }

    @Test
    fun `a screen open already comes to the front as it is`() {
        navigator.open(about)
        navigator.open(Screen.MiniGames)
        navigator.open(about)
        assertOpen(Screen.Home, Screen.MiniGames, about)
    }

    @Test
    fun `a screen opened over the main one waits under those open`() {
        navigator.open(about)
        navigator.openOverHome(Screen.SourceApps(1))
        assertOpen(Screen.Home, Screen.SourceApps(1), about)
    }

    @Test
    fun `closing the screens picked leaves the main one open whatever is picked`() {
        navigator.open(appInfo)
        navigator.open(about)
        navigator.closeAll { it is Screen.InstalledAppInfo }
        assertOpen(Screen.Home, about)

        navigator.closeAll { true }
        assertOpen(Screen.Home)
    }

    @Test
    fun `a run started again with the same input is another run`() =
        assertNotEquals(Screen.Patcher(input), Screen.Patcher(input))

    @Test
    fun `the screens are back once the system has ended the app`() {
        val run = Screen.Patcher(input)
        val queue = Screen.BatchPatcher(listOf(BatchTarget("com.example"), BatchTarget("com.other")))
        listOf(about, Screen.PatchSelections, Screen.Licenses, queue, run, Screen.MiniGames).forEach(navigator::open)

        val restored = startedOver(savedState.savedStateProvider().saveState())

        assertOpen(
            Screen.Home, about, Screen.PatchSelections, Screen.Licenses, queue, run, Screen.MiniGames,
            on = restored
        )
    }

    @Test
    fun `what the screens were opened for is back once the system has ended the app`() {
        val app = PatchedApp("com.example.patched", "com.example", "Example")
        val screens = arrayOf(
            appInfo,
            Screen.AppliedPatches(app),
            Screen.AppLinks(app),
            Screen.AppPatchSources(setOf("com.example", "com.other")),
            Screen.SourcePatches(1, query = "ads", packageName = "com.example"),
            Screen.Changelog(ChangelogRequest(listOf(SourceNotes(1, sinceVersion = "1.0"), SourceNotes(2)), "com.example"))
        )
        screens.forEach(navigator::open)

        assertOpen(Screen.Home, *screens, on = startedOver(savedState.savedStateProvider().saveState()))
    }

    @Test
    fun `screens this version does not have leave the main one open`() {
        navigator.open(about)
        val state = savedState.savedStateProvider().saveState().throughParcel()

        assertOpen(Screen.Home, on = startedOver(state.withOtherScreens()))
    }

    /** Renames the screens saved, as an update that dropped them would find them. */
    @Suppress("DEPRECATION")
    private fun Bundle.withOtherScreens(): Bundle = apply {
        keySet().toList().forEach { key ->
            when (val value = get(key)) {
                is Bundle -> value.withOtherScreens()
                is ArrayList<*> -> value.filterIsInstance<Bundle>().forEach { it.withOtherScreens() }
                is String -> putString(key, "$value.gone")
            }
        }
    }
}
