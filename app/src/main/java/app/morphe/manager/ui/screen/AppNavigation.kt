/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen

import androidx.compose.animation.EnterExitState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.ViewModelStoreProvider
import androidx.lifecycle.viewmodel.compose.rememberViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.rememberViewModelStoreProvider
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import app.morphe.manager.R
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.ui.model.navigation.SettingsSubpage
import app.morphe.manager.ui.screen.games.MiniGamesScreen
import app.morphe.manager.ui.screen.home.*
import app.morphe.manager.ui.screen.patcher.*
import app.morphe.manager.ui.screen.settings.SettingsSubpageScreen
import app.morphe.manager.ui.screen.settings.advanced.AccessTokensScreen
import app.morphe.manager.ui.screen.settings.advanced.CustomBrandingScreen
import app.morphe.manager.ui.screen.settings.advanced.CustomHeaderScreen
import app.morphe.manager.ui.screen.settings.appearance.AppLanguageScreen
import app.morphe.manager.ui.screen.settings.appearance.BackgroundsScreen
import app.morphe.manager.ui.screen.settings.appearance.CardSwipesScreen
import app.morphe.manager.ui.screen.settings.appearance.LauncherIconScreen
import app.morphe.manager.ui.screen.settings.appearance.TranslationLanguageScreen
import app.morphe.manager.ui.screen.settings.appearance.UiScaleScreen
import app.morphe.manager.ui.screen.settings.system.AboutScreen
import app.morphe.manager.ui.screen.settings.system.AppSigningKeyScreen
import app.morphe.manager.ui.screen.settings.system.InstallerChoiceScreen
import app.morphe.manager.ui.screen.settings.system.InstallerFlowDialogs
import app.morphe.manager.ui.screen.settings.system.LicenseScreen
import app.morphe.manager.ui.screen.settings.system.LicensesScreen
import app.morphe.manager.ui.screen.settings.system.PatchSelectionsScreen
import app.morphe.manager.ui.screen.settings.system.PeopleScreen
import app.morphe.manager.ui.screen.settings.system.SavedApksScreen
import app.morphe.manager.ui.screen.settings.system.SavedPatchesScreen
import app.morphe.manager.ui.screen.settings.system.SettingsExportScreen
import app.morphe.manager.ui.screen.settings.system.SettingsImportScreen
import app.morphe.manager.ui.screen.settings.system.ShizukuStatusScreen
import app.morphe.manager.ui.screen.shared.CreatorGuideScreen
import app.morphe.manager.ui.screen.shared.FilePickerScreen
import app.morphe.manager.ui.screen.shared.HeaderCreatorScreen
import app.morphe.manager.ui.screen.shared.IconCreatorScreen
import app.morphe.manager.ui.screen.shared.LocalNavigator
import app.morphe.manager.ui.screen.shared.LocalPageSettled
import app.morphe.manager.ui.screen.shared.LocalWindowPane
import app.morphe.manager.ui.screen.shared.MainPage
import app.morphe.manager.ui.screen.shared.MoveToCategoryScreen
import app.morphe.manager.ui.screen.shared.getAsState
import app.morphe.manager.ui.screen.shared.keepsFocus
import app.morphe.manager.ui.screen.shared.rememberLatest
import app.morphe.manager.ui.screen.shared.rememberMainPagerState
import app.morphe.manager.ui.screen.shared.sharedViewModel
import app.morphe.manager.ui.screen.sources.AddSourceScreen
import app.morphe.manager.ui.screen.sources.ChangelogScreen
import app.morphe.manager.ui.screen.sources.LinkedSourceScreen
import app.morphe.manager.ui.screen.sources.SigningKeyScreen
import app.morphe.manager.ui.screen.sources.SourceAppsScreen
import app.morphe.manager.ui.screen.sources.SourceFileScreen
import app.morphe.manager.ui.screen.sources.SourcePatchesScreen
import app.morphe.manager.ui.viewmodel.BatchPatcherViewModel
import app.morphe.manager.ui.viewmodel.HomeViewModel
import app.morphe.manager.ui.viewmodel.InstallViewModel
import app.morphe.manager.ui.viewmodel.MainViewModel
import app.morphe.manager.ui.viewmodel.Navigator
import app.morphe.manager.ui.viewmodel.PatchFlow
import app.morphe.manager.ui.viewmodel.PatcherViewModel
import app.morphe.manager.ui.viewmodel.RunSetup
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/** Whether what is drawn here stands still, along with what that is a part of, see [LocalPageSettled]. */
@Composable
internal fun isPageSettled(): Boolean {
    val transition = LocalNavAnimatedContentScope.current.transition
    return LocalPageSettled.current &&
            transition.currentState == EnterExitState.Visible && transition.targetState == EnterExitState.Visible
}

