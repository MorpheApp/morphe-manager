/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.morphe.manager.domain.manager.PatchOptionsPreferencesManager
import app.morphe.manager.domain.manager.PatchOptionsPreferencesManager.Companion.PATCH_CHANGE_HEADER
import app.morphe.manager.domain.manager.PatchOptionsPreferencesManager.Companion.PATCH_CUSTOM_BRANDING
import app.morphe.manager.domain.manager.PatchOptionsPreferencesManager.Companion.PATCH_HIDE_SHORTS
import app.morphe.manager.domain.repository.PatchBundleRepository
import app.morphe.manager.patcher.patch.ExplicitOptionKind
import app.morphe.manager.patcher.patch.PatchInfo
import app.morphe.manager.util.KnownApps
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The options simple mode patches apps with, as the default source declares them and as they are set. */
class PatchOptionsViewModel(
    bundleRepository: PatchBundleRepository,
    val patchOptionsPrefs: PatchOptionsPreferencesManager
) : ViewModel() {
    /** What can be set for each app, see [patchOptionsByApp]. Null until the sources are first read. */
    val options: StateFlow<Map<String, AppPatchOptions>?> = bundleRepository.snapshot
        .map { sources ->
            sources?.let {
                patchOptionsByApp(it.enabledInfo[PatchBundleRepository.DEFAULT_SOURCE_UID]?.patches.orEmpty())
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Persists custom branding values atomically and calls [onDone] when finished. */
    fun saveCustomBranding(
        packageName: String,
        appName: String,
        iconPath: String,
        appIconStyle: String,
        onDone: () -> Unit
    ) = viewModelScope.launch {
        patchOptionsPrefs.edit {
            patchOptionsPrefs.customAppName(packageName).value = appName
            patchOptionsPrefs.customIconPath(packageName).value = iconPath
            patchOptionsPrefs.appIconStyle(packageName).value = appIconStyle
        }
        onDone()
    }

    /** Persists the custom header path and calls [onDone] when finished. */
    fun saveCustomHeader(packageName: String, headerPath: String, onDone: () -> Unit) = viewModelScope.launch {
        patchOptionsPrefs.customHeaderPath(packageName).update(headerPath)
        onDone()
    }

    fun toggleHideShortsAppShortcut(current: Boolean) =
        viewModelScope.launch { patchOptionsPrefs.hideShortsAppShortcut.update(!current) }

    fun toggleHideShortsWidget(current: Boolean) =
        viewModelScope.launch { patchOptionsPrefs.hideShortsWidget.update(!current) }
}

/** The options of each patch of one app that is set in the settings, null for a patch the source lacks. */
data class AppPatchOptions(
    val branding: List<OptionInfo>? = null,
    val header: List<OptionInfo>? = null,
    val hideShorts: List<OptionInfo>? = null
)

/** Data class representing a single option within a patch. */
data class OptionInfo(
    val key: String,
    val title: String,
    val description: String,
    val required: Boolean,
    val explicitKind: ExplicitOptionKind? = null,
    /** Values the option declares, as display name to value. Null when it accepts free input. */
    val presets: Map<String, Any?>? = null
)

/** The option declared as [key], if any. */
fun List<OptionInfo>?.option(key: String): OptionInfo? = this?.find { it.key == key }

/** What [patches] offer to set for each app the settings cover, those they offer nothing for left out. */
internal fun patchOptionsByApp(patches: List<PatchInfo>): Map<String, AppPatchOptions> =
    listOf(KnownApps.YOUTUBE, KnownApps.YOUTUBE_MUSIC)
        .associateWith { packageName ->
            fun optionsOf(patchName: String) = patches
                .find { it.name == patchName && it.names(packageName) }
                ?.let { patch ->
                    patch.options.orEmpty().map { option ->
                        OptionInfo(
                            key = option.key,
                            title = option.title,
                            description = option.description,
                            required = option.required,
                            explicitKind = option.explicitKind,
                            presets = option.presets
                        )
                    }
                }
            AppPatchOptions(
                branding = optionsOf(PATCH_CUSTOM_BRANDING),
                header = optionsOf(PATCH_CHANGE_HEADER),
                hideShorts = optionsOf(PATCH_HIDE_SHORTS)
            )
        }
        .filterValues { it != AppPatchOptions() }
