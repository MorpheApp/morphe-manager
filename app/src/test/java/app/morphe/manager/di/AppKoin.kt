/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.di

import android.app.Application
import org.koin.android.ext.koin.androidContext
import org.koin.core.Koin
import org.koin.core.context.startKoin

/** Starts Koin with what the app itself is built from, for a test of parts too many to put together by hand. */
fun startAppKoin(app: Application): Koin = startKoin {
    androidContext(app)
    modules(httpModule, preferencesModule, repositoryModule, serviceModule, managerModule, databaseModule)
}.koin