/** Tells what a screen raises over itself whether that screen stands still, see [LocalPageSettled]. */
internal val PageSettledDecorator = NavEntryDecorator<Screen> { entry ->
    CompositionLocalProvider(LocalPageSettled provides isPageSettled()) { entry.Content() }
}

/** Has a remote find every screen as it left it, see [keepsFocus]. */
internal val PageFocusDecorator = NavEntryDecorator<Screen> { entry ->
    val focus = Modifier.keepsFocus(shown = LocalPageSettled.current, beside = LocalWindowPane.current?.openedBeside)
    Box(modifier = Modifier.fillMaxSize().then(focus)) { entry.Content() }
}

/**
 * The screens the [Navigator] of [mainViewModel] has open, the last one on display.
 *
 * @param tour What the main screen and the tour running over it tell each other.
 * @param background The background of the app, for the patcher to move.
 */
@Composable
fun AppNavigation(
    mainViewModel: MainViewModel,
    homeViewModel: HomeViewModel,
    tour: OnboardingState,
    background: PatchingBackground
) {
    val navigator = mainViewModel.navigator
    val showGamesButton by mainViewModel.prefs.showGamesButton.getAsState()
    // Stacked on whatever is open, so a patcher left for a game carries on and is there on the way back
    fun openGames() = { navigator.open(Screen.MiniGames) }.takeIf { showGamesButton }

    // However the patcher was left, so the next run to come out well is celebrated as well
    val patching = navigator.screens.any { it is Screen.Patcher || it is Screen.BatchPatcher }
    LaunchedEffect(patching) {
        if (!patching) background.completed = false
    }

    val mainPager = rememberMainPagerState()

    // Kept here for a queue to share its view model with the screens its apps are set up on
    val stores = rememberViewModelStoreProvider()

    CompositionLocalProvider(LocalNavigator provides navigator) {
        val pickers = rememberApkPickers(homeViewModel.patchFlow)

        val entries = rememberDecoratedNavEntries(
            backStack = navigator.screens,
            entryDecorators = listOf(
                rememberSaveableStateHolderNavEntryDecorator(),
                rememberViewModelStoreNavEntryDecorator(stores),
                PageSettledDecorator,
                PageFocusDecorator
            ),
            // Asked for its screens only as they open and close, so what changes while one is open has
            // to be read inside it. A value captured from out here would stay as it was
            entryProvider = entryProvider {
                entry<Screen.Home> {
                    HomeScreen(
                        homeViewModel = homeViewModel,
                        pagerState = mainPager,
                        onOpen = navigator::openFromHome,
                        onStartTour = mainViewModel::startTour,
                        onboardingState = tour.takeIf { mainViewModel.tourRunning }
                    )
                }

                entry<Screen.Patcher>(clazzContentKey = { it.id }) { screen ->
                    // One installer for the run and its screen, so an install the run starts on its
                    // own reports where the user looks
                    val installViewModel: InstallViewModel = koinViewModel()
                    val patcherViewModel: PatcherViewModel = koinViewModel { parametersOf(screen.input, installViewModel) }
                    val leave = {
                        patcherViewModel.stopCompletionSound()
                        navigator.close(screen)
                    }
                    PatcherScreen(
                        patcherViewModel = patcherViewModel,
                        installViewModel = installViewModel,
                        background = background,
                        onOpen = navigator::open,
                        onBack = leave,
                        onChangePatches = {
                            leave()
                            homeViewModel.patchFlow.reopenPatchSelection(screen.input)
                        },
                        onStartTour = mainViewModel::startTour,
                        onDeclineTour = mainViewModel::declineTour,
                        onOpenGames = openGames(),
                        // Leaves the run nothing to go on with, so there is no way back to it
                        onManagerOutdated = { outdated -> navigator.replace(outdated) { it == screen } }
                    )
                }

                entry<Screen.BatchPatcher>(clazzContentKey = { it.contentKey }) { screen ->
                    val batchViewModel = batchPatcherViewModel(screen, stores)
                    BatchPatcherScreen(
                        homeApps = homeViewModel.apps,
                        background = background,
                        startHelper = { pickers.startHelper(batchViewModel, it) },
                        onOpen = navigator::open,
                        onBack = { navigator.close(screen) },
                        onLeave = navigator::backHome,
                        onStartTour = mainViewModel::startTour,
                        onDeclineTour = mainViewModel::declineTour,
                        onOpenGames = openGames(),
                        viewModel = batchViewModel
                    )
                }

                runSteps(navigator, homeViewModel.patchFlow, pickers, stores)
                runOutcomeScreens(navigator)

                entry<Screen.ManagerChangelog> { screen ->
                    ManagerChangelogScreen(
                        expectsUpdate = screen.expectsUpdate,
                        onBack = { navigator.close(screen) }
                    )
                }

                installedAppScreens(navigator, homeViewModel)
                appListScreens(navigator, homeViewModel)
                sourceScreens(navigator, homeViewModel, mainPager)
                settingsScreens(navigator, homeViewModel, onStartTour = mainViewModel::startTour)

                pickerScreens(navigator)

                entry<Screen.MiniGames> { screen ->
                    MiniGamesScreen(onBack = { navigator.close(screen) })
                }
            }
        )
        ScreenDisplay(
            entries = entries,
            onBack = navigator::back,
            strategies = listOf(rememberHomePanesStrategy(navigator))
        )

        RunQuestions(homeViewModel)
        // An install from the page of an app goes on once that is left, and so does what it asks
        InstallerFlowDialogs(sharedViewModel())
    }
}

