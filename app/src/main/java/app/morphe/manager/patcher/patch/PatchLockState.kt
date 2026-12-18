/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.patcher.patch

import androidx.compose.runtime.Immutable
import app.morphe.patcher.patch.InstallerType

/**
 * UI-facing lock state derived from a patch's availability resolver for the current install target.
 *
 * Not stored anywhere; computed on demand by [PatchInfo.lockState] and consumed by the expert-mode
 * dialog to disable checkboxes and surface the reason the patch cannot be toggled.
 */
@Immutable
sealed interface PatchLockState {
    /** Patch can be toggled freely by the user. */
    data object None : PatchLockState

    /** Patch is required for the current install target and cannot be unchecked. */
    data object LockedOn : PatchLockState

    /**
     * Patch is not available for the current install target and cannot be checked.
     *
     * [neededAbis] names the ABIs of the APKs it is available for when the APK's own architecture
     * is what rules it out, so the user learns which APK to get instead. Empty when the install
     * target rules it out.
     */
    data class LockedOff(val neededAbis: List<String> = emptyList()) : PatchLockState
}

/**
 * Whether a tap on a patch that is currently [selected] has to be ignored.
 *
 * A required patch may still be put into the selection, only taking it back out is refused. That
 * keeps the one way back open for a patch the rules left out of a bundle the run does not use yet.
 */
fun PatchLockState.blocksToggle(selected: Boolean) = when (this) {
    PatchLockState.None         -> false
    PatchLockState.LockedOn     -> selected
    is PatchLockState.LockedOff -> true
}

/**
 * Install target handed to availability resolvers. Only mount vs non-mount is known while patches
 * are being selected; the concrete non-mount installer is picked after patching.
 */
fun installerTypeFor(useMount: Boolean) = if (useMount) InstallerType.MOUNT else InstallerType.STANDARD

