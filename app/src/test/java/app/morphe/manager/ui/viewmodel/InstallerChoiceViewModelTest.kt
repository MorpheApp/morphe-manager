/*
 * Copyright 2027 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import android.app.Application
import app.morphe.manager.domain.installer.InstallerManager
import app.morphe.manager.domain.manager.AfterPatching
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.notification.OngoingContent
import app.morphe.manager.service.ForegroundHost
import app.morphe.manager.service.ForegroundWork
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

/** What the page to pick an installer on has to show as it opens, on its real dependencies. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class InstallerChoiceViewModelTest {
    private val koin = appDependencies(RuntimeEnvironment.getApplication())
    private val installerManager = koin.get<InstallerManager>()

    @AfterTest
    fun cleanUp() = koin.close()

    @Test
    fun `the page opens with the installers read before`() = runBlocking {
        assertNull(koin.get<InstallerChoiceViewModel>().state.value)

        val installers = installerManager.preferredEntries.first()

        val state = assertNotNull(koin.get<InstallerChoiceViewModel>().state.value)
        assertEquals(installers, state.installers)
        assertEquals(InstallerManager.Token.Internal, state.picked)
    }

    @Test
    fun `the installation settings open with the installers read before`() = runBlocking {
        // Robolectric names none, and the settings ask what ABI the app runs as
        RuntimeEnvironment.getApplication().applicationInfo.nativeLibraryDir = "lib/arm64"
        val installers = installerManager.preferredEntries.first()

        assertEquals(installers, koin.get<SettingsViewModel>().installerEntries.value)
    }

    @Test
    fun `an install asks for an installer with the installers read`() {
        // Robolectric connects a service without its name, which the real host needs
        koin.declare(ForegroundWork(object : ForegroundHost {
            override fun show(content: OngoingContent) = Unit
            override fun release() = Unit
        }))
        runBlocking { koin.get<PreferencesManager>().afterPatching.update(AfterPatching.ASK_INSTALLER) }
        val install = koin.get<InstallViewModel>()

        install.install(File("patched.apk"), "com.example.app", onPersistApp = { _, _ -> true })
        runMain(10.seconds) { install.installerChoiceFor != null }

        assertEquals("com.example.app", install.installerChoiceFor)
        assertNotNull(installerManager.knownEntries)
    }
}
