/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.selection

import app.morphe.manager.patcher.patch.PatchBundleInfo
import app.morphe.manager.patcher.patch.PatchInfo
import app.morphe.manager.util.PatchSelection
import app.morphe.patcher.patch.ApkArchitecture
import app.morphe.patcher.patch.InstallerType
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The rule the queue merges a saved selection with by, which decides what a plan patches with
 * without ever asking. It has to answer exactly as the expert dialog does, or the same app comes
 * out of the queue patched differently than it would have been from the home screen.
 */
class SelectionMergeTest {
    private val installer = InstallerType.STANDARD
    private val architecture = ApkArchitecture.UNIVERSAL

    private fun patch(name: String, include: Boolean) = PatchInfo(
        name = name,
        description = null,
        include = include,
        compatiblePackages = null,
        options = null
    )

    private val patches = listOf(
        patch("Old default", include = true),
        patch("Old opt-in", include = false),
        patch("New default", include = true),
        patch("New opt-in", include = false)
    )

    private val known = setOf("Old default", "Old opt-in")

    @Test
    fun `a patch added since the configuration was saved follows its own default`() {
        assertEquals(
            setOf("New default"),
            newlyAddedDefaults(patches, known, installer, architecture)
        )
    }

    @Test
    fun `a patch the user deselected is not enabled again`() {
        val seen = patches.mapTo(mutableSetOf()) { it.name }

        assertEquals(
            emptySet(),
            newlyAddedDefaults(patches, seen, installer, architecture)
        )
    }

    @Test
    fun `a source added after the app was configured contributes nothing`() {
        assertEquals(
            emptySet(),
            newlyAddedDefaults(patches, null, installer, architecture)
        )
    }
}

/**
 * Bringing a saved selection up to date with the patches added since. The expert dialog and the
 * queue both resolve a selection through this, so a source that contributes nothing to a run has
 * to come out of it the same way in either.
 */
class MergeNewlyAddedTest {
    private val installer = InstallerType.STANDARD
    private val architecture = ApkArchitecture.UNIVERSAL

    private fun patch(name: String, include: Boolean) = PatchInfo(
        name = name,
        description = null,
        include = include,
        compatiblePackages = null,
        options = null
    )

    private fun bundle(
        uid: Int,
        vararg patches: PatchInfo,
        incompatible: List<PatchInfo> = emptyList()
    ) = PatchBundleInfo.Scoped(
        name = "Source $uid",
        version = null,
        uid = uid,
        enabled = true,
        patches = patches.toList() + incompatible,
        compatible = patches.toList(),
        incompatible = incompatible,
        universal = emptyList()
    )

    private val source = bundle(1, patch("Old", include = true), patch("New", include = true))

    private fun merge(
        bundles: List<PatchBundleInfo.Scoped>,
        validated: PatchSelection,
        known: Map<Int, Set<String>?> = mapOf(1 to setOf("Old")),
        allowIncompatible: Boolean = false
    ) = mergeNewlyAdded(bundles, validated, { known[it] }, installer, architecture, allowIncompatible)

    @Test
    fun `a patch added since the selection was saved joins it`() {
        assertEquals(
            mapOf(1 to setOf("Old", "New")),
            merge(listOf(source), mapOf(1 to setOf("Old")))
        )
    }

    @Test
    fun `an added patch for another app version joins only a run that reaches it`() {
        val split = bundle(
            1,
            patch("Old", include = true),
            incompatible = listOf(patch("Other version", include = true))
        )
        val saved = mapOf(1 to setOf("Old"))

        assertEquals(saved, merge(listOf(split), saved))
        assertEquals(
            mapOf(1 to setOf("Old", "Other version")),
            merge(listOf(split), saved, allowIncompatible = true)
        )
    }

    @Test
    fun `a saved patch for another app version stays selected`() {
        val split = bundle(1, patch("Old", include = true), incompatible = listOf(patch("Picked", include = true)))
        val saved = mapOf(1 to setOf("Old", "Picked"))

        assertEquals(saved, merge(listOf(split), saved, known = saved))
    }

    @Test
    fun `every source in the run contributes what was added to it`() {
        val other = bundle(2, patch("Other old", include = true), patch("Other new", include = true))

        assertEquals(
            mapOf(1 to setOf("Old", "New"), 2 to setOf("Other old", "Other new")),
            merge(
                bundles = listOf(source, other),
                validated = mapOf(1 to setOf("Old"), 2 to setOf("Other old")),
                known = mapOf(1 to setOf("Old"), 2 to setOf("Other old"))
            )
        )
    }

