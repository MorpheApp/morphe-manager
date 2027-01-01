/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import androidx.compose.ui.graphics.Color
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.morphe.manager.domain.repository.PatchBundleRepository
import app.morphe.manager.domain.repository.SourceMuteRepository
import app.morphe.manager.ui.model.SourceLink
import app.morphe.manager.ui.model.SourceScope
import app.morphe.manager.ui.theme.gradientColors
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** The source a [link] asks to add, set against the ones already here. */
class LinkedSourceViewModel(
    link: SourceLink,
    patchBundleRepository: PatchBundleRepository,
    sourceMuteRepository: SourceMuteRepository
) : ViewModel() {
    /** Null until read, and read again as the sources load, which a link that starts the app comes ahead of. */
    val state: StateFlow<LinkedSourceState?> = combine(
        patchBundleRepository.sources,
        patchBundleRepository.allAppMetadata,
        sourceMuteRepository.mutedSources
    ) { _, appMetadata, keptFrom ->
        val existingUid = patchBundleRepository.existingSourceUid(link.url)
        val app = link.scope as? SourceScope.App
        val metadata = app?.let { appMetadata[it.packageName] }
        LinkedSourceState(
            // The source is not read yet, so a name another source knows wins over the one the link gives
            appName = app?.let { metadata?.displayName ?: it.appName ?: it.packageName },
            appGradientColors = metadata?.gradientColors,
            isAdded = existingUid != null,
            isAppLeftOut = app != null && existingUid != null && existingUid in keptFrom[app.packageName].orEmpty()
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)
}

/**
 * What is known of a source a link asks to add beside the link itself.
 *
 * @param appName The app a link for one app names.
 * @param isAppLeftOut Whether the source is here but kept from the app the link names.
 */
data class LinkedSourceState(
    val appName: String?,
    val appGradientColors: List<Color>?,
    val isAdded: Boolean,
    val isAppLeftOut: Boolean
)
