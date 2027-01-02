/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model.navigation

import androidx.annotation.StringRes
import app.morphe.manager.R

/**
 * A part of the settings with too much to it for a row of the settings page, opened as a screen of
 * its own, see [Screen.Settings]. A search of the settings page finds what it holds too.
 *
 * @param summaryRes What its row says of it. Null for a part whose row names what is set there instead.
 * @param searchable Whether a search of the settings page goes through what it holds. A part that
 *   only lists what is on the device, read anew each time it opens, has no settings to find and is
 *   left to its own row.
 */
enum class SettingsSubpage(
    @param:StringRes val titleRes: Int,
    @param:StringRes val summaryRes: Int?,
    val searchable: Boolean = true
) {
    PATCH_OPTIONS(
        R.string.settings_advanced_patch_options,
        R.string.settings_section_patch_options_summary
    ),
    APPEARANCE(
        R.string.appearance,
        R.string.settings_section_appearance_summary
    ),
    THEME(
        R.string.settings_appearance_theme,
        summaryRes = null
    ),
    EFFECTS(
        R.string.settings_appearance_effects,
        summaryRes = null
    ),
    NOTIFICATIONS(
        R.string.settings_system_notifications,
        R.string.settings_system_notifications_description
    ),
    INSTALLER(
        R.string.settings_installation,
        R.string.onboarding_system_installer_desc
    ),
    PATCHER(
        R.string.settings_section_patcher,
        R.string.settings_section_patcher_summary
    ),
    AUTO_UPDATES(
        R.string.settings_auto_updates,
        summaryRes = null
    ),
    STORAGE(
        R.string.settings_system_storage_management_title,
        R.string.settings_system_storage_management_description
    ),
    SETTINGS_BACKUP(
        R.string.settings_system_settings_backup,
        R.string.settings_system_import_manager_settings_description
    ),
    APK_DOWNLOAD_HELPERS(
        R.string.settings_system_apk_download_helper,
        R.string.settings_system_apk_download_helper_dialog_description,
        searchable = false
    ),
    ABOUT(
        R.string.settings_section_help_info,
        R.string.settings_section_about_summary
    )
}
