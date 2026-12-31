/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.app.WallpaperManager
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.morphe.manager.R
import app.morphe.manager.ui.model.IconMeasures
import app.morphe.manager.ui.model.ImageTransform
import app.morphe.manager.ui.model.PickedImage
import app.morphe.manager.ui.model.centeredSquare
import app.morphe.manager.ui.model.maxIconScale
import app.morphe.manager.ui.model.notificationBounds
import app.morphe.manager.ui.model.placeOnLayer
import app.morphe.manager.ui.model.startingTransform
import app.morphe.manager.ui.screen.shared.colorpicker.ColorPresetGrid
import app.morphe.manager.ui.screen.shared.colorpicker.THEME_PRESET_COLORS
import app.morphe.manager.ui.theme.contrastingContent
import app.morphe.manager.ui.theme.darken
import app.morphe.manager.ui.theme.toColorOrNull
import app.morphe.manager.ui.theme.toHexString
import app.morphe.manager.ui.viewmodel.IconCreatorViewModel
import app.morphe.manager.util.*
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/** Measures of the previews and of the editor's own look, see [IconMeasures] for those of the icon. */
private object AdaptiveIconConfig {
    // The status bar draws the canvas of a notification icon about this far across
    val STATUS_BAR_ICON_SIZE = 15.dp

    // Where the patch is given no themed or notification icon it keeps its Morphe logo, which fills
    // the notification canvas and spans this share of the themed layer
    const val FALLBACK_THEMED_LOGO_FRACTION = 0.44f

    // Leaves room around the editor to scroll the page without dragging the picture
    val EDITOR_MAX_WIDTH = 260.dp
    val LAUNCHER_ICON_SIZE = 56.dp
    val SCRIM = Color.Black.copy(alpha = 0.55f)
}

/**
 * Background colors offered for the icon: the theme palette, led by the white most launcher icons
 * sit on, which a theme color has no use for. The one extra swatch also fills the grid's last row.
 */
private val BackgroundPresetColors = listOf(Color.White) + THEME_PRESET_COLORS

/**
 * Page that makes an adaptive icon for the app of [packageName] from a picture and a background color:
 * both layers for every density, plus the monochrome layer and notification icon cut from the
 * picture's transparency where it has any.
 *
 * @param onCreated Handed the folder the icon was written to.
 */
