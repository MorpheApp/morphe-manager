/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.app.Application
import android.content.pm.PackageInfo
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppIconFetcherTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    private val loader = ImageLoader.Builder(app)
        .components { add(AppIconFetcher.Factory(app)) }
        .build()

    private fun load(info: PackageInfo) = runBlocking {
        loader.execute(ImageRequest.Builder(app).data(info).memoryCacheKey(info.packageName).build())
    }

    @Test
    fun `an icon loaded once is taken from memory the next time`() {
        val info = app.packageManager.getPackageInfo(app.packageName, 0)
        val first = assertIs<SuccessResult>(load(info))
        assertEquals(DataSource.DISK, first.dataSource)
        assertEquals(AppIconPixels to AppIconPixels, first.image.width to first.image.height)

        assertEquals(DataSource.MEMORY_CACHE, assertIs<SuccessResult>(load(info)).dataSource)
    }

    @Test
    fun `a package without an application has no icon`() {
        assertIs<ErrorResult>(load(PackageInfo().apply { packageName = "com.example.app" }))
    }
}
