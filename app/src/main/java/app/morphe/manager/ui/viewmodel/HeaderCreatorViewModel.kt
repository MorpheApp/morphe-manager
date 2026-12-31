/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import android.net.Uri
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAndroidRectF
import app.morphe.manager.R
import app.morphe.manager.domain.branding.BrandingImageWriter
import app.morphe.manager.domain.branding.HeaderImage
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.ui.model.HeaderLayout
import app.morphe.manager.ui.model.HeaderTheme
import app.morphe.manager.ui.model.ImageTransform
import app.morphe.manager.ui.model.PickedImage
import app.morphe.manager.ui.model.placeInSlot

/** One theme's header: the picture picked for it and where it sits in the slot. */
@Stable
class HeaderVariant(val theme: HeaderTheme) {
    var picture by mutableStateOf<PickedImage?>(null)
        private set

    var transform by mutableStateOf(ImageTransform())

    /** Puts [picked] in the slot where it starts, whatever was made of the one before it. */
    fun pick(picked: PickedImage) {
        picture = picked
        transform = ImageTransform()
    }

    /** The header to write, placed as the previews show it, or null while no picture is picked. */
    fun toHeader(layout: HeaderLayout): HeaderImage? = picture?.let { picture ->
        val placed = transform
        HeaderImage(theme.image, picture.bitmap) { width, height ->
            placed.placeInSlot(layout, Size(width.toFloat(), height.toFloat()), picture).toAndroidRectF()
        }
    }
}

/** The headers being made for the app of [packageName], one for each theme it has. */
class HeaderCreatorViewModel(
    private val packageName: String,
    private val writer: BrandingImageWriter,
    messages: UserMessages
) : BrandingCreatorViewModel(messages) {
    val layout = HeaderLayout.of(packageName)
    val variants = layout.themes.map(::HeaderVariant)

    /** Writes the headers of every theme into [folder]. */
    fun create(folder: Uri, onCreated: (String) -> Unit) {
        val headers = variants.mapNotNull { it.toHeader(layout) }
        create(R.string.header_creator_success, R.string.header_creator_failed, onCreated) {
            writer.writeHeaders(folder, packageName, headers)
        }
    }
}
