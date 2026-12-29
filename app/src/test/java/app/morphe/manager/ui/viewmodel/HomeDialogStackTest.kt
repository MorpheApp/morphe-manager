/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HomeDialogStackTest {
    private val appInfo = HomeDialog.AppInfo("app.example", 1)
    private val warning = HomeDialog.ForeignAbiWarning("app.example", listOf("armeabi-v7a"), listOf("arm64-v8a"))

    @Test
    fun `going back from the download instructions keeps the warning they were opened from`() {
        val stack = HomeDialogStack()
        stack.open(appInfo)
        stack.advanceTo(warning)
        stack.open(HomeDialog.DownloadInstructions)

        stack.close(HomeDialog.DownloadInstructions)

        assertEquals(warning, stack.top)
        assertTrue(stack.hasRunDialog)
    }

    @Test
    fun `the app information alone is no run to go on with`() {
        val stack = HomeDialogStack()
        stack.open(appInfo)
        stack.open(HomeDialog.ApkAvailability)

        stack.close(HomeDialog.ApkAvailability)

        assertFalse(stack.hasRunDialog)
    }

    @Test
    fun `another APK takes the place of the warning and the steps over it`() {
        val stack = HomeDialogStack()
        stack.open(appInfo)
        stack.advanceTo(warning)
        stack.open(HomeDialog.DownloadInstructions)
        stack.open(HomeDialog.FilePickerPrompt)

        stack.advanceTo(HomeDialog.PrePatchInstaller)

        assertEquals(listOf(appInfo, HomeDialog.PrePatchInstaller), stack.entries)
    }
}
