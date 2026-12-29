/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.selection

import app.morphe.manager.data.room.apps.installed.SelectionPayload
import app.morphe.manager.domain.selection.PatchSelectionUtils.applyAvailability
import app.morphe.manager.domain.selection.PatchSelectionUtils.hasCustomizedOptions
import app.morphe.manager.domain.selection.PatchSelectionUtils.hasMissingRequiredOptions
import app.morphe.manager.domain.selection.PatchSelectionUtils.inSourceOrder
import app.morphe.manager.domain.selection.PatchSelectionUtils.listedWith
import app.morphe.manager.domain.selection.PatchSelectionUtils.requiredUnselected
import app.morphe.manager.domain.selection.PatchSelectionUtils.resetOptionsForPatch
import app.morphe.manager.domain.selection.PatchSelectionUtils.sanitizeForPatcher
import app.morphe.manager.domain.selection.PatchSelectionUtils.selectedForOtherVersions
import app.morphe.manager.domain.selection.PatchSelectionUtils.togglePatch
import app.morphe.manager.domain.selection.PatchSelectionUtils.updateOption
import app.morphe.manager.domain.selection.PatchSelectionUtils.validatePatchOptions
import app.morphe.manager.domain.selection.PatchSelectionUtils.validatePatchSelection
import app.morphe.manager.domain.selection.PatchSelectionUtils.withBundle
import app.morphe.manager.patcher.patch.CompatiblePackage
import app.morphe.manager.patcher.patch.Option
import app.morphe.manager.patcher.patch.PatchBundleInfo
import app.morphe.manager.patcher.patch.PatchInfo
import app.morphe.manager.patcher.patch.PatchLockState
import app.morphe.manager.util.Options
import app.morphe.patcher.patch.ApkArchitecture
import app.morphe.patcher.patch.AvailabilityResolver
import app.morphe.patcher.patch.InstallerType
import app.morphe.patcher.patch.PatchAvailability
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import kotlin.reflect.typeOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * These functions decide what actually ends up in a patched APK, so a regression here produces a
 * wrong build rather than a visible failure.
 */
class PatchSelectionExtensionsTest {
    private val installer = InstallerType.STANDARD
    private val architecture = ApkArchitecture.ARM64_V8A

    private fun option(
        key: String,
        default: String? = null,
        required: Boolean = false
    ) = Option(
        title = key,
        key = key,
        description = "",
        required = required,
        type = typeOf<String>(),
        default = default,
        presets = null,
        validator = { true }
    )

    private fun patch(
        name: String,
        options: List<Option<*>>? = null,
        availability: AvailabilityResolver? = null
    ) = PatchInfo(
        name = name,
        description = null,
        include = true,
        compatiblePackages = null,
        options = options?.toImmutableList(),
        availabilityResolver = availability
    )

    private fun payload(vararg bundles: Pair<Int, List<String>>) = SelectionPayload(
        bundles = bundles.map { [uid, patches] ->
            SelectionPayload.BundleSelection(bundleUid = uid, patches = patches)
        }
    )

    @Test
    fun `payload conversion drops blank names and empty bundles`() {
        val selection = payload(
            0 to listOf("Patch A", "", "Patch B"),
            1 to emptyList()
        ).toPatchSelection()

        assertEquals(mapOf(0 to setOf("Patch A", "Patch B")), selection)
    }

    @Test
    fun `an unselected patch is listed with the selected patches that depend on it`() {
        val menu = patch("Menu").copy(dependencies = persistentSetOf("Bar", "Buttons"))
        val glass = patch("Glass (2)").copy(displayName = "Glass", dependencies = persistentSetOf("Bar"))
        val unselected = patch("Unselected").copy(dependencies = persistentSetOf("Other"))

        assertEquals(
            mapOf("Bar" to listOf("Menu", "Glass")),
            listOf(
                menu to true,
                glass to true,
                unselected to false,
                patch("Bar") to false,
                patch("Buttons") to true,
                patch("Other") to false
            ).requiredUnselected()
        )
    }

    @Test
    fun `replacing a bundle with an empty set drops the entry`() {
        assertEquals(
            mapOf(1 to setOf("Patch B")),
            mapOf(0 to setOf("Patch A"), 1 to setOf("Patch B")).withBundle(0, emptySet())
        )
        assertEquals(
            mapOf(0 to setOf("Patch C")),
            mapOf(0 to setOf("Patch A")).withBundle(0, setOf("Patch C"))
        )
    }

    @Test
    fun `toggling adds to a bundle that is not in the selection yet`() {
        assertEquals(
            mapOf(0 to setOf("Patch A")),
            emptyMap<Int, Set<String>>().togglePatch(0, "Patch A")
        )
    }

