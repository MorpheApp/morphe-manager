/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.appearance

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.morphe.manager.R
import app.morphe.manager.domain.manager.AppIcon
import app.morphe.manager.domain.manager.IconBackground
import app.morphe.manager.domain.manager.IconMark
import app.morphe.manager.domain.manager.of
import app.morphe.manager.domain.manager.on
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.ThemeSettingsViewModel
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.Check
import org.koin.androidx.compose.koinViewModel

/** Settings row showing the launcher icon in use, opening [LauncherIconScreen]. */
@Composable
fun LauncherIconSettingsItem(currentIcon: AppIcon, onClick: () -> Unit) {
    SettingsItem(
        onClick = onClick,
        title = stringResource(R.string.settings_appearance_app_icon_selector_title),
        subtitle = appIconName(currentIcon),
        leadingContent = { AppIconPreview(icon = currentIcon, size = Defaults.IconSize) }
    )
}

/**
 * Builds the launcher icon from a background and a logo. The result is confirmed before the
 * launcher icon is swapped.
 */
@Composable
fun LauncherIconScreen(onBack: () -> Unit, viewModel: ThemeSettingsViewModel = koinViewModel()) {
    val currentIcon = viewModel.appIcon
    // The icon being built, only applied once confirmed
    var pending by rememberSaveable { mutableStateOf(currentIcon) }
    var confirming by remember { mutableStateOf(false) }

    if (confirming) {
        ConfirmDialog(
            title = stringResource(R.string.settings_appearance_app_icon_change_dialog_title),
            message = htmlStringResource(
                R.string.settings_appearance_app_icon_change_restarts,
                appIconName(pending)
            ),
            primaryText = stringResource(R.string.settings_appearance_app_icon_change_dialog_confirm),
            isPrimaryDestructive = false,
            onConfirm = {
                viewModel.applyAppIcon(pending)
                onBack()
            },
            onDismiss = { confirming = false }
        )
    }

    PreviewScaffold(
        title = stringResource(R.string.settings_appearance_app_icon_selector_title),
        onBack = onBack,
        preview = { IconPreviewCard(pending) },
        footer = {
            AppButton(
                text = stringResource(R.string.apply),
                onClick = { confirming = true },
                enabled = pending != currentIcon,
                modifier = Modifier.fillMaxWidth()
            )
        }
    ) {
        // Above the grid, as the background picked there decides which logos are offered
        SettingsSection(title = stringResource(R.string.settings_appearance_app_icon_mark)) {
            IconMarks(pending = pending, onPick = { pending = it })
        }
        SettingsSection(title = stringResource(R.string.settings_appearance_app_icon_background)) {
            OptionGrid(items = IconBackground.entries, columns = BACKGROUND_COLUMNS) { background, itemModifier ->
                val icon = pending.on(background)
                IconSwatch(
                    icon = icon,
                    selected = background == pending.background,
                    onClick = { pending = icon },
                    modifier = itemModifier
                )
            }
        }
    }
}

/** A launcher icon drawn at [size] in the shape the launcher gives it. */
@Composable
private fun AppIconPreview(icon: AppIcon, size: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val iconPainter = rememberDrawablePainter(
        drawable = remember(icon) { ContextCompat.getDrawable(context, icon.launcherIconResId) }
    )
    Image(
        painter = iconPainter,
        contentDescription = null,
        modifier = modifier
            .size(size)
            .clip(AppIconShape)
    )
}

/** Backgrounds to a row, which lays all of them out as a square. */
private const val BACKGROUND_COLUMNS = 4

/** The icon being built, large enough to tell its details, beside the name it goes by in the settings. */
@Composable
private fun IconPreviewCard(icon: AppIcon) {
    SurfaceCard(showBorder = true, cornerRadius = Defaults.CornerLargeIncreased) {
        Row(
            modifier = Modifier.padding(Defaults.SpaceLarge),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceLarge)
        ) {
            LayeredIconPreview(background = icon.background, mark = icon.mark, size = 88.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                CrossfadeText(
                    text = appIconName(icon),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    transitionSpec = Animations.fadeCrossfade(200),
                    label = "icon_name"
                )
            }
        }
    }
}

