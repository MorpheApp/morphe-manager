/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

@file:UseSerializers(FileSerializer::class)

package app.morphe.manager.domain.batch

import android.content.pm.PackageInfo
import android.os.Parcelable
import app.morphe.manager.data.room.apps.installed.InstalledApp
import app.morphe.manager.data.room.apps.installed.trackingKey
import app.morphe.manager.domain.apk.ApkExportData
import app.morphe.manager.domain.apk.ExportNameFormatter
import app.morphe.manager.domain.bundles.BundledAppTarget
import app.morphe.manager.domain.bundles.recommended
import app.morphe.manager.domain.bundles.targetsFor
import app.morphe.manager.domain.bundles.versionStatus
import app.morphe.manager.domain.selection.producesClone
import app.morphe.manager.patcher.patch.PatchSourceRef
import app.morphe.manager.patcher.patch.PathValidationResult
import app.morphe.manager.patcher.progress.PatchRunProgress
import app.morphe.manager.patcher.progress.PatchRunReport
import app.morphe.manager.util.FileSerializer
import app.morphe.manager.util.Options
import app.morphe.manager.util.PatchSelection
import app.morphe.patcher.patch.FormFactor
import kotlinx.parcelize.Parcelize
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.UseSerializers
import java.io.File

/**
 * One app a batch run is aimed at.
 *
 * @param packageName The app itself, which is what its APK and its patches are found by.
 * @param repatchedPackageName The tracked install to rebuild, when the run is aimed at one of
 *   several the app was cloned into. Null rebuilds the app's own install, or creates it.
 */
@Parcelize
@Serializable
data class BatchTarget(
    val packageName: String,
    val repatchedPackageName: String? = null
) : Parcelable {
    /** Identifies the queued app, which the package name alone cannot once clone exist. */
    val id get() = repatchedPackageName ?: packageName
}

/** Rebuilds this install from the app it was patched from, as itself when it is a copy. */
fun InstalledApp.batchTarget() = BatchTarget(
    packageName = originalPackageName,
    repatchedPackageName = trackingKey
)

/**
 * Where the unpatched APK for a queued app comes from.
 *
 * Sources are resolved during planning but materialized as late as possible: copying an
 * installed APK or packing its splits is expensive and pointless for an item the user
 * ends up excluding before starting the queue.
 */
@Serializable
sealed interface BatchApkSource {
    val version: String
    val versionCode: Long?

    /** Original APK kept by the manager after a previous patch, ready to use as is. */
    @Serializable
    data class SavedOriginal(
        val file: File,
        override val version: String,
        override val versionCode: Long?
    ) : BatchApkSource

    /** Unpatched APK of the app currently installed on the device. */
    @Serializable
    data class Installed(
        val apkPath: String,
        val splitPaths: List<String>,
        override val version: String,
        override val versionCode: Long?
    ) : BatchApkSource {
        val isSplit get() = splitPaths.isNotEmpty()
    }

    /** APK the user attached manually on the preflight screen. */
    @Serializable
    data class UserFile(
        val file: File,
        override val version: String,
        override val versionCode: Long?
    ) : BatchApkSource
}

/**
 * Lifecycle of a single queued app. The planning states double as the reason an item is
 * not runnable, so the preflight screen never needs a parallel error field.
 */
enum class BatchItemState {
    /** Source and patches resolved, waiting for the queue. */
    READY,

    /** No saved original and no usable installed APK, the user has to attach a file. */
    NEEDS_APK,

    /** The source version is not covered by any enabled bundle. */
    VERSION_MISMATCH,

    /** The attached APK is not signed with a certificate the bundles declare for this app. */
    UNVERIFIED_SIGNATURE,

    /** No enabled bundle contributes any patch for this package. */
    NO_PATCHES,

    /** The bundles offer patches for this package, but none of them is selected. */
    NO_SELECTION,

    /** Removed from the run by the user. */
    EXCLUDED,