@Composable
fun IconCreatorScreen(
    packageName: String,
    onCreated: (String) -> Unit,
    onBack: () -> Unit,
    viewModel: IconCreatorViewModel = koinViewModel { parametersOf(packageName) }
) {
    val context = LocalContext.current
    val picture = viewModel.picture
    val transform = viewModel.transform
    val background = viewModel.background ?: MaterialTheme.colorScheme.primaryContainer
    var showColorPicker by rememberSaveable { mutableStateOf(false) }

    val openForegroundPicker = rememberPickedImagePicker(viewModel::pick)
    val resetDescription = stringResource(R.string.adaptive_icon_reset_transform)

    // The patch keeps its Morphe logo for the icons a picture without transparency cannot be cut into
    val morpheLogo = rememberDrawablePainter(
        drawable = remember(context) { ContextCompat.getDrawable(context, R.drawable.ic_mpp) }
    )
    val logoFallback = morpheLogo.takeIf { picture?.isOpaque == true }

    // Folder picker for saving
    val openFolderPicker = rememberFolderPickerWithPermission { folder ->
        viewModel.create(folder, background, onCreated)
    }

    CreatorScaffold(
        packageName = packageName,
        title = stringResource(R.string.adaptive_icon_create),
        guideTitle = stringResource(R.string.adaptive_icon_guide),
        guide = listOf(
            stringResource(R.string.adaptive_icon_guide_png_title) to stringResource(R.string.adaptive_icon_guide_png_body),
            stringResource(R.string.adaptive_icon_guide_safe_zones_title) to stringResource(R.string.adaptive_icon_guide_safe_zones_body),
            stringResource(R.string.adaptive_icon_guide_notification_title) to stringResource(R.string.adaptive_icon_guide_notification_body),
            stringResource(R.string.adaptive_icon_guide_monochrome_title) to stringResource(R.string.adaptive_icon_guide_monochrome_body)
        ),
        createEnabled = picture != null,
        isCreating = viewModel.isCreating,
        onCreate = openFolderPicker,
        onBack = onBack
    ) {
        // The picture placed on the icon, with the image picked right on the editor
        CreatorCard(title = stringResource(R.string.adaptive_icon_launcher)) {
            IconEditor(
                foreground = picture?.image,
                maxScale = picture?.maxIconScale() ?: IconMeasures.MAX_SCALE,
                background = background,
                transform = transform,
                onTransformChange = { viewModel.transform = it },
                onSelectImage = openForegroundPicker,
                modifier = Modifier.align(Alignment.CenterHorizontally)
            )

            if (picture != null) {
                Text(
                    text = stringResource(R.string.adaptive_icon_gesture_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )

                // Adaptive scale slider
                ScaleSliderRow(
                    value = transform.scale,
                    onValueChange = { viewModel.transform = transform.copy(scale = it) },
                    valueRange = IconMeasures.MIN_SCALE..picture.maxIconScale()
                ) {
                    SliderResetAction(
                        visible = transform != picture.startingTransform(),
                        contentDescription = resetDescription,
                        onReset = { viewModel.transform = picture.startingTransform() }
                    )
                }

                FoldingColumn(spacing = Defaults.SpaceMedium) {
                    AppDialogOutlinedButton(
                        text = stringResource(R.string.adaptive_icon_change_image),
                        onClick = openForegroundPicker,
                        icon = MaterialSymbols.Rounded.Image,
                        modifier = Modifier.fillMaxWidth()
                    )

                    // Transparency warning shown when the selected image has no transparent pixels
                    FoldingVisibility(visible = picture.isOpaque) {
                        Footnote(
                            text = stringResource(R.string.adaptive_icon_no_transparency_warning),
                            tone = SemanticTone.Warning
                        )
                    }
                }
            }
        }

        // Background color, picked the way every color in the app is
        CreatorCard(title = stringResource(R.string.adaptive_icon_background_color)) {
            ColorPresetGrid(
                colors = BackgroundPresetColors,
                selected = background,
                onSelect = { viewModel.background = it },
                onCustomClick = { showColorPicker = true }
            )
        }

        // Every icon the patch installs, as the device shows it
        CreatorCard(title = stringResource(R.string.adaptive_icon_preview)) {
            HomeScreenPreview(
                appName = KnownApps.getAppName(packageName),
                foreground = picture?.image,
                background = background,
                transform = transform,
                themedFallback = logoFallback
            )

            // Status bar notification preview
            Text(
                text = stringResource(R.string.notification_icon_preview),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            StatusBarPreview(
                picture = picture,
                scale = viewModel.notificationScale,
                fallback = logoFallback
            )

            // Notification scale slider
            if (picture?.isOpaque == false) {
                ScaleSliderRow(
                    value = viewModel.notificationScale,
                    onValueChange = { viewModel.notificationScale = it },
                    valueRange = IconMeasures.MIN_SCALE..IconMeasures.MAX_NOTIFICATION_SCALE
                ) {
                    SliderResetAction(
                        visible = viewModel.notificationScale != 1f,
                        contentDescription = resetDescription,
                        onReset = { viewModel.notificationScale = 1f }
                    )
                }
            }
        }
    }

    // Color picker dialog
    DialogHost(visible = showColorPicker) {
        // The presets are already on the card behind the dialog, so repeating them inside it
        // would only push the panel down
        ColorPickerDialog(
            title = stringResource(R.string.adaptive_icon_background_color),
            currentColor = background.toHexString(),
            presets = emptyList(),
            onColorSelected = { color ->
                color.toColorOrNull()?.let { viewModel.background = it }
                showColorPicker = false
            },
            onDismiss = { showColorPicker = false }
        )
    }
}

/** [logo] recolored to [tint], centered on a square [side] across and spanning [fraction] of it. */
private fun DrawScope.drawCenteredLogo(logo: Painter, side: Float, fraction: Float, tint: Color) {
    val box = side * fraction
    val inset = (side - box) / 2
    translate(inset, inset) {
        with(logo) { draw(Size(box, box), colorFilter = ColorFilter.tint(tint)) }
    }
}

/** Both layers of the icon on a square [side] across, from the draw origin. */
private fun DrawScope.drawIconLayers(
    side: Float,
    background: Color,
    foreground: ImageBitmap?,
    transform: ImageTransform,
    tint: Color? = null
) {
    drawRect(background, size = Size(side, side))
    if (foreground != null) {
        drawPicture(foreground, transform.placeOnLayer(side, IntSize(foreground.width, foreground.height)), tint)
    }
}

/**
 * The whole icon layer, dimmed where the launcher cuts it away and outlined with this device's
 * icon shape. Dragging moves the picture and pinching resizes it, with the safe zone and center
 * guides shown only meanwhile. Without a picture, a tap picks one.
 */
@Composable
private fun IconEditor(
    foreground: ImageBitmap?,
    maxScale: Float,
    background: Color,
    transform: ImageTransform,
    onTransformChange: (ImageTransform) -> Unit,
    onSelectImage: () -> Unit,
    modifier: Modifier = Modifier
) {
    val guideColor = remember(background) { background.contrastingContent() }
    // Read through state in the draw below, so a gesture redraws without rebuilding its cache
    val currentForeground by rememberUpdatedState(foreground)
    val currentBackground by rememberUpdatedState(background)
    val currentTransform by rememberUpdatedState(transform)
    val isGesturing = remember { mutableStateOf(false) }
    val guideAlpha by animateFloatAsState(
        targetValue = if (isGesturing.value || foreground == null) 1f else 0f,
        label = "editor_guides"
    )
    val selectImage = stringResource(R.string.adaptive_icon_select_image)
    val shape = RoundedCornerShape(Defaults.CornerLargeIncreased)

    val input = Modifier.imageEditorInput(
        hasImage = foreground != null,
        transform = transform,
        scaleRange = IconMeasures.MIN_SCALE..maxScale,
        shape = shape,
        selectLabel = selectImage,
        onTransformChange = onTransformChange,
        onGestureChange = { isGesturing.value = it },
        onSelectImage = onSelectImage
    )

    Box(
        modifier = modifier
            .widthIn(max = AdaptiveIconConfig.EDITOR_MAX_WIDTH)
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(shape)
            .then(input)
            .drawWithCache {
                val side = size.width
                val visibleShape = appIconOutline(centeredSquare(side, IconMeasures.VISIBLE_FRACTION))
                val outline = Stroke(width = 2.dp.toPx())
                val dashed = dashedGuideStroke()
                onDrawBehind {
                    val shown = currentTransform
                    drawIconLayers(side, currentBackground, currentForeground, shown)
                    clipPath(visibleShape, ClipOp.Difference) { drawRect(AdaptiveIconConfig.SCRIM) }
                    drawPath(visibleShape, guideColor, style = outline)

                    if (guideAlpha > 0f) {
                        val guide = guideColor.copy(alpha = 0.7f * guideAlpha)
                        drawCircle(guide, radius = side * IconMeasures.SAFE_ZONE_FRACTION / 2, style = dashed)
                        if (currentForeground != null) drawSnapGuides(shown, center, guide, dashed)
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        if (foreground == null) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)
            ) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.Image,
                    contentDescription = null,
                    tint = guideColor,
                    modifier = Modifier.size(36.dp)
                )
                Text(
                    text = selectImage,
                    style = MaterialTheme.typography.titleSmall,
                    color = guideColor
                )
            }
        }
    }
}

