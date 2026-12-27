/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.bundles

import app.morphe.manager.domain.apk.SavedApkInfo
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.SupportedAbi
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The APK dialog leads with the saved copy only when it is what the user would go looking for. */
class SavedCopyMatchTest {

    @Test
    fun `a copy of the picked version matches it`() {
        assertTrue(saved("9.13.50").isCopyOf(picked("9.13.50")))
        assertFalse(saved("9.12.51").isCopyOf(picked("9.13.50")))
    }

    @Test
    fun `a build the picked version refuses does not match`() {
        assertTrue(saved("9.13.50", 100).isCopyOf(picked("9.13.50", code = 100)))
        assertFalse(saved("9.13.50", 200).isCopyOf(picked("9.13.50", code = 100)))
    }

    @Test
    fun `nothing matches when no version is named`() {
        assertFalse(saved("9.13.50").isCopyOf(picked(null)))
        assertFalse(saved("9.13.50").isCopyOf(null))
    }

    private fun saved(version: String, versionCode: Long? = null) =
        SavedApkInfo(filePath = "app.apk", version = version, versionCode = versionCode)

    private fun picked(version: String?, code: Int? = null) = BundledAppTarget(
        target = AppTarget(version = version, versionCodes = code?.let { mapOf(SupportedAbi.entries.first() to it) }),
        bundleUid = 0,
        bundleName = "Test"
    )
}
