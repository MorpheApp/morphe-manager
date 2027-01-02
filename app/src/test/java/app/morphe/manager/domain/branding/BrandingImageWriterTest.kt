/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.branding

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.RectF
import android.net.Uri
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import app.morphe.manager.util.KnownApps
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BrandingImageWriterTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val writer = BrandingImageWriter(RuntimeEnvironment.getApplication())
    private val picture = createBitmap(10, 10).apply { eraseColor(Color.RED) }

    private fun icon(cutOut: Boolean) = AdaptiveIcon(
        picture = picture,
        backgroundColor = Color.BLUE,
        layerBounds = { side -> RectF(0f, 0f, side / 2f, side.toFloat()) },
        notificationBounds = if (cutOut) { side -> RectF(0f, 0f, side.toFloat(), side.toFloat()) } else null
    )

    private fun writeIcon(folder: File = temp.root, packageName: String = KnownApps.YOUTUBE, cutOut: Boolean = true) =
        runBlocking { writer.writeIcon(Uri.fromFile(folder), packageName, icon(cutOut)) }

    private fun filesIn(folder: File) =
        folder.walk().filter { it.isFile }.map { it.relativeTo(folder).invariantSeparatorsPath }.toSet()

    // Not decodeFile, which holds the file open on a host, and Windows then keeps the folder
    private fun read(file: File): Bitmap = file.readBytes().let { BitmapFactory.decodeByteArray(it, 0, it.size) }

    @Test
    fun `an icon is written for every density where it was placed`() {
        val path = File(writeIcon()!!)

        assertEquals(temp.root.resolve("morphe_branding/morphe_icons_youtube"), path)
        assertEquals(16, filesIn(path).size)
        val foreground = read(path.resolve("mipmap-xxxhdpi/morphe_adaptive_foreground_custom.png"))
        assertEquals(432, foreground.width)
        assertEquals(Color.RED, foreground[100, 200])
        assertEquals(Color.TRANSPARENT, foreground[400, 200])
        assertEquals(Color.BLUE, read(path.resolve("mipmap-mdpi/morphe_adaptive_background_custom.png"))[50, 50])
        assertEquals(Color.WHITE, read(path.resolve("drawable-mdpi/morphe_notification_icon_custom.png"))[12, 12])
        assertTrue("M0.0,0.0h54.0v0.0625h-54.0z" in path.resolve("drawable/morphe_adaptive_monochrome_custom.xml").readText())
    }

    @Test
    fun `an opaque picture leaves no icons cut from the one before it`() {
        writeIcon(cutOut = true)
        val path = File(writeIcon(cutOut = false)!!)

        assertEquals(10, filesIn(path).size)
        assertTrue(filesIn(path).all { it.startsWith("mipmap-") })
    }

    @Test
    fun `a picked branding folder is used as it is and kept out of the gallery`() {
        val branding = temp.newFolder("morphe_branding")
        val path = writeIcon(folder = branding, packageName = KnownApps.YOUTUBE_MUSIC)

        assertEquals(branding.resolve("morphe_icons_music").path, path?.let(::File)?.path)
        assertTrue(branding.resolve(".nomedia").exists())
    }

    @Test
    fun `headers are written for every density under the name of their theme`() {
        val headers = HeaderImage.Theme.entries.map { theme ->
            HeaderImage(theme, picture) { width, height -> RectF(0f, 0f, width.toFloat(), height.toFloat()) }
        }
        val path = runBlocking { writer.writeHeaders(Uri.fromFile(temp.root), KnownApps.YOUTUBE, headers) }!!

        assertEquals(8, filesIn(File(path)).size)
        val header = read(File(path, "drawable-hdpi/morphe_header_custom_dark.png"))
        assertEquals(194 to 72, header.width to header.height)
    }

    @Test
    fun `a folder that cannot be written fails the whole set`() {
        assertNull(writeIcon(folder = temp.newFile("not_a_folder")))
    }
}
