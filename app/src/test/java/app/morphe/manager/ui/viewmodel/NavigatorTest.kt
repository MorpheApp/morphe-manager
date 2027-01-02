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
import app.morphe.manager.ui.model.SourceLink
import app.morphe.manager.ui.model.SourceNotes
import app.morphe.manager.ui.model.SourceScope
import app.morphe.manager.ui.model.navigation.PatcherInput
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.ui.model.navigation.SettingsSubpage
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
    fun `a run of the patcher stays under what is opened from outside the app`() {
        val run = Screen.Patcher(input)
        listOf(appInfo, run, Screen.MiniGames).forEach(navigator::open)

        navigator.makeWay()

        assertOpen(Screen.Home, run)
    }

    @Test
    fun `a screen open already comes to the front as it is`() {
        navigator.open(about)
        navigator.open(Screen.MiniGames)
        navigator.open(about)
        assertOpen(Screen.Home, Screen.MiniGames, about)
    }

    @Test
    fun `a screen opened from the main one takes the place of those opened before`() {
        navigator.openFromHome(appInfo)
        navigator.open(Screen.Licenses)
        navigator.openFromHome(about)
        assertOpen(Screen.Home, about)
    }

    @Test
    fun `a screen the main one has open already is left as it is, without what it opened`() {
        navigator.openFromHome(about)
        navigator.open(Screen.Licenses)
        navigator.openFromHome(about)
        assertOpen(Screen.Home, about)
    }

    @Test
    fun `a screen opened over the main one waits under those open`() {
        navigator.open(about)
        navigator.openOver(Screen.Home, Screen.SourceApps(1))
        assertOpen(Screen.Home, Screen.SourceApps(1), about)
    }

    @Test
    fun `a screen opened over one closed since stands over the main one`() {
        navigator.open(about)
        navigator.openOver(appInfo, Screen.SourceApps(1))
        assertOpen(Screen.Home, Screen.SourceApps(1), about)
    }

    @Test
    fun `a screen takes the place of the first it replaces`() {
        navigator.open(appInfo)
        navigator.open(Screen.ApkSource())
        navigator.open(about)
        navigator.open(Screen.ApkDownload())

        navigator.replace(Screen.PatchChoice()) { it is Screen.RunStep }

        assertOpen(Screen.Home, appInfo, Screen.PatchChoice(), about)
    }

    @Test
    fun `a screen with none to replace stands over the one named`() {
        navigator.open(appInfo)
        navigator.open(about)

        navigator.replace(Screen.ApkSource(), over = appInfo) { it is Screen.RunStep }

        assertOpen(Screen.Home, appInfo, Screen.ApkSource(), about)
    }

    @Test
    fun `going back from a screen brings along what it asked for`() {
        listOf<() -> Unit>({ navigator.back() }, { navigator.close(about) }).forEach { goBack ->
            var timesBack = 0
            navigator.open(about)
            navigator.onBackFrom(about) { timesBack++ }

            navigator.open(Screen.Licenses)
            navigator.back()
            assertEquals(0, timesBack)

            goBack()
            goBack()
            assertEquals(1, timesBack)
        }
    }

    @Test
    fun `a screen closed for another reason is not gone back from`() {
        listOf<() -> Unit>(
            { navigator.backHome() },
            { navigator.openFromHome(Screen.Licenses) },
            { navigator.replace(Screen.Licenses) { it == about } }
        ).forEach { close ->
            var timesBack = 0
            navigator.open(about)
            navigator.onBackFrom(about) { timesBack++ }
            close()

            // What it asked for is gone with it, and not there for the next one like it
            navigator.open(about)
            navigator.back()
            assertEquals(0, timesBack)
        }
    }

    @Test
    fun `what follows a screen closing runs once, whatever closes it`() {
        listOf<(Screen) -> Unit>(
            { navigator.back() },
            { navigator.close(it) },
            { navigator.backHome() },
            { closed -> navigator.closeAll { it == closed } }
        ).forEach { close ->
            var closings = 0
            navigator.open(Screen.ApkSource()) { closings++ }
            close(Screen.ApkSource())
            close(Screen.ApkSource())
            assertEquals(1, closings)
        }
    }

    @Test
    fun `what follows a screen closing does not once another has taken its place`() {
        var closings = 0
        navigator.open(Screen.ApkSource()) { closings++ }
        navigator.replace(Screen.PatchChoice()) { it is Screen.RunStep }
        navigator.backHome()
        assertEquals(0, closings)
    }

    @Test
    fun `a screen is closed with a result once and hands it out once`() {
        val editor = Screen.IconCreator(request = "icon", packageName = "com.example")
        navigator.open(editor)
        assertTrue(navigator.isOpen("icon"))

        navigator.closeWith(editor, "/icons")
        navigator.closeWith(editor, "/late")

        assertFalse(navigator.isOpen("icon"))
        assertEquals("/icons", navigator.takeResult("icon"))
        assertNull(navigator.takeResult("icon"))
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
            Screen.ManagerOutdated(1, "Source", "2.0"),
            Screen.AppPatchSources(setOf("com.example", "com.other")),
            Screen.SourcePatches(1, query = "ads", packageName = "com.example"),
            Screen.Changelog(ChangelogRequest(listOf(SourceNotes(1, sinceVersion = "1.0"), SourceNotes(2)), "com.example")),
            Screen.LinkedSource(SourceLink("https://github.com/owner/repo", "Source", SourceScope.App("com.example", "Example")))
        )
        screens.forEach(navigator::open)

        assertOpen(Screen.Home, *screens, on = startedOver(savedState.savedStateProvider().saveState()))
    }

    @Test
    fun `the changelog opened for an update expects it until the app is updated`() {
        val pending = Screen.ManagerChangelog.forUpdate()
        val installed = Screen.ManagerChangelog(updateFrom = "0.0.1")
        listOf(installed, pending).forEach(navigator::open)

        val restored = startedOver(savedState.savedStateProvider().saveState())

        assertOpen(Screen.Home, installed, pending, on = restored)
        assertEquals(
            listOf(false, true),
            restored.screens.filterIsInstance<Screen.ManagerChangelog>().map { it.expectsUpdate }
        )
        assertFalse(Screen.ManagerChangelog().expectsUpdate)
    }

    @Test
    fun `the steps of a run are gone with the run once the system has ended the app`() {
        listOf(appInfo, Screen.ApkSource(), Screen.ApkDownload()).forEach(navigator::open)

        assertOpen(Screen.Home, appInfo, on = startedOver(savedState.savedStateProvider().saveState()))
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
