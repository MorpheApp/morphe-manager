/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import app.morphe.manager.data.room.AppDatabase
import app.morphe.manager.data.room.apps.installed.InstallType
import app.morphe.manager.data.room.apps.installed.SelectionPayload
import app.morphe.manager.data.room.apps.installed.InstalledApp
import app.morphe.manager.domain.repository.PatchBundleRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.koin.core.parameter.parametersOf
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** What the page of a patched app has to show as it opens, on its real dependencies. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class InstalledAppInfoViewModelTest {
    private val context = RuntimeEnvironment.getApplication()
    private val koin = appDependencies(context)
    private val homeScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val homeApps = koin.get<HomeApps> { parametersOf(homeScope) }

    // Renamed by patching, so its card goes by another package than the install
    private val app = InstalledApp(
        currentPackageName = "app.renamed",
        originalPackageName = "com.example.app",
        version = "1.0.0",
        installType = InstallType.DEFAULT,
        selectionPayload = SelectionPayload(
            listOf(SelectionPayload.BundleSelection(7, listOf("Patch"), bundleName = "Source", bundleVersion = "2.0.0"))
        ),
        appLabel = "Example"
    )

    private fun openPage() = koin.get<InstalledAppInfoViewModel> {
        parametersOf(app.currentPackageName, homeApps, koin.get<InstallViewModel>())
    }

    /** Puts [app] on the device as an APK holding the native [libraries]. */
    private fun install(vararg libraries: String) {
        val apk = context.cacheDir.resolve("base.apk")
        ZipOutputStream(apk.outputStream()).use { zip -> libraries.forEach { zip.putNextEntry(ZipEntry(it)) } }
        shadowOf(context.packageManager).installPackage(
            PackageInfo().apply {
                packageName = app.currentPackageName
                versionName = app.version
                applicationInfo = ApplicationInfo().apply {
                    packageName = app.currentPackageName
                    sourceDir = apk.path
                }
            }
        )
    }

    @BeforeTest
    fun setUp() = runBlocking { koin.get<AppDatabase>().installedAppDao().upsertApp(app) }

    @AfterTest
    fun cleanUp() {
        homeScope.cancel()
        koin.close()
    }

    @Test
    fun `a page opened from a card is filled before its state is read`() = runBlocking {
        koin.get<PatchBundleRepository>().reload()
        runMain(10.seconds) {
            homeApps.homeAppState.value?.installedCard(app.currentPackageName) != null && homeApps.inspected(app) != null
        }

        val page = openPage()

        assertFalse(page.isLoading)
        assertEquals(app, page.installedApp)
        assertEquals("Example", page.appLabel.value)
        assertEquals(mapOf(7 to setOf("Patch")), page.appliedPatches.value)
        assertEquals("Source (2.0.0)", page.bundlesUsedSummary.value)
        // Nothing is installed or saved in the test
        assertTrue(page.isAppDeleted)
        assertTrue(page.canRemoveRecord)
        assertFalse(page.hasOriginalApk)
    }

    @Test
    fun `the architectures of an installed app are there as its page opens`() = runBlocking {
        install("lib/arm64-v8a/libapp.so", "lib/x86_64/libapp.so")
        koin.get<PatchBundleRepository>().reload()
        runMain(10.seconds) {
            homeApps.homeAppState.value?.installedCard(app.currentPackageName) != null && homeApps.inspected(app) != null
        }

        assertEquals(listOf("arm64-v8a", "x86_64"), openPage().installedApkAbis)
    }

    @Test
    fun `a page opened ahead of the home screen reads the app itself`() {
        val page = openPage()
        assertTrue(page.isLoading)
        assertNull(page.installedApp)

        runMain(10.seconds) { !page.isLoading }

        assertFalse(page.isLoading)
        assertEquals(app, page.installedApp)
    }
}