/** Key of the queue's entry, which its view model is kept under. */
private val Screen.BatchPatcher.contentKey: String get() = toString()

/** The view model of [queue], the same one on its own screen and on those its apps are set up on. */
@Composable
private fun batchPatcherViewModel(
    queue: Screen.BatchPatcher,
    stores: ViewModelStoreProvider
): BatchPatcherViewModel {
    val navigator = LocalNavigator.current
    return koinViewModel(
        viewModelStoreOwner = rememberViewModelStoreOwner(queue.contentKey, stores)
    ) { parametersOf(navigator, queue) }
}

/** The steps of setting a run up, for a run of one app in [flow] and for an app of the queue alike. */
private fun EntryProviderScope<Screen>.runSteps(
    navigator: Navigator,
    flow: PatchFlow,
    pickers: ApkPickers,
    stores: ViewModelStoreProvider
) {
    /** Shows a step in [content], given the run it belongs to. */
    @Composable
    fun Step(step: Screen.RunStep, content: @Composable (RunSetup) -> Unit) {
        val queue = step.queue ?: return content(flow)
        val batchViewModel = batchPatcherViewModel(queue, stores)
        content(batchViewModel)
        if (batchViewModel.isProcessingApk) ProcessingApkOverlay()
    }

    entry<Screen.SourceChoice> { step ->
        Step(step) { setup -> SourceChoiceScreen(setup = setup, onBack = { navigator.close(step) }) }
    }

    entry<Screen.ApkSource> { step ->
        Step(step) { setup ->
            ApkSourceScreen(
                setup = setup,
                onPickFile = { pickers.pickFile(setup) },
                onBack = { navigator.close(step) }
            )
        }
    }

    entry<Screen.ApkDownload> { step ->
        Step(step) { setup ->
            ApkDownloadScreen(
                setup = setup,
                startHelper = { pickers.startHelper(setup, it) },
                onOpenHelperSettings = { navigator.open(Screen.Settings(SettingsSubpage.APK_DOWNLOAD_HELPERS)) },
                onBack = { navigator.close(step) }
            )
        }
    }

    entry<Screen.ApkFile> { step ->
        Step(step) { setup ->
            ApkFileScreen(
                setup = setup,
                onPickFile = { pickers.pickFile(setup) },
                onPickInstalled = flow::openInstalledApps,
                onBack = { navigator.close(step) }
            )
        }
    }

    entry<Screen.InstalledApps> { step ->
        InstalledAppsScreen(onSelect = flow::useInstalledApp, onBack = { navigator.close(step) })
    }

    // Named by the kind of problem, as the whole of it is no key to save the page's state under
    entry<Screen.RunProblem>(clazzContentKey = { "RunProblem:${it.problem::class.simpleName}" }) { step ->
        // Held as the page leaves, by when the run may have been given up
        val request = rememberLatest(flow.apkRequest)
        RunProblemScreen(
            problem = step.problem,
            onPickAnother = { pickers.pickFile(flow) },
            // A run for any app has no app to look an APK up for
            onDownloadAnother = flow::openDownload.takeIf { request?.packageName != null },
            onProceed = { flow.proceedDespite(step.problem) },
            onBack = { navigator.close(step) }
        )
    }

    entry<Screen.PatchChoice> { step ->
        Step(step) { setup ->
            // Held as the page leaves, by when the run has let go of it
            val editor = rememberLatest(setup.patchChoice) ?: return@Step
            val inQueue = step.queue != null
            PatchChoiceScreen(
                editor = editor,
                proceedText = stringResource(if (inQueue) R.string.save else R.string.patch),
                // The queue combines sources by design, and the tabs make it plain enough
                warnOnMultipleBundles = !inQueue,
                onConfigure = { bundleUid, patch ->
                    navigator.open(Screen.PatchOptions(bundleUid, patch.name, step.queue)) {
                        editor.remindOfRequiredOptions(bundleUid, patch.name)
                    }
                },
                onProceed = setup::confirmPatches,
                onBack = { navigator.close(step) }
            )
        }
    }

    entry<Screen.PatchOptions> { step ->
        Step(step) { setup ->
            val editor = rememberLatest(setup.patchChoice) ?: return@Step
            PatchOptionsScreen(
                editor = editor,
                bundleUid = step.bundleUid,
                patchName = step.patchName,
                onBack = { navigator.close(step) }
            )
        }
    }
}

