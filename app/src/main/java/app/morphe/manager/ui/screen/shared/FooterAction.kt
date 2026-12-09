/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Link along the foot of a rounded surface, set off from it by a divider, to where what the
 * surface tells of goes on. Its press and focus are rounded at the bottom by [corner], as the
 * surface is, and square under the divider.
 *
 * @param startPadding Room before the text, or before [leading] where there is one.
 * @param leading Drawn before the text, such as the icon of the place the link leads to.
 */
@Composable
fun FooterAction(
    text: String,
    onClick: () -> Unit,
    corner: Dp,
    textColor: Color,
    dividerColor: Color,
    modifier: Modifier = Modifier,
    chevronColor: Color = MaterialTheme.colorScheme.primary,
    textStyle: TextStyle = MaterialTheme.typography.bodyMedium,
    startPadding: Dp = Defaults.SpaceLarge,
    endPadding: Dp = Defaults.SpaceLarge,
    leading: (@Composable () -> Unit)? = null
) {
    Column(modifier = modifier.fillMaxWidth()) {
        HorizontalDivider(color = dividerColor)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .shapedClickable(RoundedCornerShape(bottomStart = corner, bottomEnd = corner), role = Role.Button, onClick = onClick)
                .heightIn(min = FooterActionMinHeight)
                .padding(start = startPadding, end = endPadding),
            horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceMedium),
            verticalAlignment = Alignment.CenterVertically
        ) {
            leading?.invoke()
            Text(
                text = text,
                style = textStyle,
                fontWeight = FontWeight.Medium,
                color = textColor,
                modifier = Modifier.weight(1f)
            )
            ForwardChevronIcon(size = Defaults.IconSizeSmall, tint = chevronColor)
        }
    }
}

private val FooterActionMinHeight = 44.dp
