/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.ui.model.ImageTransform
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.util.KnownApps
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/**
 * Page of a creator that makes a picture for an app to be patched with, such as its icon or its
 * header. It wears the app's color as the options that open it do, and keeps the [stage] in sight
 * over the [controls], with the guide to them a tap away.
 *
 * @param guide The page explaining the steps.
 * @param isCreating Covers the page while the files are written, and keeps it from closing.
 * @param stage The editor beside what comes out of it, see [PreviewScaffold].
 */
@Composable
fun CreatorScaffold(
    packageName: String,
    title: String,
    guide: Screen.CreatorGuide,
    createEnabled: Boolean,
    isCreating: Boolean,
    onCreate: () -> Unit,
    onBack: () -> Unit,
    stage: @Composable () -> Unit,
    controls: @Composable ColumnScope.() -> Unit
) {
    val navigator = LocalNavigator.current

    PreviewScaffold(
        title = title,
        subtitle = KnownApps.getAppName(packageName),
        onBack = onBack,
        preview = stage,
        actions = {
            TitleAction(
                icon = MaterialSymbols.Rounded.Info,
                contentDescription = stringResource(guide.titleRes),
                onClick = { navigator.open(guide) },
                style = TitleActionStyle.Accent
            )
        },
        accentColor = rememberAppColor(packageName),
        alwaysShowBand = true,
        footer = {
            AppButton(
                text = title,
                onClick = onCreate,
                enabled = createEnabled && !isCreating,
                icon = MaterialSymbols.Rounded.Save,
                modifier = Modifier.fillMaxWidth()
            )
        },
        options = controls
    )

    if (isCreating) BusyOverlay(caption = stringResource(R.string.creating))
}

/**
 * What sets up the picture of a creator beside touching it in the editor: its size, and another
 * picture in its stead.
 *
 * @param resetTo Where the picture started, which the reset brings it back to.
 */
@Composable
fun PictureControls(
    transform: ImageTransform,
    resetTo: ImageTransform,
    scaleRange: ClosedFloatingPointRange<Float>,
    onTransformChange: (ImageTransform) -> Unit,
    onChangeImage: () -> Unit
) {
    SettingsGroup {
        PictureScaleSetting(
            scale = transform.scale,
            range = scaleRange,
            onScaleChange = { onTransformChange(transform.copy(scale = it)) },
            resettable = transform != resetTo,
            onReset = { onTransformChange(resetTo) }
        )
        SettingsItem(
            title = stringResource(R.string.adaptive_icon_change_image),
            icon = MaterialSymbols.Rounded.Image,
            onClick = onChangeImage
        )
    }
    Footnote(text = stringResource(R.string.adaptive_icon_gesture_hint))
}

/** Size of a picture a creator makes, as a row of a [SettingsGroup]. */
@Composable
fun PictureScaleSetting(
    scale: Float,
    range: ClosedFloatingPointRange<Float>,
    onScaleChange: (Float) -> Unit,
    resettable: Boolean,
    onReset: () -> Unit
) {
    SettingsItemCard(onClick = null) {
        ScaleSliderRow(
            value = scale,
            onValueChange = onScaleChange,
            valueRange = range,
            modifier = Modifier.padding(Defaults.SpaceMedium)
        ) {
            SliderResetAction(
                visible = resettable,
                contentDescription = stringResource(R.string.adaptive_icon_reset_transform),
                onReset = onReset
            )
        }
    }
}

/** A creator's guide, each of its [sections] a title over what it explains. */
@Composable
fun CreatorGuideScreen(@StringRes titleRes: Int, sections: List<Pair<Int, Int>>, onBack: () -> Unit) {
    SubpageScaffold(
        title = stringResource(titleRes),
        onBack = onBack,
        spacing = Defaults.SpaceSmall
    ) {
        sections.forEach { [title, body] ->
            OptionCard(OptionHeading(title = stringResource(title), description = "", required = false, missing = false)) {
                Text(
                    text = stringResource(body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
