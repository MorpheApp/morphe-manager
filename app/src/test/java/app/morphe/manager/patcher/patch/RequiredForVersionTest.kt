/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.patcher.patch

import app.morphe.manager.domain.selection.PatchSelectionUtils.applyAvailability
import app.morphe.manager.patcher.patch.PatchBundleInfo.Extensions.patchesByName
import app.morphe.patcher.patch.ApkArchitecture
import app.morphe.patcher.patch.InstallerType
import app.morphe.patcher.patch.PatchAvailability
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.collections.immutable.toImmutableSet
import kotlin.test.Test
import kotlin.test.assertEquals

private const val APP = "com.example.app"
private const val SOURCE = 1

/** A patch a source requires is forced into a run, so it must not reach a version it is not made for. */
class RequiredForVersionTest {
    private val architecture = ApkArchitecture.ARM64_V8A

    private fun patch(
        name: String,
        version: String?,
        availability: PatchAvailability? = null,
        codes: Set<Int>? = null
    ) = PatchInfo(
        name = name,
        description = null,
        include = true,
        compatiblePackages = persistentListOf(
            CompatiblePackage(
                packageName = APP,
                versions = version?.let { setOf(it).toImmutableSet() },
                versionCodes = codes?.let { mapOf(version!! to it.toImmutableSet()).toImmutableMap() }
            )
        ),
        options = null,
        availabilityResolver = availability?.let { state -> { installer, _ ->
            if (installer == InstallerType.MOUNT) PatchAvailability.UNAVAILABLE else state
        } }
    )

    private val oldRequired = patch("Old required", "1.0", PatchAvailability.REQUIRED)
    private val newRequired = patch("New required", "2.0", PatchAvailability.REQUIRED)

    private fun scoped(vararg patches: PatchInfo, versionCode: Long? = null) =
        PatchBundleInfo.Global("Source", null, SOURCE, true, patches.toList()).forPackage(APP, "2.0", versionCode)

    private fun PatchBundleInfo.Scoped.settled(vararg selected: String, installer: InstallerType = InstallerType.STANDARD) =
        mapOf(SOURCE to selected.toSet())
            .applyAvailability(installer, architecture, listOf(this).patchesByName())[SOURCE].orEmpty()

    private fun PatchBundleInfo.Scoped.lockOf(name: String) =
        patches.first { it.name == name }.lockState(InstallerType.STANDARD, architecture)

    @Test
    fun `only what is made for the version is forced in and locked`() {
        val bundle = scoped(patch("New", "2.0"), oldRequired, newRequired)

        assertEquals(setOf("New", "New required"), bundle.settled("New"))
        assertEquals(PatchLockState.None, bundle.lockOf("Old required"))
        assertEquals(PatchLockState.LockedOn, bundle.lockOf("New required"))
    }

    @Test
    fun `a patch for another version is kept where picked and removed where unavailable`() {
        val bundle = scoped(patch("New", "2.0"), oldRequired)

        assertEquals(setOf("New", "Old required"), bundle.settled("New", "Old required"))
        assertEquals(setOf("New"), bundle.settled("New", "Old required", installer = InstallerType.MOUNT))
    }

    @Test
    fun `a source not made for the version keeps requiring its patches`() {
        val anyVersion = patch("Any", null)
        val otherBuild = patch("New", "2.0", codes = setOf(1))

        assertEquals(setOf("Any", "Old required"), scoped(anyVersion, oldRequired).settled("Any"))
        assertEquals(
            setOf("New", "Old required"),
            scoped(otherBuild, oldRequired, versionCode = 2).settled("New")
        )
    }

    @Test
    fun `scoping the same patches again gives equal ones`() =
        assertEquals(scoped(newRequired, oldRequired), scoped(newRequired, oldRequired))
}
