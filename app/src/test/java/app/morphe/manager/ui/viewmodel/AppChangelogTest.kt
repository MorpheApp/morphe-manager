/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import app.morphe.manager.data.room.apps.installed.InstallType
import app.morphe.manager.data.room.apps.installed.InstalledApp
import app.morphe.manager.domain.bundles.AppPatchUpdate
import app.morphe.manager.ui.model.ChangelogRequest
import app.morphe.manager.ui.model.SourceNotes
import kotlin.test.Test
import kotlin.test.assertEquals

class AppChangelogTest {
    @Test
    fun `only a source with an update is read from the version the app was patched with`() {
        val changelog = AppChangelog(
            app = InstalledApp(
                currentPackageName = "app.example.renamed",
                originalPackageName = "app.example",
                version = "1.0",
                installType = InstallType.DEFAULT
            ),
            bundleUids = listOf(2, 1),
            updates = listOf(AppPatchUpdate(bundleUid = 1, patchedWithVersion = "1.2.0", availableVersion = "1.3.0"))
        )

        assertEquals(
            ChangelogRequest(
                sources = listOf(SourceNotes(2), SourceNotes(1, sinceVersion = "1.2.0")),
                packageName = "app.example.renamed"
            ),
            changelog.request
        )
    }
}
