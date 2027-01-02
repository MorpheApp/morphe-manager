/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 *
 * Original hard forked code:
 * https://github.com/Jman-Github/Universal-ReVanced-Manager/blob/597b3173a004f5a9aae54326046dd7fd4c5b7777/app/src/main/java/app/revanced/manager/patcher/patch/PatchInfo.kt
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.manager.patcher.patch

import androidx.compose.runtime.Immutable
import app.morphe.patcher.apk.Abi
import app.morphe.patcher.patch.*
import kotlinx.collections.immutable.*
import kotlin.reflect.KType
import app.morphe.patcher.patch.ColorOption as PatchColorOption
import app.morphe.patcher.patch.FilePathOption as PatchFilePathOption
import app.morphe.patcher.patch.FilesOption as PatchFilesOption
import app.morphe.patcher.patch.FloatRangeOption as PatchFloatRangeOption
import app.morphe.patcher.patch.FloatSliderOption as PatchFloatSliderOption
import app.morphe.patcher.patch.FolderOption as PatchFolderOption
import app.morphe.patcher.patch.ImageOption as PatchImageOption
import app.morphe.patcher.patch.IntRangeOption as PatchIntRangeOption
import app.morphe.patcher.patch.IntSliderOption as PatchIntSliderOption
import app.morphe.patcher.patch.Option as PatchOption

/**
 * Drops the indentation of the raw string the bundle author declared the text in, which trimIndent
 * leaves in place as soon as one line of the block starts at column zero.
 */
internal fun String.withoutSourceIndent(): String = lines().joinToString("\n") { it.trim() }.trim()

