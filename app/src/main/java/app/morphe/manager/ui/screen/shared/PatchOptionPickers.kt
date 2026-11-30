/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/**
 * Picker row: the main "select…" outlined button plus an inline trailing
 * [MaterialSymbols.Rounded.Close] icon button. The clear button is only rendered when
 * [selectedPath] is not blank.
 */
@Composable
fun PickerButtonRow(
    label: String,
    selectedPath: String,
    icon: ImageVector,
    onPick: () -> Unit,
    onClear: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceExtraSmall),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppDialogOutlinedButton(
            text = label,
            textSuffix = selectedPath.takeIf { it.isNotBlank() },
            icon = icon,
            onClick = onPick,
            modifier = Modifier.weight(1f),
        )

        if (selectedPath.isNotBlank()) {
            TooltipIconButton(
                onClick = onClear,
                icon = MaterialSymbols.Rounded.Close,
                contentDescription = stringResource(R.string.clear),
                modifier = Modifier.size(40.dp),
                tint = dialogTextColor().copy(alpha = 0.7f),
            )
        }
    }
}

/**
 * Dropdown for an option that declares a set of values. Used both while patching and by the
 * simple mode option dialogs, so an option is offered the same way wherever it is edited.
 *
 * A value the option declares as null stands for "let the patch decide", so picking it clears
 * the stored value instead of writing a blank the patch would reject as invalid.
 *
 * When [allowCustomValue] is true and a custom value (or explicit "custom" preset) is active,
 * an editable text field is dynamically unfolded below the dropdown within the same card.
 *
 * @param allowCustomValue Whether a value besides [presets] can be typed in.
 */
@Composable
fun DropdownOptionField(
    value: String,
    presets: Map<String, Any?>,
    allowCustomValue: Boolean = true,
    onValueChange: (Any?) -> Unit
) {
    // Convert presets to String map for dropdown: display name -> value as string
    val dropdownItems = remember(presets) {
        presets.mapValues { it.value?.toString().orEmpty() }
    }

    val declared = presets.entries.find { it.value?.toString().orEmpty() == value }
    val isCustomActive = allowCustomValue && (declared?.value == "custom" || (declared == null && value.isNotBlank()))

    Column(verticalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)) {
        AppDialogDropdownTextField(
            value = value,
            onValueChange = { newValue ->
                // The dropdown hands back what is rendered, so the declared value is matched
                // the same way. Anything else is text the user typed in the field
                val matched = presets.entries.find { it.value?.toString().orEmpty() == newValue }

                onValueChange(
                    if (matched != null) matched.value else newValue.takeIf { it.isNotBlank() }
                )
            },
            dropdownItems = dropdownItems,
            allowCustomValue = allowCustomValue
        )

        AnimatedVisibility(
            visible = isCustomActive,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            AppDialogTextField(
                value = if (declared?.value == "custom") "" else value,
                onValueChange = { newText ->
                    onValueChange(newText.ifBlank { "custom" })
                },
                placeholder = {
                    Text(stringResource(R.string.settings_advanced_patch_options_custom_branding_app_name_hint))
                },
                showClearButton = true
            )
        }
    }
}