    RUNNING,
    SUCCEEDED,
    FAILED,
    CANCELLED;

    /** True when the item can be handed to the patcher as is. */
    val isRunnable get() = this == READY

    /** True when the item is blocked by something the user can fix on the preflight screen. */
    val needsAttention get() = when (this) {
        NEEDS_APK, VERSION_MISMATCH, UNVERIFIED_SIGNATURE, NO_PATCHES, NO_SELECTION -> true
        else -> false
    }

    val isTerminal get() = this == SUCCEEDED || this == FAILED || this == CANCELLED
}

/**
 * The patched APK a successful run kept, with what it is named by once it leaves the manager:
 * the same name the single-app flow gives a build, see [app.morphe.manager.domain.apk.exportData].
 *
 * @param kept whether a copy outlives the run in the patched APK list, rather than only the
 * workspace file the next run drops.
 * @param packageInfo The APK as the run built it, which shows the name and icon a patch gave it.
 *   Null where the APK could not be read.
 */
@Serializable
data class PatchedBuild(
    val file: File,
    val exportData: ApkExportData,
    val kept: Boolean,
    @Transient val packageInfo: PackageInfo? = null
) {
    val exportFileName get() = ExportNameFormatter.format(exportData)
}

/** What happened when the patched APK was handed to the installer. */
enum class BatchInstallOutcome { INSTALLED, FAILED }

/**
 * A patch source contributing to one queued app, kept for the run scope and for display.
 *
 * @param patchNames Every patch the source offered at plan time, written back as the seen
 *   snapshot after a successful run so the next plan can tell a genuinely new patch from one
 *   the user deselected.
 * @param renamingPatchNames Those of [patchNames] that build the app under a package name of
 *   their own, which is what a run needs to know to tell a copy of the app from the app itself.
 * @param leftOutPatchNames Those of [patchNames] the plan does not select on its own, see
 *   [app.morphe.manager.patcher.patch.PatchBundleInfo.Scoped.patchesLeftOut].
 * @param otherVersionPatchNames Those of [patchNames] the preflight screen warns about once
 *   selected and offers to deselect, see
 *   [app.morphe.manager.patcher.patch.PatchBundleInfo.Scoped.patchesForOtherVersions]. The ones the
 *   install target requires are not among them.
 * @param otherBuildPatchNames Patches the source has for other builds of the app, see
 *   [app.morphe.manager.patcher.patch.PatchBundleInfo.Scoped.otherBuildPatches].
 */
@Serializable
data class BatchBundleRef(
    val uid: Int,
    val name: String,
    val version: String?,
    val patchNames: Set<String>,
    val renamingPatchNames: Set<String>,
    val leftOutPatchNames: Set<String> = emptySet(),
    val otherVersionPatchNames: Set<String> = emptySet(),
    val otherBuildPatchNames: Set<String> = emptySet()
)

/**
 * A single app queued for patching, carrying everything the patcher needs so the run
 * itself never has to ask the user anything.
 *
 * Stored for the summary of its run without what only planning goes by, which patching the app
 * again resolves anew. Option values have no type of their own to be stored with, so an edit made
 * by hand is not stored either.
 *
 * @param bundles Every enabled source that contributes patches to this app. An app covered by
 *   more than one source is patched with all of them at once, exactly like the single-app flow.
 * @param useMount Whether the app is patched to be mounted over its stock install with root. It is
 *   the install target the patches declare their availability against, so it shapes the selection.
 * @param forceVersionMismatch Set when the user chose to patch despite an unsupported version.
 * @param forceUnverifiedSignature Set when the user chose to patch an APK whose signing certificate
 *   none of the bundles vouch for. Carried along so re-resolving the item does not ask again.
 * @param brokenSignature Set with [BatchItemState.UNVERIFIED_SIGNATURE] when no signature of the
 *   APK verifies at all, which points at a damaged file rather than another signer.
 * @param unreadableOptionPaths Path options planning left out because nothing can be read at
 *   them anymore. The app is still patched without them, so one queued app cannot hold up the run.
 * @param restoreState State to return to when the user un-excludes the item.
 * @param patchedBuild Populated after a successful run with the retained patched APK.
 * @param report What the run logged, kept once the run itself is gone so the summary can tell an
 *   app patched in full from one whose patches warned they could not do their work.
 * @param installOutcome Set once the user installs from the summary, so a failure is visible
 *   on the app it belongs to rather than only in a message that is gone a moment later.
 */
