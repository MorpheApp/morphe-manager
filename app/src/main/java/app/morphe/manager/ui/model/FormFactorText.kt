/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import android.content.res.Resources
import androidx.annotation.StringRes
import app.morphe.manager.R
import app.morphe.patcher.patch.FormFactor

/** How a build for this device is named, the phone included. */
@get:StringRes
internal val FormFactor.labelRes: Int
    get() = when (this) {
        FormFactor.MOBILE -> R.string.form_factor_mobile
        FormFactor.TV -> R.string.form_factor_tv
        FormFactor.WEARABLE -> R.string.form_factor_wearable
        FormFactor.AUTOMOTIVE -> R.string.form_factor_automotive
    }

/**
 * [other] naming this build, or [phone] for a phone build, which reads as "the phone build"
 * rather than with the capitalized label of its device.
 */
internal fun FormFactor.buildText(resources: Resources, @StringRes phone: Int, @StringRes other: Int): String =
    if (this == FormFactor.MOBILE) {
        resources.getString(phone)
    } else {
        resources.getString(other, resources.getString(labelRes))
    }
