/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.appearance

import android.app.Activity
import androidx.compose.material3.SliderState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.domain.manager.UI_SCALE_DEFAULT
import app.morphe.manager.domain.manager.UI_SCALE_MAX
import app.morphe.manager.domain.manager.UI_SCALE_MIN
import app.morphe.manager.domain.manager.UI_SCALE_STEP
import app.morphe.manager.domain.manager.coerceToUiScale
import app.morphe.manager.domain.manager.toUiScalePercent
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.theme.scaledBy
import app.morphe.manager.ui.viewmodel.ThemeSettingsViewModel
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.Aspect_ratio
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

/** Settings row naming the [scale] of the interface, opening [UiScaleScreen]. */
@Composable
fun UiScaleSettingsItem(scale: Float, onClick: () -> Unit) {
    SettingsItem(
        onClick = onClick,
        title = stringResource(R.string.settings_appearance_ui_scale),
        subtitle = scale.toUiScaleLabel(),
        icon = MaterialSymbols.Rounded.Aspect_ratio
    )
}

/**
 * The scale of the interface, picked on a slider under a preview drawn at it and applied with a
 * button of its own, since applying it recreates the activity.
 */
@Composable
fun UiScaleScreen(onBack: () -> Unit, viewModel: ThemeSettingsViewModel = koinViewModel()) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val storedScale by viewModel.prefs.uiScale.getAsState()
    val appliedScale = storedScale.coerceToUiScale()
    var pickedScale by rememberSaveable(appliedScale) { mutableFloatStateOf(appliedScale) }
    val title = stringResource(R.string.settings_appearance_ui_scale)

    PreviewScaffold(
        title = title,
        onBack = onBack,
        preview = {
            DisplayOnly {
                PreviewStage {
                    // Takes the room of the largest scale from the start, so a growing preview never
                    // moves the slider out from under the finger
                    ScaledPreviewCards(UI_SCALE_MAX / appliedScale, modifier = Modifier.alpha(0f))
                    ScaledPreviewCards(pickedScale / appliedScale, modifier = Modifier.align(Alignment.Center))
                }
            }
        },
        footer = {
            AppButtons(
                listOf(
                    ButtonAction(
                        text = stringResource(R.string.apply),
                        enabled = pickedScale != appliedScale,
                        onClick = {
                            // The scale lives on the activity context, so it takes effect on the next attach.
                            // The write has to land first, or that attach would read the previous value
                            scope.launch {
                                viewModel.setUiScale(pickedScale).join()
                                (context as? Activity)?.recreate()
                            }
                        }
                    ),
                    ButtonAction(
                        text = stringResource(R.string.reset),
                        enabled = pickedScale != UI_SCALE_DEFAULT,
                        onClick = { pickedScale = UI_SCALE_DEFAULT }
                    )
                )
            )
        }
    ) {
        val sliderState = remember {
            SliderState(
                steps = tickCount(UI_SCALE_MIN, UI_SCALE_MAX, UI_SCALE_STEP),
                trackRange = UI_SCALE_MIN..UI_SCALE_MAX
            )
        }
        sliderState.value = pickedScale
        SettingsSliderItem(
            title = title,
            value = pickedScale.toUiScaleLabel(),
            state = sliderState,
            // The slider rounds its stops its own way, which would not equal the applied scale
            onValueChange = { pickedScale = it.coerceToUiScale() }
        )
    }
}

private fun Float.toUiScaleLabel(): String = "${toUiScalePercent()}%"

/** [PreviewCards] at [scale] of the size the page itself is drawn at. */
@Composable
private fun ScaledPreviewCards(scale: Float, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides remember(density, scale) { density.scaledBy(scale) }) {
        PreviewCards(modifier)
    }
}
