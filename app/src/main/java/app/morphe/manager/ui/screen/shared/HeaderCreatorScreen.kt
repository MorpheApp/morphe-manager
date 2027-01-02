/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import app.morphe.manager.ui.model.HeaderAnchor
import app.morphe.manager.ui.model.HeaderLayout
import app.morphe.manager.ui.model.HeaderScaleRange
import app.morphe.manager.ui.model.HeaderTheme
import app.morphe.manager.ui.model.ImageTransform
import app.morphe.manager.ui.model.PickedImage
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.ui.model.placeInSlot
import app.morphe.manager.ui.model.pointAt
import app.morphe.manager.ui.viewmodel.HeaderCreatorViewModel
import app.morphe.manager.ui.viewmodel.HeaderVariant
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * Page that makes the headers of the app of [packageName], one per theme the app has. Each is placed in
 * an editor of the header slot and shown in the app bar it lands in, then written for every density
 * the patch takes.
 *
 * @param onCreated Handed the folder the headers were written to.
 */
@Composable
fun HeaderCreatorScreen(
    packageName: String,
    onCreated: (String) -> Unit,
    onBack: () -> Unit,
    viewModel: HeaderCreatorViewModel = koinViewModel { parametersOf(packageName) }
) {
    val layout = viewModel.layout
    var editedTheme by rememberSaveable { mutableStateOf(layout.themes.first()) }
    val variant = viewModel.variants.first { it.theme == editedTheme }
    val picture = variant.picture
    val openPicker = rememberPickedImagePicker(variant::pick)

    // Folder picker for saving
    val openFolderPicker = rememberFolderPickerWithPermission { folder -> viewModel.create(folder, onCreated) }

    CreatorScaffold(
        packageName = packageName,
        title = stringResource(R.string.header_creator_create),
        guide = Screen.CreatorGuide(
            titleRes = R.string.header_creator_guide,
            sections = listOf(
                R.string.header_creator_guide_image_title to R.string.header_creator_guide_image_body,
                R.string.header_creator_guide_themes_title to R.string.header_creator_guide_themes_body,
                R.string.header_creator_guide_positioning_title to R.string.header_creator_guide_positioning_body
            )
        ),
        createEnabled = viewModel.variants.all { it.picture != null },
        isCreating = viewModel.isCreating,
        onCreate = openFolderPicker,
        onBack = onBack,
        stage = {
            Column(verticalArrangement = Arrangement.spacedBy(Defaults.SpaceMedium)) {
                HeaderEditor(
                    layout = layout,
                    theme = editedTheme,
                    picture = picture,
                    transform = variant.transform,
                    onTransformChange = { variant.transform = it },
                    onSelectImage = openPicker
                )
                AppBarPreview(layout, editedTheme, picture, variant.transform)
                if (viewModel.variants.size > 1) {
                    HeaderThemes(viewModel.variants, edited = editedTheme, onEdit = { editedTheme = it })
                }
            }
        }
    ) {
        if (picture == null) {
            Footnote(text = stringResource(R.string.adaptive_icon_guide_png_title))
        } else {
            PictureControls(
                transform = variant.transform,
                resetTo = ImageTransform(),
                scaleRange = HeaderScaleRange,
                onTransformChange = { variant.transform = it },
                onChangeImage = openPicker
            )
        }
    }
}

/** The themes the app takes a header for, each telling whether it has a picture yet. */
@Composable
private fun HeaderThemes(variants: List<HeaderVariant>, edited: HeaderTheme, onEdit: (HeaderTheme) -> Unit) {
    DescribedOptionGroup(
        options = variants.map { variant ->
            IconOption(
                value = variant.theme,
                icon = when (variant.theme) {
                    HeaderTheme.Light -> MaterialSymbols.Rounded.Light_mode
                    HeaderTheme.Dark -> MaterialSymbols.Rounded.Dark_mode
                },
                label = stringResource(variant.theme.titleResId),
                description = stringResource(
                    if (variant.picture == null) R.string.adaptive_icon_select_image
                    else R.string.ready
                )
            )
        },
        selected = edited,
        onSelect = onEdit
    )
}

