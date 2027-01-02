/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.installer

import android.app.Application
import android.content.pm.PackageInfo
import androidx.test.core.app.ApplicationProvider
import app.morphe.manager.domain.installer.InstallerManager.Token
import app.morphe.manager.ui.viewmodel.appDependencies
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SilentUninstallTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val installerManager: InstallerManager = appDependencies(app).get()

    private fun silentUninstall(token: Token) = runBlocking { installerManager.silentUninstallThrough(token) }

    @Test
    fun `only Shizuku and Dhizuku uninstall through a privileged service`() {
        listOf(Token.Internal, Token.PlayStore, Token.Root, Token.RootPlayStore, Token.None).forEach {
            assertNull(silentUninstall(it))
        }
    }

    @Test
    fun `a service that can't be used is passed over`() {
        listOf("com.rosan.dhizuku", "moe.shizuku.privileged.api").forEach {
            shadowOf(app.packageManager).installPackage(PackageInfo().apply { packageName = it })
        }

        listOf(Token.Shizuku, Token.ShizukuPlayStore, Token.Dhizuku).forEach { assertNull(silentUninstall(it)) }
    }
}
