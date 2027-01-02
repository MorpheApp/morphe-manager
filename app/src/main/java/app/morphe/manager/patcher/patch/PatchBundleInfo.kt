/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 *
 * Original hard forked code:
 * https://github.com/Jman-Github/Universal-ReVanced-Manager/blob/597b3173a004f5a9aae54326046dd7fd4c5b7777/app/src/main/java/app/revanced/manager/patcher/patch/PatchBundleInfo.kt
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.manager.patcher.patch

import app.morphe.manager.util.PatchSelection
import app.morphe.patcher.patch.FormFactor

/**
 * A base class for storing [PatchBundle] metadata.
 */
sealed class PatchBundleInfo {
    /** The name of the bundle. */
    abstract val name: String

    /** The version of the bundle. */
    abstract val version: String?

    /** The unique ID of the bundle. */
    abstract val uid: Int

    /** The state indicating whether the bundle is enabled or disabled. */
    abstract val enabled: Boolean

    /** The patch list. */
    abstract val patches: List<PatchInfo>

    /**
     * The apps named by this bundle's own patches, which are the ones it puts on the home screen.
     * Universal patches name none and put nothing there. Read off the patches once, as the home
     * screen, the sources page and every search walk it.
     */
    val listedApps: Set<String> by lazy {
        patches.flatMapTo(mutableSetOf()) { patch ->
            patch.compatiblePackages.orEmpty().mapNotNull { it.packageName }
        }
    }

    /** How many of the bundle's own patches each of [listedApps] gets, universal ones aside. */
    fun patchCountsByApp(): Map<String, Int> = buildMap {
        patches.forEach { patch ->
            // Once per app, however many entries of the patch name it
            patch.compatiblePackages.orEmpty()
                .mapNotNullTo(mutableSetOf()) { it.packageName }
                .forEach { merge(it, 1, Int::plus) }
        }
    }

    /** Whether any of the bundle's patches marks an app version as experimental. */
    fun hasExperimentalVersions(): Boolean =
        patches.any { patch ->
            patch.compatiblePackages?.any { !it.experimentalVersions.isNullOrEmpty() } == true
        }

    /**
     * Information about a bundle and all the patches it contains.
     *
     * @see [PatchBundleInfo]
     */
    data class Global(
        override val name: String,
        override val version: String?,
        override val uid: Int,
        override val enabled: Boolean,
        override val patches: List<PatchInfo>,
        // Version of morphe-patcher required by this bundle, from Patcher-Version manifest attribute.
        // Null if the bundle was built before this field was introduced
        val patcherVersion: String? = null,
        /** Whether the bundle was built for a newer patcher than the one in this app. */
        val requiresNewerPatcher: Boolean = false
    ) : PatchBundleInfo() {
        /**
         * Create a [PatchBundleInfo.Scoped] that only contains information about patches that are relevant for a specific [packageName].
         *
         * @param apkFormFactor The build of [packageName] the patches are for, see [PatchInfo.narrowedTo].
         *   Null keeps the patches of every build, and so does a source that does not split the
         *   app into builds, see [splitsBuildsOf].
         */
        fun forPackage(
            packageName: String,
            version: String?,
            versionCode: Long? = null,
            apkFormFactor: FormFactor? = null
        ): Scoped {
            val formFactor = apkFormFactor?.takeIf { patches.splitsBuildsOf(packageName) }
            val narrowed = patches.map { if (formFactor == null) it else it.narrowedTo(packageName, formFactor) }
            val forThisPackage = narrowed.filter { it.compatibleWith(packageName) }
            // Selections are stored per app, so a name only has to be unique within this list
            val keys = uniqueNames(forThisPackage)
            val otherBuildPatches = patches
                .filterIndexed { index, patch ->
                    patch.compatibleWith(packageName) && !narrowed[index].compatibleWith(packageName)
                }
                .mapTo(mutableSetOf()) { it.name } - keys.toSet()
            fun PatchInfo.supportsVersion() = supports(packageName, version, versionCode)

            // A source made for this version requires nothing it made for another one. One that does
            // not name the version may still depend on what it requires, so there it stays required
            val madeForVersion = forThisPackage.any { it.targetsVersion(packageName, version) && it.supportsVersion() }
            val relevantPatches = forThisPackage.mapIndexed { index, patch ->
                val named = if (keys[index] == patch.name) patch else patch.copy(name = keys[index])
                if (madeForVersion && !named.supportsVersion()) named.withoutRequiring() else named
            }
            val compatible = mutableListOf<PatchInfo>()
            val incompatible = mutableListOf<PatchInfo>()
            val universal = mutableListOf<PatchInfo>()

            // Accumulate all per-package metadata in a single pass
            var isVersionExperimental = false
            var targetsVersion = false
            var appIconColor: Int? = null
            var apkFileType: app.morphe.patcher.patch.ApkFileType? = null
            var displayName: String? = null
            val signaturesAcc = mutableSetOf<String>()

            relevantPatches.forEach { patch ->
                // Categorize into compatible / incompatible / universal
                val targetList = when {
                    patch.isUniversal -> universal
                    patch.supportsVersion() -> compatible
                    else -> incompatible
                }
                targetList.add(patch)

                // Collect metadata (first non-null wins for scalar fields)
                if (version != null && !isVersionExperimental) {
                    isVersionExperimental = patch.isExperimental(packageName, version)
                }
                if (!targetsVersion) targetsVersion = patch.targetsVersion(packageName, version)
                if (appIconColor == null) appIconColor = patch.appIconColorFor(packageName)
                if (apkFileType == null) apkFileType = patch.apkFileTypeFor(packageName)
                if (displayName == null) displayName = patch.displayNameFor(packageName)
                patch.signaturesFor(packageName)?.let { signaturesAcc.addAll(it) }
            }

            return Scoped(
                name,
                this.version,
                uid,
                enabled,
                relevantPatches,
                compatible,
                incompatible,
                universal,
                isVersionExperimental = isVersionExperimental,
                targetsVersion = targetsVersion,
                appIconColor = appIconColor,
                apkFileType = apkFileType,
                displayName = displayName,
                signatures = signaturesAcc.takeIf { it.isNotEmpty() },
                formFactor = formFactor,
                otherBuildPatches = otherBuildPatches
            )
        }
    }

