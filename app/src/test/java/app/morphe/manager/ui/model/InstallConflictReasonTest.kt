/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import kotlin.test.Test
import kotlin.test.assertEquals

class InstallConflictReasonTest {
    private fun reason(keysDiffer: Boolean, older: Boolean = false, patched: Boolean = false) =
        installConflictReason(keysDiffer, olderThanInstalled = older, installedIsPatched = patched)

    @Test
    fun `an original app is only signed differently`() =
        assertEquals(InstallConflictReason.DIFFERENT_KEY, reason(keysDiffer = true))

    @Test
    fun `a patched app of another key can keep its data`() =
        assertEquals(InstallConflictReason.PATCHED_WITH_OTHER_KEY, reason(keysDiffer = true, patched = true))

    @Test
    fun `importing the key is not offered while the installed version is newer too`() =
        assertEquals(InstallConflictReason.DIFFERENT_KEY, reason(keysDiffer = true, older = true, patched = true))

    @Test
    fun `a newer version is only blamed when the keys match`() {
        assertEquals(InstallConflictReason.NEWER_INSTALLED, reason(keysDiffer = false, older = true, patched = true))
        assertEquals(InstallConflictReason.DIFFERENT_KEY, reason(keysDiffer = true, older = true))
    }
}
