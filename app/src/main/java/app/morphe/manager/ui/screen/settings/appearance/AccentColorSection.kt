/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.appearance

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.ui.screen.shared.ColorPickerDialog
import app.morphe.manager.ui.screen.shared.SearchableSetting
import app.morphe.manager.ui.screen.shared.SettingsSection
import app.morphe.manager.ui.screen.shared.colorpicker.ColorPresetGrid
import app.morphe.manager.ui.screen.shared.colorpicker.THEME_PRESET_COLORS
import app.morphe.manager.ui.theme.toColorOrNull
import app.morphe.manager.ui.theme.toHexString

/**
 * The accent color, picked from a grid that starts with the theme's own and ends in the picker.
 *
 * @param enabled Off while the theme brings its own accent, so a tap on the grid folding away picks none.
 */
@Composable
internal fun AccentColorSection(
    selectedColorHex: String?,
    onColorSelected: (Color?) -> Unit,
    enabled: Boolean
) {
    val title = stringResource(R.string.settings_appearance_accent_color)
    val selected = selectedColorHex.toColorOrNull()
    var showPicker by rememberSaveable { mutableStateOf(false) }

    SettingsSection(title = title) {
        SearchableSetting(listOf(title)) {
            ColorPresetGrid(
                colors = THEME_PRESET_COLORS,
                selected = selected,
                onSelect = onColorSelected,
                enabled = enabled,
                onClear = { onColorSelected(null) },
                onCustomClick = { showPicker = true }
            )
        }
    }

    if (showPicker) {
        // The presets are already on the screen behind the dialog, so repeating them inside it
        // would only push the panel down
        ColorPickerDialog(
            title = title,
            currentColor = selected?.toHexString().orEmpty(),
            presets = emptyList(),
            onColorSelected = { hex ->
                onColorSelected(hex.toColorOrNull())
                showPicker = false
            },
            onDismiss = { showPicker = false }
        )
    }
}
