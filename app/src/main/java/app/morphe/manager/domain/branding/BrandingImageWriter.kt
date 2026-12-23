/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.branding

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.net.Uri
import android.util.Log
import androidx.annotation.ColorInt
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.documentfile.provider.DocumentFile
import app.morphe.manager.util.BIN_MIMETYPE
import app.morphe.manager.util.KnownApps
import app.morphe.manager.util.LOG_TAG
import app.morphe.manager.util.getOrCreateFile
import app.morphe.manager.util.pickedFolder
import app.morphe.manager.util.toFilePath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream

/**
 * A launcher icon to write for every density. The bounds say where [picture] goes on a square of
 * the side they are given, so what is written lands as it was placed on screen.
 *
 * @param notificationBounds Bounds on the notification icon, or null for a picture without
 *   transparency, which neither that icon nor the monochrome layer can be cut from.
 */
class AdaptiveIcon(
    val picture: Bitmap,
    @param:ColorInt val backgroundColor: Int,
    val layerBounds: (side: Int) -> RectF,
    val notificationBounds: ((side: Int) -> RectF)?
)

/** The header of one theme, with where [picture] goes in the header slot at a given size. */
class HeaderImage(
    val theme: Theme,
    val picture: Bitmap,
    val bounds: (width: Int, height: Int) -> RectF
) {
    enum class Theme(val fileName: String) {
        LIGHT("morphe_header_custom_light.png"),
        DARK("morphe_header_custom_dark.png")
    }
}

/**
 * Writes the pictures the branding patches read, in the folders and under the names they look for.
 * Goes through DocumentFile, which reaches a folder granted by the system picker and one named by
 * path alike.
 */
class BrandingImageWriter(private val app: Application) {
    /** @return Path of the folder to give the patch as its option, or null when writing failed. */
    suspend fun writeIcon(folder: Uri, packageName: String, icon: AdaptiveIcon): String? =
        writeSet(folder, if (packageName == KnownApps.YOUTUBE_MUSIC) MUSIC_ICONS_FOLDER else YOUTUBE_ICONS_FOLDER) {
            val paint = smoothBitmapPaint()
            LAYER_DENSITIES.forEach { (folderName, side) ->
                val densityFolder = requireDir(folderName)
                densityFolder.writePng(BACKGROUND_FILE, createBitmap(side, side).apply { eraseColor(icon.backgroundColor) })
                densityFolder.writePng(FOREGROUND_FILE, render(icon.picture, side, side, icon.layerBounds(side), paint))
            }

            if (icon.notificationBounds == null) {
                // The patch keeps its own logo where these are missing, so ones left from an earlier
                // picture must not stay behind
                removeCutOutIcons()
                return@writeSet
            }

            // Notification icons are white wherever the foreground is not transparent, per Material Design
            val whitePaint = Paint(paint).apply {
                colorFilter = PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
            }
            NOTIFICATION_DENSITIES.forEach { (folderName, side) ->
                requireDir(folderName).writePng(
                    NOTIFICATION_FILE,
                    render(icon.picture, side, side, icon.notificationBounds(side), whitePaint)
                )
            }

            // Rendered larger than it is drawn, so each scanline is a fraction of a viewport unit tall
            // and the edges show no steps on any density
            val side = MONOCHROME_VIEWPORT * MONOCHROME_OVERSAMPLE
            val monochrome = render(icon.picture, side, side, icon.layerBounds(side), paint)
            val xml = monochromeVectorXml(monochrome, coordinateScale = 1f / MONOCHROME_OVERSAMPLE)
            monochrome.recycle()
            requireDir(DRAWABLE_FOLDER).writeFile("text/xml", MONOCHROME_FILE) { it.write(xml.toByteArray()) }
        }

    /** @return Path of the folder to give the patch as its option, or null when writing failed. */
    suspend fun writeHeaders(folder: Uri, packageName: String, headers: List<HeaderImage>): String? =
        writeSet(folder, if (packageName == KnownApps.YOUTUBE_MUSIC) MUSIC_HEADER_FOLDER else YOUTUBE_HEADER_FOLDER) {
            HEADER_DENSITIES.forEach { (folderName, width, height) ->
                val densityFolder = requireDir(folderName)
                headers.forEach { header ->
                    densityFolder.writePng(
                        header.theme.fileName,
                        render(header.picture, width, height, header.bounds(width, height))
                    )
                }
            }
        }

    /** Runs [write] in the folder [name] of the branding folder in [folder]. */
    private suspend fun writeSet(folder: Uri, name: String, write: DocumentFile.() -> Unit): String? =
        withContext(Dispatchers.IO) {
            try {
                val target = app.pickedFolder(folder)?.brandingFolder()?.requireDir(name) ?: return@withContext null
                target.write()
                target.uri.toFilePath()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(LOG_TAG, "Failed to write $name", e)
                null
            }
        }

    /** Deletes the notification and monochrome icons, wherever they were written. */
    private fun DocumentFile.removeCutOutIcons() {
        NOTIFICATION_DENSITIES.forEach { (folderName) -> findFile(folderName)?.findFile(NOTIFICATION_FILE)?.delete() }
        findFile(DRAWABLE_FOLDER)?.findFile(MONOCHROME_FILE)?.delete()
    }

    private fun DocumentFile.getOrCreateDir(name: String): DocumentFile? = findFile(name) ?: createDirectory(name)

    /** [getOrCreateDir] for a folder the set cannot do without, so a missing one fails it whole. */
    private fun DocumentFile.requireDir(name: String): DocumentFile =
        getOrCreateDir(name) ?: throw IOException("Could not create $name")

