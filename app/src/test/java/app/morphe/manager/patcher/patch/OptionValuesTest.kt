/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.patcher.patch

import app.morphe.manager.domain.selection.PatchSelectionUtils.sanitizeForPatcher
import app.morphe.manager.patcher.logger.LogLevel
import app.morphe.manager.patcher.logger.Logger
import app.morphe.manager.util.Options
import app.morphe.patcher.patch.Patch
import app.morphe.patcher.patch.intOption
import app.morphe.patcher.patch.longOption
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.stringOption
import app.morphe.patcher.patch.stringsOption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A value that reaches the patcher as the wrong type aborts the run, not just the one patch. */
class OptionValuesTest {
    @Test
    fun `patch options are set as the types their patches declare`() {
        val patches = patchesByName(
            patch(name = "Numbers") {
                intOption("versionCode")
                longOption("maxDuration")
                stringOption("packageName")
                stringsOption("hosts")
            }
        )

        patches.applyPatchOptions(
            mapOf(
                "Numbers" to mapOf(
                    "versionCode" to 250_000L,
                    "maxDuration" to 60,
                    "packageName" to "com.example",
                    "hosts" to "a.com, b.com"
                )
            ),
            TestLogger()
        )

        val options = patches.getValue("Numbers").options
        assertEquals(250_000, options["versionCode"].value)
        assertEquals(60L, options["maxDuration"].value)
        assertEquals("com.example", options["packageName"].value)
        assertEquals(listOf("a.com", "b.com"), options["hosts"].value)
    }

    @Test
    fun `a stale or unusable value is reported instead of failing the run`() {
        val patches = patchesByName(
            patch(name = "Numbers") {
                intOption("versionCode", default = 1)
            }
        )
        val logger = TestLogger()

        patches.applyPatchOptions(
            mapOf(
                "Numbers" to mapOf(
                    "versionCode" to "not a number",
                    "removedInThisBundleVersion" to "1"
                ),
                "RemovedPatch" to mapOf("whatever" to "1")
            ),
            logger
        )

        assertEquals(1, patches.getValue("Numbers").options["versionCode"].value)
        assertEquals(2, logger.warnings.size)
        assertTrue(logger.warnings.any { it.contains("versionCode") })
        assertTrue(logger.warnings.any { it.contains("removedInThisBundleVersion") })
    }

    @Test
    fun `an option without a value keeps the default of its patch`() {
        val patches = patchesByName(
            patch(name = "Numbers") {
                intOption("versionCode", default = 7)
            }
        )

        patches.applyPatchOptions(mapOf("Numbers" to mapOf("versionCode" to null)), TestLogger())

        assertEquals(7, patches.getValue("Numbers").options["versionCode"].value)
    }

    @Test
    fun `a text field the user cleared leaves the default of its patch in place`() {
        val patches = patchesByName(
            patch(name = "Branding") {
                stringOption("appName", default = "Morphe", required = true)
            }
        )

        // The dialog keeps the blank, and the run strips it before the patcher sees it
        val cleared: Options = mapOf(0 to mapOf("Branding" to mapOf("appName" to "")))
        patches.applyPatchOptions(cleared.sanitizeForPatcher()[0].orEmpty(), TestLogger())

        assertEquals("Morphe", patches.getValue("Branding").options["appName"].value)
    }

    @Test
    fun `a blank left over on a number keeps the default instead of failing the run`() {
        val patches = patchesByName(
            patch(name = "Upload") {
                longOption("maxDuration", default = 60L)
            }
        )
        val logger = TestLogger()

        // Clearing a numeric field used to hand the patcher an empty string it rejected
        patches.applyPatchOptions(mapOf("Upload" to mapOf("maxDuration" to "")), logger)

        assertEquals(60L, patches.getValue("Upload").options["maxDuration"].value)
        assertTrue(logger.warnings.single().contains("maxDuration"))
    }

    private fun patchesByName(vararg patches: Patch) = patches.associateBy { it.name!! }

    private class TestLogger : Logger() {
        val warnings = mutableListOf<String>()

        override fun log(level: LogLevel, message: String) {
            if (level == LogLevel.WARN) warnings += message
        }
    }
}