@Serializable
data class BatchPatchItem(
    val target: BatchTarget,
    val appName: String,
    val source: BatchApkSource?,
    val selection: PatchSelection,
    @Transient val options: Options = emptyMap(),
    /**
     * Whether [selection] is set up by hand rather than taken from the source defaults. Only such
     * a selection can be edited in simple mode, whose own [options] stay on its preference screen.
     */
    val selectedByHand: Boolean = false,
    val bundles: List<BatchBundleRef>,
    val state: BatchItemState,
    val useMount: Boolean = false,
    val message: String? = null,
    /** The patch a failed run failed on, null when it failed outside of one. */
    val failedPatch: String? = null,
    /** True when the sources mark this APK version as experimental. */
    val experimentalVersion: Boolean = false,
    /**
     * Versions the sources cover for the app, which [newerVersion] is measured against. Empty when
     * there is nothing to measure: an unsupported version has a warning of its own, and an APK
     * that names no version cannot be behind.
     */
    @Transient val versionTargets: List<BundledAppTarget> = emptyList(),
    /** The build of the app [source] is, which the patches were narrowed to, if they were. */
    @Transient val apkBuild: FormFactor? = null,
    /** The supported version the user turned down, see [versionStatus]. */
    val ignoredVersion: String? = null,
    val forceVersionMismatch: Boolean = false,
    val forceUnverifiedSignature: Boolean = false,
    val brokenSignature: Boolean = false,
    /** The one source simple mode was told to patch this app from, null to use every source. */
    val chosenBundleUid: Int? = null,
    /** True once the user edited the patches by hand, which resolving the app again would lose. */
    @Transient val selectionEdited: Boolean = false,
    @Transient val unreadableOptionPaths: List<PathValidationResult> = emptyList(),
    val restoreState: BatchItemState? = null,
    val patchedBuild: PatchedBuild? = null,
    val report: PatchRunReport? = null,
    val installOutcome: BatchInstallOutcome? = null,
    val installMessage: String? = null,
    /** Package the app ended up under, which patching may have renamed. */
    val installedPackageName: String? = null
) {
    val id get() = target.id
    val packageName get() = target.packageName

    /** The name the app goes by: the one a patch gave the build once there is one, else [appName]. */
    val shownName get() = patchedBuild?.exportData?.appName ?: appName

    /** Where this item's patches and options are saved, which for a clone is its own package. */
    val configurationKey get() = target.id

    val patchCount get() = selection.values.sumOf { it.size }

    /** How many patches of [selection] are made for other versions of the app than [source]. */
    val otherVersionPatchCount
        get() = bundles.sumOf { bundle ->
            selection[bundle.uid].orEmpty().count { it in bundle.otherVersionPatchNames }
        }

    /** [selection] without the patches [otherVersionPatchCount] counts. */
    fun selectionForVersion(): PatchSelection {
        val otherVersions = bundles.associate { it.uid to it.otherVersionPatchNames }
        return selection
            .mapValues { [bundleUid, names] -> names - otherVersions[bundleUid].orEmpty() }
            .filterValues { it.isNotEmpty() }
    }

    /**
     * The sources the app is patched from: those [selection] takes patches from, or while nothing
     * is picked the one simple mode was told to use. Read from [selection], so everything measured
     * against them follows the patches the user picks by hand.
     */
    val patchSourceUids: Set<Int> get() = selection.keys.ifEmpty { setOfNotNull(chosenBundleUid) }

    /**
     * The versions out of [all] this app is measured against and fetched at, see [targetsFor]. A
     * source the user took nothing from does not decide which version the app moves up to.
     */
    fun patchSourceTargets(all: List<BundledAppTarget>) = all.targetsFor(apkBuild, patchSourceUids)

    /**
     * Newer app version the sources the app is patched from support, when [source] is behind it
     * and the user has not turned that version down.
     */
    val newerVersion
        get() = versionStatus(
            installedVersion = source?.version,
            supported = patchSourceTargets(versionTargets).recommended(),
            ignoredVersion = ignoredVersion
        )?.takeIf { it.isBehind }?.supportedVersion

    /** Warnings of the run that patched this app, none for one that failed or has not run. */
    val warnings get() = report?.warnings?.takeIf { state == BatchItemState.SUCCEEDED }.orEmpty()
    val version get() = source?.version

    /**
     * The sources [selection] takes patches from. [bundles] also lists those the user took nothing
     * from, which the app is not patched from and nothing should name as if it were.
     */
    val patchSources: List<PatchSourceRef>
        get() = bundles.filter { it.uid in selection.keys }.map { PatchSourceRef(it.name, it.version) }

    /**
     * State of this item with a selection picked by hand, over the [resolved] one: nothing picked
     * leaves anything to run, and anything picked runs even where the defaults had nothing.
     */
    fun stateForSelection(resolved: BatchItemState) = when {
        patchCount == 0 -> BatchItemState.NO_SELECTION
        resolved == BatchItemState.NO_PATCHES || resolved == BatchItemState.NO_SELECTION -> BatchItemState.READY
        else -> resolved
    }

    /** Removed from the run, remembering the state an [included] call puts back. */
    fun excluded() = copy(state = BatchItemState.EXCLUDED, restoreState = state)

    fun included() = copy(state = restoreState ?: BatchItemState.READY, restoreState = null)

    /**
     * Whether patching this item under [resultPackageName] produced a copy of the app rather
     * than the install the app itself has.
     */
    fun producesCloneAs(resultPackageName: String) = producesClone(
        originalPackageName = packageName,
        resultPackageName = resultPackageName,
        selection = selection,
        declaresPackageName = { bundleUid, patchName ->
            bundles.any { it.uid == bundleUid && patchName in it.renamingPatchNames }
        }
    )
}

