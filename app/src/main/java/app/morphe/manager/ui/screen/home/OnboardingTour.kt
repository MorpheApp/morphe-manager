/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import app.morphe.manager.R
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.ui.screen.shared.MainPage
import app.morphe.manager.ui.screen.shared.getAsState
import app.morphe.manager.ui.viewmodel.HomeApps
import org.koin.compose.koinInject

/**
 * The onboarding tour of the main screen, from its first step on the apps page.
 *
 * @param state Handed to the main screen as well, which reports there where the steps point at and
 *   turns to what they are about.
 * @param onEnd Called once the tour is over, finished or skipped.
 */
@Composable
fun OnboardingTour(
    state: OnboardingState,
    homeApps: HomeApps,
    onEnd: () -> Unit,
    prefs: PreferencesManager = koinInject()
) {
    val swipeTowardStart by prefs.swipeTowardStart.getAsState()
    val swipeTowardEnd by prefs.swipeTowardEnd.getAsState()
    val swipesAsShipped = swipeTowardStart == prefs.swipeTowardStart.default &&
            swipeTowardEnd == prefs.swipeTowardEnd.default
    // Only the first step plays the swipe on the card, so every other one stops it
    fun endSwipeHint() {
        state.swipeActive = false
        homeApps.markSwipeGestureHintShown()
    }
    val steps = remember(state, swipesAsShipped) {
        // Each turns to its page and row, so stepping back from another page lands on it too
        fun targetStep(titleRes: Int, descRes: Int, page: MainPage, target: TourTarget) = StepDef(
            titleRes, descRes,
            getBounds = { state.targetBounds[target] },
            onShow = {
                endSwipeHint()
                state.page = page
                state.target = target
            }
        )
        listOf(
            StepDef(
                R.string.onboarding_swipe_title,
                if (swipesAsShipped) R.string.onboarding_swipe_desc else R.string.onboarding_swipe_custom_desc,
                getBounds = { state.firstAppCardBounds },
                onShow = {
                    state.page = MainPage.APPS
                    state.swipeActive = true
                    homeApps.triggerSwipeGestureHint()
                }
            ),
            targetStep(R.string.home_other_apps_action, R.string.onboarding_other_apps_desc, MainPage.APPS, TourTarget.OTHER_APPS),
            StepDef(
                R.string.sources_management_title, R.string.onboarding_sources_desc,
                getBounds = { state.navigationBounds[MainPage.SOURCES] },
                onShow = {
                    state.page = MainPage.APPS
                    endSwipeHint()
                }
            ),
            targetStep(R.string.sources_dialog_add_source, R.string.onboarding_add_source_desc, MainPage.SOURCES, TourTarget.ADD_SOURCE),
            targetStep(R.string.patches, R.string.onboarding_sources_patches_desc, MainPage.SOURCES, TourTarget.SOURCE_PATCHES),
            targetStep(R.string.version, R.string.onboarding_sources_version_desc, MainPage.SOURCES, TourTarget.SOURCE_VERSION),
            targetStep(R.string.sources_apps, R.string.onboarding_sources_apps_desc, MainPage.SOURCES, TourTarget.SOURCE_APPS),
            targetStep(
                R.string.sources_management_prerelease_toggle, R.string.onboarding_sources_prerelease_desc,
                MainPage.SOURCES, TourTarget.SOURCE_PRERELEASE
            ),
            StepDef(
                R.string.settings, R.string.onboarding_settings_desc,
                getBounds = { state.navigationBounds[MainPage.SETTINGS] }
            ),
            // In the order the settings page lists them, so the tour only ever moves down it
            targetStep(R.string.appearance, R.string.onboarding_appearance_tab_desc, MainPage.SETTINGS, TourTarget.APPEARANCE),
            targetStep(R.string.settings_advanced_expert_mode, R.string.onboarding_expert_mode_desc, MainPage.SETTINGS, TourTarget.EXPERT_MODE),
            targetStep(R.string.installer, R.string.onboarding_system_installer_desc, MainPage.SETTINGS, TourTarget.INSTALLER),
            targetStep(R.string.settings_system_custom_file_picker, R.string.onboarding_system_file_picker_desc, MainPage.SETTINGS, TourTarget.FILE_PICKER),
            targetStep(R.string.settings_system_signing_key, R.string.onboarding_signing_key_desc, MainPage.SETTINGS, TourTarget.SIGNING_KEY)
        )
    }

    OnboardingShowcase(
        steps = steps,
        // Finishing and skipping both end the tour back on the apps
        onComplete = {
            endSwipeHint()
            state.page = MainPage.APPS
            state.target = null
            onEnd()
        }
    )
}
