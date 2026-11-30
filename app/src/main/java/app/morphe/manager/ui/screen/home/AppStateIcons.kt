/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.vector.ImageVector
import app.morphe.manager.R
import app.morphe.manager.ui.screen.shared.autoMirrored
import app.morphe.patcher.patch.FormFactor
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/**
 * Icons an app's states go by, shared by its home card and its details so a state is told by the
 * same picture in both.
 */
internal object AppStateIcons {
    val Clone: ImageVector get() = MaterialSymbols.Rounded.Content_copy
    val Uninstalled: ImageVector get() = MaterialSymbols.Rounded.Delete
    val NotPatched: ImageVector get() = MaterialSymbols.Rounded.Auto_fix_high
    val Unverified: ImageVector get() = MaterialSymbols.Rounded.Help.autoMirrored
    val Pending: ImageVector get() = MaterialSymbols.Rounded.Hourglass_empty

    /** A newer app version the sources support, which takes a newer APK. */
    val NewerVersion: ImageVector get() = MaterialSymbols.Rounded.Arrow_upward

    /** Newer patches for the version installed, which the APK already there can take. */
    val NewerPatches: ImageVector get() = MaterialSymbols.Rounded.Extension
}

/** How an app's card and details name and draw the device the app is built for. */
internal class FormFactorMark(@StringRes val label: Int, val icon: ImageVector)

/**
 * The marks of the devices an app has a build for. A phone app is left unmarked, unless the same
 * package has a build for another device too, when the phone is named beside it so the card does
 * not pass for that device alone. An [installed] build of such a package is named alone, the phone
 * included, as it is the only one the install stands for.
 */
internal fun Set<FormFactor>.marks(installed: FormFactor? = null): List<FormFactorMark> {
    if (installed != null && size > 1) return listOf(installed.mark())
    if (this == setOf(FormFactor.MOBILE)) return emptyList()
    return sorted().map { it.mark() }
}

/** How a single device is named and drawn, the phone included. */
/**
 * [other] naming this build, or [phone] for a phone build, which reads as "the phone build"
 * rather than with the capitalized label of its mark.
 */
internal fun FormFactor.buildText(resources: Resources, @StringRes phone: Int, @StringRes other: Int): String =
    if (this == FormFactor.MOBILE) {
        resources.getString(phone)
    } else {
        resources.getString(other, resources.getString(mark().label))
    }

internal fun FormFactor.mark(): FormFactorMark = when (this) {
    FormFactor.MOBILE -> FormFactorMark(R.string.form_factor_mobile, MaterialSymbols.Rounded.Phone_android)
    FormFactor.TV -> FormFactorMark(R.string.form_factor_tv, MaterialSymbols.Rounded.Tv)
    FormFactor.WEARABLE -> FormFactorMark(R.string.form_factor_wearable, MaterialSymbols.Rounded.Watch)
    FormFactor.AUTOMOTIVE -> FormFactorMark(R.string.form_factor_automotive, MaterialSymbols.Rounded.Directions_car)
}
