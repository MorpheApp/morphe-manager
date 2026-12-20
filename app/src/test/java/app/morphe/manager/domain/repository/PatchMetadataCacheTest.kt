/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.repository

import app.morphe.manager.patcher.patch.CompatiblePackage
import app.morphe.manager.patcher.patch.ExplicitOptionKind
import app.morphe.manager.patcher.patch.ImageSize
import app.morphe.manager.patcher.patch.Option
import app.morphe.manager.patcher.patch.PatchInfo
import app.morphe.manager.patcher.patch.SliderBounds
import app.morphe.patcher.patch.ApkArchitecture
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AvailabilityResolver
import app.morphe.patcher.patch.FormFactor
import app.morphe.patcher.patch.InstallerType
import app.morphe.patcher.patch.PatchAvailability
import app.morphe.patcher.patch.SupportedAbi
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.persistentSetOf
import java.io.File
import java.nio.file.Files
import kotlin.reflect.typeOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PatchMetadataCacheTest {
    private val resolver = AvailabilityResolver { installer, architecture ->
        when {
            installer == InstallerType.MOUNT && architecture == ApkArchitecture.ARM64_V8A ->
                PatchAvailability.REQUIRED
            architecture == ApkArchitecture.X86 -> PatchAvailability.UNAVAILABLE
            else -> PatchAvailability.ENABLED
        }
    }

    private fun patch(
        name: String = "Test patch",
        include: Boolean = true,
        resolver: AvailabilityResolver? = null,
        options: List<Option<*>>? = null,
    ) = PatchInfo(
        name = name,
        description = "Description",
        include = include,
        compatiblePackages = persistentListOf(
            CompatiblePackage(
                packageName = "com.example.app",
                versions = persistentSetOf("1.0.0", "2.0.0"),
                displayName = "Example",
                appIconColor = 0xFF112233.toInt(),
                apkFileType = ApkFileType.APKM_REQUIRED,
                experimentalVersions = persistentSetOf("2.0.0"),
                signatures = persistentSetOf("a".repeat(64)),
                versionDescriptions = persistentMapOf("1.0.0" to "Stable"),
                versionMinSdks = persistentMapOf("1.0.0" to 26),
                versionCodes = persistentMapOf("1.0.0" to persistentSetOf(10, 11)),
                abiVersionCodes = persistentMapOf("1.0.0" to persistentMapOf(SupportedAbi.ARM64_V8A to 10)),
                formFactor = FormFactor.MOBILE,
            )
        ),
        options = options?.let { kotlinx.collections.immutable.persistentListOf(*it.toTypedArray()) },
        availabilityResolver = resolver,
        displayName = "Test patch",
        category = "Category",
    )

    @Test
    fun `round trip keeps metadata and delegates option validation to a fresh dex read`() {
        val dir = Files.createTempDirectory("patch-metadata-cache-test").toFile()
        try {
            val jar = File(dir, "patches.jar").apply { writeText("stub") }
            val original = patch(
                resolver = resolver,
                options = listOf(
                    Option(
                        title = "Path",
                        key = "path",
                        description = "A path",
                        required = true,
                        type = typeOf<String>(),
                        default = "ok",
                        presets = mapOf("Preset" to "ok"),
                        validator = { false },
                        explicitKind = ExplicitOptionKind.FilePath,
                        allowedExtensions = persistentListOf("txt"),
                        recommendedSize = ImageSize(10, 20),
                        sliderBounds = SliderBounds(1f, 5f, 0.5f),
                    ),
                    Option(
                        title = "List",
                        key = "list",
                        description = "",
                        required = false,
                        type = typeOf<List<String>>(),
                        default = listOf("a"),
                        presets = null,
                        validator = { false },
                    ),
                ),
            )

            PatchMetadataCache.write(jar, "stamp", listOf(original))

            val fresh = listOf(
                patch(
                    options = listOf(
                        Option(
                            title = "Path",
                            key = "path",
                            description = "A path",
                            required = true,
                            type = typeOf<String>(),
                            default = "ok",
                            presets = mapOf("Preset" to "ok"),
                            validator = { it == "ok" },
                        ),
                        Option(
                            title = "List",
                            key = "list",
                            description = "",
                            required = false,
                            type = typeOf<List<String>>(),
                            default = listOf("a"),
                            presets = null,
                            validator = { it != null && it.isNotEmpty() },
                        ),
                    )
                )
            )

            var calls = 0
            val cached = PatchMetadataCache.read(
                jar,
                "stamp",
                PatchMetadataCache.CachedOptionValidator { patchIndex, optionIndex, optionKey, value ->
                    calls++
                    val freshOption = fresh[patchIndex].options!![optionIndex]
                    assertEquals(optionKey, freshOption.key)
                    @Suppress("UNCHECKED_CAST")
                    (freshOption as Option<Any?>).validator(value)
                },
            )
            assertNotNull(cached)
            assertEquals(1, cached.size)

            val info = cached.single()
            assertEquals(original.name, info.name)
            assertEquals(original.description, info.description)
            assertEquals(original.include, info.include)
            assertEquals(original.displayName, info.displayName)
            assertEquals(original.category, info.category)
            assertEquals(original.compatiblePackages, info.compatiblePackages)
            assertEquals(original.options?.size, info.options?.size)

            val originalResolver = original.availabilityResolver!!
            val cachedResolver = info.availabilityResolver!!
            for (installer in InstallerType.entries) {
                for (architecture in ApkArchitecture.entries) {
                    assertEquals(
                        originalResolver.resolve(installer, architecture),
                        cachedResolver.resolve(installer, architecture),
                    )
                }
            }

            val cachedOptions = info.options!!
            val cachedPath = cachedOptions[0]
            assertEquals("Path", cachedPath.title)
            assertEquals("path", cachedPath.key)
            assertEquals("A path", cachedPath.description)
            assertTrue(cachedPath.required)
            assertEquals(typeOf<String>(), cachedPath.type)
            assertEquals("ok", cachedPath.default)
            assertEquals(mapOf("Preset" to "ok"), cachedPath.presets)
            assertEquals(ExplicitOptionKind.FilePath, cachedPath.explicitKind)
            assertEquals(persistentListOf("txt"), cachedPath.allowedExtensions)
            assertEquals(ImageSize(10, 20), cachedPath.recommendedSize)
            assertEquals(SliderBounds(1f, 5f, 0.5f), cachedPath.sliderBounds)

            val cachedList = cachedOptions[1]
            assertEquals(typeOf<List<String>>(), cachedList.type)
            assertEquals(listOf("a"), cachedList.default)

            assertEquals(0, calls)
            assertTrue(cachedPath.accepts("ok"))
            assertFalse(cachedPath.accepts("not-ok"))
            assertTrue(cachedList.accepts(listOf("x")))
            assertEquals(3, calls)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `cache is ignored when the bundle stamp or manager schema does not match`() {
        val dir = Files.createTempDirectory("patch-metadata-cache-test").toFile()
        try {
            val jar = File(dir, "patches.jar").apply { writeText("stub") }
            PatchMetadataCache.write(jar, "stamp", listOf(patch()))

            val noCalls = PatchMetadataCache.CachedOptionValidator { _, _, _, _ ->
                error("Validator should not be needed for a mismatched cache")
            }
            assertNull(PatchMetadataCache.read(jar, "other-stamp", noCalls))

            val cache = PatchMetadataCache.fileFor(jar)
            cache.writeText("broken")
            assertNull(PatchMetadataCache.read(jar, "stamp", noCalls))
        } finally {
            dir.deleteRecursively()
        }
    }
}
