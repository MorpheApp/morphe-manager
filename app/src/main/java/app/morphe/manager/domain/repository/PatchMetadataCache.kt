/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.repository

import android.os.Build
import app.morphe.manager.BuildConfig
import app.morphe.manager.patcher.patch.CompatiblePackage
import app.morphe.manager.patcher.patch.ExplicitOptionKind
import app.morphe.manager.patcher.patch.ImageSize
import app.morphe.manager.patcher.patch.Option
import app.morphe.manager.patcher.patch.PatchInfo
import app.morphe.manager.patcher.patch.SliderBounds
import app.morphe.patcher.currentPatcherVersion
import app.morphe.patcher.patch.ApkArchitecture
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AvailabilityResolver
import app.morphe.patcher.patch.FormFactor
import app.morphe.patcher.patch.InstallerType
import app.morphe.patcher.patch.PatchAvailability
import app.morphe.patcher.patch.SupportedAbi
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.collections.immutable.toImmutableSet
import kotlin.reflect.KClass
import kotlin.reflect.KType
import kotlin.reflect.typeOf
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Disk cache of the patch metadata parsed from a bundle, so a cold start does not have to
 * classload every dex of every source again. Kept next to the bundle and invalidated whenever the
 * bundle file, manager, patcher or Android runtime changes.
 */
internal object PatchMetadataCache {
    private const val MAGIC = 0x4D504D43 // MPMC
    private const val SCHEMA = 1
    private const val CACHE_FILE_NAME = "metadata.cache"

    /**
     * Validation of a cached option value, answered by the real [Option] from a fresh dex read.
     * The patch and option indexes identify the option within the cached bundle, and [optionKey]
     * lets a shifted layout fall back to matching the key.
     */
    fun interface CachedOptionValidator {
        fun accepts(patchIndex: Int, optionIndex: Int, optionKey: String, value: Any?): Boolean
    }

    fun fileFor(patchesJar: File): File =
        File(patchesJar.parentFile, CACHE_FILE_NAME)

    fun read(
        patchesJar: File,
        stamp: String,
        optionValidator: CachedOptionValidator,
    ): List<PatchInfo>? {
        val file = fileFor(patchesJar)
        if (!file.isFile) return null
        return runCatching {
            DataInputStream(BufferedInputStream(FileInputStream(file))).use { input ->
                if (input.readInt() != MAGIC) return null
                if (input.readInt() != SCHEMA) return null
                if (input.readString() != BuildConfig.VERSION_CODE.toString()) return null
                if (input.readString() != currentPatcherVersion.orEmpty()) return null
                if (input.readInt() != Build.VERSION.SDK_INT) return null
                if (input.readString() != stamp) return null
                val count = input.readInt()
                if (count !in 0..100_000) return null
                val patches = ArrayList<PatchInfo>(count)
                repeat(count) { patchIndex ->
                    patches += input.readPatch(patchIndex, optionValidator)
                }
                patches
            }
        }.getOrNull()
    }

    fun write(patchesJar: File, stamp: String, patches: List<PatchInfo>) {
        val file = fileFor(patchesJar)
        val tmp = File(file.parentFile, "$CACHE_FILE_NAME.tmp")
        val ok = runCatching {
            DataOutputStream(BufferedOutputStream(FileOutputStream(tmp))).use { output ->
                output.writeInt(MAGIC)
                output.writeInt(SCHEMA)
                output.writeString(BuildConfig.VERSION_CODE.toString())
                output.writeString(currentPatcherVersion.orEmpty())
                output.writeInt(Build.VERSION.SDK_INT)
                output.writeString(stamp)
                output.writeInt(patches.size)
                patches.forEach { output.writePatch(it) }
            }
        }.isSuccess
        if (ok && !tmp.renameTo(file)) tmp.delete()
        if (!ok) tmp.delete()
    }

    private fun DataOutputStream.writePatch(patch: PatchInfo) {
        writeString(patch.name)
        writeNullableString(patch.description)
        writeBoolean(patch.include)
        val packages = patch.compatiblePackages
        if (packages == null) writeInt(-1) else {
            writeInt(packages.size)
            packages.forEach { writePackage(it) }
        }
        val options = patch.options
        if (options == null) writeInt(-1) else {
            writeInt(options.size)
            options.forEach { writeOption(it) }
        }
        val resolver = patch.availabilityResolver
        if (resolver == null) writeBoolean(false) else {
            writeBoolean(true)
            for (installer in InstallerType.entries) {
                for (architecture in ApkArchitecture.entries) {
                    writeInt(resolver.resolve(installer, architecture).ordinal)
                }
            }
        }
        writeString(patch.displayName)
        writeNullableString(patch.category)
    }