    @Test
    fun `a source with nothing new leaves the selection as it was`() {
        assertEquals(
            mapOf(1 to setOf("Old")),
            merge(listOf(source), mapOf(1 to setOf("Old")), known = mapOf(1 to setOf("Old", "New")))
        )
    }

    @Test
    fun `a selection without a snapshot stands as it was saved`() {
        // A restored backup carries no snapshot, so a default the user turned off cannot read as new
        assertEquals(
            mapOf(1 to setOf("Old")),
            merge(listOf(source), mapOf(1 to setOf("Old")), known = emptyMap())
        )
    }

    @Test
    fun `a source the run leaves out keeps the selection made from it`() {
        // What the expert dialog relies on to offer a hidden source back with its patches intact
        assertEquals(
            mapOf(2 to setOf("Kept")),
            merge(bundles = emptyList(), validated = mapOf(2 to setOf("Kept")))
        )
    }

    @Test
    fun `a source the run leaves out contributes no new patches of its own`() {
        assertEquals(
            mapOf(1 to setOf("Old", "New")),
            merge(listOf(source), mapOf(1 to setOf("Old"), 2 to emptySet()))
        )
    }

    @Test
    fun `a source nothing is selected from is left out entirely`() {
        assertEquals(
            emptyMap(),
            merge(
                bundles = listOf(bundle(1, patch("Opt-in", include = false))),
                validated = emptyMap(),
                known = mapOf(1 to setOf("Opt-in"))
            )
        )
    }
}

/**
 * Builds of one app for different devices share a saved configuration, and a run for one build
 * offers only its own patches. What the user chose for the other build has to survive that run.
 */
class KeepingOtherBuildsTest {
    private val stored = mapOf(1 to setOf("Shared", "TV only"))
    private val otherBuild = mapOf(1 to setOf("TV only"))

    @Test
    fun `a run for one build keeps what was chosen for the other`() {
        assertEquals(
            mapOf(1 to setOf("Phone only", "TV only")),
            keepingStored(mapOf(1 to setOf("Phone only")), stored, otherBuild)
        )
    }

    @Test
    fun `a patch of the other build left unchosen stays unchosen`() {
        assertEquals(
            mapOf(1 to setOf("Shared")),
            keepingStored(mapOf(1 to setOf("Shared")), mapOf(1 to setOf("Shared")), otherBuild)
        )
    }

    @Test
    fun `a source the run takes nothing from still keeps the other build's choice`() {
        assertEquals(mapOf(1 to setOf("TV only")), keepingStored(emptyMap(), stored, otherBuild))
    }

    @Test
    fun `without another build the selection is saved as it is`() {
        assertEquals(mapOf(1 to setOf("Shared")), keepingStored(mapOf(1 to setOf("Shared")), stored, emptyMap()))
    }
}

/**
 * A source can go without a patch for a while, such as a stable release lacking one a prerelease
 * added. What the user chose for it has to outlive the runs made in between.
 */
class PatchesToKeepTest {
    private val carried = mapOf(1 to setOf("Kept", "Shared"))

    @Test
    fun `a saved patch the source lacks now is kept`() {
        assertEquals(
            mapOf(1 to setOf("Prerelease only")),
            patchesToKeep(carried, emptyMap(), mapOf(1 to setOf("Kept", "Prerelease only")))
        )
    }

    @Test
    fun `patches of another build are kept along with the missing ones`() {
        assertEquals(
            mapOf(1 to setOf("TV only", "Gone")),
            patchesToKeep(carried, mapOf(1 to setOf("TV only")), mapOf(1 to setOf("Gone")))
        )
    }

    @Test
    fun `a source outside the run keeps nothing apart`() {
        assertEquals(emptyMap(), patchesToKeep(carried, emptyMap(), mapOf(2 to setOf("Elsewhere"))))
    }

    @Test
    fun `a selection the source fully carries keeps nothing apart`() {
        assertEquals(emptyMap(), patchesToKeep(carried, emptyMap(), mapOf(1 to setOf("Kept"))))
    }

