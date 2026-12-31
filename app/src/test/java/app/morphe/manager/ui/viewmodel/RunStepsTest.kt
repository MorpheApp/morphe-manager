/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import androidx.lifecycle.SavedStateHandle
import app.morphe.manager.domain.batch.BatchTarget
import app.morphe.manager.ui.model.ApkProblem
import app.morphe.manager.ui.model.navigation.Screen
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RunStepsTest {
    private val navigator = Navigator(SavedStateHandle())
    private val queue = Screen.BatchPatcher(listOf(BatchTarget("app.example")))
    private val problem = Screen.RunProblem(ApkProblem.SplitArchive("app.example", "Example"))

    private var timesLeft = 0
    private val steps = RunSteps(navigator, queue = null, onLeft = { timesLeft++ })

    private fun assertOpen(vararg screens: Screen) = assertEquals(screens.toList(), navigator.screens.toList())

    @Test
    fun `going back from the download keeps the problem it was opened from`() {
        steps.advanceTo(problem, origin = Screen.Home)
        steps.open(Screen.ApkDownload())

        navigator.back()

        assertOpen(Screen.Home, problem)
        assertEquals(0, timesLeft)
    }

    @Test
    fun `going back from the first step leaves the run`() {
        steps.advanceTo(Screen.ApkSource(), origin = Screen.Home)

        navigator.back()

        assertTrue(steps.isEmpty)
        assertEquals(1, timesLeft)
    }

    @Test
    fun `another APK takes the place of the problem and the steps over it`() {
        steps.advanceTo(problem, origin = Screen.Home)
        steps.open(Screen.ApkDownload())
        steps.open(Screen.ApkFile())

        steps.advanceTo(Screen.PatchChoice(), origin = Screen.Home)

        assertOpen(Screen.Home, Screen.PatchChoice())
        assertEquals(0, timesLeft)
    }

    @Test
    fun `the first step opens over the screen the run was started from`() {
        val info = Screen.InstalledAppInfo("app.example")
        navigator.open(info)
        navigator.open(Screen.MiniGames)

        steps.advanceTo(Screen.ApkSource(), origin = info)

        assertOpen(Screen.Home, info, Screen.ApkSource(), Screen.MiniGames)
    }

    @Test
    fun `an app of the queue is set up on steps of its own`() {
        val queued = RunSteps(navigator, queue, onLeft = {})
        navigator.open(queue)
        queued.advanceTo(Screen.ApkSource(queue), origin = queue)

        assertTrue(Screen.ApkSource(queue) in queued)
        assertFalse(Screen.ApkSource(queue) in steps)

        steps.closeAll()
        assertOpen(Screen.Home, queue, Screen.ApkSource(queue))
    }
}