    private fun DataInputStream.readPatch(
        patchIndex: Int,
        optionValidator: CachedOptionValidator,
    ): PatchInfo {
        val name = readString()
        val description = readNullableString()
        val include = readBoolean()
        val packageCount = readInt()
        val packages = if (packageCount < 0) null else {
            val list = ArrayList<CompatiblePackage>(packageCount)
            repeat(packageCount) { list += readPackage() }
            list
        }
        val optionCount = readInt()
        val options = if (optionCount < 0) null else {
            val list = ArrayList<Option<*>>(optionCount)
            repeat(optionCount) { optionIndex ->
                list += readOption(patchIndex, optionIndex, optionValidator)
            }
            list
        }
        val availabilityResolver: AvailabilityResolver? = if (!readBoolean()) null else {
            val values = Array(InstallerType.entries.size * ApkArchitecture.entries.size) {
                val ordinal = readInt()
                PatchAvailability.entries.getOrNull(ordinal) ?: PatchAvailability.DISABLED
            }
            AvailabilityResolver { installer, architecture ->
                val index = installer.ordinal * ApkArchitecture.entries.size + architecture.ordinal
                values.getOrElse(index) { PatchAvailability.DISABLED }
            }
        }
        val displayName = readString()
        val category = readNullableString()
        return PatchInfo(
            name = name,
            description = description,
            include = include,
            compatiblePackages = packages?.takeIf { it.isNotEmpty() }?.toImmutableList(),
            options = options?.takeIf { it.isNotEmpty() }?.toImmutableList(),
            availabilityResolver = availabilityResolver,
            displayName = displayName,
            category = category,
        )
    }

    private fun DataOutputStream.writePackage(pkg: CompatiblePackage) {
        writeNullableString(pkg.packageName)
        writeStringList(pkg.versions)
        writeNullableString(pkg.displayName)
        writeNullableInt(pkg.appIconColor)
        writeNullableInt(pkg.apkFileType?.ordinal)
        writeStringList(pkg.experimentalVersions)
        writeStringList(pkg.signatures)
        writeStringMap(pkg.versionDescriptions)
        writeIntMap(pkg.versionMinSdks)
        writeStringSetMap(pkg.versionCodes)
        val abiCodes = pkg.abiVersionCodes
        if (abiCodes == null) writeInt(-1) else {
            writeInt(abiCodes.size)
            for ((version, codes) in abiCodes) {
                writeString(version)
                writeInt(codes.size)
                for ((abi, code) in codes) {
                    writeInt(abi.ordinal)
                    writeInt(code)
                }
            }
        }
        writeNullableInt(pkg.formFactor?.ordinal)
    }

    private fun DataInputStream.readPackage(): CompatiblePackage {
        val packageName = readNullableString()
        val versions = readStringList()
        val displayName = readNullableString()
        val appIconColor = readNullableInt()
        val apkFileType = readNullableInt()?.let { ApkFileType.entries.getOrNull(it) }
        val experimentalVersions = readStringList()
        val signatures = readStringList()
        val versionDescriptions = readStringMap()
        val versionMinSdks = readIntMap()
        val versionCodes = readStringSetMap()
        val abiCount = readInt()
        val abiVersionCodes: ImmutableMap<String, ImmutableMap<SupportedAbi, Int>>? =
            if (abiCount < 0) null else buildMap {
                repeat(abiCount) {
                    val version = readString()
                    val count = readInt()
                    val codes = buildMap {
                        repeat(count) {
                            val abi = SupportedAbi.entries.getOrNull(readInt())
                            val code = readInt()
                            if (abi != null) put(abi, code)
                        }
                    }.toImmutableMap()
                    put(version, codes)
                }
            }.toImmutableMap()
        val formFactor = readNullableInt()?.let { FormFactor.entries.getOrNull(it) }
        return CompatiblePackage(
            packageName = packageName,
            versions = versions?.toImmutableSet(),
            displayName = displayName,
            appIconColor = appIconColor,
            apkFileType = apkFileType,
            experimentalVersions = experimentalVersions?.toImmutableSet(),
            signatures = signatures?.toImmutableSet(),
            versionDescriptions = versionDescriptions?.toImmutableMap(),
            versionMinSdks = versionMinSdks?.toImmutableMap(),
            versionCodes = versionCodes?.mapValues { (_, s) -> s.toImmutableSet() }?.toImmutableMap(),
            abiVersionCodes = abiVersionCodes,
            formFactor = formFactor,
        )
    }