data class PatchInfo(
    /** Key for selections and options, unique within one app's list: [displayName], suffixed on collision. */
    val name: String,
    val description: String?,
    val include: Boolean,
    val compatiblePackages: ImmutableList<CompatiblePackage>?,
    val options: ImmutableList<Option<*>>?,
    val availabilityResolver: AvailabilityResolver? = null,
    /** The name as declared by the bundle, for anything the user reads. */
    val displayName: String = name,
    /** Group declared by the bundle, or null when the bundle does not categorize its patches. */
    val category: String? = null,
    /** Declared names of the patches that are applied together with this one, selected or not. */
    val dependencies: ImmutableSet<String> = persistentSetOf()
) {
    constructor(patch: Patch) : this(
        name = patch.name.orEmpty(),
        description = patch.description?.withoutSourceIndent(),
        include = patch.default,
        compatiblePackages = patch.compatibility
            ?.map { compatibility ->
                CompatiblePackage(
                    packageName = compatibility.packageName, // null = universal patch
                    displayName = compatibility.name,
                    versions = compatibility.targets
                        .mapNotNull { it.version }
                        .toImmutableSet()
                        .takeIf { it.isNotEmpty() },
                    appIconColor = compatibility.appIconColor,
                    apkFileType = compatibility.apkFileType,
                    experimentalVersions = compatibility.targets
                        .filter { it.isExperimental }
                        .mapNotNull { it.version }
                        .toImmutableSet()
                        .takeIf { it.isNotEmpty() },
                    signatures = compatibility.signatures?.toImmutableSet(),
                    versionDescriptions = compatibility.targets
                        .mapNotNull { target ->
                            val v = target.version ?: return@mapNotNull null
                            val d = target.description ?: return@mapNotNull null
                            v to d
                        }
                        .toMap()
                        .toImmutableMap()
                        .takeIf { it.isNotEmpty() },
                    versionMinSdks = compatibility.targets
                        .mapNotNull { target ->
                            val v = target.version ?: return@mapNotNull null
                            val sdk = target.minSdk ?: return@mapNotNull null
                            v to sdk
                        }
                        .toMap()
                        .toImmutableMap()
                        .takeIf { it.isNotEmpty() },
                    versionCodes = compatibility.targets
                        .mapNotNull { target ->
                            val v = target.version ?: return@mapNotNull null
                            val codes = target.buildCodesOrNull()?.toImmutableSet() ?: return@mapNotNull null
                            v to codes
                        }
                        .toMap()
                        .toImmutableMap()
                        .takeIf { it.isNotEmpty() },
                    abiVersionCodes = compatibility.targets
                        .mapNotNull { target ->
                            val v = target.version ?: return@mapNotNull null
                            val codes = target.versionCodes?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                            v to codes.toImmutableMap()
                        }
                        .toMap()
                        .toImmutableMap()
                        .takeIf { it.isNotEmpty() },
                    formFactor = compatibility.formFactor,
                )
            }
            ?.toImmutableList(),
        options = patch.options.map { [_, option] -> Option(option) }.ifEmpty { null }?.toImmutableList(),
        availabilityResolver = patch.availability,
        category = patch.category?.takeIf { it.isNotBlank() },
        dependencies = patch.namedDependencies().mapNotNull { it.name }.toImmutableSet()
    )

    /**
     * Whether this patch should be selected by default for the given install target.
     *
     * When the patch ships an [availabilityResolver], it is the authoritative source:
     * REQUIRED and ENABLED count as selected, UNAVAILABLE and DISABLED as unselected.
     * Patches without a resolver fall back to [include].
     */
    fun defaultSelected(installerType: InstallerType, apkArchitecture: ApkArchitecture): Boolean {
        val resolver = availabilityResolver ?: return include
        return when (resolver.resolve(installerType, apkArchitecture)) {
            PatchAvailability.REQUIRED, PatchAvailability.ENABLED -> true
            PatchAvailability.UNAVAILABLE, PatchAvailability.DISABLED -> false
        }
    }

    /**
     * Whether the user can toggle this patch for the given install target, and in which direction
     * it is locked when they cannot.
     *
     * [enforceRequired] is false while the run draws patches from more than one bundle. A REQUIRED
     * patch then only starts out selected instead of locking, because a patch that cannot be
     * unselected would keep its bundle in a run the user is trying to move away from.
     */
    fun lockState(
        installerType: InstallerType,
        apkArchitecture: ApkArchitecture,
        enforceRequired: Boolean = true
    ): PatchLockState {
        val resolver = availabilityResolver ?: return PatchLockState.None
        return when (resolver.resolve(installerType, apkArchitecture)) {
            PatchAvailability.REQUIRED    -> if (enforceRequired) PatchLockState.LockedOn else PatchLockState.None
            PatchAvailability.UNAVAILABLE -> PatchLockState.LockedOff(
                ApkArchitecture.entries
                    .filter { it != apkArchitecture && resolver.resolve(installerType, it) != PatchAvailability.UNAVAILABLE }
                    .mapNotNull { it.abiName }
            )
            PatchAvailability.ENABLED,
            PatchAvailability.DISABLED    -> PatchLockState.None
        }
    }

    /**
     * Universal patches declare no compatible packages, or one without a name, and therefore apply
     * to any app, as the patcher counts them. An empty list names no app and applies to none.
     */
    val isUniversal get() = compatiblePackages == null || compatiblePackages.any { it.packageName == null }

    /**
     * Whether the patch answers to a search query, matched against the text the user reads of it.
     * A blank query matches every patch, so a search field can be passed through unchecked.
     */
    fun matchesQuery(query: String): Boolean =
        query.isBlank() ||
                displayName.contains(query, ignoreCase = true) ||
                description?.contains(query, ignoreCase = true) == true

    fun compatibleWith(packageName: String) = isUniversal || names(packageName)

    fun supports(packageName: String, versionName: String?, versionCode: Long? = null): Boolean =
        isUniversal || compatiblePackages.orEmpty().any { pkg ->
            if (pkg.packageName != packageName) return@any false
            if (pkg.versions == null) return@any true
            if (versionName == null || versionName !in pkg.versions) return@any false
            val allowedCodes = pkg.versionCodes?.get(versionName) ?: return@any true
            versionCode == null || versionCode.toInt() in allowedCodes
        }

    /**
     * Returns true if [versionName] is among the versions this patch names for [packageName],
     * rather than one it takes because it names none.
     */
    fun targetsVersion(packageName: String, versionName: String?): Boolean =
        versionName != null && targetFor(packageName)?.versions?.contains(versionName) == true

    /**
     * Returns true if [versionName] is an experimental target for [packageName].
     */
    fun isExperimental(packageName: String, versionName: String?): Boolean =
        versionName != null && targetFor(packageName)?.experimentalVersions?.contains(versionName) == true

    /**
     * Returns the display name for [packageName] declared in the patch bundle, or null if not specified.
     */
    fun displayNameFor(packageName: String): String? = targetFor(packageName)?.displayName

    /**
     * Returns the SHA-256 signatures for [packageName] declared in the patch bundle, or null if not specified.
     */
    fun signaturesFor(packageName: String): ImmutableSet<String>? = targetFor(packageName)?.signatures

    /**
     * Returns the preferred [ApkFileType] for [packageName], if specified.
     */
    fun apkFileTypeFor(packageName: String): ApkFileType? = targetFor(packageName)?.apkFileType

    /**
     * Returns the app icon color for [packageName] as a 0xAARRGGBB int, or null if not specified.
     */
    fun appIconColorFor(packageName: String): Int? = targetFor(packageName)?.appIconColor

    /** The [CompatiblePackage] entry naming [packageName], or null where the patch names it nowhere. */
    fun targetFor(packageName: String): CompatiblePackage? =
        compatiblePackages?.firstOrNull { it.packageName == packageName }

    /** Whether the patch names [packageName] itself, rather than taking it as a universal patch. */
    fun names(packageName: String): Boolean = targetFor(packageName) != null

    /**
     * This patch with its entries for [packageName] cut down to those covering an APK built for
     * [formFactor], so every question asked of it afterward answers for that build. A patch left
     * with no entry for the package no longer names it, and entries for other apps stay.
     */
    fun narrowedTo(packageName: String, formFactor: FormFactor): PatchInfo {
        val entries = compatiblePackages ?: return this
        val kept = entries.filter { it.packageName != packageName || formFactor.isCoveredBy(it.formFactor) }
        return if (kept.size == entries.size) this else copy(compatiblePackages = kept.toImmutableList())
    }

    /** This patch starting out selected where it would be REQUIRED, which leaves it to the user. */
    fun withoutRequiring(): PatchInfo =
        availabilityResolver?.let { copy(availabilityResolver = NeverRequired(it)) } ?: this
}

