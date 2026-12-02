/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.patcher.patch

import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.FormFactor
import app.morphe.patcher.patch.Patch
import app.morphe.patcher.patch.patch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/**
 * The keys selections and options name patches by. The patcher resolves a selection with them,
 * so they have to come out the same every time for the same bundle.
 */
class PatchKeysTest {
    private val app = "com.example.app"

    private fun patchOf(name: String, vararg packages: String) = patch(name = name) {
        packages.forEach { compatibleWith(Compatibility(packageName = it, name = it)) }
    }

    private fun universal(name: String) = patch(name = name) {
        compatibleWith(Compatibility(description = "Any app"))
    }

    @Test
    fun `patches are keyed by name, leaving out those for other packages`() {
        val ads = patchOf("Ads", app)
        val keyed = listOf(ads, patchOf("Other", "com.other"), universal("Theme")).keyedFor(app)

        assertEquals(setOf("Ads", "Theme"), keyed.keys)
        assertSame(ads, keyed["Ads"])
    }

    @Test
    fun `the most specific of same-named patches keeps the plain name`() {
        val generic = universal("Ads")
        val specific = patchOf("Ads", app)

        val keyed = listOf(generic, specific).keyedFor(app)

        assertSame(specific, keyed["Ads"])
        assertSame(generic, keyed["Ads (2)"])
    }

    @Test
    fun `same-named patches of other builds are left out rather than told apart`() {
        fun build(formFactor: FormFactor) = patch(name = "Ads") {
            compatibleWith(Compatibility(packageName = app, name = app, formFactor = formFactor))
        }
        val phone = build(FormFactor.MOBILE)
        val tv = build(FormFactor.TV)

        val keyed = listOf(phone, tv).keyedFor(app, FormFactor.TV)

        assertEquals(setOf("Ads"), keyed.keys)
        assertSame(tv, keyed["Ads"])
    }

    @Test
    fun `a suffix already taken by a patch of that name is skipped`() {
        val keys = uniqueKeys(
            listOf("Ads", "Ads", "Ads (2)"),
            name = { it },
            packageNames = { null }
        )

        assertEquals(listOf("Ads", "Ads (3)", "Ads (2)"), keys)
    }

    @Test
    fun `keys do not depend on the order the bundle lists the patches in`() {
        val patches: List<Patch> = listOf(universal("Ads"), patchOf("Ads", app), patchOf("Ads", app, "com.other"))

        val forward = patches.keyedFor(app)
        val backward = patches.reversed().keyedFor(app)

        assertEquals(forward, backward)
    }
}
