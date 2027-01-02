/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import app.morphe.manager.R
import app.morphe.manager.domain.branding.BrandingImageWriter
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.ui.model.ImageTransform
import app.morphe.manager.ui.model.PickedImage
import app.morphe.manager.ui.model.startingTransform
import app.morphe.manager.ui.model.toIcon

/** The icon being made for the app of [packageName]: its picture, where that sits and what is behind it. */
class IconCreatorViewModel(
    private val packageName: String,
    private val writer: BrandingImageWriter,
    messages: UserMessages
) : BrandingCreatorViewModel(messages) {
    var picture: PickedImage? by mutableStateOf(null)
        private set

    var transform by mutableStateOf(ImageTransform())
    var notificationScale by mutableFloatStateOf(1f)

    /** The color behind the picture, null for the theme's own until one is picked. */
    var background: Color? by mutableStateOf(null)

    /** Puts [picked] on the icon where it starts, whatever was made of the one before it. */
    fun pick(picked: PickedImage) {
        picture = picked
        transform = picked.startingTransform()
        notificationScale = 1f
    }

    /** Writes the icon over [background] into [folder]. */
    fun create(folder: Uri, background: Color, onCreated: (String) -> Unit) {
        val icon = picture?.toIcon(background, transform, notificationScale) ?: return
        create(R.string.adaptive_icon_created_success, R.string.adaptive_icon_creation_failed, onCreated) {
            writer.writeIcon(folder, packageName, icon)
        }
    }
}