    @Test
    fun `a missing patch the user had selected goes back into the selection`() {
        val kept = patchesToKeep(carried, emptyMap(), mapOf(1 to setOf("Kept", "Prerelease only")))

        assertEquals(
            mapOf(1 to setOf("Shared", "Prerelease only")),
            keepingStored(mapOf(1 to setOf("Shared")), mapOf(1 to setOf("Kept", "Prerelease only")), kept)
        )
    }
}

/** What a run records as seen, which decides whether a patch reads as new to the next one. */
class PatchesSeenTest {
    private val carried = setOf("Any version", "Other version")

    private fun seen(
        selected: Set<String> = setOf("Any version"),
        known: Set<String>? = null,
        savedUnseen: Boolean = false
    ) = patchesSeen(carried, leftOut = setOf("Other version"), selected, known, savedUnseen)

    @Test
    fun `a patch the run left out waits for its version`() = assertEquals(setOf("Any version"), seen())

    @Test
    fun `a patch left out stays seen once it was, or was picked by hand`() {
        assertEquals(carried, seen(known = carried))
        assertEquals(carried, seen(selected = carried))
    }

    @Test
    fun `everything counts as seen where nothing was taken or no snapshot was kept`() {
        assertEquals(carried, seen(selected = emptySet()))
        assertEquals(carried, seen(savedUnseen = true))
    }
}

/**
 * What the expert dialog marks as new and lists as no longer offered. Both lean on the seen-patch
 * snapshot, so a patch the user turned off is not new and one long gone is not dropped twice.
 */
class PatchChangesTest {
    private fun patch(name: String) = PatchInfo(
        name = name,
        description = null,
        include = true,
        compatiblePackages = null,
        options = null
    )

    private fun bundle(uid: Int, vararg names: String) = PatchBundleInfo.Scoped(
        name = "Source $uid",
        version = null,
        uid = uid,
        enabled = true,
        patches = names.map(::patch),
        compatible = names.map(::patch),
        incompatible = emptyList(),
        universal = emptyList()
    )

    private fun changes(
        bundles: List<PatchBundleInfo.Scoped>,
        saved: PatchSelection,
        known: Map<Int, Set<String>?>
    ): PatchChanges {
        val validated = saved.mapValues { [uid, names] ->
            names intersect bundles.first { it.uid == uid }.patches.mapTo(mutableSetOf()) { it.name }
        }
        return patchChangesSince(bundles, saved, validated, { known[it] }, allowIncompatible = false)
    }

    @Test
    fun `a saved patch the source dropped is named under its source`() {
        assertEquals(
            PatchChanges(removed = mapOf(1 to setOf("Dropped"))),
            changes(
                bundles = listOf(bundle(1, "Kept"), bundle(2, "Other")),
                saved = mapOf(1 to setOf("Kept", "Dropped"), 2 to setOf("Other")),
                known = mapOf(1 to setOf("Kept", "Dropped"), 2 to setOf("Other"))
            )
        )
    }

    @Test
    fun `a patch already gone when the selection was last saved is not dropped again`() {
        assertEquals(
            PatchChanges(),
            changes(
                bundles = listOf(bundle(1, "Kept")),
                saved = mapOf(1 to setOf("Kept", "Long gone")),
                known = mapOf(1 to setOf("Kept"))
            )
        )
    }

    @Test
    fun `a rename reads as one patch dropped and one added`() {
        assertEquals(
            PatchChanges(added = mapOf(1 to setOf("New name")), removed = mapOf(1 to setOf("Old name"))),
            changes(
                bundles = listOf(bundle(1, "New name")),
                saved = mapOf(1 to setOf("Old name")),
                known = mapOf(1 to setOf("Old name"))
            )
        )
    }

    @Test
    fun `an added patch for another app version is not marked as new`() {
        val other = patch("Other version")
        val source = bundle(1, "Kept").let { it.copy(patches = it.patches + other, incompatible = listOf(other)) }

        assertEquals(
            PatchChanges(),
            changes(
                bundles = listOf(source),
                saved = mapOf(1 to setOf("Kept")),
                known = mapOf(1 to setOf("Kept"))
            )
        )
    }

    @Test
    fun `without a snapshot nothing is new and every missing patch is dropped`() {
        assertEquals(
            PatchChanges(removed = mapOf(1 to setOf("Dropped"))),
            changes(
                bundles = listOf(bundle(1, "Kept", "Unseen")),
                saved = mapOf(1 to setOf("Kept", "Dropped")),
                known = emptyMap()
            )
        )
    }
}
