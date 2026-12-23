/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.installer

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import androidx.room.Room
import app.morphe.manager.data.room.AppDatabase
import app.morphe.manager.domain.apk.ApkSignatureCache
import app.morphe.manager.domain.installer.InstallerManager.Token
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.util.APK_MIMETYPE
import app.morphe.manager.util.AppCoroutineScope
import app.morphe.manager.util.PM
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class InstallerEntriesTest {
    private val app = RuntimeEnvironment.getApplication()

    /** Installs an app that opens APK files with each of [activities], given as name to label. */
    private fun installApp(packageName: String, vararg activities: Pair<String, String>) {
        val packageManager = shadowOf(app.packageManager)
        packageManager.installPackage(PackageInfo().apply {
            this.packageName = packageName
            requestedPermissions = arrayOf(Manifest.permission.REQUEST_INSTALL_PACKAGES)
            applicationInfo = ApplicationInfo().also { it.packageName = packageName }
        })
        activities.forEach { (name, label) ->
            val activity = ActivityInfo().also {
                it.packageName = packageName
                it.name = packageName + name
                it.nonLocalizedLabel = label
                it.exported = true
            }
            packageManager.addOrUpdateActivity(activity)
            packageManager.addIntentFilterForActivity(
                ComponentName(activity.packageName, activity.name),
                IntentFilter(Intent.ACTION_VIEW).apply {
                    addCategory(Intent.CATEGORY_DEFAULT)
                    addDataScheme("content")
                    addDataType(APK_MIMETYPE)
                }
            )
        }
    }

    private fun otherApps(): List<Pair<String, String?>> {
        val prefs = PreferencesManager(app)
        val signatures = ApkSignatureCache(
            Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build(),
            AppCoroutineScope()
        )
        return InstallerManager(app, prefs, RootInstaller(app, PM(app, signatures), prefs), SessionInstaller(app))
            .listEntries(Token.Internal)
            .filter { it.token is Token.Component }
            .map { it.label to it.description }
    }

    @Test
    fun `every activity of an app that opens APK files is offered`() {
        installApp("com.example.manager", ".Scanner" to "Scanner", ".Installer" to "Install")

        assertEquals(
            listOf("Install" to "com.example.manager", "Scanner" to "com.example.manager"),
            otherApps()
        )
    }

    @Test
    fun `activities with the same label are told apart by their name`() {
        installApp("com.example.files", ".Open" to "Files", ".Install" to "Files")
        installApp("com.example.other", ".Install" to "Files")

        assertEquals(
            listOf(
                "Files" to "com.example.files/.Install",
                "Files" to "com.example.files/.Open",
                "Files" to "com.example.other"
            ),
            otherApps().sortedBy { it.second }
        )
    }
}
