/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.appearance

import android.text.format.DateFormat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import app.morphe.manager.domain.manager.BackgroundType
import app.morphe.manager.domain.manager.RandomInterval
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.theme.SeasonalEvent
import app.morphe.manager.ui.theme.backgroundOver
import app.morphe.manager.ui.theme.scaledBy
import app.morphe.manager.ui.viewmodel.ThemeSettingsViewModel
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import org.koin.androidx.compose.koinViewModel
import java.time.format.DateTimeFormatter

/** Settings row naming the current background, opening [BackgroundsScreen]. */
@Composable
fun BackgroundSettingsItem(
    selectedBackground: BackgroundType,
    selectedInterval: RandomInterval,
    onClick: () -> Unit
) {
    val name = stringResource(selectedBackground.displayNameResId)
    SettingsItem(
        onClick = onClick,
        title = stringResource(R.string.settings_appearance_background),
        subtitle = if (selectedBackground == BackgroundType.RANDOM) {
            "$name · ${stringResource(selectedInterval.labelResId)}"
        } else name,
        leadingContent = { ThemedIcon(icon = backgroundIcon(selectedBackground)) }
    )
}

/**
 * Background animation picker, each tile a miniature of the animation itself. A pick applies at once
 * and plays behind the page, which stays open to try another.
 *
 * Below the tiles sit how often RANDOM changes, the parallax every background but NONE can take and
 * the switch for seasonal themes, which put an event's own background over the pick while the event
 * runs, with a notice of how long it stays.
 */
@Composable
fun BackgroundsScreen(onBack: () -> Unit, viewModel: ThemeSettingsViewModel = koinViewModel()) {
    val selectedBackground by viewModel.prefs.backgroundType.getAsState()
    val selectedInterval by viewModel.prefs.randomBackgroundInterval.getAsState()
    val enableParallax by viewModel.prefs.enableBackgroundParallax.getAsState()
    val seasonalThemes by viewModel.prefs.seasonalThemes.getAsState()
    val matrixUnlocked by viewModel.prefs.matrixBackgroundUnlocked.getAsState()
    val seasonalEvent = remember { SeasonalEvent.on() }
    val randomBackground =
        if (selectedBackground == BackgroundType.RANDOM) rememberRandomBackground(viewModel.prefs) else null

    val shownBackground = seasonalEvent.backgroundOver(selectedBackground, seasonalThemes)
    val locale = LocalConfiguration.current.locales[0]
    val seasonalNotice = seasonalEvent?.let { event ->
        val pattern = DateFormat.getBestDateTimePattern(locale, "MMMMd")
        stringResource(
            R.string.settings_appearance_seasonal_background_notice,
            stringResource(event.background.displayNameResId),
            DateTimeFormatter.ofPattern(pattern, locale).format(event.endDate())
        )
    }

    // Every type, minus the hidden ones still to be found and the ones only an event puts on
    val gridTypes = BackgroundType.entries.filter {
        it !in BackgroundType.SEASONAL && (matrixUnlocked || it !in BackgroundType.HIDDEN)
    }

    SubpageScaffold(
        title = stringResource(R.string.settings_appearance_background),
        onBack = onBack
    ) {
        FoldingColumn(spacing = Defaults.SpaceLarge) {
            // A running event explains why what plays is not the pick
            FoldingContent(value = seasonalNotice.takeIf { shownBackground != selectedBackground }) {
                Notice(
                    text = it,
                    icon = MaterialSymbols.Rounded.Celebration,
                    tone = SemanticTone.Primary,
                    density = NoticeDensity.Compact
                )
            }

            OptionGrid(
                items = gridTypes,
                columns = if (rememberWindowSize().widthSizeClass == WindowWidthSizeClass.Compact) 3 else 4
            ) { type, itemModifier ->
                BackgroundTile(
                    type = type,
                    picture = if (type == BackgroundType.RANDOM) randomBackground else type,
                    selected = type == selectedBackground,
                    onClick = { viewModel.setBackgroundType(type) },
                    modifier = itemModifier
                )
            }

            FoldingVisibility(visible = selectedBackground == BackgroundType.RANDOM) {
                // Vertical tiles so the interval labels never truncate
                OptionGroup(items = RandomInterval.entries) { interval, shape, interactionSource, itemModifier ->
                    ModernIconOptionCard(
                        selected = selectedInterval == interval,
                        onClick = { viewModel.setRandomInterval(interval) },
                        icon = intervalIcon(interval),
                        label = stringResource(interval.labelResId),
                        modifier = itemModifier,
                        compact = true,
                        shape = shape,
                        interactionSource = interactionSource
                    )
                }
            }

            SettingsGroup {
                FoldingVisibility(visible = selectedBackground != BackgroundType.NONE) {
                    SettingsSwitchItem(
                        title = stringResource(R.string.settings_appearance_parallax_effect),
                        subtitle = stringResource(R.string.settings_appearance_parallax_effect_description),
                        icon = MaterialSymbols.Rounded.Screen_rotation,
                        checked = enableParallax,
                        onToggle = { viewModel.toggleBackgroundParallax(enableParallax) }
                    )
                }
                // Stays with NONE too, as an event also brings its own greetings
                SettingsSwitchItem(
                    title = stringResource(R.string.settings_appearance_seasonal_themes),
                    subtitle = stringResource(R.string.settings_appearance_seasonal_themes_description),
                    icon = MaterialSymbols.Rounded.Celebration,
                    checked = seasonalThemes,
                    onToggle = { viewModel.toggleSeasonalThemes(seasonalThemes) }
                )
            }
        }
    }
}