    /**
     * Contains information about a bundle that is relevant for a specific package name.
     *
     * @param compatible Patches that are compatible with the specified package name and version.
     * @param incompatible Patches that are compatible with the specified package name but not version.
     * @param universal Patches that are compatible with all packages.
     * @param isVersionExperimental Whether the selected app version is marked as experimental in this bundle.
     * @param targetsVersion Whether the bundle names the selected app version itself, rather than
     *   only taking it through patches that name no version.
     * @param appIconColor The 0xAARRGGBB app icon background color declared in the bundle, or null.
     * @param apkFileType The preferred/required APK file type declared in the bundle, or null.
     * @param displayName The app display name declared in the patch bundle (e.g. "YouTube"), or null.
     * @param signatures Valid SHA-256 signing fingerprints of the original app, or null if not declared.
     * @param formFactor The build of the app the patches were narrowed to, or null when they cover every build.
     * @param otherBuildPatches Patches of the app that narrowing left out as another build's. What
     *   the user saved for them stays saved, see [app.morphe.manager.domain.selection.SavedPatchConfiguration].
     * @see [PatchBundleInfo.Global.forPackage]
     * @see [PatchBundleInfo]
     */
    data class Scoped(
        override val name: String,
        override val version: String?,
        override val uid: Int,
        override val enabled: Boolean,
        override val patches: List<PatchInfo>,
        val compatible: List<PatchInfo>,
        val incompatible: List<PatchInfo>,
        val universal: List<PatchInfo>,
        val isVersionExperimental: Boolean = false,
        val targetsVersion: Boolean = false,
        val appIconColor: Int? = null,
        val apkFileType: app.morphe.patcher.patch.ApkFileType? = null,
        val displayName: String? = null,
        val signatures: Set<String>? = null,
        val formFactor: FormFactor? = null,
        val otherBuildPatches: Set<String> = emptySet()
    ) : PatchBundleInfo() {
        /**
         * Whether the source stands behind the version it was scoped to: one marking it
         * experimental does so only while its experimental versions are switched on.
         */
        fun offersVersion(experimentalEnabledUids: Set<String>) =
            !isVersionExperimental || uid.toString() in experimentalEnabledUids

        fun patchSequence(allowIncompatible: Boolean) = if (allowIncompatible) {
            patches.asSequence()
        } else {
            sequence {
                yieldAll(compatible)
                yieldAll(universal)
            }
        }

        /** The patches [patchSequence] leaves out, by name. */
        fun patchesLeftOut(allowIncompatible: Boolean): Set<String> =
            if (allowIncompatible) emptySet() else incompatible.mapTo(mutableSetOf()) { it.name }

        /**
         * The patches to warn about as made for other app versions, by name. None where the source
         * has nothing for this version, which the user is warned about before picking.
         */
        fun patchesForOtherVersions(): Set<String> =
            if (compatible.isEmpty()) emptySet() else patchesLeftOut(allowIncompatible = false)
    }

