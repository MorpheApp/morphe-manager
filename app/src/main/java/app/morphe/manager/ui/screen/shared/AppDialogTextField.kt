/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

@Composable
private fun dialogTextFieldColors(): TextFieldColors {
    val textColor = MaterialTheme.colorScheme.onSurface
    return OutlinedTextFieldDefaults.colors(
        focusedTextColor = textColor,
        unfocusedTextColor = textColor,
        disabledTextColor = textColor.copy(alpha = 0.6f),
        focusedBorderColor = textColor.copy(alpha = 0.5f),
        unfocusedBorderColor = textColor.copy(alpha = 0.2f),
        disabledBorderColor = textColor.copy(alpha = 0.1f),
        cursorColor = textColor,
        errorBorderColor = MaterialTheme.colorScheme.error,
        focusedLeadingIconColor = textColor.copy(alpha = 0.7f),
        unfocusedLeadingIconColor = textColor.copy(alpha = 0.5f),
        focusedTrailingIconColor = textColor.copy(alpha = 0.7f),
        unfocusedTrailingIconColor = textColor.copy(alpha = 0.5f),
        focusedLabelColor = textColor.copy(alpha = 0.7f),
        unfocusedLabelColor = textColor.copy(alpha = 0.5f),
        focusedPlaceholderColor = textColor.copy(alpha = 0.4f),
        unfocusedPlaceholderColor = textColor.copy(alpha = 0.4f)
    )
}

/** The buttons at the end of a dialog field, kept clear of its border. */
@Composable
private fun FieldActions(content: @Composable RowScope.() -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceExtraSmall),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(end = Defaults.SpaceExtraSmall),
        content = content
    )
}

@Composable
private fun FieldActionButton(onClick: () -> Unit, icon: ImageVector, contentDescription: String) {
    TooltipIconButton(
        onClick = onClick,
        icon = icon,
        contentDescription = contentDescription,
        modifier = Modifier.size(40.dp)
    )
}

/**
 * The text of a field whose value is kept elsewhere, which tells what is typed from what is set.
 */
@Stable
private class FieldText(val state: TextFieldState) {
    /** The text as it was last typed or set. */
    private var known = state.text.toString()

    /** Sets the text to one that was not typed, with the cursor after it. */
    fun show(text: String) {
        if (text == known) return
        known = text
        state.setTextAndPlaceCursorAtEnd(text)
    }

    /** Hands each text typed to [onTyped]. */
    suspend fun collectTyped(onTyped: (String) -> Unit) = snapshotFlow { state.text.toString() }.collect { text ->
        if (text == known) return@collect
        known = text
        onTyped(text)
    }
}

@Composable
private fun rememberFieldText(initial: String): FieldText {
    val state = rememberTextFieldState(initial)
    return remember(state) { FieldText(state) }
}

/**
 * The text of a field whose [value] is kept elsewhere, such as among a patch's options. What is
 * typed goes to [onValueChange], and a [value] set otherwise, such as by a picker, replaces it.
 */
@Composable
fun rememberSyncedTextFieldState(value: String, onValueChange: (String) -> Unit): TextFieldState {
    val text = rememberFieldText(value)
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    LaunchedEffect(text) { text.collectTyped { currentOnValueChange(it) } }
    LaunchedEffect(value) { text.show(value) }
    return text.state
}

/**
 * Styled [OutlinedTextField] of one line, with a clear button and folder or file pickers.
 *
 * @param onDone What the keyboard's own button does, for a field whose [keyboardOptions] name one.
 */