/** What a run logged, and what stopped it or the install of what it built. */
private fun EntryProviderScope<Screen>.runOutcomeScreens(navigator: Navigator) {
    // Both named by the app, as a whole log is no key to save the page's state under
    entry<Screen.RunReport>(clazzContentKey = { "RunReport:${it.packageName}" }) { screen ->
        RunReportScreen(
            appName = screen.appName,
            packageName = screen.packageName,
            report = screen.report,
            onBack = { navigator.close(screen) }
        )
    }

    entry<Screen.RunFailure>(clazzContentKey = { "RunFailure:${it.info.packageName}" }) { screen ->
        RunFailureScreen(
            failure = screen.failure,
            info = screen.info,
            message = screen.message,
            onBack = { navigator.close(screen) }
        )
    }

    entry<Screen.InstallConflict> { screen ->
        InstallConflictScreen(
            app = screen.app,
            conflict = screen.conflict,
            isExpected = screen.isExpected,
            onAnswer = { navigator.closeWith(screen, it) },
            onBack = { navigator.close(screen) }
        )
    }

    entry<Screen.InstallerUnavailable> { screen ->
        InstallerUnavailableScreen(
            installer = screen.installer,
            reason = screen.reason,
            onAnswer = { navigator.closeWith(screen, it) },
            onBack = { navigator.close(screen) }
        )
    }

    entry<Screen.InstallerChoice> { screen ->
        InstallerChoiceScreen(
            packageName = screen.packageName,
            onInstall = { navigator.closeWith(screen, it) },
            onOpenShizukuStatus = { navigator.open(Screen.ShizukuStatus) },
            onBack = { navigator.close(screen) }
        )
    }

    entry<Screen.ManagerOutdated> { screen ->
        ManagerOutdatedScreen(
            uid = screen.uid,
            sourceName = screen.sourceName,
            patcherVersion = screen.patcherVersion,
            onUpdate = { navigator.replace(Screen.ManagerChangelog.forUpdate()) { it == screen } },
            onBack = { navigator.close(screen) }
        )
    }
}