    private fun DataOutputStream.writeOption(option: Option<*>) {
        writeString(option.title)
        writeString(option.key)
        writeString(option.description)
        writeBoolean(option.required)
        writeString(option.type.cacheTypeKey())
        writeValue(option.default)
        val presets = option.presets
        if (presets == null) writeBoolean(false) else {
            writeBoolean(true)
            writeInt(presets.size)
            for ((key, value) in presets) {
                writeString(key)
                writeValue(value)
            }
        }
        writeNullableInt(option.explicitKind?.ordinal)
        writeStringList(option.allowedExtensions)
        val size = option.recommendedSize
        if (size == null) writeBoolean(false) else {
            writeBoolean(true)
            writeInt(size.width)
            writeInt(size.height)
        }
        val bounds = option.sliderBounds
        if (bounds == null) writeBoolean(false) else {
            writeBoolean(true)
            writeFloat(bounds.min)
            writeFloat(bounds.max)
            val step = bounds.step
            if (step == null) writeBoolean(false) else {
                writeBoolean(true)
                writeFloat(step)
            }
        }
    }

    private fun DataInputStream.readOption(
        patchIndex: Int,
        optionIndex: Int,
        optionValidator: CachedOptionValidator,
    ): Option<Any?> {
        val title = readString()
        val key = readString()
        val description = readString()
        val required = readBoolean()
        val typeKey = readString()
        val type = knownType(typeKey) ?: error("Unknown option type $typeKey")
        val default = readValue()
        val hasPresets = readBoolean()
        val presets: Map<String, Any?>? = if (!hasPresets) null else buildMap<String, Any?> {
            val count = readInt()
            repeat(count) {
                put(readString(), readValue())
            }
        }
        val kind = readNullableInt()?.let { ExplicitOptionKind.entries.getOrNull(it) }
        val allowedExtensions = readStringList()
        val recommendedSize = if (!readBoolean()) null else ImageSize(readInt(), readInt())
        val sliderBounds = if (!readBoolean()) null else {
            val min = readFloat()
            val max = readFloat()
            val step = if (readBoolean()) readFloat() else null
            SliderBounds(min, max, step)
        }
        return Option<Any?>(
            title = title,
            key = key,
            description = description,
            required = required,
            type = type,
            default = default,
            presets = presets,
            validator = { value -> optionValidator.accepts(patchIndex, optionIndex, key, value) },
            explicitKind = kind,
            allowedExtensions = allowedExtensions?.toImmutableList(),
            recommendedSize = recommendedSize,
            sliderBounds = sliderBounds,
        )
    }

    private fun DataOutputStream.writeValue(value: Any?) {
        when (value) {
            null -> writeByte(0)
            is String -> { writeByte(1); writeString(value) }
            is Boolean -> { writeByte(2); writeBoolean(value) }
            is Int -> { writeByte(3); writeInt(value) }
            is Long -> { writeByte(4); writeLong(value) }
            is Float -> { writeByte(5); writeFloat(value) }
            is Double -> { writeByte(6); writeDouble(value) }
            is List<*> -> {
                writeByte(7)
                writeInt(value.size)
                value.forEach { writeValue(it) }
            }
            is Map<*, *> -> {
                writeByte(8)
                writeInt(value.size)
                for ((k, v) in value) {
                    writeString(k.toString())
                    writeValue(v)
                }
            }
            else -> error("Unsupported option value ${value::class.java.name}")
        }
    }

    private fun DataInputStream.readValue(): Any? = when (val tag = readByte().toInt()) {
        0 -> null
        1 -> readString()
        2 -> readBoolean()
        3 -> readInt()
        4 -> readLong()
        5 -> readFloat()
        6 -> readDouble()
        7 -> {
            val count = readInt()
            val list = ArrayList<Any?>(count)
            repeat(count) { list += readValue() }
            list
        }
        8 -> LinkedHashMap<String, Any?>().also { map ->
            val count = readInt()
            repeat(count) { map[readString()] = readValue() }
        }
        else -> error("Unknown value tag $tag")
    }