/** Two colors of the home screen backdrop, taken from the wallpaper where the system shares them. */
private data class Backdrop(val base: Color, val accent: Color)

@Composable
private fun rememberBackdrop(): Backdrop {
    val context = LocalContext.current
    val fallback = Backdrop(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.tertiaryContainer)
    val wallpaper by produceState<Backdrop?>(null) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) return@produceState
        value = withContext(Dispatchers.Default) {
            WallpaperManager.getInstance(context).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
        }?.let { colors ->
            val base = Color(colors.primaryColor.toArgb())
            Backdrop(base, colors.secondaryColor?.let { Color(it.toArgb()) } ?: base.darken(0.2f))
        }
    }
    return wallpaper ?: fallback
}

/** Colors the launcher draws themed icons in, the background first. */
@Composable
private fun themedIconColors(): Pair<Color, Color> {
    // The launcher follows the system's night mode, not the theme picked in the app
    val dark = Resources.getSystem().configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        return if (dark) {
            colorResource(android.R.color.system_neutral1_800) to colorResource(android.R.color.system_accent1_100)
        } else {
            colorResource(android.R.color.system_accent1_100) to colorResource(android.R.color.system_neutral2_700)
        }
    }
    return MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
}

/** The standard and the themed launcher icon side by side, over the wallpaper's colors. */
@Composable
private fun HomeScreenPreview(
    appName: String,
    foreground: ImageBitmap?,
    background: Color,
    transform: ImageTransform,
    themedFallback: Painter?
) {
    val backdrop = rememberBackdrop()
    val labelColor = remember(backdrop) { backdrop.base.contrastingContent() }
    val [themedBackground, themedForeground] = themedIconColors()

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(168.dp)
            .clip(RoundedCornerShape(Defaults.CornerLarge))
            .background(backdrop.base)
            .drawBehind {
                // Kept to the corner, since labels are colored for the base and lose contrast on it
                drawCircle(backdrop.accent, radius = size.height * 0.5f, center = Offset(size.width, 0f))
            },
        contentAlignment = Alignment.Center
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceExtraExtraLarge)) {
            LauncherIcon(
                label = appName,
                caption = stringResource(R.string.adaptive_icon_standard),
                labelColor = labelColor
            ) { side -> drawIconLayers(side, background, foreground, transform) }
            LauncherIcon(
                label = appName,
                caption = stringResource(R.string.adaptive_icon_themed),
                labelColor = labelColor
            ) { side ->
                if (themedFallback != null) {
                    drawRect(themedBackground, size = Size(side, side))
                    drawCenteredLogo(themedFallback, side, AdaptiveIconConfig.FALLBACK_THEMED_LOGO_FRACTION, themedForeground)
                } else {
                    drawIconLayers(side, themedBackground, foreground, transform, tint = themedForeground)
                }
            }
        }
    }
}