/** The screens a page picks or makes something on, see [Screen.ForResult]. */
private fun EntryProviderScope<Screen>.pickerScreens(navigator: Navigator) {
    entry<Screen.MoveToCategory> { screen ->
        MoveToCategoryScreen(
            picked = pluralStringResource(screen.counted, screen.itemCount, screen.itemCount.toString()),
            categories = screen.categories,
            nameDescription = screen.nameDescription,
            onMove = { navigator.closeWith(screen, it) },
            onBack = { navigator.close(screen) }
        )
    }

    entry<Screen.FilePicker> { screen ->
        FilePickerScreen(
            mimeTypes = screen.mimeTypes,
            multiple = screen.multiple,
            allowFolderSelection = screen.allowFolderSelection,
            suggestedFolderName = screen.suggestedFolderName,
            onPicked = { navigator.closeWith(screen, it) },
            onBack = { navigator.close(screen) }
        )
    }

    entry<Screen.IconCreator> { screen ->
        IconCreatorScreen(
            packageName = screen.packageName,
            onCreated = { navigator.closeWith(screen, it) },
            onBack = { navigator.close(screen) }
        )
    }

    entry<Screen.CreatorGuide> { screen ->
        CreatorGuideScreen(titleRes = screen.titleRes, sections = screen.sections, onBack = { navigator.close(screen) })
    }

    entry<Screen.HeaderCreator> { screen ->
        HeaderCreatorScreen(
            packageName = screen.packageName,
            onCreated = { navigator.closeWith(screen, it) },
            onBack = { navigator.close(screen) }
        )
    }
}

/** What is known of an app patched here, and what that leads to. */
private fun EntryProviderScope<Screen>.installedAppScreens(navigator: Navigator, homeViewModel: HomeViewModel) {
    entry<Screen.InstalledAppInfo> { screen ->
        InstalledAppInfoScreen(
            packageName = screen.packageName,
            homeViewModel = homeViewModel,
            onOpen = navigator::open,
            onBack = { navigator.close(screen) }
        )
    }

    entry<Screen.AppliedPatches> { screen ->
        AppliedPatchesScreen(app = screen.app, onBack = { navigator.close(screen) })
    }

    entry<Screen.AppLinks> { screen ->
        AppLinksScreen(app = screen.app, onBack = { navigator.close(screen) })
    }
}

/** What the app list opens: the apps kept off it, and what one of its cards is swiped for. */
private fun EntryProviderScope<Screen>.appListScreens(navigator: Navigator, homeViewModel: HomeViewModel) {
    entry<Screen.HiddenApps> { screen ->
        HiddenAppsScreen(
            homeApps = homeViewModel.apps,
            onOpenPatches = { navigator.open(Screen.AppPatches(it.id)) },
            onBack = { navigator.close(screen) }
        )
    }

    entry<Screen.AppPatches> { screen ->
        AppPatchesScreen(
            cardId = screen.cardId,
            homeViewModel = homeViewModel,
            onBack = { navigator.close(screen) }
        )
    }

    entry<Screen.AppPatchSources> { screen ->
        AppPatchSourcesScreen(packages = screen.packages, onBack = { navigator.close(screen) })
    }
}

/** The ways a source is added, what it holds and what is new in it. */
private fun EntryProviderScope<Screen>.sourceScreens(
    navigator: Navigator,
    homeViewModel: HomeViewModel,
    mainPager: PagerState
) {
    /** Leaves the [screen] a source was added on for the apps, among which those it brings come up. */
    fun leaveForApps(screen: Screen) {
        // Without the slide, as the main screen is under the one leaving or widens into its room
        mainPager.requestScrollToPage(MainPage.APPS.ordinal)
        navigator.close(screen)
    }

    entry<Screen.AddSource> { screen ->
        AddSourceScreen(
            onAdd = { links, files, options ->
                homeViewModel.sources.addSources(links, files, options)
                leaveForApps(screen)
            },
            onBack = { navigator.close(screen) }
        )
    }

    entry<Screen.SourcePatches> { screen ->
        SourcePatchesScreen(
            uid = screen.uid,
            initialQuery = screen.query,
            initialApp = screen.packageName,
            onBack = { navigator.close(screen) }
        )
    }

    entry<Screen.SourceApps> { screen ->
        SourceAppsScreen(
            uid = screen.uid,
            initialQuery = screen.query,
            onOpenPatches = { navigator.open(Screen.SourcePatches(screen.uid, packageName = it)) },
            onBack = { navigator.close(screen) }
        )
    }

    entry<Screen.LinkedSource> { screen ->
        LinkedSourceScreen(
            link = screen.link,
            onAdd = { options ->
                homeViewModel.sources.addLinked(screen.link, options)
                leaveForApps(screen)
            },
            onBack = { navigator.close(screen) }
        )
    }

    entry<Screen.SourceFile> { screen ->
        SourceFileScreen(
            uri = screen.uri,
            onImport = { check, options ->
                homeViewModel.sources.importFile(screen.uri, check, options)
                leaveForApps(screen)
            },
            onBack = { navigator.close(screen) }
        )
    }

    entry<Screen.SigningKey> { screen ->
        SigningKeyScreen(
            uid = screen.uid,
            onTrust = homeViewModel.sources::trustNewSigningKey,
            onBack = { navigator.close(screen) }
        )
    }

    entry<Screen.Changelog> { screen ->
        ChangelogScreen(request = screen.request, onBack = { navigator.close(screen) })
    }
}

