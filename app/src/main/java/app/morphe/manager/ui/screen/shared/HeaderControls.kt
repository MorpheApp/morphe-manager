/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * How the controls of a header or a panel are drawn: its title actions and the search field they
 * open, one size and one see-through glass on every header, so what lies under them shows through.
 */
object HeaderControlDefaults {
    /** Size of a title action, and the height of the search field it opens into. */
    val Size = 40.dp

    /**
     * Fill of a control in [accent] where the header has one and a [neutralVeil] otherwise. While
     * it is [active], such as an engaged toggle, it takes the [leadContainer], told apart by its
     * [activeBorder] alone. A veil rather than a gray of its own, so the control stands out of a
     * tinted panel as it does out of the page.
     */
    @Composable
    fun container(accent: Color? = LocalAccent.current, active: Boolean = false): Color = when {
        active -> leadContainer(accent)
        accent != null -> accent.copy(alpha = AccentAlpha.STEP)
        else -> neutralVeil()
    }

    /** Fill of a control that leads its header, such as an add or reset action. */
    @Composable
    fun leadContainer(accent: Color? = LocalAccent.current): Color = tint(accent).copy(alpha = AccentAlpha.LEAD)

    /** Edge of an [active] control, so its state reads without a solid fill. Null while idle. */
    @Composable
    fun activeBorder(active: Boolean, accent: Color? = LocalAccent.current): Color? =
        if (active) tint(accent).copy(alpha = ACTIVE_BORDER_ALPHA) else null

    /** Content over a [container], the header's text as every fill here is see-through. */
    @Composable
    fun content(container: Color): Color = appAccentContent(container)

    /** The color that controls step up into: the header's own, or the theme's where it has none. */
    @Composable
    private fun tint(accent: Color?): Color = accent ?: MaterialTheme.colorScheme.primary

    private const val ACTIVE_BORDER_ALPHA = 0.6f
}