/** Width of a [BackgroundTile] to its height. */
private const val TILE_ASPECT_RATIO = 0.85f

/** Share of its real size a background is drawn at on a tile, so the tile shows a part of it that tells it apart. */
private const val MINIATURE_SCALE = 0.45f

/** Times a miniature is drawn over itself, as what is faint enough to read a page over hardly shows on a tile. */
private const val MINIATURE_LAYERS = 4

/**
 * A background to pick, drawn by the animation itself in miniature: a still picture that comes to
 * life once picked. NONE and RANDOM, having no picture of their own, show an icon.
 *
 * @param picture The background drawn, for RANDOM the one it stands for while it is the pick.
 */
@Composable
private fun BackgroundTile(
    type: BackgroundType,
    picture: BackgroundType?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val fill = cardFill()
    val shape = animateCornersAsState(
        RoundedCornerShape(if (selected) Defaults.CornerExtraLarge else Defaults.CornerLargeIncreased)
    )

    Box(
        modifier = modifier
            .aspectRatio(TILE_ASPECT_RATIO)
            .shapedSelectable(shape, selected = selected, role = Role.RadioButton, onClick = onClick)
            .background(fill)
            .cardBorder(
                if (selected) CardBorder.state(colors.primary, width = 2.dp) else CardBorder.neutral,
                shape
            )
    ) {
        if (picture != null) BackgroundMiniature(type = picture, playing = selected)
        if (type == BackgroundType.NONE || type == BackgroundType.RANDOM) {
            ThemedIcon(
                icon = backgroundIcon(type),
                size = 32.dp,
                tint = if (selected) colors.primary else colors.onSurfaceVariant,
                modifier = Modifier.align(Alignment.Center)
            )
        }

        Text(
            text = stringResource(type.displayNameResId),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = colors.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                // Fades the picture out under the name
                .background(Brush.verticalGradient(0f to fill.copy(alpha = 0f), 0.6f to fill.copy(alpha = 0.8f)))
                .padding(
                    start = Defaults.SpaceMedium,
                    top = Defaults.SpaceLarge,
                    end = Defaults.SpaceMedium,
                    bottom = Defaults.SpaceMedium
                )
        )

        AnimatedVisibility(
            visible = selected,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(Defaults.SpaceSmall),
            enter = Animations.popEnter,
            exit = Animations.popExit
        ) {
            StatusCircleIcon(
                icon = MaterialSymbols.Rounded.Check,
                containerColor = colors.primary,
                contentColor = colors.onPrimary,
                size = Defaults.IconSize
            )
        }
    }
}

/** The background of [type] at [MINIATURE_SCALE], standing still unless [playing]. */
@Composable
private fun BackgroundMiniature(type: BackgroundType, playing: Boolean) {
    val density = LocalDensity.current
    val miniature = remember(density) { density.scaledBy(MINIATURE_SCALE) }
    CompositionLocalProvider(LocalDensity provides miniature) {
        Box(
            modifier = Modifier
                .drawWithContent { repeat(MINIATURE_LAYERS) { drawContent() } }
                // Kept as a bitmap while it stands still, so scrolling the page never draws it anew
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        ) {
            AnimatedBackground(
                type = type,
                enableParallax = false,
                speedMultiplier = { if (playing) 1f else 0f }
            )
        }
    }
}

private fun backgroundIcon(type: BackgroundType): ImageVector = when (type) {
    BackgroundType.CIRCLES   -> MaterialSymbols.Rounded.Circle
    BackgroundType.RINGS     -> MaterialSymbols.Rounded.Adjust
    BackgroundType.MESH      -> MaterialSymbols.Rounded.Grid_3x3
    BackgroundType.SPACE     -> MaterialSymbols.Rounded.Auto_awesome
    BackgroundType.SHAPES    -> MaterialSymbols.Rounded.Pentagon
    BackgroundType.SNOW      -> MaterialSymbols.Rounded.Ac_unit
    BackgroundType.HALLOWEEN -> MaterialSymbols.Rounded.Nights_stay
    BackgroundType.FIREWORKS -> MaterialSymbols.Rounded.Flare
    BackgroundType.GRID      -> MaterialSymbols.Rounded.Apps
    BackgroundType.PARTICLES -> MaterialSymbols.Rounded.Bubble_chart
    BackgroundType.LAVA      -> MaterialSymbols.Rounded.Water_drop
    BackgroundType.MATRIX    -> MaterialSymbols.Rounded.Code
    BackgroundType.NONE      -> MaterialSymbols.Rounded.Visibility_off
    BackgroundType.RANDOM    -> MaterialSymbols.Rounded.Shuffle
}

private fun intervalIcon(interval: RandomInterval): ImageVector = when (interval) {
    RandomInterval.ON_LAUNCH    -> MaterialSymbols.Rounded.Play_circle
    RandomInterval.DAILY        -> MaterialSymbols.Rounded.Today
    RandomInterval.EVERY_3_DAYS -> MaterialSymbols.Rounded.Date_range
}
