/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 *
 * Original hard forked code:
 * https://github.com/Jman-Github/Universal-ReVanced-Manager/blob/597b3173a004f5a9aae54326046dd7fd4c5b7777/app/src/main/java/app/revanced/manager/di/ViewModelModule.kt
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.manager.di

import app.morphe.manager.domain.bundles.AppVersionCatalog
import app.morphe.manager.ui.viewmodel.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.android.ext.koin.androidApplication
import org.koin.core.module.dsl.factoryOf
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.core.parameter.parametersOf
import org.koin.dsl.module

val viewModelModule = module {
    viewModelOf(::MainViewModel)
    viewModel { [navigator: Navigator] ->
        // The parts of the home screen live as long as its view model, which closes their scope
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val apps = get<HomeApps> { parametersOf(scope) }
        val versionCatalog = get<AppVersionCatalog>()
        HomeViewModel(
            scope = scope,
            navigator = navigator,
            apps = apps,
            sources = get { parametersOf(scope, navigator, apps) },
            sourceList = get { parametersOf(scope) },
            patchFlow = get { parametersOf(scope, navigator, versionCatalog.loadedVersions) },
            app = androidApplication(),
            messages = get(),
            patchBundleRepository = get(),
            installedAppRepository = get(),
            managerUpdateRepository = get(),
            prefs = get(),
            pm = get(),
            batchPatchCoordinator = get(),
            versionCatalog = versionCatalog,
            batchUninstaller = get(),
            networkInfo = get()
        )
    }
    viewModelOf(::ThemeSettingsViewModel)
    viewModelOf(::SettingsViewModel)
    viewModelOf(::AccessTokensViewModel)
    viewModelOf(::PatcherViewModel)
    viewModelOf(::BatchPatcherViewModel)
    viewModelOf(::InstalledAppsViewModel)
    viewModelOf(::InstallViewModel)
    viewModelOf(::InstallerChoiceViewModel)
    viewModelOf(::ShizukuViewModel)
    viewModelOf(::UpdateViewModel)
    viewModelOf(::ImportExportViewModel)
    viewModelOf(::AppSigningKeyViewModel)
    viewModelOf(::AboutViewModel)
    viewModelOf(::InstalledAppInfoViewModel)
    viewModelOf(::PatchOptionsViewModel)
    viewModelOf(::StorageManagementViewModel)
    viewModelOf(::SourceAppsViewModel)
    viewModelOf(::SourcePatchesViewModel)
    viewModelOf(::AddSourceViewModel)
    viewModelOf(::LinkedSourceViewModel)
    viewModelOf(::SourceFileViewModel)
    viewModelOf(::AppPatchSourcesViewModel)
    viewModelOf(::AppliedPatchesViewModel)
    viewModelOf(::ChangelogViewModel)
    viewModelOf(::AppLinksViewModel)
    viewModelOf(::IconCreatorViewModel)
    viewModelOf(::HeaderCreatorViewModel)
    viewModelOf(::PatchedApksViewModel)
    viewModelOf(::OriginalApksViewModel)
    // One of its own for each screen that edits a selection, as it holds that screen's panel
    factoryOf(::SelectionPanelController)
    // Owned by the home view model, see its definition for what each is handed
    factoryOf(::HomeApps)
    factoryOf(::HomeSources)
    factoryOf(::HomeSourceList)
    factoryOf(::PatchFlow)
    factoryOf(::PatchFlowApks)
}
