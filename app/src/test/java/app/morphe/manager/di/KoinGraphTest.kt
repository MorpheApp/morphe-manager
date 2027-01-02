/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.di

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.work.WorkerParameters
import app.morphe.manager.patcher.runtime.PatcherProcesses
import app.morphe.manager.service.ForegroundHost
import app.morphe.manager.ui.model.ChangelogRequest
import app.morphe.manager.ui.model.SourceLink
import app.morphe.manager.ui.model.navigation.PatcherInput
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.ui.viewmodel.AppLinksViewModel
import app.morphe.manager.ui.viewmodel.AppPatchSourcesViewModel
import app.morphe.manager.ui.viewmodel.AppliedPatchesViewModel
import app.morphe.manager.ui.viewmodel.BatchPatcherViewModel
import app.morphe.manager.ui.viewmodel.ChangelogViewModel
import app.morphe.manager.ui.viewmodel.HeaderCreatorViewModel
import app.morphe.manager.ui.viewmodel.HomeApps
import app.morphe.manager.ui.viewmodel.HomeSourceList
import app.morphe.manager.ui.viewmodel.HomeSources
import app.morphe.manager.ui.viewmodel.HomeViewModel
import app.morphe.manager.ui.viewmodel.IconCreatorViewModel
import app.morphe.manager.ui.viewmodel.InstalledAppInfoViewModel
import app.morphe.manager.ui.viewmodel.LinkedSourceViewModel
import app.morphe.manager.ui.viewmodel.Navigator
import app.morphe.manager.ui.viewmodel.PatchFlow
import app.morphe.manager.ui.viewmodel.PatcherViewModel
import app.morphe.manager.ui.viewmodel.SourceAppsViewModel
import app.morphe.manager.ui.viewmodel.SourceFileViewModel
import app.morphe.manager.ui.viewmodel.SourcePatchesViewModel
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonConfiguration
import kotlinx.serialization.modules.SerializersModule
import okhttp3.OkHttpClient
import org.koin.core.annotation.KoinExperimentalAPI
import org.koin.dsl.module
import org.koin.test.verify.definition
import org.koin.test.verify.injectedParameters
import org.koin.test.verify.verify
import kotlin.test.Test

/**
 * Every definition the app starts can be built: each constructor parameter has a definition, or
 * is handed in where the object is created. A gap here compiles fine and fails only at runtime,
 * on the screen that first asks for the object.
 */
@OptIn(KoinExperimentalAPI::class)
class KoinGraphTest {
    @Test
    fun `every definition can be built`() {
        module {
            includes(
                httpModule,
                preferencesModule,
                repositoryModule,
                serviceModule,
                managerModule,
                workerModule,
                viewModelModule,
                databaseModule
            )
        }.verify(
            extraTypes = listOf(
                // Provided by androidContext() when the app starts
                Application::class,
                Context::class,
                // Handed to each worker by WorkManager, and to each view model by koinViewModel
                WorkerParameters::class,
                SavedStateHandle::class,
                // Parameters of library constructors the definitions call with values of their own
                HttpClientEngine::class,
                HttpClientConfig::class,
                OkHttpClient.Builder::class,
                JsonConfiguration::class,
                SerializersModule::class,
                ForegroundHost::class
            ),
            // What the places creating these hand in with parametersOf
            injections = injectedParameters(
                definition<HomeViewModel>(CoroutineScope::class, Navigator::class),
                definition<HomeApps>(CoroutineScope::class),
                definition<HomeSources>(CoroutineScope::class, Navigator::class),
                definition<HomeSourceList>(CoroutineScope::class),
                definition<PatchFlow>(CoroutineScope::class, Navigator::class, StateFlow::class),
                definition<PatcherViewModel>(PatcherInput::class),
                definition<BatchPatcherViewModel>(Navigator::class, Screen.BatchPatcher::class),
                definition<InstalledAppInfoViewModel>(String::class),
                definition<AppliedPatchesViewModel>(String::class),
                definition<AppLinksViewModel>(String::class),
                definition<ChangelogViewModel>(ChangelogRequest::class),
                definition<IconCreatorViewModel>(String::class),
                definition<HeaderCreatorViewModel>(String::class),
                definition<SourceAppsViewModel>(Int::class),
                definition<SourcePatchesViewModel>(Int::class),
                definition<AppPatchSourcesViewModel>(Set::class),
                definition<LinkedSourceViewModel>(SourceLink::class),
                definition<SourceFileViewModel>(Uri::class),
                definition<PatcherProcesses>(Function1::class)
            )
        )
    }
}
