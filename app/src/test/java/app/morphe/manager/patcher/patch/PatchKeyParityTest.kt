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

/**
 * A selection is made against the patches the app lists and resolved by the patcher, so the key
 * the list gives a patch has to be the key the patcher finds it under.
 */
class PatchKeyParityTest {
    private val app = "com.example.app"

    // A compatibility list left empty names no app, which the patcher applies to none
    private val namingNone = patch(name = "Empty", description = "naming none") { compatibleWith() }

    // The description tells the patches apart, as several share a name
    private fun patchOf(name: String, description: String, vararg packages: String?) = patch(
        name = name,
        description = description
    ) {
        packages.forEach { packageName ->
            compatibleWith(
                if (packageName == null) Compatibility(description = "Any app")
                else Compatibility(packageName = packageName, name = packageName)
            )
        }
    }

    // One patch name across the builds, as a source gives each build its own copy of a patch
    private fun buildsOf(description: String, vararg formFactors: FormFactor) = patch(
        name = "Ads",
        description = description
    ) {
        formFactors.forEach { compatibleWith(Compatibility(packageName = app, name = app, formFactor = it)) }
    }

    // Keyed the way PatchBundleInfo lists the patches of an app, narrowed to the build being patched
    private fun listedKeys(patches: List<Patch>, formFactor: FormFactor? = null): Map<String, String?> {
        val listed = patches.map(::PatchInfo)
            .map { if (formFactor == null) it else it.narrowedTo(app, formFactor) }
            .filter { it.compatibleWith(app) }
        return uniqueNames(listed).zip(listed.map { it.description }).toMap()
    }

    private fun patcherKeys(patches: List<Patch>, formFactor: FormFactor? = null): Map<String, String?> =
        patches.keyedFor(app, formFactor).mapValues { (_, patch) -> patch.description }

    @Test
    fun `the app and the patcher key the same patches alike`() {
        val patches = listOf(
            patchOf("Ads", "universal", null),
            patchOf("Ads", "app", app),
            patchOf("Ads", "app and other", app, "com.other"),
            patchOf("Theme", "unrestricted"),
            patchOf("Other", "elsewhere", "com.other"),
            namingNone
        )

        assertEquals(listedKeys(patches), patcherKeys(patches))
        assertEquals(listedKeys(patches.reversed()), patcherKeys(patches.reversed()))
    }

    @Test
    fun `each build keys its own patches alike, whichever the bundle lists first`() {
        val patches = listOf(
            buildsOf("phone", FormFactor.MOBILE),
            buildsOf("tv", FormFactor.TV),
            buildsOf("both", FormFactor.MOBILE, FormFactor.TV),
            patchOf("Ads", "universal", null)
        )

        listOf(FormFactor.MOBILE, FormFactor.TV).forEach { build ->
            assertEquals(listedKeys(patches, build), patcherKeys(patches, build), build.name)
            assertEquals(listedKeys(patches.reversed(), build), patcherKeys(patches.reversed(), build), build.name)
        }
    }

    @Test
    fun `a patch is universal where the patcher takes it for any app`() {
        val cases = mapOf(
            patchOf("Theme", "unrestricted") to true,
            patchOf("Ads", "universal", null) to true,
            patchOf("Ads", "app", app) to false,
            namingNone to false
        )

        cases.forEach { (patch, universal) ->
            assertEquals(universal, PatchInfo(patch).isUniversal, patch.description)
        }
    }
}
