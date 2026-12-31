/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 *
 * Original hard forked code:
 * https://github.com/Jman-Github/Universal-ReVanced-Manager/blob/597b3173a004f5a9aae54326046dd7fd4c5b7777/app/src/main/java/app/revanced/manager/di/ManagerModule.kt
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.manager.di

import app.morphe.manager.data.images.AvatarCache
import app.morphe.manager.data.images.PlayStoreIcons
import app.morphe.manager.domain.apk.ApkSignatureCache
import app.morphe.manager.domain.apk.DownloadedApkFinder
import app.morphe.manager.domain.apk.LocalApkSources
import app.morphe.manager.domain.apk.PM
import app.morphe.manager.domain.backup.AutoBackup
import app.morphe.manager.domain.backup.SettingsExporter
import app.morphe.manager.domain.batch.BatchPatchCoordinator
import app.morphe.manager.domain.batch.BatchPlanResolver
import app.morphe.manager.domain.branding.BrandingImageWriter
import app.morphe.manager.domain.bundles.AppPatchUpdateChecker
import app.morphe.manager.domain.bundles.AppVersionCatalog
import app.morphe.manager.domain.installer.ApkInstaller
import app.morphe.manager.domain.installer.BatchUninstaller
import app.morphe.manager.domain.installer.HiddenMountChecker
import app.morphe.manager.domain.installer.InstallerManager
import app.morphe.manager.domain.installer.RootInstaller
import app.morphe.manager.domain.installer.SessionInstaller
import app.morphe.manager.domain.links.AppLinksManager
import app.morphe.manager.domain.manager.*
import app.morphe.manager.domain.repository.PatchBundleRepository
import app.morphe.manager.domain.selection.RunPlanner
import app.morphe.manager.domain.selection.SavedPatchConfiguration
import app.morphe.manager.domain.translation.ContentTranslator
import app.morphe.manager.notification.UpdateNotificationDelivery
import app.morphe.manager.notification.UpdateNotifications
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.patcher.runtime.PatcherProcesses
import app.morphe.manager.patcher.runtime.jvm.JvmInstallation
import app.morphe.manager.service.ForegroundHoldService
import app.morphe.manager.service.ForegroundWork
import app.morphe.manager.ui.screen.games.MiniGameState
import app.morphe.manager.ui.screen.shared.ContentTranslation
import app.morphe.manager.util.AppCoroutineScope
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.singleOf
import org.koin.dsl.module

val managerModule = module {
    singleOf(::KeystoreManager)
    singleOf(::SettingsExporter)
    singleOf(::AutoBackup)
    singleOf(::ApkSignatureCache)
    singleOf(::PM)
    singleOf(::RootInstaller)
    singleOf(::HiddenMountChecker)
    singleOf(::SessionInstaller)
    singleOf(::InstallerManager)
    singleOf(::ApkInstaller)
    singleOf(::BatchUninstaller)
    singleOf(::PatchOptionsPreferencesManager)
    singleOf(::AppIconManager)
    singleOf(::UpdateNotifications)
    singleOf(::UpdateNotificationDelivery)
    singleOf(::DownloadUrlResolver)
    singleOf(::AppVersionCatalog)
    singleOf(::LocalApkSources)
    singleOf(::DownloadedApkFinder)
    singleOf(::SavedPatchConfiguration)
    singleOf(::RunPlanner)
    singleOf(::HomeAppButtonPreferences)
    singleOf(::SourceCategoryStore)
    singleOf(::AppCoroutineScope)
    singleOf(::AppPatchUpdateChecker)
    singleOf(::BatchPlanResolver)
    singleOf(::BatchPatchCoordinator)
    singleOf(::AvatarCache)
    singleOf(::BrandingImageWriter)
    singleOf(::PlayStoreIcons)
    singleOf(::ContentTranslator)
    singleOf(::ContentTranslation)
    singleOf(::AppLinksManager)
    singleOf(::UserMessages)
    singleOf(::JvmInstallation)
    single {
        PatcherProcesses(
            app = get(),
            fs = get(),
            installation = get(),
            scope = get(),
            jvmEnabled = get<PreferencesManager>().useJvmRuntime::get,
            enabledPatchFiles = { get<PatchBundleRepository>().awaitPatchFiles(enabledOnly = true).values.toList() }
        )
    }
    singleOf(::MiniGameState)
    single { ForegroundWork(ForegroundHoldService.Host(androidContext())) }
}