    private fun KType.cacheTypeKey(): String {
        val classifierName = (classifier as? KClass<*>)?.qualifiedName
            ?: return classifier.toString()
        if (arguments.isEmpty()) return classifierName
        return classifierName + "<" + arguments.joinToString(",") { it.type?.cacheTypeKey() ?: "*" } + ">"
    }

    private fun knownType(key: String): KType? = when (key) {
        "kotlin.String" -> typeOf<String>()
        "kotlin.Int" -> typeOf<Int>()
        "kotlin.Long" -> typeOf<Long>()
        "kotlin.Float" -> typeOf<Float>()
        "kotlin.Double" -> typeOf<Double>()
        "kotlin.Boolean" -> typeOf<Boolean>()
        "kotlin.collections.List<kotlin.String>" -> typeOf<List<String>>()
        "kotlin.collections.List<kotlin.Int>" -> typeOf<List<Int>>()
        "kotlin.collections.List<kotlin.Long>" -> typeOf<List<Long>>()
        "kotlin.collections.List<kotlin.Float>" -> typeOf<List<Float>>()
        "kotlin.collections.List<kotlin.Double>" -> typeOf<List<Double>>()
        "kotlin.collections.List<kotlin.Boolean>" -> typeOf<List<Boolean>>()
        else -> null
    }

    private fun DataOutputStream.writeString(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        writeInt(bytes.size)
        write(bytes)
    }

    private fun DataInputStream.readString(): String {
        val size = readInt()
        if (size !in 0..16_000_000) error("Invalid string size $size")
        val bytes = ByteArray(size)
        readFully(bytes)
        return String(bytes, Charsets.UTF_8)
    }

    private fun DataOutputStream.writeNullableString(value: String?) {
        if (value == null) writeBoolean(false) else {
            writeBoolean(true)
            writeString(value)
        }
    }

    private fun DataInputStream.readNullableString(): String? =
        if (readBoolean()) readString() else null

    private fun DataOutputStream.writeNullableInt(value: Int?) {
        if (value == null) writeBoolean(false) else {
            writeBoolean(true)
            writeInt(value)
        }
    }

    private fun DataInputStream.readNullableInt(): Int? =
        if (readBoolean()) readInt() else null

    private fun DataOutputStream.writeStringList(values: Collection<String>?) {
        if (values == null) writeInt(-1) else {
            writeInt(values.size)
            values.forEach { writeString(it) }
        }
    }

    private fun DataInputStream.readStringList(): List<String>? {
        val count = readInt()
        if (count < 0) return null
        return ArrayList<String>(count).also { list ->
            repeat(count) { list += readString() }
        }
    }

    private fun DataOutputStream.writeStringMap(values: Map<String, String>?) {
        if (values == null) writeInt(-1) else {
            writeInt(values.size)
            for ((k, v) in values) {
                writeString(k)
                writeString(v)
            }
        }
    }

    private fun DataInputStream.readStringMap(): Map<String, String>? {
        val count = readInt()
        if (count < 0) return null
        return buildMap {
            repeat(count) { put(readString(), readString()) }
        }
    }

    private fun DataOutputStream.writeIntMap(values: Map<String, Int>?) {
        if (values == null) writeInt(-1) else {
            writeInt(values.size)
            for ((k, v) in values) {
                writeString(k)
                writeInt(v)
            }
        }
    }

    private fun DataInputStream.readIntMap(): Map<String, Int>? {
        val count = readInt()
        if (count < 0) return null
        return buildMap {
            repeat(count) { put(readString(), readInt()) }
        }
    }

    private fun DataOutputStream.writeStringSetMap(values: Map<String, Set<Int>>?) {
        if (values == null) writeInt(-1) else {
            writeInt(values.size)
            for ((k, v) in values) {
                writeString(k)
                writeInt(v.size)
                v.forEach { writeInt(it) }
            }
        }
    }

    private fun DataInputStream.readStringSetMap(): Map<String, Set<Int>>? {
        val count = readInt()
        if (count < 0) return null
        return buildMap {
            repeat(count) {
                val key = readString()
                val size = readInt()
                put(key, buildSet { repeat(size) { add(readInt()) } })
            }
        }
    }
}