    @Test
    fun `toggling the last patch off removes the bundle entry`() {
        assertEquals(
            emptyMap(),
            mapOf(0 to setOf("Patch A")).togglePatch(0, "Patch A")
        )
        assertEquals(
            mapOf(0 to setOf("Patch B")),
            mapOf(0 to setOf("Patch A", "Patch B")).togglePatch(0, "Patch A")
        )
    }

    @Test
    fun `an option value is stored under its bundle and patch`() {
        assertEquals(
            mapOf(0 to mapOf("Patch A" to mapOf("key" to "value"))),
            emptyMap<Int, Map<String, Map<String, Any?>>>().updateOption(0, "Patch A", "key", "value")
        )
    }

    @Test
    fun `clearing a field keeps the key so the default is not re-injected`() {
        assertEquals(
            mapOf(0 to mapOf("Patch A" to mapOf("key" to ""))),
            emptyMap<Int, Map<String, Map<String, Any?>>>().updateOption(0, "Patch A", "key", "")
        )
    }

    @Test
    fun `resetting a single option prunes the maps it leaves empty`() {
        val options = mapOf(0 to mapOf("Patch A" to mapOf("key" to "value")))

        assertEquals(emptyMap(), options.updateOption(0, "Patch A", "key", null))
    }

    @Test
    fun `resetting one option keeps the others`() {
        val options = mapOf(0 to mapOf("Patch A" to mapOf("kept" to "value", "gone" to "value")))

        assertEquals(
            mapOf(0 to mapOf("Patch A" to mapOf("kept" to "value"))),
            options.updateOption(0, "Patch A", "gone", null)
        )
    }

    @Test
    fun `blank strings are stripped before the options reach the patcher`() {
        val options = mapOf(
            0 to mapOf(
                "Patch A" to mapOf("cleared" to "", "blank" to "   ", "kept" to "value"),
                "Patch B" to mapOf("cleared" to "")
            )
        )

        assertEquals(
            mapOf(0 to mapOf("Patch A" to mapOf("kept" to "value"))),
            options.sanitizeForPatcher()
        )
    }

    @Test
    fun `sanitizing keeps values that are not strings`() {
        val options = mapOf(0 to mapOf("Patch A" to mapOf("flag" to true, "count" to 0)))

        assertEquals(options, options.sanitizeForPatcher())
    }

    @Test
    fun `resetting a patch removes its options and prunes the bundle`() {
        val options = mapOf(0 to mapOf("Patch A" to mapOf("key" to "value")))

        assertEquals(emptyMap(), options.resetOptionsForPatch(0, "Patch A"))
    }

    @Test
    fun `resetting a patch of an unknown bundle changes nothing`() {
        val options: Options = mapOf(0 to mapOf("Patch A" to mapOf("key" to "value")))

        assertSame(options, options.resetOptionsForPatch(5, "Patch A"))
    }

    @Test
    fun `validation drops bundles and patches that no longer exist`() {
        val selection = mapOf(
            0 to setOf("Patch A", "Removed patch"),
            1 to setOf("Patch B"),
            5 to setOf("Patch C")
        )
        val bundles = mapOf(
            0 to mapOf("Patch A" to patch("Patch A")),
            1 to mapOf("Other patch" to patch("Other patch"))
        )

        assertEquals(mapOf(0 to setOf("Patch A")), validatePatchSelection(selection, bundles))
    }

    @Test
    fun `option validation drops unknown bundles patches and keys`() {
        val options = mapOf(
            0 to mapOf(
                "Patch A" to mapOf("known" to "value", "unknown" to "value"),
                "Removed patch" to mapOf("known" to "value")
            ),
            5 to mapOf("Patch A" to mapOf("known" to "value"))
        )
        // The patch also declares an option the user never set, which must not be invented here
        val bundles = mapOf(
            0 to mapOf(
                "Patch A" to patch(
                    name = "Patch A",
                    options = listOf(option("known"), option("untouched"))
                )
            )
        )

        assertEquals(
            mapOf(0 to mapOf("Patch A" to mapOf("known" to "value"))),
            validatePatchOptions(options, bundles)
        )
    }

    @Test
    fun `a required patch is added even when the user did not pick it`() {
        val bundles = mapOf(
            0 to mapOf(
                "Plain patch" to patch("Plain patch"),
                "Required patch" to patch("Required patch") { _, _ -> PatchAvailability.REQUIRED }
            )
        )

        assertEquals(
            mapOf(0 to setOf("Plain patch", "Required patch")),
            mapOf(0 to setOf("Plain patch")).applyAvailability(installer, architecture, bundles)
        )
    }