/**
 * The header slot enlarged to the page's width, over the app bar's color. The stock logo's place is
 * outlined, and guides show while the picture is moved. Without a picture, a tap picks one.
 */
@Composable
private fun HeaderEditor(
    layout: HeaderLayout,
    theme: HeaderTheme,
    picture: PickedImage?,
    transform: ImageTransform,
    onTransformChange: (ImageTransform) -> Unit,
    onSelectImage: () -> Unit
) {
    // Read through state in the draw below, so a gesture redraws without rebuilding its cache
    val currentPicture by rememberUpdatedState(picture)
    val currentTransform by rememberUpdatedState(transform)
    val isGesturing = remember { mutableStateOf(false) }
    val guideAlpha by animateFloatAsState(
        targetValue = if (isGesturing.value || picture == null) 0.7f else 0.3f,
        label = "header_guides"
    )
    val selectImage = stringResource(R.string.adaptive_icon_select_image)
    val shape = RoundedCornerShape(Defaults.CornerMedium)

    val input = Modifier.imageEditorInput(
        hasImage = picture != null,
        transform = transform,
        scaleRange = HeaderScaleRange,
        shape = shape,
        selectLabel = selectImage,
        onTransformChange = onTransformChange,
        onGestureChange = { isGesturing.value = it },
        onSelectImage = onSelectImage
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(layout.aspectRatio)
            .clip(shape)
            .background(theme.bar)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .then(input)
            .drawWithCache {
                val logoBox = layout.logoBox(size)
                val anchor = logoBox.pointAt(HeaderAnchor)
                val dashed = dashedGuideStroke()
                onDrawBehind {
                    val shown = currentTransform
                    currentPicture?.let { drawPicture(it.image, shown.placeInSlot(layout, size, it)) }

                    val guide = theme.content.copy(alpha = guideAlpha)
                    drawRect(guide, logoBox.topLeft, logoBox.size, style = dashed)
                    if (isGesturing.value) drawSnapGuides(shown, anchor, guide, dashed)
                }
            },
        contentAlignment = Alignment.Center
    ) {
        if (picture == null) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.Image,
                    contentDescription = null,
                    tint = theme.content,
                    modifier = Modifier.size(24.dp)
                )
                Text(
                    text = selectImage,
                    style = MaterialTheme.typography.titleSmall,
                    color = theme.content
                )
            }
        }
    }
}

/** The app bar the header lands in, at its real size, with the controls the app puts beside it. */
@Composable
private fun AppBarPreview(
    layout: HeaderLayout,
    theme: HeaderTheme,
    picture: PickedImage?,
    transform: ImageTransform
) {
    val shape = RoundedCornerShape(Defaults.CornerMedium)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(shape)
            .background(theme.bar)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Spacer(Modifier.width(layout.startInset))
        Box(
            modifier = Modifier
                .size(layout.slot)
                .clipToBounds()
                .drawBehind {
                    picture?.let { drawPicture(it.image, transform.placeInSlot(layout, size, it)) }
                }
        )

        when (layout) {
            HeaderLayout.YouTube -> {
                // The search field the app bar widens into beside the logo
                Box(
                    modifier = Modifier
                        .padding(start = 2.dp, end = 10.dp)
                        .weight(1f)
                        .height(32.dp)
                        .drawBehind {
                            drawRoundRect(theme.field, cornerRadius = CornerRadius(size.height / 2))
                        },
                    contentAlignment = Alignment.CenterEnd
                ) {
                    Icon(
                        imageVector = MaterialSymbols.Rounded.Search,
                        contentDescription = null,
                        tint = theme.content,
                        modifier = Modifier
                            .padding(end = 10.dp)
                            .size(Defaults.IconSizeSmall)
                    )
                }
            }

            HeaderLayout.Music -> {
                Spacer(Modifier.weight(1f))
                Icon(
                    imageVector = MaterialSymbols.Rounded.Notifications,
                    contentDescription = null,
                    tint = theme.content,
                    modifier = Modifier
                        .padding(Defaults.SpaceMedium)
                        .size(Defaults.IconSize)
                )
                Box(
                    modifier = Modifier
                        .padding(start = Defaults.SpaceSmall, end = Defaults.SpaceMedium)
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(theme.field)
                )
            }
        }
    }
}
