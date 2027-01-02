/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Spinner standing in for the icon or switch of a control that is busy.
 * Content still loading shows a [PulsingLogoIndicator] instead.
 */
@Composable
fun InlineSpinner(
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    color: Color = ProgressIndicatorDefaults.circularColor
) {
    CircularProgressIndicator(
        modifier = modifier.size(size),
        color = color,
        strokeWidth = 2.dp
    )
}