    @Test
    fun `a required patch stays out of a bundle the run draws nothing from`() {
        val bundles = mapOf(
            0 to mapOf("Plain patch" to patch("Plain patch")),
            1 to mapOf("Required patch" to patch("Required patch") { _, _ -> PatchAvailability.REQUIRED })
        )
        val selection = mapOf(0 to setOf("Plain patch"))

        assertEquals(selection, selection.applyAvailability(installer, architecture, bundles))
    }

    @Test
    fun `a required patch is not forced back in while the run spans several bundles`() {
        val bundles = mapOf(
            0 to mapOf(
                "Plain patch" to patch("Plain patch"),
                "Required patch" to patch("Required patch") { _, _ -> PatchAvailability.REQUIRED }
            ),
            1 to mapOf("Other patch" to patch("Other patch"))
        )
        // The user unselected the required patch to move this run over to the other bundle
        val selection = mapOf(0 to setOf("Plain patch"), 1 to setOf("Other patch"))

        assertEquals(selection, selection.applyAvailability(installer, architecture, bundles))
    }

    @Test
    fun `an unavailable patch is removed no matter how many bundles the run spans`() {
        val bundles = mapOf(
            0 to mapOf(
                "Plain patch" to patch("Plain patch"),
                "Blocked patch" to patch("Blocked patch") { _, _ -> PatchAvailability.UNAVAILABLE }
            ),
            1 to mapOf("Other patch" to patch("Other patch"))
        )
        val selection = mapOf(0 to setOf("Plain patch", "Blocked patch"), 1 to setOf("Other patch"))

        assertEquals(
            mapOf(0 to setOf("Plain patch"), 1 to setOf("Other patch")),
            selection.applyAvailability(installer, architecture, bundles)
        )
    }

    @Test
    fun `an unavailable patch is removed even when the user did pick it`() {
        val bundles = mapOf(
            0 to mapOf(
                "Blocked patch" to patch("Blocked patch") { _, _ -> PatchAvailability.UNAVAILABLE }
            )
        )

        assertEquals(
            emptyMap(),
            mapOf(0 to setOf("Blocked patch")).applyAvailability(installer, architecture, bundles)
        )
    }

    @Test
    fun `availability leaves the user's choice alone when it is not forced`() {
        val bundles = mapOf(
            0 to mapOf(
                "Enabled patch" to patch("Enabled patch") { _, _ -> PatchAvailability.ENABLED },
                "Disabled patch" to patch("Disabled patch") { _, _ -> PatchAvailability.DISABLED },
                "Plain patch" to patch("Plain patch")
            )
        )
        val selection = mapOf(0 to setOf("Disabled patch", "Plain patch"))

        assertEquals(selection, selection.applyAvailability(installer, architecture, bundles))
    }

    @Test
    fun `availability resolves against the current installer`() {
        val bundles = mapOf(
            0 to mapOf(
                "GmsCore support" to patch("GmsCore support") { installerType, _ ->
                    if (installerType == InstallerType.MOUNT) {
                        PatchAvailability.UNAVAILABLE
                    } else {
                        PatchAvailability.REQUIRED
                    }
                }
            )
        )
        val selection = mapOf(0 to setOf("GmsCore support"))

        assertEquals(
            selection,
            selection.applyAvailability(InstallerType.STANDARD, architecture, bundles)
        )
        assertEquals(
            emptyMap(),
            selection.applyAvailability(InstallerType.MOUNT, architecture, bundles)
        )
    }

    @Test
    fun `a patch is not customized until a value is stored for it`() {
        val patch = patch("Patch A", listOf(option("key", default = "default")))

        assertFalse(patch.hasCustomizedOptions(null))
        assertFalse(patch.hasCustomizedOptions(emptyMap()))
        assertFalse(patch("Patch B").hasCustomizedOptions(mapOf("key" to "value")))
    }

    @Test
    fun `only a value moved off the default counts as a customization`() {
        val patch = patch("Patch A", listOf(option("key", default = "default")))

        assertFalse(patch.hasCustomizedOptions(mapOf("key" to "default")))
        assertTrue(patch.hasCustomizedOptions(mapOf("key" to "mine")))
    }

    @Test
    fun `a cleared field is not a customization`() {
        // Same rule as sanitizeForPatcher: a blank never reaches the run, so nothing changed
        val patch = patch("Patch A", listOf(option("key", default = "default")))

        assertFalse(patch.hasCustomizedOptions(mapOf("key" to "")))
    }

    @Test
    fun `values left over from options the patch no longer declares are ignored`() {
        val patch = patch("Patch A", listOf(option("key")))

        assertFalse(patch.hasCustomizedOptions(mapOf("removed" to "value")))
    }

    @Test
    fun `a required option with neither a value nor a default is missing`() {
        val patch = patch("Patch A", listOf(option("key", required = true)))

        assertTrue(patch.hasMissingRequiredOptions(null))
        assertFalse(patch.hasMissingRequiredOptions(mapOf("key" to "value")))
    }

