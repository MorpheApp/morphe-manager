/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.appearance

import androidx.compose.foundation.layout.*
import androidx.compose.material3.SliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.domain.manager.GLASS_BLUR_MAX
import app.morphe.manager.domain.manager.GLASS_BLUR_STEP
import app.morphe.manager.domain.manager.GlassStyle
import app.morphe.manager.domain.manager.toGlassBlur
import app.morphe.manager.ui.model.navigation.SettingsSubpage
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.ThemeSettingsViewModel
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import org.koin.androidx.compose.koinViewModel

/**
 * How surfaces are drawn, on a page of their own, see [SettingsSubpage.EFFECTS]: their edges, which
 * light also catches on along the glass, whether those that float make way for a scrolling list, and
 * the glass these are made of, with how much it blurs where that is up to the user.
 */
@Composable
fun EffectsSettings(viewModel: ThemeSettingsViewModel = koinViewModel()) {
    val storedGlassStyle by viewModel.prefs.glassStyle.getAsState()
    val glassStyle = storedGlassStyle.supportedOn()
    val glassBlur by viewModel.prefs.glassBlur.getAsState()
    val outlines by viewModel.prefs.outlines.getAsState()
    val hideButtonsOnScroll by viewModel.prefs.hideButtonsOnScroll.getAsState()

    SettingsColumn {
        SettingsGroup {
            SettingsSwitchItem(
                title = stringResource(R.string.settings_appearance_outlines),
                subtitle = stringResource(R.string.settings_appearance_outlines_description),
                icon = MaterialSymbols.Rounded.Border_style,
                checked = outlines,
                onToggle = { viewModel.toggleOutlines(outlines) }
            )
            SettingsSwitchItem(
                title = stringResource(R.string.settings_appearance_hide_buttons),
                subtitle = stringResource(R.string.settings_appearance_hide_buttons_description),
                icon = MaterialSymbols.Rounded.Bottom_panel_close,
                checked = hideButtonsOnScroll,
                onToggle = { viewModel.toggleHideButtonsOnScroll(hideButtonsOnScroll) }
            )
        }

        val glassStyles = remember { GlassStyle.availableOn() }
        if (glassStyles.size > 1) {
            OptionSection(
                title = stringResource(R.string.settings_appearance_glass),
                options = glassStyles.map {
                    IconOption(it, it.icon, stringResource(it.titleRes), stringResource(it.descriptionRes))
                },
                selected = glassStyle,
                onSelect = viewModel::setGlassStyle,
                texts = listOf(stringResource(R.string.settings_appearance_blur)),
                details = {
                    FoldingVisibility(visible = glassStyle == GlassStyle.LIQUID) {
                        GlassBlurSetting(blur = glassBlur, onBlurPicked = viewModel::setGlassBlur)
                    }
                }
            )
        }
    }
}

/** How much liquid glass blurs what is under it, applied once the slider is let go. */
@Composable
private fun GlassBlurSetting(blur: Int, onBlurPicked: (Int) -> Unit) {
    // Not keyed by the blur, as a pick is stored with a delay and would come back over the next one
    val sliderState = remember {
        SliderState(
            value = blur.toFloat(),
            steps = tickCount(0f, GLASS_BLUR_MAX.toFloat(), GLASS_BLUR_STEP.toFloat()),
            trackRange = 0f..GLASS_BLUR_MAX.toFloat()
        )
    }
    SettingsSliderItem(
        title = stringResource(R.string.settings_appearance_blur),
        value = "${sliderState.value.toGlassBlur()}%",
        state = sliderState,
        onValueChange = { sliderState.value = it },
        onValueChangeFinished = { onBlurPicked(sliderState.value.toGlassBlur()) }
    )
}

/** The main screen in miniature, its navigation floating over the cards on glass of the picked style. */
@Composable
internal fun EffectsPreview() {
    val backdrop = rememberGlassBackdrop()
    DisplayOnly {
        PreviewStage(modifier = Modifier.backdropSource(backdrop)) { PreviewCards() }
        CompositionLocalProvider(LocalGlassBackdrop provides backdrop) {
            FloatingPillBar(
                items = MainPage.entries.map { page ->
                    FloatingPillItem(
                        icon = page.icon,
                        label = stringResource(page.titleRes),
                        onClick = {},
                        selected = page == MainPage.APPS
                    )
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    // Stands on the edge of the preview, where there is no system bar to clear
                    .consumeWindowInsets(WindowInsets.navigationBars)
            )
        }
    }
}

private val GlassStyle.icon: ImageVector
    get() = when (this) {
        GlassStyle.SOLID -> MaterialSymbols.Rounded.Blur_off
        GlassStyle.FROSTED -> MaterialSymbols.Rounded.Blur_on
        GlassStyle.LIQUID -> MaterialSymbols.Rounded.Water_drop
    }
