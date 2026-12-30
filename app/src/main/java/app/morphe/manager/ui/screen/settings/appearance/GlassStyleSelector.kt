/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.appearance

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.domain.manager.GLASS_BLUR_MAX
import app.morphe.manager.domain.manager.GlassStyle
import app.morphe.manager.domain.manager.toGlassBlur
import app.morphe.manager.ui.screen.shared.Defaults
import app.morphe.manager.ui.screen.shared.FoldingColumn
import app.morphe.manager.ui.screen.shared.FoldingVisibility
import app.morphe.manager.ui.screen.shared.TitledSlider
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.Blur_off
import com.composables.icons.materialsymbols.rounded.Blur_on
import com.composables.icons.materialsymbols.rounded.Water_drop

/**
 * The glass of what floats over the content as a row of tiles, with what the picked one does under
 * it, and how much it blurs where that is up to the user.
 */
@Composable
fun GlassStyleSelector(
    styles: List<GlassStyle>,
    selected: GlassStyle,
    onSelected: (GlassStyle) -> Unit,
    blur: Int,
    onBlurPicked: (Int) -> Unit
) {
    FoldingColumn(spacing = Defaults.SpaceMedium, modifier = Modifier.padding(Defaults.SpaceLarge)) {
        ThemeOptionRow(
            title = stringResource(R.string.settings_appearance_glass),
            options = styles.map { ThemeOption(it, it.icon, stringResource(it.titleRes)) },
            selected = selected,
            onSelected = onSelected
        )
        Text(
            text = stringResource(selected.descriptionRes),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FoldingVisibility(visible = selected == GlassStyle.LIQUID) {
            GlassBlurSetting(blur = blur, onBlurPicked = onBlurPicked)
        }
    }
}

/** How much liquid glass blurs what is under it, applied once the slider is let go. */
@Composable
private fun GlassBlurSetting(blur: Int, onBlurPicked: (Int) -> Unit) {
    val sliderState = remember(blur) {
        SliderState(value = blur.toFloat(), trackRange = 0f..GLASS_BLUR_MAX.toFloat())
    }
    TitledSlider(
        title = stringResource(R.string.settings_appearance_blur),
        value = "${sliderState.value.toGlassBlur()}%",
        slider = {
            Slider(
                state = sliderState,
                onValueChange = { sliderState.value = it.toGlassBlur().toFloat() },
                onValueChangeFinished = { onBlurPicked(sliderState.value.toGlassBlur()) },
                modifier = Modifier.fillMaxWidth()
            )
        }
    )
}

private val GlassStyle.icon
    get() = when (this) {
        GlassStyle.SOLID -> MaterialSymbols.Rounded.Blur_off
        GlassStyle.FROSTED -> MaterialSymbols.Rounded.Blur_on
        GlassStyle.LIQUID -> MaterialSymbols.Rounded.Water_drop
    }
