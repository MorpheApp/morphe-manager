/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HomeDialogStackTest {
    private val stack = HomeDialogStack()
    private val warning = HomeDialog.ForeignAbiWarning("app.example", listOf("armeabi-v7a"), listOf("arm64-v8a"))

    @Test
    fun `going back from the download instructions keeps the warning they were opened from`() {
        stack.open(warning)
        stack.open(HomeDialog.DownloadInstructions)

        stack.close(HomeDialog.DownloadInstructions)

        assertEquals(warning, stack.top)
    }

    @Test
    fun `going back from the first step leaves no run to go on with`() {
        stack.open(HomeDialog.ApkAvailability)

        stack.close(HomeDialog.ApkAvailability)

        assertTrue(stack.entries.isEmpty())
    }

    @Test
    fun `another APK takes the place of the warning and the steps over it`() {
        stack.open(warning)
        stack.open(HomeDialog.DownloadInstructions)
        stack.open(HomeDialog.FilePickerPrompt)

        stack.advanceTo(HomeDialog.PrePatchInstaller)

        assertEquals(listOf<HomeDialog>(HomeDialog.PrePatchInstaller), stack.entries)
    }
}