    /**
     * The branding folder, kept out of the gallery. A picked folder already named so is used as it is,
     * since storage roots such as Download cannot be picked to hold one.
     */
    private fun DocumentFile.brandingFolder(): DocumentFile? {
        val folder = if (name == BRANDING_FOLDER) this else getOrCreateDir(BRANDING_FOLDER)
        folder?.getOrCreateFile(BIN_MIMETYPE, ".nomedia")
        return folder
    }

    /** Writes [bitmap] into this folder as the PNG [name], then frees it. */
    private fun DocumentFile.writePng(name: String, bitmap: Bitmap) {
        try {
            writeFile("image/png", name) { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) throw IOException("Could not encode $name")
            }
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * Writes the file [name], replacing an earlier one. Throws rather than skips it, or the patch is
     * pointed at a folder missing some of its images.
     */
    private fun DocumentFile.writeFile(mimeType: String, name: String, write: (OutputStream) -> Unit) {
        val file = getOrCreateFile(mimeType, name) ?: throw IOException("Could not create $name")
        val out = app.contentResolver.openOutputStream(file.uri, "wt") ?: throw IOException("Could not write $name")
        out.use(write)
    }

    /** A transparent [width] by [height] bitmap with [source] drawn into [bounds]. */
    private fun render(
        source: Bitmap,
        width: Int,
        height: Int,
        bounds: RectF,
        paint: Paint = smoothBitmapPaint()
    ): Bitmap = createBitmap(width, height).also { Canvas(it).drawBitmap(source, null, bounds, paint) }

    /** Antialiased paint with bicubic filtering, for scaling pictures without jagged edges. */
    private fun smoothBitmapPaint() = Paint().apply {
        isAntiAlias = true
        isFilterBitmap = true
        isDither = true
    }

    /**
     * An Android VectorDrawable of the shape the alpha channel of [bitmap] draws.
     * [coordinateScale] is forwarded to [vectorPathData] for oversampled bitmaps.
     */
    private fun monochromeVectorXml(bitmap: Bitmap, coordinateScale: Float): String =
        """<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="${MONOCHROME_VIEWPORT}dp"
    android:height="${MONOCHROME_VIEWPORT}dp"
    android:viewportWidth="$MONOCHROME_VIEWPORT"
    android:viewportHeight="$MONOCHROME_VIEWPORT">
    <path
        android:fillColor="#FF000000"
        android:pathData="${vectorPathData(bitmap, coordinateScale)}" />
</vector>"""

    /**
     * Convert a bitmap's alpha channel to SVG/VectorDrawable path data using scanline spans.
     * Each row of opaque pixels (alpha > 127) is encoded as one or more horizontal rect commands.
     * [coordinateScale] maps bitmap pixel coordinates to viewport units (use 1f/oversampleFactor for oversampled bitmaps).
     */
    private fun vectorPathData(bitmap: Bitmap, coordinateScale: Float): String {
        val width = bitmap.width
        val height = bitmap.height
        val sb = StringBuilder()
        // Each row is scanned left-to-right; adjacent opaque pixels are merged into spans,
        // so the number of path commands equals the number of horizontal spans, not pixels
        for (y in 0 until height) {
            var spanStart = -1
            for (x in 0 until width) {
                val opaque = Color.alpha(bitmap[x, y]) > 127
                if (opaque && spanStart == -1) {
                    spanStart = x
                } else if (!opaque && spanStart != -1) {
                    val sx = spanStart * coordinateScale
                    val sy = y * coordinateScale
                    val sw = (x - spanStart) * coordinateScale
                    sb.append("M$sx,${sy}h${sw}v${coordinateScale}h-${sw}z")
                    spanStart = -1
                }
            }
            if (spanStart != -1) {
                val sx = spanStart * coordinateScale
                val sy = y * coordinateScale
                val sw = (width - spanStart) * coordinateScale
                sb.append("M$sx,${sy}h${sw}v${coordinateScale}h-${sw}z")
            }
        }
        return sb.toString()
    }

    private companion object {
        /** Folder the sets are written into, inside the one the user picks. */
        const val BRANDING_FOLDER = "morphe_branding"

        const val YOUTUBE_ICONS_FOLDER = "morphe_icons_youtube"
        const val MUSIC_ICONS_FOLDER = "morphe_icons_music"
        const val YOUTUBE_HEADER_FOLDER = "morphe_header_youtube"
        const val MUSIC_HEADER_FOLDER = "morphe_header_music"
        const val DRAWABLE_FOLDER = "drawable"

        const val BACKGROUND_FILE = "morphe_adaptive_background_custom.png"
        const val FOREGROUND_FILE = "morphe_adaptive_foreground_custom.png"
        const val NOTIFICATION_FILE = "morphe_notification_icon_custom.png"
        const val MONOCHROME_FILE = "morphe_adaptive_monochrome_custom.xml"

        const val MONOCHROME_VIEWPORT = 108
        const val MONOCHROME_OVERSAMPLE = 16

        // Folder of each screen density, with the side of the image in it
        val LAYER_DENSITIES = listOf(
            "mipmap-mdpi" to 108,
            "mipmap-hdpi" to 162,
            "mipmap-xhdpi" to 216,
            "mipmap-xxhdpi" to 324,
            "mipmap-xxxhdpi" to 432
        )
        val NOTIFICATION_DENSITIES = listOf(
            "drawable-mdpi" to 24,
            "drawable-hdpi" to 36,
            "drawable-xhdpi" to 48,
            "drawable-xxhdpi" to 72,
            "drawable-xxxhdpi" to 96
        )
        val HEADER_DENSITIES = listOf(
            Triple("drawable-hdpi", 194, 72),
            Triple("drawable-xhdpi", 258, 96),
            Triple("drawable-xxhdpi", 387, 144),
            Triple("drawable-xxxhdpi", 516, 192)
        )
    }
}
