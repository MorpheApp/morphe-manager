/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.app.Application
import android.content.pm.PackageInfo
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.request.ImageRequest
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals

/** What stands in for an app's icon, so its slot is never blank and never pays for a needless one. */
@OptIn(DelicateCoilApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SimpleAppIconTest {
    @get:Rule
    val rule = createComposeRule()

    private val app: Application = RuntimeEnvironment.getApplication()
    private val loader = ImageLoader.Builder(app)
        .components { add(AppIconFetcher.Factory(app)) }
        .build()

    /** The loading flag of each fallback composed, those of the first composition apart. */
    private val fallbacks = mutableListOf<Boolean>()
    private var firstFallbacks: List<Boolean>? = null

    @Before
    fun useLoader() = SingletonImageLoader.setUnsafe(loader)

    @After
    fun dropLoader() = SingletonImageLoader.reset()

    private fun show(info: PackageInfo) {
        rule.setContent {
            SimpleAppIcon(info, contentDescription = null, Modifier.size(48.dp)) { fallbacks += it }
            firstFallbacks = firstFallbacks ?: fallbacks.toList()
        }
        rule.waitForIdle()
    }

    @Test
    fun `an icon still to load has its fallback from the first frame`() {
        show(app.packageManager.getPackageInfo(app.packageName, 0))
        assertEquals(listOf(true), firstFallbacks)
    }

    @Test
    fun `an icon in memory goes without one`() {
        val info = app.packageManager.getPackageInfo(app.packageName, 0)
        val key = "${info.packageName}:${info.versionName}:${info.applicationInfo?.sourceDir}"
        runBlocking { loader.execute(ImageRequest.Builder(app).data(info).memoryCacheKey(key).build()) }

        show(info)
        assertEquals(emptyList(), fallbacks)
    }

    @Test
    fun `an icon that cannot be read leaves the fallback in place`() {
        show(PackageInfo().apply { packageName = "com.example.app" })
        rule.waitUntil { fallbacks.lastOrNull() == false }
    }
}
