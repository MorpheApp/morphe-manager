/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.selection

import android.util.Log
import androidx.room.withTransaction
import app.morphe.manager.data.room.AppDatabase
import app.morphe.manager.domain.repository.PatchOptionsRepository
import app.morphe.manager.domain.repository.PatchSelectionRepository
import app.morphe.manager.domain.selection.PatchSelectionUtils.validatePatchOptions
import app.morphe.manager.domain.selection.PatchSelectionUtils.validatePatchSelection
import app.morphe.manager.patcher.patch.PatchBundleInfo
import app.morphe.manager.patcher.patch.PatchBundleInfo.Extensions.otherBuildPatchesByUid
import app.morphe.manager.patcher.patch.PatchBundleInfo.Extensions.patchesByName
import app.morphe.manager.patcher.patch.PatchInfo
import app.morphe.manager.util.LOG_TAG
import app.morphe.manager.util.Options
import app.morphe.manager.util.PatchSelection
import app.morphe.patcher.patch.ApkArchitecture
import app.morphe.patcher.patch.InstallerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The patches of a source that appeared since a saved configuration was last written, and so are
 * selected by their own default rather than by what the user saved.
 *
 * [known] is the seen-patch snapshot that configuration recorded for the source. Null means there
 * is none, which is a different thing entirely from a source whose patches are all new: a source
 * added after the app was configured contributes nothing until the user picks from it, the same way
 * the expert screen leaves it alone. A selection with no snapshot behind it, such as one restored
 * from a backup, stands as saved too, or a patch the user turned off would read as new.
 */
internal fun newlyAddedDefaults(
    patches: List<PatchInfo>,
    known: Set<String>?,
    installerType: InstallerType,
    apkArchitecture: ApkArchitecture
): Set<String> {
    if (known == null) return emptySet()
    return patches
        .filter { it.name !in known && it.defaultSelected(installerType, apkArchitecture) }
        .mapTo(mutableSetOf()) { it.name }
}

/**
 * A saved selection brought up to date with the patches added since it was made.
 *
 * [validated] is that selection with patches the sources no longer carry already removed. Every
 * bundle in [bundles] then contributes what [newlyAddedDefaults] asks for, measured against the
 * names [known] recalls for it. Patches for other app versions join only where
 * [allowIncompatible] lets the run reach them, as with the defaults of a first run.
 *
 * A bundle outside [bundles] keeps whatever [validated] holds for it. That is how a source the app
 * is kept from keeps the selection made from it while taking no part in the run.
 */
internal fun mergeNewlyAdded(
    bundles: List<PatchBundleInfo.Scoped>,
    validated: PatchSelection,
    known: (bundleUid: Int) -> Set<String>?,
    installerType: InstallerType,
    apkArchitecture: ApkArchitecture,
    allowIncompatible: Boolean
): PatchSelection = buildMap {
    putAll(validated)

    bundles.forEach { bundle ->
        val added = newlyAddedDefaults(
            patches = bundle.patchSequence(allowIncompatible).toList(),
            known = known(bundle.uid),
            installerType = installerType,
            apkArchitecture = apkArchitecture
        )
        if (added.isNotEmpty()) put(bundle.uid, getOrDefault(bundle.uid, emptySet()) + added)
    }
}.filterValues { it.isNotEmpty() }

/**
 * What the sources changed since a selection was saved, per source.
 *
 * @param added Patches the sources took on, including the ones left out by their own default. One
 *   for other app versions counts once a run reaches it.
 * @param removed Saved patches the sources stopped carrying, which a run leaves out. They stay
 *   saved, so each one counts on the first read only.
 */
data class PatchChanges(
    val added: Map<Int, Set<String>> = emptyMap(),
    val removed: Map<Int, Set<String>> = emptyMap()
)

/**
 * How [bundles] differ from what they carried when [saved] was written, with [validated] being
 * [saved] without the patches they no longer carry.
 *
 * [known] is the seen-patch snapshot of a source, see [newlyAddedDefaults]. It is what tells a
 * genuinely new patch from one the user deselected, and a patch dropped since from one that was
 * already gone when the selection was last written. With no snapshot nothing reads as new, while
 * every saved patch the source lacks reads as dropped.
 */
internal fun patchChangesSince(
    bundles: List<PatchBundleInfo.Scoped>,
    saved: PatchSelection,
    validated: PatchSelection,
    known: (bundleUid: Int) -> Set<String>?,
    allowIncompatible: Boolean
): PatchChanges = PatchChanges(
    added = bundles.mapNotNull { bundle ->
        val seen = known(bundle.uid) ?: return@mapNotNull null
        val new = bundle.patchSequence(allowIncompatible).mapTo(mutableSetOf()) { it.name } - seen
        new.takeIf { it.isNotEmpty() }?.let { bundle.uid to it }
    }.toMap(),
    removed = saved.mapValues { [bundleUid, names] ->
        val missing = names - validated[bundleUid].orEmpty()
        known(bundleUid)?.let(missing::intersect) ?: missing
    }.filterValues { it.isNotEmpty() }
)

