/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import androidx.annotation.StringRes
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import app.morphe.manager.domain.branding.HeaderImage
import app.morphe.manager.util.KnownApps

/** How far the picture of a header scales. */
val HeaderScaleRange = 0.3f..3f

/** A header starts at the left edge of the app's own logo, centered on it across. */
val HeaderAnchor = Offset(0f, 0.5f)

/** One theme of a header, and how the app bar looks in it. */
enum class HeaderTheme(
    val image: HeaderImage.Theme,
    @param:StringRes val titleResId: Int,
    val bar: Color,
    val content: Color,
    val field: Color
) {
    Light(
        image = HeaderImage.Theme.LIGHT,
        titleResId = R.string.header_creator_light_theme,
        bar = Color.White,
        content = Color(0xFF0F0F0F),
        field = Color(0xFFF2F2F2)
    ),
    Dark(
        image = HeaderImage.Theme.DARK,
        titleResId = R.string.header_creator_dark_theme,
        bar = Color(0xFF0F0F0F),
        content = Color.White,
        field = Color(0xFF272727)
    )
}

/**
 * How an app lays out its header logo, measured from its own: where the stock logo sits in the image
 * slot, and the gap the app bar leaves before it. Both apps take one slot.
 */
enum class HeaderLayout(
    /** The stock logo within [slot], in dp. */
    val logoArea: Rect,
    val startInset: Dp,
    val themes: List<HeaderTheme>
) {
    YouTube(
        logoArea = Rect(16f, 14f, 117f, 34f),
        startInset = 0.dp,
        themes = listOf(HeaderTheme.Light, HeaderTheme.Dark)
    ),

    // YouTube Music has no light theme, and its logo starts at the slot, centered in its height
    Music(
        logoArea = Rect(0f, 11f, 77f, 37f),
        startInset = 16.dp,
        themes = listOf(HeaderTheme.Dark)
    );

    val slot = DpSize(129.dp, 48.dp)

    val aspectRatio get() = slot.width / slot.height

    /** [logoArea] stretched over a [frame] of the slot's proportions. */
    fun logoBox(frame: Size): Rect {
        val x = frame.width / slot.width.value
        val y = frame.height / slot.height.value
        return Rect(logoArea.left * x, logoArea.top * y, logoArea.right * x, logoArea.bottom * y)
    }

    companion object {
        fun of(packageName: String) = if (packageName == KnownApps.YOUTUBE_MUSIC) Music else YouTube
    }
}

/** Bounds of [picture] in a [frame] of the header slot, its visible part fitted to the stock logo. */
fun ImageTransform.placeInSlot(layout: HeaderLayout, frame: Size, picture: PickedImage): Rect =
    place(frame, layout.logoBox(frame), picture.size, picture.content, HeaderAnchor)
