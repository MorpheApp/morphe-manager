/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.notification

import android.app.Application
import android.app.NotificationManager
import app.morphe.manager.BuildConfig
import app.morphe.manager.MainActivity
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class UpdateNotificationsTest {
    private val context = RuntimeEnvironment.getApplication()
    private val shown = shadowOf(context.getSystemService(NotificationManager::class.java))
    private val notifications = UpdateNotifications(context)

    @Test
    fun `each update notification is taken down on its own`() {
        notifications.showManagerUpdateNotification("9.9.9")
        notifications.showBundleUpdateNotification("9.9.9")
        assertEquals(2, shown.size())

        notifications.cancelManagerUpdate()
        assertEquals(1, shown.size())

        notifications.cancelBundleUpdate()
        assertEquals(0, shown.size())
    }

    @Test
    fun `the changelog of a manager update is opened with the version it updates`() {
        notifications.showManagerUpdateNotification("9.9.9")

        val intent = shadowOf(shown.allNotifications.single().actions.single().actionIntent).savedIntent
        assertEquals(MainActivity.ACTION_SHOW_MANAGER_CHANGELOG, intent.action)
        assertEquals(BuildConfig.VERSION_NAME, intent.getStringExtra(MainActivity.EXTRA_UPDATE_FROM_VERSION))
    }
}