/** An icon as the launcher lays it out, cut to its shape over the middle of [layers]. */
@Composable
private fun LauncherIcon(
    label: String,
    caption: String,
    labelColor: Color,
    layers: DrawScope.(side: Float) -> Unit
) {
    Column(
        modifier = Modifier.width(88.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Defaults.SpaceExtraSmall)
    ) {
        Box(
            modifier = Modifier
                .size(AdaptiveIconConfig.LAUNCHER_ICON_SIZE)
                .clip(AppIconShape)
                .drawBehind {
                    val side = size.width / IconMeasures.VISIBLE_FRACTION
                    val inset = (size.width - side) / 2
                    translate(inset, inset) { layers(side) }
                }
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = labelColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = caption,
            style = MaterialTheme.typography.labelSmall,
            color = labelColor.copy(alpha = 0.7f)
        )
    }
}

/**
 * Status bar simulation showing the notification icon at actual size. Content outside its slot is
 * clipped, as Android does in the real status bar.
 */
@Composable
private fun StatusBarPreview(
    picture: PickedImage?,
    scale: Float,
    fallback: Painter?
) {
    val contentColor = MaterialTheme.colorScheme.onSurface
    val shape = RoundedCornerShape(Defaults.CornerMedium)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .padding(horizontal = Defaults.SpaceLarge),
    ) {
        // Left side: clock + notification icon
        Row(
            modifier = Modifier.align(Alignment.CenterStart),
            horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceExtraSmall),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Simulated clock
            Text(
                text = "9:41",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = contentColor
            )
            // Notification icon at actual status bar size, tinted as Android renders
            // notification small icons
            Box(
                modifier = Modifier
                    .size(AdaptiveIconConfig.STATUS_BAR_ICON_SIZE)
                    .clipToBounds()
                    .drawBehind {
                        if (fallback != null) {
                            drawCenteredLogo(fallback, size.width, fraction = 1f, tint = contentColor)
                        } else if (picture != null) {
                            val bounds = notificationBounds(size.width, picture.size, picture.content, scale)
                            drawPicture(picture.image, bounds, tint = contentColor)
                        }
                    }
            )
        }

        // Right side: system status icons
        Row(
            modifier = Modifier.align(Alignment.CenterEnd),
            horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = MaterialSymbols.Rounded.Signal_cellular_4_bar,
                contentDescription = null,
                modifier = Modifier.size(Defaults.IconSizeSmall),
                tint = contentColor
            )
            Icon(
                imageVector = MaterialSymbols.Rounded.Wifi,
                contentDescription = null,
                modifier = Modifier.size(Defaults.IconSizeSmall),
                tint = contentColor
            )
            Icon(
                imageVector = MaterialSymbols.Rounded.Battery_full,
                contentDescription = null,
                modifier = Modifier.size(Defaults.IconSizeSmall),
                tint = contentColor
            )
        }
    }
}
