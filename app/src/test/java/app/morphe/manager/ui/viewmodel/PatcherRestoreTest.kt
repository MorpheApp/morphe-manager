/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Looper
import android.os.ParcelUuid
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.work.Configuration
import androidx.work.WorkManager
import app.morphe.manager.data.room.AppDatabase
import app.morphe.manager.di.databaseModule
import app.morphe.manager.di.httpModule
import app.morphe.manager.di.managerModule
import app.morphe.manager.di.preferencesModule
import app.morphe.manager.di.repositoryModule
import app.morphe.manager.di.serviceModule
import app.morphe.manager.di.viewModelModule
import app.morphe.manager.di.workerModule
import app.morphe.manager.domain.apk.SelectedApp
import app.morphe.manager.domain.repository.PatchBundleRepository
import app.morphe.manager.domain.repository.PatchBundleRepository.Companion.DEFAULT_SOURCE_UID
import app.morphe.manager.ui.model.navigation.PatcherInput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.koin.android.ext.koin.androidContext
import org.koin.core.parameter.parametersOf
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** The patcher opened again on a run that finished before its process was ended, on its real dependencies. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PatcherRestoreTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    private val koin = koinApplication {
        allowOverride(true)
        androidContext(app)
        modules(
            httpModule, preferencesModule, repositoryModule, serviceModule, managerModule, workerModule,
            viewModelModule, databaseModule,
            module { single { Room.inMemoryDatabaseBuilder(get<Context>(), AppDatabase::class.java).build() } }
        )
    }.koin

    private val repository: PatchBundleRepository = koin.get()

    private val input = PatcherInput(
        selectedApp = SelectedApp.Local("com.example.app", "1.0.0", file = File("app.apk"), temporary = false),
        selectedPatches = mapOf(DEFAULT_SOURCE_UID to setOf("Patch")),
        options = emptyMap(),
        selectedByHand = false,
        sourceScope = setOf(DEFAULT_SOURCE_UID)
    )

    // What a run that came out well leaves for the next process
    private val savedState = SavedStateHandle(
        mapOf(
            "patcher_worker_id" to ParcelUuid(UUID.randomUUID()),
            "patch_progress" to Bundle().apply {
                putBoolean("succeeded", true)
                putBoolean("success_screen", true)
            }
        )
    )

    /** Runs the main thread for [timeout], or until [done]. */
    private fun runMain(timeout: Duration, done: () -> Boolean) {
        val start = TimeSource.Monotonic.markNow()
        while (!done() && start.elapsedNow() < timeout) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    @BeforeTest
    fun setUp() = WorkManager.initialize(app, Configuration.Builder().build())

    @AfterTest
    fun cleanUp() = koin.close()

    @Test
    fun `a result opened before the sources are read names them once they are`() = runBlocking {
        val patcher = koin.get<PatcherViewModel> { parametersOf(input, koin.get<InstallViewModel>(), savedState) }
        val sources = async(Dispatchers.Default) { patcher.patchSources.first { it.isNotEmpty() } }
        runMain(500.milliseconds) { sources.isCompleted }
        assertFalse(sources.isCompleted)

        repository.reload()
        runMain(10.seconds) { sources.isCompleted }
        assertTrue(sources.isCompleted)

        assertEquals(repository.awaitSnapshot().sources.map { it.displayTitle }, sources.await().map { it.name })
    }
}
