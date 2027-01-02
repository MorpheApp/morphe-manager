/*
 * Copyright 2027 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.work.Configuration
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import app.morphe.manager.R
import app.morphe.manager.domain.apk.SelectedApp
import app.morphe.manager.domain.worker.PatcherWorker
import app.morphe.manager.domain.worker.WorkerRepository
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.ui.model.SourceLink
import app.morphe.manager.ui.model.navigation.PatcherInput
import app.morphe.manager.ui.model.navigation.Screen
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.koin.core.parameter.parametersOf
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** What the rest of the app can do to a run of the patcher going on, on its real dependencies. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class RunUnderWayTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val koin = appDependencies(app)

    private val navigator = Navigator(SavedStateHandle())
    private val home by lazy { koin.get<HomeViewModel> { parametersOf(navigator) } }

    private val run = Screen.Patcher(
        PatcherInput(
            selectedApp = SelectedApp.Local("com.example.app", "1.0.0", file = File("app.apk"), temporary = false),
            selectedPatches = mapOf(0 to setOf("Patch")),
            options = emptyMap(),
            selectedByHand = false,
            sourceScope = setOf(0)
        )
    )

    /** Has the patcher be at work on an app, as far as the system tells. */
    private fun patchSomething() {
        // Held back, so it never gets to run without what a real run is given
        val work = OneTimeWorkRequest.Builder(ListenableWorker::class.java).setInitialDelay(1, TimeUnit.HOURS).build()
        WorkManager.getInstance(app)
            .enqueueUniqueWork(PatcherWorker::class.java.simpleName, ExistingWorkPolicy.REPLACE, work)
            .result.get()
    }

    private fun assertOpen(vararg screens: Screen) = assertEquals(screens.toList(), navigator.screens.toList())

    @BeforeTest
    fun setUp() {
        // Names the architecture the patcher runs on, which the test environment leaves out
        app.applicationInfo.nativeLibraryDir = "/data/app/lib/arm64"
        // One for the whole process, which outlives each of the tests
        if (!WorkManager.isInitialized()) WorkManager.initialize(app, Configuration.Builder().build())
    }

    @AfterTest
    fun cleanUp() {
        WorkManager.getInstance(app).cancelAllWork().result.get()
        koin.close()
    }

    @Test
    fun `a link opens over the run rather than in its place`() {
        val link = SourceLink("https://github.com/owner/repo", "Source")
        navigator.open(run)

        home.openSourceLink(link)

        assertOpen(Screen.Home, run, Screen.LinkedSource(link))
    }

    @Test
    fun `no other run is set up while one goes on`() {
        val messages = koin.get<UserMessages>().apply { attach() }
        patchSomething()
        navigator.open(run)

        home.patchFlow.startForAnyApp("Any app")
        runMain(10.seconds) { messages.playing.value != null }

        assertEquals(app.getString(R.string.patcher_in_progress), messages.playing.value?.text?.invoke(app))
        assertOpen(Screen.Home, run)
    }

    @Test
    fun `a run is set up over the screen of one that is over`() {
        navigator.open(run)

        home.patchFlow.startForAnyApp("Any app")
        runMain(10.seconds) { navigator.screens.last() != run }

        assertOpen(Screen.Home, run, Screen.ApkFile())
    }

    @Test
    fun `the patcher is at work until its run is over`() = runBlocking {
        val workers = koin.get<WorkerRepository>()
        assertEquals(false, workers.isActive<PatcherWorker>())

        patchSomething()
        assertTrue(workers.isActive<PatcherWorker>())

        WorkManager.getInstance(app).cancelUniqueWork(PatcherWorker::class.java.simpleName).result.get()
        assertEquals(false, workers.isActive<PatcherWorker>())
    }
}