/** The parts of the settings with a screen of their own, and the screens those open. */
private fun EntryProviderScope<Screen>.settingsScreens(
    navigator: Navigator,
    homeViewModel: HomeViewModel,
    onStartTour: () -> Unit
) {
    entry<Screen.Settings> { screen ->
        SettingsSubpageScreen(
            subpage = screen.subpage,
            homeViewModel = homeViewModel,
            onOpen = navigator::open,
            onStartTour = onStartTour,
            onBack = { navigator.close(screen) }
        )
    }

    entry<Screen.AppLanguage> { screen ->
        AppLanguageScreen(onBack = { navigator.close(screen) })
    }

    entry<Screen.TranslationLanguage> { screen ->
        TranslationLanguageScreen(onBack = { navigator.close(screen) })
    }

    entry<Screen.Backgrounds> { screen ->
        BackgroundsScreen(onBack = { navigator.close(screen) })
    }

    entry<Screen.CardSwipes> { screen ->
        CardSwipesScreen(onBack = { navigator.close(screen) })
    }

    entry<Screen.UiScale> { screen ->
        UiScaleScreen(onBack = { navigator.close(screen) })
    }

    entry<Screen.LauncherIcon> { screen ->
        LauncherIconScreen(onBack = { navigator.close(screen) })
    }

    entry<Screen.ShizukuStatus> { screen ->
        ShizukuStatusScreen(onBack = { navigator.close(screen) })
    }

    entry<Screen.AppSigningKey> { screen ->
        AppSigningKeyScreen(
            onOpenApp = { navigator.open(Screen.InstalledAppInfo(it)) },
            onBack = { navigator.close(screen) }
        )
    }

    entry<Screen.SettingsExport> { screen ->
        SettingsExportScreen(
            onOpenSigningKey = { navigator.open(Screen.AppSigningKey) },
            onBack = { navigator.close(screen) }
        )
    }

    entry<Screen.SettingsImport> { screen ->
        SettingsImportScreen(
            onOpenSigningKey = { navigator.open(Screen.AppSigningKey) },
            onBack = { navigator.close(screen) }
        )
    }

    entry<Screen.AccessTokens> { screen ->
        AccessTokensScreen(onBack = { navigator.close(screen) })
    }

    entry<Screen.CustomBranding> { screen ->
        CustomBrandingScreen(packageName = screen.packageName, onBack = { navigator.close(screen) })
    }

    entry<Screen.CustomHeader> { screen ->
        CustomHeaderScreen(packageName = screen.packageName, onBack = { navigator.close(screen) })
    }

    entry<Screen.SavedApks> { screen ->
        SavedApksScreen(type = screen.type, onBack = { navigator.close(screen) })
    }

    entry<Screen.PatchSelections> { screen ->
        PatchSelectionsScreen(
            onOpen = { navigator.open(Screen.SavedPatches(it)) },
            onBack = { navigator.close(screen) }
        )
    }

    entry<Screen.SavedPatches> { screen ->
        SavedPatchesScreen(selection = screen.selection, onBack = { navigator.close(screen) })
    }

    entry<Screen.About> { screen ->
        AboutScreen(onOpen = navigator::open, onBack = { navigator.close(screen) })
    }

    entry<Screen.People> { screen ->
        PeopleScreen(list = screen.list, onBack = { navigator.close(screen) })
    }

    entry<Screen.Licenses> { screen ->
        LicensesScreen(
            onOpen = { navigator.open(Screen.License(it)) },
            onBack = { navigator.close(screen) }
        )
    }

    entry<Screen.License> { screen ->
        LicenseScreen(library = screen.library, onBack = { navigator.close(screen) })
    }
}