/**
 * Per source, the patches a run saves nothing over: those of another build of the app, and those
 * [saved] names that the source does not carry right now. A patch a prerelease added, or one a
 * release left out, then finds what the user chose for it once the source carries it again.
 *
 * @param carried Per source in the run, every patch it carries now.
 */
internal fun patchesToKeep(
    carried: Map<Int, Set<String>>,
    otherBuildPatches: Map<Int, Set<String>>,
    saved: Map<Int, Set<String>>
): Map<Int, Set<String>> = (carried.keys + otherBuildPatches.keys).associateWith { bundleUid ->
    val missing = carried[bundleUid]?.let { saved[bundleUid].orEmpty() - it }.orEmpty()
    otherBuildPatches[bundleUid].orEmpty() + missing
}.filterValues { it.isNotEmpty() }

/**
 * What a run records as seen of a source carrying [carried]. The patches it [leftOut] wait for a run
 * that reaches them, so each follows its own default then rather than reading as turned off.
 *
 * All of them count where the run took nothing from the source, or where a selection saved without
 * a snapshot, [savedUnseen], may already have turned some off.
 */
internal fun patchesSeen(
    carried: Set<String>,
    leftOut: Set<String>,
    selected: Set<String>,
    known: Set<String>?,
    savedUnseen: Boolean
): Set<String> =
    if (selected.isEmpty() || savedUnseen) carried
    else carried - (leftOut - selected - known.orEmpty())

/**
 * [selection] with what [stored] holds for the patches in [kept] put back. A run neither shows nor
 * offers those, see [patchesToKeep], so it must not clear what the user chose for them.
 */
internal fun keepingStored(
    selection: PatchSelection,
    stored: PatchSelection,
    kept: Map<Int, Set<String>>
): PatchSelection = buildMap {
    putAll(selection)

    kept.forEach { [bundleUid, names] ->
        val restored = stored[bundleUid].orEmpty() intersect names
        if (restored.isNotEmpty()) put(bundleUid, getOrDefault(bundleUid, emptySet()) + restored)
    }
}

/**
 * What the user set up by hand for an app, read against the patches its sources carry now, and
 * recorded once a run is set up or built.
 *
 * The single-app flow and the queue both go through here, so the same app starts from the same
 * patches either way. Reading writes nothing back: whether a cleaned configuration is saved, or
 * the user told about it, is up to the caller.
 *
 * Builds of one app for different devices share a configuration. What is saved for the patches of
 * another build, see [PatchBundleInfo.Scoped.otherBuildPatches], is neither read as outdated nor
 * written over.
 */
