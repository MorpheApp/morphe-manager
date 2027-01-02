/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 *
 * Original hard forked code:
 * https://github.com/Jman-Github/Universal-ReVanced-Manager/blob/597b3173a004f5a9aae54326046dd7fd4c5b7777/app/src/main/java/app/revanced/manager/ui/viewmodel/GeneralSettingsViewModel.kt
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.manager.ui.viewmodel

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.morphe.manager.domain.manager.AppCardColorMode
import app.morphe.manager.domain.manager.AppIcon
import app.morphe.manager.domain.manager.AppIconManager
import app.morphe.manager.domain.manager.BackgroundType
import app.morphe.manager.domain.manager.GlassStyle
import app.morphe.manager.domain.manager.HomeSwipeAction
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.domain.manager.RandomInterval
import app.morphe.manager.domain.manager.Theme
import app.morphe.manager.domain.manager.ThemeStyle
import app.morphe.manager.domain.manager.coerceToUiScale
import app.morphe.manager.ui.theme.AppCardColorDefaults
import app.morphe.manager.ui.theme.AppCardColorStop
import app.morphe.manager.ui.theme.toHexString
import app.morphe.manager.util.AppLocale
import kotlinx.coroutines.launch

class ThemeSettingsViewModel(
    private val app: Application,
    val prefs: PreferencesManager,
    private val iconManager: AppIconManager
) : ViewModel() {
    /** The launcher icon in use, read once, as nothing but [applyAppIcon] changes it. */
    var appIcon by mutableStateOf(iconManager.getCurrentIcon())
        private set

    /** Swaps the launcher icon, which restarts the app. */
    fun applyAppIcon(icon: AppIcon) {
        iconManager.setIcon(icon)
        appIcon = icon
    }

    fun setRandomInterval(interval: RandomInterval) = viewModelScope.launch {
        prefs.randomBackgroundInterval.update(interval)
    }

    fun setCustomAccentColor(color: Color?) = viewModelScope.launch {
        val value = color?.toHexString().orEmpty()
        prefs.customAccentColor.update(value)
    }

    /**
     * Switches the card color [mode]. The picked colors stay stored under every mode, so
     * switching back and forth does not discard them.
     */
    fun setAppCardColorMode(mode: AppCardColorMode) = viewModelScope.launch {
        prefs.appCardColorMode.update(mode)
    }

    /** Sets the color of one [stop] of the custom card colors, leaving the others as they are. */
    fun setAppCardColor(stop: AppCardColorStop, hex: String) = viewModelScope.launch {
        val values = AppCardColorDefaults.decodeColorValues(prefs.customAppCardColors.get())
        val updated = values.with(stop, hex)
        prefs.customAppCardColors.update(AppCardColorDefaults.encodeColorValues(updated))
    }

    /**
     * Change the app language.
     */
    fun setAppLanguage(languageCode: String) = AppLocale.select(app, languageCode)

    fun setTranslationLanguage(languageCode: String) = viewModelScope.launch {
        prefs.translationLanguage.update(languageCode)
    }

    fun toggleShowGreetingPhrases(current: Boolean) = viewModelScope.launch {
        prefs.showGreetingPhrases.update(!current)
    }

    fun toggleShowRepatchNotice(current: Boolean) = viewModelScope.launch {
        prefs.showRepatchNotice.update(!current)
    }

    fun setSwipeTowardStart(action: HomeSwipeAction) = viewModelScope.launch {
        prefs.swipeTowardStart.update(action)
    }

    fun setSwipeTowardEnd(action: HomeSwipeAction) = viewModelScope.launch {
        prefs.swipeTowardEnd.update(action)
    }

    fun toggleShowMoreAppsCard(current: Boolean) = viewModelScope.launch {
        prefs.showMoreAppsCard.update(!current)
    }

    fun setPureBlackTheme(enabled: Boolean) = viewModelScope.launch {
        prefs.pureBlackTheme.update(enabled)
    }

    fun toggleColorAccents(current: Boolean) = viewModelScope.launch {
        prefs.colorAccents.update(!current)
    }

    fun toggleOutlines(current: Boolean) = viewModelScope.launch {
        prefs.outlines.update(!current)
    }

    fun toggleHideButtonsOnScroll(current: Boolean) = viewModelScope.launch {
        prefs.hideButtonsOnScroll.update(!current)
    }

    fun setGlassStyle(style: GlassStyle) = viewModelScope.launch {
        prefs.glassStyle.update(style)
    }

    fun setGlassBlur(percent: Int) = viewModelScope.launch {
        prefs.glassBlur.update(percent)
    }

    fun setBackgroundType(type: BackgroundType) = viewModelScope.launch {
        prefs.backgroundType.update(type)
    }

    /**
     * Takes the red pill: reveals the Matrix background in the picker and switches to it at once,
     * so the choice is answered by the screen itself rather than by a line in the settings.
     */
    fun unlockMatrixBackground() = viewModelScope.launch {
        prefs.edit {
            prefs.matrixBackgroundUnlocked.value = true
            prefs.backgroundType.value = BackgroundType.MATRIX
        }
    }

    /**
     * Takes the blue pill: hides the Matrix background away again. A background picked since is
     * left alone, and the gesture that revealed it in the first place still works.
     */
    fun forgetMatrixBackground() = viewModelScope.launch {
        prefs.edit {
            prefs.matrixBackgroundUnlocked.value = false
            if (prefs.backgroundType.value == BackgroundType.MATRIX) {
                prefs.backgroundType.value = BackgroundType.DEFAULT
            }
        }
    }

    fun toggleBackgroundParallax(current: Boolean) = viewModelScope.launch {
        prefs.enableBackgroundParallax.update(!current)
    }

    fun toggleSeasonalThemes(current: Boolean) = viewModelScope.launch {
        prefs.seasonalThemes.update(!current)
    }

    fun setThemeMode(theme: Theme) = viewModelScope.launch {
        prefs.theme.update(theme)
        if (theme == Theme.LIGHT) {
            prefs.pureBlackTheme.update(false)
        }
    }

    fun setUiScale(scale: Float) = viewModelScope.launch {
        prefs.uiScale.update(scale.coerceToUiScale())
    }

    fun setThemeStyle(style: ThemeStyle) = viewModelScope.launch {
        prefs.themeStyle.update(style)
        // Dynamic color drives its own accent from the wallpaper, so custom overrides are cleared
        if (style == ThemeStyle.MATERIAL_YOU) {
            prefs.customAccentColor.update("")
            prefs.customThemeColor.update("")
        }
    }
}
