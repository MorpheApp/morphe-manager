/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 *
 * Original hard forked code:
 * https://github.com/Jman-Github/Universal-ReVanced-Manager/blob/597b3173a004f5a9aae54326046dd7fd4c5b7777/app/src/main/java/app/revanced/manager/ui/theme/Theme.kt
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.manager.domain.manager

import app.morphe.manager.R
import kotlinx.serialization.Serializable

@Serializable
enum class Theme(val displayName: Int) {
    SYSTEM(R.string.settings_appearance_system),
    LIGHT(R.string.settings_appearance_light),
    DARK(R.string.settings_appearance_dark);
}

@Serializable
enum class ThemeStyle(val displayName: Int) {
    MORPHE(R.string.settings_appearance_style_morphe),
    MATERIAL_YOU(R.string.settings_appearance_dynamic),
    MONOCHROME(R.string.settings_appearance_monochrome);
}