/** A data class, so patches scoped twice from the same bundle stay equal. */
private data class NeverRequired(private val declared: AvailabilityResolver) : AvailabilityResolver {
    override fun resolve(installer: InstallerType, arch: ApkArchitecture) =
        declared.resolve(installer, arch).let { if (it == PatchAvailability.REQUIRED) PatchAvailability.ENABLED else it }
}

/**
 * The form factors these patches tell builds of [packageName] apart by. Only a package with more
 * than one is narrowed, since every entry that declares none counts as [FormFactor.MOBILE] and
 * would otherwise strip all patches from the TV build of an app whose sources never said so.
 */
fun Sequence<PatchInfo>.formFactorsOf(packageName: String): Set<FormFactor> =
    flatMap { it.compatiblePackages.orEmpty() }
        .filter { it.packageName == packageName }
        .mapNotNullTo(mutableSetOf()) { it.formFactor }

/**
 * Whether one source's patches split [packageName] into builds. Each source is asked on its own:
 * one that never names a form factor still declares [FormFactor.MOBILE], so counting the sources
 * together would let a TV patch of one strip every patch of a TV-only source that left it out.
 */
fun List<PatchInfo>.splitsBuildsOf(packageName: String): Boolean =
    asSequence().formFactorsOf(packageName).size > 1

/**
 * Selection keys for [patches], in the same order, given the way the patcher keys the patches
 * themselves in [keyedFor], so a selection resolves to the patch it was made against.
 */
fun uniqueNames(patches: List<PatchInfo>): List<String> =
    uniqueKeys(patches, PatchInfo::name) { patch -> patch.compatiblePackages?.map { it.packageName } }

@Immutable
data class CompatiblePackage(
    /** Package name of the target app. **Null means universal patch** - compatible with any package. */
    val packageName: String?,
    val versions: ImmutableSet<String>?,
    /** App display name declared in the patch bundle. Null if not specified. */
    val displayName: String? = null,
    /** 0xAARRGGBB color for the app icon background, or null if not specified. */
    val appIconColor: Int? = null,
    /** Preferred or required APK file type, or null if not specified. */
    val apkFileType: ApkFileType? = null,
    /** Subset of [versions] that are marked as experimental targets. */
    val experimentalVersions: ImmutableSet<String>? = null,
    /** Valid SHA-256 signing certificate fingerprints of the original app APK. Null means no verification. */
    val signatures: ImmutableSet<String>? = null,
    /** Per-version user-facing descriptions. */
    val versionDescriptions: ImmutableMap<String, String>? = null,
    /** Minimum Android SDK version required per app version. */
    val versionMinSdks: ImmutableMap<String, Int>? = null,
    /** Per-version allowed version codes (union of all declared ABI codes). Null means no constraint. */
    val versionCodes: ImmutableMap<String, ImmutableSet<Int>>? = null,
    /** Per-version version code of each ABI, as declared. Null when no version declares any. */
    val abiVersionCodes: ImmutableMap<String, ImmutableMap<SupportedAbi, Int>>? = null,
    /** Device form factor of the app. Null when the bundle does not say, which is a phone app. */
    val formFactor: FormFactor? = null,
)

/** Returns the union of all ABI-specific version codes, or null if none are declared. */
fun AppTarget.buildCodesOrNull(): Set<Int>? = versionCodes?.values?.toSet()?.ifEmpty { null }

/**
 * Semantic UI hint produced by a typed patcher [PatchOption] subclass
 * (e.g. [PatchFolderOption], [PatchFilePathOption]). Null when the underlying
 * option is a plain untyped [PatchOption].
 */