/** What the queue does with each APK once patching succeeds. */
enum class BatchInstallPolicy {
    /** Keep the patched APK only, the user installs later from the summary. */
    SAVE_ONLY,

    /** Install every patched APK right after the queue finishes patching. */
    INSTALL_AFTER
}

/** Phase of a batch run, drives which part of the batch screen is visible. */
enum class BatchPhase {
    PLANNING,
    PREFLIGHT,
    RUNNING,
    FINISHED
}

/**
 * Immutable snapshot of a batch run, published by
 * [app.morphe.manager.domain.batch.BatchPatchCoordinator] on every state change.
 *
 * @param activeRun Live step, log and progress state of the app being patched right now.
 *   The batch screen hands it to the same patching screens the single-app flow uses. A run that
 *   is over stays until the next app's replaces it, so the screen has no gap to fill between apps.
 * @param preparingNext Set while [activeRun] is over and the queue is getting the next app ready,
 *   which a finished run's own steps have no way to say.
 * @param finishedInForeground Whether a Morphe screen was in focus when the queue finished, so the
 *   screen celebrates only an end the user saw rather than one they come back to.
 */
@Serializable
data class BatchRunState(
    val items: List<BatchPatchItem>,
    val phase: BatchPhase,
    val policy: BatchInstallPolicy,
    val activeIndex: Int? = null,
    @Transient val activeRun: PatchRunProgress? = null,
    val preparingNext: Boolean = false,
    @Transient val finishedInForeground: Boolean = false,
    /** Set once the summary started installing on its own, which a reopened summary must not repeat. */
    val autoInstallStarted: Boolean = false,
    /**
     * Set once the user chose to keep the queue for later, or it came back from storage. Until
     * then leaving the queue asks, and it is not stored.
     */
    val kept: Boolean = false
) {
    val activeItem get() = activeIndex?.let(items::getOrNull)
    val runnable get() = items.filter { it.state.isRunnable }

    /** The apps this run was planned for, which is what reopening the batch screen on it takes. */
    val targets get() = items.map { it.target }
    val succeeded get() = items.count { it.state == BatchItemState.SUCCEEDED }
    val failed get() = items.count { it.state == BatchItemState.FAILED }

    /** Apps patched with warnings, which count as [succeeded] all the same. */
    val warned get() = items.count { it.warnings.isNotEmpty() }
    val skipped get() = items.count { it.state.needsAttention || it.state == BatchItemState.EXCLUDED }

    /** Number of items already processed by the queue, which is how far along its progress is. */
    val processed get() = items.count { it.state.isTerminal }

    /** Total number of items the queue will process in this run. */
    val total get() = items.count { it.state.isRunnable || it.state.isTerminal || it.state == BatchItemState.RUNNING }

    /**
     * Place of the app being patched, or of the next one between apps, counted from one for the
     * "Patching 3 of 7" counter. Shown beside that app, a count of the finished ones reads as its place.
     */
    val position get() = (processed + 1).coerceAtMost(total)

    val isActive get() = phase == BatchPhase.RUNNING

    /** A finished run that patched or failed anything. One canceled before its first app did neither. */
    val hasOutcome get() = phase == BatchPhase.FINISHED && (succeeded > 0 || failed > 0)

    /** A run stopped before its end, by the user or by the system canceling the patch work. */
    val wasStopped get() = items.any { it.state == BatchItemState.CANCELLED }

    /** Successful items that still have their patched APK on disk, in queue order. */
    val patchedItems get() = items.filter { it.state == BatchItemState.SUCCEEDED && it.patchedBuild != null }

    /** A queue that has not started yet. */
    val isPending get() = phase == BatchPhase.PLANNING || phase == BatchPhase.PREFLIGHT

    /** A queue that has not started yet and that leaving would lose, since nobody chose to keep it. */
    val asksBeforeLeaving get() = isPending && !kept

    /** This run ended where it stands, with every app it has not got through canceled. */
    fun stopped() = copy(
        items = items.map { item ->
            if (item.state == BatchItemState.READY || item.state == BatchItemState.RUNNING) {
                item.copy(state = BatchItemState.CANCELLED)
            } else {
                item
            }
        },
        phase = BatchPhase.FINISHED,
        activeIndex = null,
        activeRun = null,
        preparingNext = false
    )

    /**
     * What is stored of a run for its summary, null for a queue that has not started. One still
     * going is stored the way the end of its process would leave it.
     */
    val savedRun: BatchRunState? get() = if (isPending) null else stopped()

    /** What is stored of a queue kept for later, null for any other. */
    val savedQueue: SavedBatchQueue?
        get() = if (isPending && kept) {
            SavedBatchQueue(
                targets = targets,
                excluded = items.filter { it.state == BatchItemState.EXCLUDED }.mapTo(mutableSetOf()) { it.id },
                policy = policy
            )
        } else {
            null
        }
}

/**
 * A queue waiting to be started, stored so apps can be added to it over several sessions. Only
 * the user's own choices are kept, the rest is resolved again because sources and APKs move on.
 */
@Serializable
data class SavedBatchQueue(
    val targets: List<BatchTarget>,
    val excluded: Set<String> = emptySet(),
    val policy: BatchInstallPolicy = BatchInstallPolicy.SAVE_ONLY
) {
    /** Apps the queue would patch if it were started now. */
    val queued get() = targets.filter { it.id !in excluded }
}
