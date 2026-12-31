/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen

import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.ui.screen.games.MiniGamesScreen
import app.morphe.manager.ui.screen.home.OnboardingState
import app.morphe.manager.ui.screen.patcher.PatchingBackground
import app.morphe.manager.ui.screen.settings.SettingsSubpageScreen
import app.morphe.manager.ui.screen.settings.system.LicensesScreen
import app.morphe.manager.ui.screen.settings.system.PatchSelectionsScreen
import app.morphe.manager.ui.screen.shared.Animations
import app.morphe.manager.ui.screen.shared.ModalLayer
import app.morphe.manager.ui.screen.shared.getAsState
import app.morphe.manager.ui.screen.shared.sharedAxisZEnter
import app.morphe.manager.ui.screen.shared.sharedAxisZExit
import app.morphe.manager.ui.viewmodel.HomeViewModel
import app.morphe.manager.ui.viewmodel.InstallViewModel
import app.morphe.manager.ui.viewmodel.MainViewModel
import app.morphe.manager.ui.viewmodel.Navigator
import app.morphe.manager.ui.viewmodel.PatcherViewModel
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/** Lays the dialogs raised on a screen out over it, so they move with it as navigation does, see [ModalLayer]. */
private val ModalLayerDecorator = NavEntryDecorator<Screen> { entry -> ModalLayer { entry.Content() } }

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
    background: PatchingBackground,
    modifier: Modifier = Modifier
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

    NavDisplay(
        backStack = navigator.screens,
        modifier = modifier,
        onBack = navigator::back,
        entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
            rememberViewModelStoreNavEntryDecorator(),
            ModalLayerDecorator
        ),
        // Every screen opens deeper than the main one along Material's shared Z axis, rather than
        // sideways, which the main screen's own pages already move. Back runs it in reverse, and
        // under the predictive gesture the screen leaving shrinks away instead
        transitionSpec = { sharedAxisZEnter(forward = true) togetherWith sharedAxisZExit(forward = true) },
        popTransitionSpec = { sharedAxisZEnter(forward = false) togetherWith sharedAxisZExit(forward = false) },
        predictivePopTransitionSpec = { sharedAxisZEnter(forward = false) togetherWith Animations.predictiveBackExit },
        // Asked for its screens only as they open and close, so what changes while one is open has
        // to be read inside it. A value captured from out here would stay as it was
        entryProvider = entryProvider {
            entry<Screen.Home> {
                HomeScreen(
                    homeViewModel = homeViewModel,
                    onOpen = navigator::open,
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
                    onBack = leave,
                    onChangePatches = {
                        leave()
                        homeViewModel.patchFlow.reopenPatchSelection(screen.input)
                    },
                    onStartTour = mainViewModel::startTour,
                    onDeclineTour = mainViewModel::declineTour,
                    onOpenGames = openGames()
                )
            }

            entry<Screen.BatchPatcher> { screen ->
                BatchPatcherScreen(
                    targets = screen.targets,
                    homeApps = homeViewModel.apps,
                    background = background,
                    onBack = { navigator.close(screen) },
                    onStartTour = mainViewModel::startTour,
                    onDeclineTour = mainViewModel::declineTour,
                    onOpenGames = openGames()
                )
            }

            entry<Screen.Settings> { screen ->
                SettingsSubpageScreen(
                    subpage = screen.subpage,
                    homeViewModel = homeViewModel,
                    onOpen = navigator::open,
                    onStartTour = mainViewModel::startTour,
                    onBack = { navigator.close(screen) }
                )
            }

            entry<Screen.PatchSelections> { screen ->
                PatchSelectionsScreen(onBack = { navigator.close(screen) })
            }

            entry<Screen.Licenses> { screen ->
                LicensesScreen(onBack = { navigator.close(screen) })
            }

            entry<Screen.MiniGames> { screen ->
                MiniGamesScreen(onBack = { navigator.close(screen) })
            }
        }
    )
}
