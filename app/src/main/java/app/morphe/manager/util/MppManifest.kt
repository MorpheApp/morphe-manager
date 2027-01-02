/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.util

import android.content.ContentResolver
import android.net.Uri
import java.util.jar.JarFile
import java.util.jar.Manifest
import java.util.zip.ZipInputStream

/** Parsed metadata from a .mpp patch bundle's META-INF/MANIFEST.MF entry. */
data class MppManifest(
    val name: String?,
    val version: String?,
    val author: String?,
    val description: String?,
    val source: String?,
    val timestamp: Long?,
)

/**
 * Whether a file is a patch bundle: one with the [name] of a bundle, or with a bundle's [manifest]
 * under any name, as messengers rename the files they pass on.
 */
fun isPatchBundle(name: String?, manifest: MppManifest?): Boolean =
    manifest != null || name?.endsWith(".$MPP_EXTENSION", ignoreCase = true) == true

/** Whether the URI holds a patch bundle. Reads the file, so it is called off the main thread. */
fun Uri.isPatchBundle(contentResolver: ContentResolver): Boolean =
    isPatchBundle(displayName(contentResolver), readMppManifest(contentResolver))

/**
 * The manifest of a .mpp patch bundle, or null when it cannot be read or declares none of a bundle's
 * attributes, as the manifest of a signed APK or plain JAR does. Values of "na" in any case count as absent.
 */
fun Uri.readMppManifest(contentResolver: ContentResolver): MppManifest? =
    runCatching {
        contentResolver.openInputStream(this)?.use { stream ->
            ZipInputStream(stream).use { zip ->
                // A bundle stores its manifest first, so this stops early on one
                generateSequence { zip.nextEntry }
                    .firstOrNull { it.name.equals(JarFile.MANIFEST_NAME, ignoreCase = true) }
                    ?: return@use null
                // Only the main section: a signed archive repeats Name in a section per entry
                val attributes = Manifest(zip).mainAttributes
                fun attr(key: String) = attributes.getValue(key)
                    ?.takeUnless { it.isBlank() || it.equals("na", ignoreCase = true) }
                MppManifest(
                    name = attr("Name"),
                    version = attr("Version"),
                    author = attr("Author"),
                    description = attr("Description"),
                    source = attr("Source") ?: attr("Website"),
                    timestamp = attr("Timestamp")?.toLongOrNull(),
                ).takeIf { it.name != null || it.version != null || it.author != null }
            }
        }
    }.getOrNull()
