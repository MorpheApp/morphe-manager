/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import android.app.Application
import android.net.Uri
import app.morphe.manager.domain.repository.PatchBundleRepository.LocalFileCheck
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

/** What the files picked to add sources from would do together. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PickedBundlesTest {
    private fun picked(name: String, check: LocalFileCheck?, bundleName: String? = null) =
        PickedBundle(Uri.parse("content://files/$name"), name, bundleName, check)

    private fun checks(vararg files: PickedBundle) = files.toList().importedTogether().map { it.check }

    @Test
    fun `of two versions of a new bundle the first is added`() {
        val first = LocalFileCheck.New(1)

        assertEquals(
            listOf(first, LocalFileCheck.Duplicate),
            checks(picked("old.mpp", first, "Patches"), picked("new.mpp", LocalFileCheck.New(2), "patches"))
        )
    }

    @Test
    fun `new bundles without a name are told apart by what they hold`() {
        val one = LocalFileCheck.New(1)
        val other = LocalFileCheck.New(2)

        assertEquals(
            listOf(one, other, LocalFileCheck.Duplicate),
            checks(picked("one.mpp", one), picked("other.mpp", other), picked("copy.mpp", one))
        )
    }

    @Test
    fun `a source is updated from the first of its files`() {
        val update = LocalFileCheck.Update(7, "Patches")

        assertEquals(
            listOf(update, LocalFileCheck.Duplicate),
            checks(picked("v2.mpp", update, "Patches"), picked("v3.mpp", update, "Patches"))
        )
    }

    @Test
    fun `files still being read or of no use are left as they are`() {
        assertEquals(
            listOf(null, null, LocalFileCheck.NotBundle, LocalFileCheck.NotBundle),
            checks(
                picked("a.mpp", null), picked("b.mpp", null),
                picked("c.txt", LocalFileCheck.NotBundle), picked("d.txt", LocalFileCheck.NotBundle)
            )
        )
    }
}
