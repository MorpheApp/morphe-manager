/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.RangeSliderState
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import app.morphe.manager.R

/**
 * A single value slider for a patch option declared with bounds, for example
 * `intSliderOption` or `floatSliderOption` in the patcher.
 *
 * The readout doubles as the button that reveals a text field, because a slider alone
 * cannot comfortably hit an exact value on a wide range.
 *
 * @param value The current value, already clamped into `[min, max]` by the caller.
 * @param isInteger Whether the value is shown and reported without decimals.
 * @param onValueChange Called once the user lets go of the thumb or leaves the input field,
 *   never on every pixel of a drag.
 */
@Composable
fun SliderOptionInput(
    value: Float,
    min: Float,
    max: Float,
    step: Float?,
    isInteger: Boolean,
    onValueChange: (Float) -> Unit
) {
    val view = LocalView.current
    var dragging by remember { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var position by remember { mutableFloatStateOf(snapSliderValue(value, min, max, step)) }

    // Follow the value when something else changes it, such as the reset action
    LaunchedEffect(value) {
        if (!dragging) position = snapSliderValue(value, min, max, step)
    }

    // A drag stays glued to the finger, only changes from elsewhere glide into place
    val glidingPosition by animateFloatAsState(
        targetValue = position,
        animationSpec = if (dragging) snap() else spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "sliderPosition"
    )

    SliderOptionFrame(
        min = min,
        max = max,
        step = step,
        isInteger = isInteger,
        editing = editing,
        readout = {
            SliderValuePill(
                label = formatSliderValue(position, isInteger, step),
                active = dragging || editing,
                onClick = { editing = !editing }
            )
        },
        input = {
            SliderTextInput(
                value = position,
                min = min,
                max = max,
                step = step,
                isInteger = isInteger,
                onCommit = {
                    position = it
                    onValueChange(it)
                }
            )
        }
    ) {
        val sliderState = remember(min, max, step) {
            SliderState(
                value = position,
                steps = tickCount(min, max, step),
                trackRange = min..max
            )
        }
        // A drag stays on the finger, every other source of a value glides in
        sliderState.value = if (dragging) position else glidingPosition
        Slider(
            state = sliderState,
            onValueChange = { raw ->
                dragging = true
                val snapped = snapSliderValue(raw, min, max, step)
                if (snapped != position) {
                    position = snapped
                    if (step != null) view.performSliderTick()
                }
            },
            onValueChangeFinished = {
                dragging = false
                onValueChange(position)
            },
            colors = accentSliderColors(),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/**
 * A two thumb slider for a patch option declared as a range, for example `intRangeOption`
 * or `floatRangeOption` in the patcher.
 *
 * @param value The current range, already clamped into `[min, max]` by the caller.
 * @param onValueChange Called with the ordered pair once the user lets go of a thumb or
 *   leaves one of the input fields.
 */
@Composable
fun RangeSliderOptionInput(
    value: ClosedFloatingPointRange<Float>,
    min: Float,
    max: Float,
    step: Float?,
    isInteger: Boolean,
    onValueChange: (ClosedFloatingPointRange<Float>) -> Unit
) {
    val view = LocalView.current
    var dragging by remember { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var position by remember { mutableStateOf(snapSliderRange(value, min, max, step)) }

    LaunchedEffect(value) {
        if (!dragging) position = snapSliderRange(value, min, max, step)
    }

    SliderOptionFrame(
        min = min,
        max = max,
        step = step,
        isInteger = isInteger,
        editing = editing,
        readout = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SliderValuePill(
                    label = formatSliderValue(position.start, isInteger, step),
                    active = dragging || editing,
                    onClick = { editing = !editing }
                )
                SliderPairConnector()
                SliderValuePill(
                    label = formatSliderValue(position.endInclusive, isInteger, step),
                    active = dragging || editing,
                    onClick = { editing = !editing }
                )
            }
        },
        input = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)
            ) {
                SliderTextInput(
                    value = position.start,
                    min = min,
                    max = position.endInclusive,
                    step = step,
                    isInteger = isInteger,
                    label = stringResource(R.string.patch_option_slider_range_start),
                    modifier = Modifier.weight(1f),
                    onCommit = {
                        position = it..position.endInclusive
                        onValueChange(position)
                    }
                )
                SliderTextInput(
                    value = position.endInclusive,
                    min = position.start,
                    max = max,
                    step = step,
                    isInteger = isInteger,
                    label = stringResource(R.string.patch_option_slider_range_end),
                    modifier = Modifier.weight(1f),
                    onCommit = {
                        position = position.start..it
                        onValueChange(position)
                    }
                )
            }
        }
    ) {
        val rangeState = remember(min, max, step) {
            RangeSliderState(
                startValue = position.start,
                endValue = position.endInclusive,
                steps = tickCount(min, max, step),
                trackRange = min..max
            )
        }
        // Both thumbs are driven by `position`, which the text inputs and the caller also move
        rangeState.startValue = position.start
        rangeState.endValue = position.endInclusive
        RangeSlider(
            state = rangeState,
            onValueChange = { raw ->
                dragging = true
                val snapped = snapSliderRange(raw, min, max, step)
                if (snapped != position) {
                    position = snapped
                    if (step != null) view.performSliderTick()
                }
            },
            onValueChangeFinished = {
                dragging = false
                onValueChange(position)
            },
            colors = accentSliderColors(),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/**
 * Everything around the track, which is the same whether the option holds one value or two: the
 * scale with the readout between its ends, and the exact value input. The option's title and
 * description are the card's around it.
 */
@Composable
private fun SliderOptionFrame(
    min: Float,
    max: Float,
    step: Float?,
    isInteger: Boolean,
    editing: Boolean,
    readout: @Composable () -> Unit,
    input: @Composable () -> Unit,
    slider: @Composable () -> Unit
) {
    FoldingColumn(spacing = Defaults.SpaceSmall, modifier = Modifier.fillMaxWidth()) {
        slider()

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SliderScaleLabel(formatSliderValue(min, isInteger, step))
            Spacer(Modifier.weight(1f))
            readout()
            Spacer(Modifier.weight(1f))
            SliderScaleLabel(formatSliderValue(max, isInteger, step))
        }

        FoldingVisibility(visible = editing) {
            input()
        }
    }
}

/**
 * Exact value input for a slider. What is typed is only reported once the field is left or
 * the keyboard action is confirmed, so a half typed number is never clamped away mid-keystroke.
 * While the field is not focused it keeps following the thumb.
 */
@Composable
private fun SliderTextInput(
    value: Float,
    min: Float,
    max: Float,
    step: Float?,
    isInteger: Boolean,
    modifier: Modifier = Modifier,
    label: String? = null,
    onCommit: (Float) -> Unit
) {
    val text = rememberTextFieldState(formatSliderValue(value, isInteger, step))
    var focused by remember { mutableStateOf(false) }
    val parsed = text.text.toString().toFloatOrNull()
    val isInvalid = parsed == null || parsed < min || parsed > max

    LaunchedEffect(value) {
        if (!focused) text.setTextAndPlaceCursorAtEnd(formatSliderValue(value, isInteger, step))
    }

    fun commit() {
        val snapped = snapSliderValue(parsed ?: value, min, max, step)
        text.setTextAndPlaceCursorAtEnd(formatSliderValue(snapped, isInteger, step))
        onCommit(snapped)
    }

    AppDialogTextField(
        modifier = modifier.onFocusChanged { state ->
            val wasFocused = focused
            focused = state.isFocused
            if (wasFocused && !state.isFocused) commit()
        },
        state = text,
        label = label?.let { { Text(it) } },
        placeholder = {
            Text(
                stringResource(
                    if (isInteger) R.string.patch_option_enter_number
                    else R.string.patch_option_enter_decimal
                )
            )
        },
        isError = isInvalid,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (isInteger) KeyboardType.Number else KeyboardType.Decimal,
            imeAction = ImeAction.Done
        ),
        onDone = ::commit
    )
}
