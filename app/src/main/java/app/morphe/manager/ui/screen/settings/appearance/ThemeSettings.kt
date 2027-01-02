/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.appearance

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.domain.manager.Theme
import app.morphe.manager.domain.manager.ThemeStyle
import app.morphe.manager.ui.model.navigation.SettingsSubpage
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.theme.AppCardColorDefaults
import app.morphe.manager.ui.theme.resolveThemeStyle
import app.morphe.manager.ui.viewmodel.ThemeSettingsViewModel
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import org.koin.androidx.compose.koinViewModel

/** Whether Android hands out the colors of the wallpaper, which [ThemeStyle.MATERIAL_YOU] takes. */
private val supportsDynamicColor = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/** The style in effect for the [stored] one. */
internal fun shownThemeStyle(stored: ThemeStyle): ThemeStyle = resolveThemeStyle(stored, supportsDynamicColor)

/**
 * Every color of the manager on a page of its own, see [SettingsSubpage.THEME]: the theme, its
 * accent, and the colors apps and sources wear. A setting stands below those that leave it
 * something to pick, and folds away where they do not.
 */
@Composable
fun ThemeSettings(viewModel: ThemeSettingsViewModel = koinViewModel()) {
    val theme by viewModel.prefs.theme.getAsState()
    val storedStyle by viewModel.prefs.themeStyle.getAsState()
    val style = shownThemeStyle(storedStyle)
    val pureBlack by viewModel.prefs.pureBlackTheme.getAsState()
    val accentColor by viewModel.prefs.customAccentColor.getAsState()
    val colorAccents by viewModel.prefs.colorAccents.getAsState()
    val cardColorMode by viewModel.prefs.appCardColorMode.getAsState()
    val cardColors by viewModel.prefs.customAppCardColors.getAsState()

    SettingsColumn {
        OptionSection(
            title = stringResource(R.string.settings_appearance_theme_mode),
            options = Theme.entries.map { IconOption(it, it.icon, stringResource(it.displayName)) },
            selected = theme,
            onSelect = viewModel::setThemeMode,
            rows = {
                FoldingVisibility(visible = theme != Theme.LIGHT) {
                    SettingsGroup {
                        SettingsSwitchItem(
                            title = stringResource(R.string.settings_appearance_pure_black),
                            subtitle = stringResource(R.string.settings_appearance_pure_black_description),
                            icon = MaterialSymbols.Rounded.Contrast,
                            checked = pureBlack,
                            onToggle = { viewModel.setPureBlackTheme(!pureBlack) }
                        )
                    }
                }
            }
        )

        OptionSection(
            title = stringResource(R.string.settings_appearance_color_style),
            options = ThemeStyle.entries
                .filter { supportsDynamicColor || it != ThemeStyle.MATERIAL_YOU }
                .map { IconOption(it, it.icon, stringResource(it.displayName)) },
            selected = style,
            onSelect = viewModel::setThemeStyle
        )
        // Dynamic color derives the accent from the wallpaper, leaving nothing to pick here
        val picksAccent = style != ThemeStyle.MATERIAL_YOU
        FoldingVisibility(visible = picksAccent) {
            SettingsColumn {
                AccentColorSection(
                    selectedColorHex = accentColor,
                    onColorSelected = viewModel::setCustomAccentColor,
                    enabled = picksAccent
                )
            }
        }

        // Monochrome already trades every app's and source's color for its own accent, and leaves
        // their cards without one to pick
        FoldingVisibility(visible = style != ThemeStyle.MONOCHROME) {
            SettingsColumn {
                CardColorsSection(
                    mode = cardColorMode,
                    values = remember(cardColors) { AppCardColorDefaults.decodeColorValues(cardColors) },
                    onModeSelected = viewModel::setAppCardColorMode,
                    onColorSelected = viewModel::setAppCardColor,
                    rows = {
                        SettingsGroup {
                            SettingsSwitchItem(
                                title = stringResource(R.string.settings_appearance_color_accents),
                                subtitle = stringResource(R.string.settings_appearance_color_accents_description),
                                icon = MaterialSymbols.Rounded.Format_color_fill,
                                checked = colorAccents,
                                onToggle = { viewModel.toggleColorAccents(colorAccents) }
                            )
                        }
                    }
                )
            }
        }
    }
}

@Composable
internal fun ThemePreview() {
    DisplayOnly {
        PreviewStage { PreviewCards() }
    }
}

private val Theme.icon: ImageVector
    get() = when (this) {
        Theme.SYSTEM -> MaterialSymbols.Rounded.Phone_android
        Theme.LIGHT -> MaterialSymbols.Rounded.Light_mode
        Theme.DARK -> MaterialSymbols.Rounded.Dark_mode
    }

private val ThemeStyle.icon: ImageVector
    get() = when (this) {
        ThemeStyle.MORPHE -> MaterialSymbols.Rounded.Palette
        ThemeStyle.MATERIAL_YOU -> MaterialSymbols.Rounded.Auto_awesome
        ThemeStyle.MONOCHROME -> MaterialSymbols.Rounded.Contrast
    }
