/*
 * Copyright 2027 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.apk

import android.app.Application
import app.morphe.manager.data.room.AppDatabase
import app.morphe.manager.di.startAppKoin
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertSame

/** What is kept of a lookup, as a page opens with the icons it can have without another one. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AppDataResolverTest {
    private val app = RuntimeEnvironment.getApplication()
    private val koin = startAppKoin(app)
    private val resolver = koin.get<AppDataResolver>()

    @AfterTest
    fun cleanUp() {
        koin.get<AppDatabase>().close()
        stopKoin()
    }

    @Test
    fun `an app is known from a lookup until something about it changes`() {
        assertNull(resolver.known(app.packageName))

        val found = runBlocking { resolver.resolveAppData(app.packageName) }
        assertSame(found, resolver.known(app.packageName))
        // Its saved APK can look another way than the install
        assertNull(resolver.known(app.packageName, AppDataSource.PATCHED_APK))

        resolver.invalidate(app.packageName)
        assertNull(resolver.known(app.packageName))
    }
}
