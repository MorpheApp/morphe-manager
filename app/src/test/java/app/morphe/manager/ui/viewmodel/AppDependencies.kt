/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.room.Room
import app.morphe.manager.data.room.AppDatabase
import app.morphe.manager.di.databaseModule
import app.morphe.manager.di.httpModule
import app.morphe.manager.di.managerModule
import app.morphe.manager.di.preferencesModule
import app.morphe.manager.di.repositoryModule
import app.morphe.manager.di.serviceModule
import app.morphe.manager.di.viewModelModule
import app.morphe.manager.di.workerModule
import org.koin.android.ext.koin.androidContext
import org.koin.core.Koin
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.robolectric.Shadows.shadowOf
import kotlin.time.Duration
import kotlin.time.TimeSource

/** The dependencies [app] runs on, over a database kept in memory. */
internal fun appDependencies(app: Application): Koin = koinApplication {
    allowOverride(true)
    androidContext(app)
    modules(
        httpModule, preferencesModule, repositoryModule, serviceModule, managerModule, workerModule,
        viewModelModule, databaseModule,
        module { single { Room.inMemoryDatabaseBuilder(get<Context>(), AppDatabase::class.java).build() } }
    )
}.koin

/** Runs the main thread for [timeout], or until [done]. */
internal fun runMain(timeout: Duration, done: () -> Boolean) {
    val start = TimeSource.Monotonic.markNow()
    while (!done() && start.elapsedNow() < timeout) {
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(10)
    }
}