@Composable
fun AppDialogTextField(
    state: TextFieldState,
    modifier: Modifier = Modifier,
    label: @Composable (TextFieldLabelScope.() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    isError: Boolean = false,
    showClearButton: Boolean = false,
    onFolderPickerClick: (() -> Unit)? = null,
    onFilePickerClick: (() -> Unit)? = null,
    inputTransformation: InputTransformation? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    onDone: (() -> Unit)? = null
) {
    TextFieldLine {
        OutlinedTextField(
            state = state,
            label = label,
            placeholder = placeholder,
            leadingIcon = leadingIcon,
            trailingIcon = {
                if (showClearButton || onFolderPickerClick != null || onFilePickerClick != null) {
                    FieldActions {
                        // Clear button
                        if (showClearButton && state.text.isNotBlank()) {
                            FieldActionButton(
                                onClick = { state.clearText() },
                                icon = MaterialSymbols.Rounded.Close,
                                contentDescription = stringResource(R.string.clear)
                            )
                        }

                        // Folder picker button
                        if (onFolderPickerClick != null) {
                            FieldActionButton(
                                onClick = onFolderPickerClick,
                                icon = MaterialSymbols.Rounded.Folder_open,
                                contentDescription = stringResource(R.string.select_folder)
                            )
                        }

                        // File picker button
                        if (onFilePickerClick != null) {
                            FieldActionButton(
                                onClick = onFilePickerClick,
                                icon = MaterialSymbols.Rounded.Draft.autoMirrored,
                                contentDescription = stringResource(R.string.select_file)
                            )
                        }
                    }
                } else {
                    trailingIcon?.invoke()
                }
            },
            isError = isError,
            inputTransformation = inputTransformation,
            keyboardOptions = keyboardOptions,
            onKeyboardAction = onDone?.let { done -> KeyboardActionHandler { done() } },
            lineLimits = TextFieldLineLimits.SingleLine,
            modifier = modifier.fillMaxWidth(),
            shape = RoundedCornerShape(Defaults.CornerMedium),
            colors = dialogTextFieldColors()
        )
    }
}

/**
 * Styled [OutlinedSecureTextField] for dialogs, keeping what is typed hidden until its toggle
 * shows it.
 */
@Composable
fun AppDialogPasswordField(
    state: TextFieldState,
    modifier: Modifier = Modifier,
    label: @Composable (TextFieldLabelScope.() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    isError: Boolean = false,
    enabled: Boolean = true,
    showClearButton: Boolean = false
) {
    var passwordVisible by rememberSaveable { mutableStateOf(false) }

    TextFieldLine {
        OutlinedSecureTextField(
            state = state,
            label = label,
            placeholder = placeholder,
            leadingIcon = leadingIcon,
            trailingIcon = {
                FieldActions {
                    // Password visibility toggle
                    FieldActionButton(
                        onClick = { passwordVisible = !passwordVisible },
                        icon = if (passwordVisible) {
                            MaterialSymbols.Rounded.Visibility_off
                        } else {
                            MaterialSymbols.Rounded.Visibility
                        },
                        contentDescription = if (passwordVisible) {
                            stringResource(R.string.settings_system_hide_password_field)
                        } else {
                            stringResource(R.string.settings_system_show_password_field)
                        }
                    )

                    // Clear button
                    if (showClearButton && state.text.isNotBlank()) {
                        FieldActionButton(
                            onClick = { state.clearText() },
                            icon = MaterialSymbols.Rounded.Close,
                            contentDescription = stringResource(R.string.clear)
                        )
                    }
                }
            },
            isError = isError,
            enabled = enabled,
            textObfuscationMode = if (passwordVisible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
            modifier = modifier.fillMaxWidth(),
            shape = RoundedCornerShape(Defaults.CornerMedium),
            colors = dialogTextFieldColors()
        )
    }
}

/**
 * Styled [OutlinedTextField] with the presets of [dropdownItems] on a menu, besides a folder
 * picker and a clear button.
 *
 * The field takes typed input and the arrow opens the presets, each announced on its own to a
 * screen reader. With [allowCustomValue] off the field is read-only and opens the presets itself.
 *
 * Until the field is focused it shows the name of the preset its value matches. Focusing it on a
 * preset starts an empty input, so a custom value replaces the preset rather than being typed
 * onto it, and an empty field shows the value in effect as its placeholder.
 *
 * @param dropdownItems Map of display name to value shown in the dropdown menu.
 * @param allowCustomValue Whether a value besides [dropdownItems] can be typed in.
 */
@Composable
fun AppDialogDropdownTextField(
    value: String,
    onValueChange: (String) -> Unit,
    dropdownItems: Map<String, String>,
    modifier: Modifier = Modifier,
    allowCustomValue: Boolean = true,
    placeholder: @Composable (() -> Unit)? = null,
    showClearButton: Boolean = false,
    onFolderPickerClick: (() -> Unit)? = null
) {
    var expanded by remember { mutableStateOf(false) }
    var isFocused by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val currentOnValueChange by rememberUpdatedState(onValueChange)

    val presetName = dropdownItems.entries.find { it.value == value }?.key
    val text = rememberFieldText(presetName ?: value)
    val shown = text.state.text.toString()
    val inEffect = value.takeIf { it.isNotBlank() && it != shown } ?: presetName

    LaunchedEffect(text) { text.collectTyped { currentOnValueChange(it) } }
    LaunchedEffect(value, presetName) {
        // While it is typed in, the owner turning a cleared value into a preset leaves the field empty
        if (!isFocused || presetName == null) text.show(presetName ?: value)
    }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = modifier.fillMaxWidth()
    ) {
        TextFieldLine {
            OutlinedTextField(
                state = text.state,
                readOnly = !allowCustomValue,
                placeholder = placeholder ?: inEffect?.let { value ->
                    { Text(value, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                },
                lineLimits = TextFieldLineLimits.SingleLine,
                trailingIcon = {
                    FieldActions {
                        // Folder picker button
                        if (onFolderPickerClick != null) {
                            FieldActionButton(
                                onClick = onFolderPickerClick,
                                icon = MaterialSymbols.Rounded.Folder_open,
                                contentDescription = stringResource(R.string.select_folder)
                            )
                        }

                        // Clear button, hidden while the field already shows nothing
                        if (showClearButton && shown.isNotBlank()) {
                            FieldActionButton(
                                onClick = { text.state.clearText() },
                                icon = MaterialSymbols.Rounded.Close,
                                contentDescription = stringResource(R.string.clear)
                            )
                        }

                        // Dropdown arrow. On an editable field it is the only anchor, so opening the
                        // presets leaves the field unfocused and the keyboard closed
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(40.dp)
                                .then(
                                    if (allowCustomValue) {
                                        Modifier.menuAnchor(ExposedDropdownMenuAnchorType.SecondaryEditable)
                                    } else Modifier
                                )
                        ) {
                            Icon(
                                imageVector = if (expanded)
                                    MaterialSymbols.Rounded.Expand_less
                                else
                                    MaterialSymbols.Rounded.Expand_more,
                                contentDescription = null
                            )
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (allowCustomValue) {
                            Modifier.onFocusChanged { state ->
                                if (state.isFocused == isFocused) return@onFocusChanged
                                isFocused = state.isFocused
                                text.show(if (isFocused && presetName != null) "" else presetName ?: value)
                            }
                        } else {
                            Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                        }
                    ),
                shape = RoundedCornerShape(Defaults.CornerMedium),
                colors = dialogTextFieldColors()
            )
        }

        AppExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            dropdownItems.forEach { [displayName, itemValue] ->
                AppDropdownMenuItem(
                    text = displayName,
                    selected = itemValue == value,
                    onClick = {
                        onValueChange(itemValue)
                        expanded = false
                        // A picked preset ends any typing, so the field shows its name again
                        focusManager.clearFocus()
                    }
                )
            }
        }
    }
}
