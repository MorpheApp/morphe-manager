/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.apk

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import app.morphe.manager.data.platform.Filesystem
import app.morphe.manager.data.room.AppDatabase
import app.morphe.manager.data.room.apps.installed.InstallType
import app.morphe.manager.data.room.apps.installed.InstalledApp
import app.morphe.manager.di.startAppKoin
import app.morphe.manager.domain.manager.SigningKeyFixture
import app.morphe.manager.util.sha256Fingerprint
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** An app listed wrongly is one the user uninstalls for a key it never needed. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SignedInstallsTest {
    private val app = RuntimeEnvironment.getApplication()
    private val koin = startAppKoin(app)

    @BeforeTest
    fun createKey() = koin.get<Filesystem>().keystoreFile.writeBytes(key.keystore)

    @AfterTest
    fun cleanUp() {
        koin.get<AppDatabase>().close()
        stopKoin()
    }

    private fun install(packageName: String, certificate: ByteArray = OTHER_CERTIFICATE, installer: String = STORE) {
        val info = PackageInfo().apply {
            this.packageName = packageName
            versionName = VERSION
            applicationInfo = ApplicationInfo().apply {
                this.packageName = packageName
                nonLocalizedLabel = "Label of $packageName"
            }
            signingInfo = Shadow.newInstanceOf(SigningInfo::class.java).also {
                shadowOf(it).setSignatures(arrayOf(Signature(certificate)))
            }
        }
        shadowOf(app.packageManager).apply {
            installPackage(info)
            setInstallSourceInfo(packageName, installer, installer)
        }
    }

    private fun record(packageName: String, installType: InstallType) = runBlocking {
        koin.get<AppDatabase>().installedAppDao()
            .upsertApp(
                InstalledApp(packageName, packageName, VERSION, installType, appLabel = "Record of $packageName")
            )
    }

    private fun installs() = runBlocking { koin.get<LocalApkSources>().signedInstalls() }.associateBy { it.packageName }

    @Test
    fun `an app signed with the key is found without a record`() {
        install("patched", certificate = key.certificate)

        val install = SignedInstall(
            packageName = "patched",
            name = "Label of patched",
            isTracked = false,
            certificates = setOf(key.certificate.sha256Fingerprint())
        )
        assertEquals(mapOf("patched" to install), installs())
    }

    @Test
    fun `an app patched with another key is found by its record or its installer`() {
        install("recorded")
        record("recorded", InstallType.DEFAULT)
        install("elsewhere", installer = "app.revanced.manager")

        val installs = installs()

        assertEquals(setOf("recorded", "elsewhere"), installs.keys)
        assertEquals("Record of recorded", installs.getValue("recorded").name)
        assertEquals(setOf(OTHER_CERTIFICATE.sha256Fingerprint()), installs.getValue("recorded").certificates)
    }

    @Test
    fun `an app that needs no key is left out`() {
        install("stock")
        install("mounted")
        record("mounted", InstallType.MOUNT)
        install(app.packageName, installer = app.packageName)
        // One that updated itself is its own installer
        install("app.revanced.manager", installer = "app.revanced.manager")

        assertEquals(emptyMap(), installs())
    }

    private companion object {
        const val VERSION = "1.0"
        const val STORE = "com.android.vending"
        val OTHER_CERTIFICATE = "certificate".toByteArray()
        val key by lazy { SigningKeyFixture() }
    }
}
