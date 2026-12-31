/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 *
 * Original hard forked code:
 * https://github.com/Jman-Github/Universal-ReVanced-Manager/blob/597b3173a004f5a9aae54326046dd7fd4c5b7777/app/src/main/java/app/revanced/manager/ui/model/navigation/Nav.kt
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.manager.ui.model.navigation

import android.os.Parcelable
import androidx.savedstate.serialization.serializers.ParcelableSerializer
import app.morphe.manager.domain.apk.SelectedApp
import app.morphe.manager.util.Options
import app.morphe.manager.util.PatchSelection
import kotlinx.parcelize.Parcelize
import kotlinx.parcelize.RawValue

/**
 * Everything a patch run is started with.
 *
 * @param selectedApp The APK to patch and where it came from.
 * @param selectedPatches The patches to apply, per source.
 * @param options The values configured for those patches, per source.
 * @param selectedByHand Whether the patches were picked by hand rather than taken from the
 *   source defaults. Only then does expert mode save them with [options], simple mode keeps
 *   its own options in its settings.
 * @param sourceScope The sources the run was offered. What is saved for the app afterward
 *   is replaced for these alone, so a source held back keeps what it had.
 * @param targetPackageName The install this run is aimed at when that is a clone rather than
 *   the app's own, which is not something [selectedApp] can say.
 * @param allowIncompatible Whether patches outside the APK's version were offered, kept so
 *   the selection reopened after a failed run offers the same ones.
 * @param useMount Whether the build is mounted over the stock app with root rather than
 *   installed, as chosen before patching.
 */
@Parcelize
data class PatcherInput(
    val selectedApp: SelectedApp,
    val selectedPatches: PatchSelection,
    val options: @RawValue Options,
    val selectedByHand: Boolean,
    val sourceScope: Set<Int>,
    val targetPackageName: String? = null,
    val allowIncompatible: Boolean = false,
    val useMount: Boolean = false
) : Parcelable

/** Saves a [PatcherInput] as the parcelable it is, since its options hold values of any type. */
internal object PatcherInputSerializer : ParcelableSerializer<PatcherInput>()