    @Test
    fun `a required option is satisfied by the patch's own default`() {
        val patch = patch("Patch A", listOf(option("key", default = "default", required = true)))

        assertFalse(patch.hasMissingRequiredOptions(null))
    }

    @Test
    fun `a blank is missing only where the default is not blank itself`() {
        val nonBlank = patch("Patch A", listOf(option("key", default = "default", required = true)))
        val blank = patch("Patch B", listOf(option("key", default = "", required = true)))

        assertTrue(nonBlank.hasMissingRequiredOptions(mapOf("key" to "")))
        assertFalse(blank.hasMissingRequiredOptions(mapOf("key" to "")))
    }

    @Test
    fun `an option the patch does not require is never missing`() {
        val patch = patch("Patch A", listOf(option("key")))

        assertFalse(patch.hasMissingRequiredOptions(null))
    }

    private fun bundleFor(uid: Int, vararg patches: PatchInfo) =
        PatchBundleInfo.Global("bundle-$uid", null, uid, true, patches.toList())
            .forPackage(LISTED_PACKAGE, LISTED_VERSION)

    private fun patchFor(name: String, versions: Set<String>?) = patch(name).copy(
        compatiblePackages = persistentListOf(CompatiblePackage(LISTED_PACKAGE, versions?.toImmutableSet()))
    )

    @Test
    fun `a bundle naming the APK's version is listed ahead of one with more patches that name none`() {
        val anyVersion = bundleFor(1, patchFor("A", null), patchFor("B", null), patchFor("C", null))
        val pinned = bundleFor(2, patchFor("D", setOf(LISTED_VERSION)))
        val otherVersion = bundleFor(3, patchFor("E", setOf("0.9")), patchFor("F", setOf("0.9")))

        val listed = listOf(otherVersion, anyVersion, pinned).listedWith(emptyMap())

        assertEquals(listOf(2, 1, 3), listed.map { [bundle, _] -> bundle.uid })
    }

    @Test
    fun `a bundle the app is patched from is listed after the leading one and ahead of the rest`() {
        val most = bundleFor(1, patchFor("A", setOf(LISTED_VERSION)), patchFor("B", setOf(LISTED_VERSION)))
        val used = bundleFor(2, patchFor("C", null))
        val leading = bundleFor(3, patchFor("D", null))

        val listed = listOf(most, used, leading).listedWith(
            selection = emptyMap(),
            openedWith = mapOf(2 to setOf("C")),
            leadingBundleUid = 3
        )

        assertEquals(listOf(3, 2, 1), listed.map { [bundle, _] -> bundle.uid })
    }

    @Test
    fun `the listing marks what the selection holds and drops bundles with nothing for the app`() {
        val bundle = bundleFor(1, patchFor("B", null), patchFor("A", null))
        val empty = bundleFor(2)

        val listed = listOf(bundle, empty).listedWith(mapOf(1 to setOf("B")))

        assertEquals(
            listOf(1 to listOf("A" to false, "B" to true)),
            listed.map { [bundle, patches] -> bundle.uid to patches.map { [patch, on] -> patch.name to on } }
        )
    }

    @Test
    fun `only selected patches for other versions are told apart`() {
        val picked = patchFor("Other picked", setOf("0.9"))
        val locked = patchFor("Other locked", setOf("0.9"))
        val bundle = bundleFor(
            1, patchFor("Current", setOf(LISTED_VERSION)), patchFor("Any", null),
            picked, locked, patchFor("Other unpicked", setOf("0.9"))
        )
        val patches = bundle.patches.map { it to (it.name != "Other unpicked") }

        assertEquals(
            listOf("Other picked"),
            bundle.selectedForOtherVersions(patches) {
                if (it.name == locked.name) PatchLockState.LockedOn else PatchLockState.None
            }.map { [patch, _] -> patch.name }
        )
    }

    @Test
    fun `a source with nothing for the version tells no patches apart`() {
        val bundle = bundleFor(1, patchFor("Other", setOf("0.9")))

        assertEquals(
            emptyList(),
            bundle.selectedForOtherVersions(bundle.patches.map { it to true }) { PatchLockState.None }
        )
    }

    @Test
    fun `a selection follows the order of the sources whatever was ticked first`() {
        val selection = mapOf(3 to setOf("c"), 9 to setOf("gone"), 1 to setOf("a"), 2 to setOf("b"))

        val ordered = selection.inSourceOrder(listOf(2, 1, 4, 3))

        assertEquals(listOf(2, 1, 3, 9), ordered.keys.toList())
        assertEquals(selection, ordered)
    }

    private companion object {
        const val LISTED_PACKAGE = "com.example.app"
        const val LISTED_VERSION = "1.0"
    }
}