enum class ExplicitOptionKind {
    Folder, FilePath, Files, Image, Color, IntSlider, FloatSlider, IntRange, FloatRange
}

/** Recommended pixel dimensions for an [ExplicitOptionKind.Image] option. */
data class ImageSize(val width: Int, val height: Int)

/**
 * Bounds declared by a slider option, normalized so one carrier serves the integer and the
 * floating point kinds alike. [ExplicitOptionKind] says which of the two the value is.
 * A null [step] means the slider is continuous.
 */
data class SliderBounds(val min: Float, val max: Float, val step: Float?)

@Immutable
data class Option<T>(
    val title: String,
    val key: String,
    val description: String,
    val required: Boolean,
    val type: KType,
    val default: T?,
    val presets: Map<String, T?>?,
    val validator: (T?) -> Boolean,
    /** Non-null when the patch declared a typed option (FolderOption, FilePathOption, etc.). */
    val explicitKind: ExplicitOptionKind? = null,
    /** File extensions filter for FilePath, Files, or Image options. Null when unrestricted. */
    val allowedExtensions: ImmutableList<String>? = null,
    /** Recommended image dimensions declared by an Image option. */
    val recommendedSize: ImageSize? = null,
    /** Bounds declared by a slider or range option. Null for every other kind. */
    val sliderBounds: SliderBounds? = null,
) {
    constructor(option: PatchOption<T>) : this(
        title = option.title ?: option.key,
        key = option.key,
        description = option.description.orEmpty().withoutSourceIndent(),
        required = option.required,
        type = option.type,
        default = option.default,
        presets = option.values,
        validator = { option.validator(option, it) },
        explicitKind = extractExplicitKind(option),
        allowedExtensions = extractAllowedExtensions(option)?.toImmutableList(),
        recommendedSize = extractRecommendedSize(option),
        sliderBounds = extractSliderBounds(option),
    )

    /** Whether the patch takes [value], by the check it declares. One that throws turns it down too. */
    @Suppress("UNCHECKED_CAST")
    fun accepts(value: Any?): Boolean =
        runCatching { validator(coerceOptionValue(type, value) as T?) }.getOrDefault(false)

    /** Whether the option answers to a search query, as [PatchInfo.matchesQuery] does for a patch. */
    fun matchesQuery(query: String): Boolean =
        query.isBlank() ||
                title.contains(query, ignoreCase = true) ||
                description.contains(query, ignoreCase = true)
}

private fun extractExplicitKind(option: PatchOption<*>): ExplicitOptionKind? = when (option) {
    is PatchFolderOption      -> ExplicitOptionKind.Folder
    is PatchFilePathOption    -> ExplicitOptionKind.FilePath
    is PatchFilesOption       -> ExplicitOptionKind.Files
    is PatchImageOption       -> ExplicitOptionKind.Image
    is PatchColorOption       -> ExplicitOptionKind.Color
    is PatchIntSliderOption   -> ExplicitOptionKind.IntSlider
    is PatchFloatSliderOption -> ExplicitOptionKind.FloatSlider
    is PatchIntRangeOption    -> ExplicitOptionKind.IntRange
    is PatchFloatRangeOption  -> ExplicitOptionKind.FloatRange
    else -> null
}

private fun extractAllowedExtensions(option: PatchOption<*>): List<String>? = when (option) {
    is PatchFilePathOption -> option.allowedExtensions
    is PatchFilesOption    -> option.allowedExtensions
    is PatchImageOption    -> option.allowedExtensions
    else -> null
}

private fun extractRecommendedSize(option: PatchOption<*>): ImageSize? = when (option) {
    is PatchImageOption -> option.recommendedSize?.let { ImageSize(it.width, it.height) }
    else -> null
}

private fun extractSliderBounds(option: PatchOption<*>): SliderBounds? = when (option) {
    is PatchIntSliderOption   -> SliderBounds(option.min.toFloat(), option.max.toFloat(), option.step.toFloat())
    is PatchFloatSliderOption -> SliderBounds(option.min, option.max, option.step)
    is PatchIntRangeOption    -> SliderBounds(option.min.toFloat(), option.max.toFloat(), option.step.toFloat())
    is PatchFloatRangeOption  -> SliderBounds(option.min, option.max, option.step)
    else -> null
}

/**
 * The ABI name Android gives [this] architecture, null for [ApkArchitecture.UNIVERSAL], which is no
 * build anyone can go and get.
 */
val ApkArchitecture.abiName: String?
    get() = Abi.NAMES.firstOrNull { Abi.architectureOf(it) == this }