    companion object Extensions {
        inline fun Iterable<Scoped>.toPatchSelection(
            allowIncompatible: Boolean,
            condition: (Int, PatchInfo) -> Boolean
        ): PatchSelection = this.associate { bundle ->
            val patches =
                bundle.patchSequence(allowIncompatible)
                    .mapNotNullTo(mutableSetOf()) { patch ->
                        patch.name.takeIf {
                            condition(
                                bundle.uid,
                                patch
                            )
                        }
                    }

            bundle.uid to patches
        }

        /** Per source, every patch it offers, the snapshot a run records as seen. */
        fun Iterable<Scoped>.patchNamesByUid(): Map<Int, Set<String>> =
            associate { bundle -> bundle.uid to bundle.patches.mapTo(mutableSetOf()) { it.name } }

        /** Per source, the [Scoped.patchesLeftOut] of a run. */
        fun Iterable<Scoped>.patchesLeftOutByUid(allowIncompatible: Boolean): Map<Int, Set<String>> =
            associate { it.uid to it.patchesLeftOut(allowIncompatible) }

        /** Per source, every patch it carries now by name. */
        fun Iterable<Scoped>.patchesByName(): Map<Int, Map<String, PatchInfo>> =
            associate { bundle -> bundle.uid to bundle.patches.associateBy { it.name } }

        /** Per source, the [Scoped.otherBuildPatches] a run for this build saves nothing over. */
        fun Iterable<Scoped>.otherBuildPatchesByUid(): Map<Int, Set<String>> =
            associate { it.uid to it.otherBuildPatches }.filterValues { it.isNotEmpty() }

        /**
         * The sources contributing to a run by default: those standing behind the APK's version,
         * see [Scoped.offersVersion], and whatever they say, [chosenUid] and the ones in
         * [pickedUids], which the user picked patches from by hand. When none does, the user
         * went past the warning about the version, so every source contributes.
         */
        fun List<Scoped>.contributingAt(
            experimentalEnabledUids: Set<String>,
            chosenUid: Int? = null,
            pickedUids: Set<Int> = emptySet()
        ) = filter {
            it.uid == chosenUid || it.uid in pickedUids || it.offersVersion(experimentalEnabledUids)
        }.ifEmpty { this }
    }
}

/**
 * Where the sources an APK is resolved against stand on its version, each answering for itself.
 * One source supporting the version outright settles it as stable, so it reads as experimental
 * only when every source that supports it says so.
 */
class VersionSupport(bundles: List<PatchBundleInfo.Scoped>) {
    private val supporting = bundles.filter { it.compatible.isNotEmpty() }

    /** Patches exist for the package, only at versions other than this one. */
    val isMismatch = supporting.isEmpty() && bundles.any { it.incompatible.isNotEmpty() }

    /** Whether any patch could be applied at all, the version aside. */
    val hasPatches = supporting.isNotEmpty() || isMismatch || bundles.any { it.universal.isNotEmpty() }

    /**
     * The build of the APK when the sources have patches only for other builds of the app.
     * Null whenever [hasPatches], or when they have none for any build.
     */
    val missingBuild: FormFactor? =
        if (hasPatches) null else bundles.firstNotNullOfOrNull { bundle ->
            bundle.formFactor?.takeIf { bundle.otherBuildPatches.isNotEmpty() }
        }

    /** Sources marking the version experimental, none once one supports it as stable. */
    val experimentalUids: Set<Int> = when {
        // Nothing supports the version, so whatever names it experimental is all there is to go by
        supporting.isEmpty() -> bundles.filter { it.isVersionExperimental }
        supporting.all { it.isVersionExperimental } -> supporting
        else -> emptyList()
    }.mapTo(mutableSetOf()) { it.uid }

    val isExperimental get() = experimentalUids.isNotEmpty()
}
