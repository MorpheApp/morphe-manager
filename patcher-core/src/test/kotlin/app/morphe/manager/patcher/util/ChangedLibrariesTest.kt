/*
 * Copyright 2027 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.patcher.util

import java.io.File
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * An app installed as splits loads its native libraries from the split that ships them, so the
 * patched APK has to be mounted over a split whose libraries the patch changed, and over no other.
 */
class ChangedLibrariesTest {
    private val workspace = createTempDirectory("changed-libraries").toFile()

    @AfterTest
    fun cleanup() {
        workspace.deleteRecursively()
    }

    private fun apk(
        name: String,
        vararg entries: Pair<String, String>,
        level: Int = Deflater.DEFAULT_COMPRESSION
    ): File {
        val file = File(workspace, name)
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.setLevel(level)
            entries.forEach { [entry, content] ->
                zip.putNextEntry(ZipEntry(entry))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return file
    }

    private val abiSplit = apk(
        "split_config.arm64_v8a.apk",
        "AndroidManifest.xml" to "split manifest",
        "lib/arm64-v8a/libapp.so" to "stock code",
        "lib/arm64-v8a/libother.so" to "other code"
    )

    @Test
    fun `a split is reported as changed when the patch modified one of its native libraries`() {
        val patched = apk(
            "patched.apk",
            "AndroidManifest.xml" to "merged manifest",
            "lib/arm64-v8a/libapp.so" to "patched code",
            "lib/arm64-v8a/libother.so" to "other code"
        )

        assertTrue(NativeLibs.hasLibrariesChangedIn(abiSplit, patched))
    }

    @Test
    fun `a split is reported as changed when the patch removed one of its native libraries`() {
        val patched = apk("patched.apk", "lib/arm64-v8a/libother.so" to "other code")

        assertTrue(NativeLibs.hasLibrariesChangedIn(abiSplit, patched))
    }

    @Test
    fun `a split is reported as unchanged when the patch only touched dex code and the manifest`() {
        val patched = apk(
            "patched.apk",
            "AndroidManifest.xml" to "merged manifest",
            "classes.dex" to "patched dex",
            "lib/arm64-v8a/libapp.so" to "stock code",
            "lib/arm64-v8a/libother.so" to "other code"
        )

        assertFalse(NativeLibs.hasLibrariesChangedIn(abiSplit, patched))
    }

    @Test
    fun `a split is reported as unchanged when its libraries are only compressed differently in the patched APK`() {
        val patched = apk(
            "patched.apk",
            "lib/arm64-v8a/libapp.so" to "stock code",
            "lib/arm64-v8a/libother.so" to "other code",
            level = Deflater.NO_COMPRESSION
        )

        assertFalse(NativeLibs.hasLibrariesChangedIn(abiSplit, patched))
    }

    @Test
    fun `a split without native libraries is reported as unchanged even if the patch changed its resources`() {
        val languageSplit = apk(
            "split_config.en.apk",
            "AndroidManifest.xml" to "split manifest",
            "resources.arsc" to "en"
        )
        val patched = apk("patched.apk", "AndroidManifest.xml" to "merged manifest", "resources.arsc" to "merged")

        assertFalse(NativeLibs.hasLibrariesChangedIn(languageSplit, patched))
    }
}