/** One background, drawn as the [icon] it makes with its name below, as a launcher shows an app. */
@Composable
private fun IconSwatch(
    icon: AppIcon,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .shapedSelectable(SelectionTileShape, selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = Defaults.SpaceExtraSmall),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)
    ) {
        MarkedIcon(
            mark = MaterialSymbols.Rounded.Check.takeIf { selected },
            markColor = colors.primary,
            iconSize = 60.dp
        ) {
            AppIconPreview(icon = icon, size = 60.dp, modifier = Modifier.iconEdge())
        }
        Text(
            text = stringResource(icon.background.displayNameResId),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) colors.onSurface else colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * The logos to put on the background picked. One that does not read on it has no icon and stays
 * off, still showing what it would look like there.
 */
@Composable
private fun IconMarks(pending: AppIcon, onPick: (AppIcon) -> Unit) {
    OptionGroup(items = IconMark.entries) { mark, shape, interactionSource, itemModifier ->
        val icon = AppIcon.of(pending.background, mark)
        SelectionTile(
            selected = pending.mark == mark,
            onClick = { icon?.let(onPick) },
            label = stringResource(mark.displayNameResId),
            minHeight = 96.dp,
            modifier = itemModifier,
            enabled = icon != null,
            shape = shape,
            interactionSource = interactionSource
        ) {
            LayeredIconPreview(
                background = pending.background,
                mark = mark,
                size = 48.dp,
                modifier = Modifier.alpha(if (icon != null) 1f else 0.35f)
            )
        }
    }
}

/**
 * An icon drawn from its two layers rather than as one picture, so a new background flows in
 * under the logo and a new logo pops in over the background. It is cut to the launcher's own icon
 * shape, so the preview looks the way the icon will on the home screen.
 */
@Composable
private fun LayeredIconPreview(
    background: IconBackground,
    mark: IconMark,
    size: Dp,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(AppIconShape)
            .iconEdge(),
        contentAlignment = Alignment.Center
    ) {
        Crossfade(targetState = background, animationSpec = tween(350), label = "icon_background") { background ->
            IconLayer(drawableResId = background.drawableResId, size = size)
        }
        AnimatedContent(
            targetState = mark,
            transitionSpec = {
                (scaleIn(initialScale = 0.6f, animationSpec = spring(dampingRatio = 0.55f, stiffness = 400f)) +
                    fadeIn(tween(200))) togetherWith (scaleOut(targetScale = 1.2f) + fadeOut(tween(150)))
            },
            label = "icon_mark"
        ) { mark ->
            IconLayer(drawableResId = mark.drawableResId, size = size)
        }
    }
}

/** Keeps a light icon apart from a light page, as the wallpaper does on the home screen. */
@Composable
private fun Modifier.iconEdge(): Modifier =
    cardBorder(CardBorder.of(MaterialTheme.colorScheme.outlineVariant), AppIconShape)

/**
 * One layer of an adaptive icon. A layer is 108 dp across with the icon in its middle 72, so it is
 * drawn half again as large as [size] and cropped to it, as a launcher does.
 */
@Composable
private fun IconLayer(@DrawableRes drawableResId: Int, size: Dp) {
    val context = LocalContext.current
    val painter = rememberDrawablePainter(
        drawable = remember(drawableResId) { ContextCompat.getDrawable(context, drawableResId) }
    )
    Image(
        painter = painter,
        contentDescription = null,
        contentScale = ContentScale.FillBounds,
        modifier = Modifier.requiredSize(size * 1.5f)
    )
}

/**
 * Name of [icon]: its background's, with the logo added where it is not the one that background
 * comes with in its preset.
 */
@Composable
private fun appIconName(icon: AppIcon): String {
    val background = stringResource(icon.background.displayNameResId)
    if (icon.mark == icon.background.baseMark) return background
    return stringResource(
        R.string.settings_appearance_app_icon_combined,
        background,
        stringResource(icon.mark.displayNameResId)
    )
}
