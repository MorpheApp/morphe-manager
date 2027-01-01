/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.installer

import android.app.Application
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

private const val DHIZUKU = "com.rosan.dhizuku"

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DhizukuEnvironmentTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val environment = DhizukuEnvironment(app)

    @Test
    fun `a device without Dhizuku has nothing to open or ask`() {
        assertNull(environment.packageName())
        assertEquals(DhizukuStatus(false, false, false, null), environment.status())
        assertFalse(environment.requestPermission())
        assertFalse(environment.launchManager())
    }

    @Test
    fun `Dhizuku that is not the device owner is installed but not active`() {
        shadowOf(app.packageManager).installPackage(PackageInfo().apply { packageName = DHIZUKU })

        assertEquals(DhizukuStatus(true, false, false, DHIZUKU), environment.status())
        assertFalse(environment.requestPermission())
    }

    @Test
    fun `an uninstall without Dhizuku fails instead of crashing`() {
        val error = assertFailsWith<PrivilegedPackageInstaller.InstallerOperationException> {
            runBlocking { DhizukuInstaller(app).uninstall("com.example") }
        }
        assertEquals(PackageInstaller.STATUS_FAILURE, error.status)
    }
}