class SavedPatchConfiguration(
    private val selectionRepository: PatchSelectionRepository,
    private val optionsRepository: PatchOptionsRepository,
    private val db: AppDatabase
) {
    /**
     * A saved selection, see [selection].
     *
     * @param changes What the sources changed since it was saved.
     */
    class Selection(
        val patches: PatchSelection,
        val changes: PatchChanges
    )

    /**
     * What was saved under [configurationKey] for [bundles], without the patches they no longer
     * carry. Other sources are left out.
     */
    suspend fun validSelection(
        configurationKey: String,
        bundles: List<PatchBundleInfo.Scoped>
    ): PatchSelection = validatePatchSelection(saved(configurationKey, bundles), bundles.patchesByName())

    /** The sources among [bundles] that [validSelection] holds patches of. */
    suspend fun pickedSources(configurationKey: String, bundles: List<PatchBundleInfo.Scoped>): Set<Int> =
        validSelection(configurationKey, bundles).filterValues { it.isNotEmpty() }.keys

    /**
     * [validSelection] brought up to date with the patches added to [bundles] since it was saved,
     * which follow their own default for the install target. Null when nothing was saved for them,
     * so a first run tells no patch apart as new.
     *
     * @param allowIncompatible Whether the run reaches patches for other app versions.
     */
    suspend fun selection(
        configurationKey: String,
        bundles: List<PatchBundleInfo.Scoped>,
        installerType: InstallerType,
        apkArchitecture: ApkArchitecture,
        allowIncompatible: Boolean
    ): Selection? {
        val read = read(configurationKey, bundles) ?: return null

        return Selection(
            // Runs after validation, so patches the sources dropped never sneak back in
            patches = mergeNewlyAdded(
                bundles = bundles,
                validated = read.validated,
                known = read.seen::get,
                installerType = installerType,
                apkArchitecture = apkArchitecture,
                allowIncompatible = allowIncompatible
            ),
            changes = read.changes(bundles, allowIncompatible)
        )
    }

    /**
     * What [bundles] changed since the selection under [configurationKey] was saved. Nothing when
     * nothing was saved for them, so a first run tells no patch apart as new.
     */
    suspend fun changes(
        configurationKey: String,
        bundles: List<PatchBundleInfo.Scoped>,
        allowIncompatible: Boolean
    ): PatchChanges = read(configurationKey, bundles)?.changes(bundles, allowIncompatible) ?: PatchChanges()

    /** What is saved for a set of sources: the selection, what of it they still carry, and their snapshots. */
    private class Read(
        val saved: PatchSelection,
        val validated: PatchSelection,
        val seen: Map<Int, Set<String>?>
    ) {
        fun changes(bundles: List<PatchBundleInfo.Scoped>, allowIncompatible: Boolean) =
            patchChangesSince(bundles, saved, validated, seen::get, allowIncompatible)
    }

    /** Null when nothing is saved for [bundles], which leaves their snapshots unread. */
    private suspend fun read(configurationKey: String, bundles: List<PatchBundleInfo.Scoped>): Read? {
        val saved = saved(configurationKey, bundles).takeIf { it.isNotEmpty() } ?: return null
        val validated = validatePatchSelection(saved, bundles.patchesByName())
        if (validated != saved) {
            val missing = saved.mapValues { [bundleUid, names] -> names - validated[bundleUid].orEmpty() }
                .filterValues { it.isNotEmpty() }
            Log.i(LOG_TAG, "Saved selection of $configurationKey names patches its sources lack: $missing")
        }
        val seen = withContext(Dispatchers.IO) {
            bundles.associate { it.uid to selectionRepository.getSeenPatches(configurationKey, it.uid) }
        }
        return Read(saved, validated, seen)
    }

    /**
     * The options saved under [configurationKey] for [bundles], without those the patches no
     * longer declare or accept. Reading leaves what is stored as it is.
     */
    suspend fun options(configurationKey: String, bundles: List<PatchBundleInfo.Scoped>): Options {
        val patchesByName = bundles.patchesByName()
        val uids = patchesByName.keys
        val otherBuildPatches = bundles.otherBuildPatchesByUid()
        val saved = withContext(Dispatchers.IO) {
            optionsRepository.getAllOptionsForPackage(configurationKey, patchesByName)
        }
            .filterKeys { it in uids }
            .mapValues { [bundleUid, patchOptions] -> patchOptions - otherBuildPatches[bundleUid].orEmpty() }
        return validatePatchOptions(saved, patchesByName)
    }

    /**
     * Records [selection] under [configurationKey], clearing what was saved for the sources in
     * [scope] it takes nothing from. What was saved for patches a source does not carry right now
     * is kept, see [patchesToKeep]. Selection, options and snapshot are written in one transaction,
     * so a process killed midway cannot leave a selection behind without the snapshot it goes with.
     *
     * @param seenPatches Per source, every patch it carries now. Without this snapshot the next
     *   run cannot tell a patch the user deselected from one added since.
     * @param leftOutPatches Per source, those of [seenPatches] made for other app versions than the
     *   run's, see [patchesSeen].
     * @param otherBuildPatches Per source, the patches of other builds of the app, whose saved
     *   selection, options and seen state are kept as they are.
     */
    suspend fun save(
        configurationKey: String,
        selection: PatchSelection,
        scope: Set<Int>,
        options: Options,
        seenPatches: Map<Int, Set<String>>,
        leftOutPatches: Map<Int, Set<String>>,
        otherBuildPatches: Map<Int, Set<String>>
    ) = db.withTransaction {
        val stored = selectionRepository.getAllSelectionsForPackage(configurationKey)
        val storedOptions = optionsRepository.getStoredPatchNames(configurationKey)
        val saved = (stored.keys + storedOptions.keys).associateWith { bundleUid ->
            stored[bundleUid].orEmpty() + storedOptions[bundleUid].orEmpty()
        }
        val kept = patchesToKeep(seenPatches, otherBuildPatches, saved)
        selectionRepository.updateSelection(configurationKey, keepingStored(selection, stored, kept), scope)
        optionsRepository.saveOptions(configurationKey, options, keeping = kept)
        seenPatches.forEach { [bundleUid, patchNames] ->
            val known = selectionRepository.getSeenPatches(configurationKey, bundleUid)
            val seen = patchesSeen(
                carried = patchNames,
                leftOut = leftOutPatches[bundleUid].orEmpty(),
                selected = selection[bundleUid].orEmpty(),
                known = known,
                savedUnseen = known == null && !stored[bundleUid].isNullOrEmpty()
            )
            val seenForOtherBuilds = known.orEmpty() intersect otherBuildPatches[bundleUid].orEmpty()
            selectionRepository.saveSeenPatches(configurationKey, bundleUid, seen + seenForOtherBuilds)
        }
    }

    private suspend fun saved(configurationKey: String, bundles: List<PatchBundleInfo.Scoped>): PatchSelection {
        val byUid = bundles.associateBy { it.uid }
        return withContext(Dispatchers.IO) {
            selectionRepository.getAllSelectionsForPackage(configurationKey)
        }
            .filterKeys { it in byUid }
            .mapValues { [bundleUid, names] -> names - byUid.getValue(bundleUid).otherBuildPatches }
            .filterValues { it.isNotEmpty() }
    }
}
