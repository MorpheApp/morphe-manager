/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.domain.batch.BatchRunState
import app.morphe.manager.domain.batch.SavedBatchQueue
import app.morphe.manager.domain.bundles.BundleUpdateProgress
import app.morphe.manager.domain.manager.base.Preference
import app.morphe.manager.ui.model.UpdateDownload
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.BundleUpdateStatus
import app.morphe.manager.ui.viewmodel.UpdateViewModel
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/**
 * Visibility flag paired with the tap callback of a single alert in the strip.
 *
 * @param revision What the alert is about, which brings it back from behind the bell once it changes.
 * @param count How many things the alert is about, for an alert that names their number.
 */
@Immutable
data class AlertState(
    val visible: Boolean,
    val revision: String = "",
    val count: Int = 0,
    val onShow: () -> Unit
) {
    companion object {
        /** An alert raised while there are any [subjects], and raised anew once they change. */
        fun about(subjects: Collection<Any>, onShow: () -> Unit) = AlertState(
            visible = subjects.isNotEmpty(),
            revision = revisionOf(subjects),
            count = subjects.size,
            onShow = onShow
        )
    }
}

/** A revision naming [subjects] whatever order they come in. */
private fun revisionOf(subjects: Collection<Any>) = subjects.map(Any::toString).sorted().joinToString(",")

/**
 * The batch queue while it waits to be started, patches or holds results nobody closed yet, and
 * the tap back to it. [saved] is the queue being prepared, which outlives the process.
 */
@Immutable
data class BatchQueueAlertState(val run: BatchRunState?, val saved: SavedBatchQueue?, val onShow: () -> Unit)

/** Apps a rebuild would update, and whether none of them needs a newer app version. */
@Immutable
data class RepatchAlertState(val alert: AlertState, val patchesOnly: Boolean)

/** The alert of an available manager update, and how that update is doing once it was started. */
@Immutable
data class ManagerUpdateAlertState(
    val alert: AlertState,
    val stage: UpdateViewModel.State,
    val failed: Boolean,
    // Read by the card alone, as it changes with every chunk downloaded
    val download: () -> UpdateDownload,
    val waitingForNetwork: Boolean
)

/** Transient state driving the bundle update alert, from its progress to how it ended. */
@Immutable
data class BundleUpdateState(
    val visible: Boolean,
    val status: BundleUpdateStatus,
    // Read by the card alone, as it changes with every chunk downloaded
    val progress: () -> BundleUpdateProgress?,
    /** Whether a download is held up by the device being offline. */
    val waitingForNetwork: Boolean
)

/** Aggregate of all notification-strip inputs, grouped by alert. */
@Immutable
data class HomeNotificationsUi(
    val managerUpdate: ManagerUpdateAlertState,
    val outdatedManager: AlertState,
    val heldBackSources: AlertState,
    val blockedSources: AlertState,
    val metadataErrors: AlertState,
    val sourceUpdates: AlertState,
    val repatchAvailable: RepatchAlertState,
    val batchQueue: BatchQueueAlertState,
    val bundleUpdate: BundleUpdateState
)

/**
 * One alert of the notification strip.
 *
 * @param snoozable Whether a swipe may put it away. Alerts that are the only way back to running
 *   work, or that block patching outright, stay put.
 * @param revision Changes when the alert has something new to say, which brings a snoozed one back.
 * @param passing Whether it only reports on something under way, shown on every page. Once that
 *   has ended a swipe puts it away for good rather than behind the bell, since brought back it
 *   would have nothing left to say.
 * @param ongoing Whether what a [passing] alert reports on is still running, so a swipe puts it
 *   behind the bell like any other until it ends.
 * @param remembered Whether it stays behind the bell across launches until its [revision] changes,
 *   for an alert whose revision says what it is about. Any other is snoozed for the session.
 */
internal class HomeAlert(
    val key: String,
    val visible: Boolean,
    val snoozable: Boolean = true,
    val revision: String = "",
    val passing: Boolean = false,
    val ongoing: Boolean = false,
    val remembered: Boolean = false,
    val card: @Composable () -> Unit
)

/**
 * The alerts of the main screen: every one raised or not, and the revision each the user swiped
 * aside was swiped at. Read by the strip that shows them and by the bell in the apps page's header
 * that brings back what was swiped aside.
 */
class HomeAlerts internal constructor(
    internal val all: List<HomeAlert>,
    private val snoozed: SnapshotStateMap<String, String>
) {
    internal fun HomeAlert.isSnoozed() = snoozable && snoozed[key] == revision

    internal fun snooze(alert: HomeAlert) {
        snoozed[alert.key] = alert.revision
    }

    /** Whether a swipe puts it away for good rather than behind the bell. */
    private val HomeAlert.ended get() = passing && !ongoing

    /** Alerts still up that were swiped aside behind the bell. */
    val snoozedCount: Int
        get() = all.count { it.visible && !it.ended && it.isSnoozed() }

    /** Brings back what was swiped aside, but not the ended passing alerts, with nothing left to say. */
    fun restoreSnoozed() {
        val endedKeys = all.filter { it.ended }.mapTo(HashSet()) { it.key }
        snoozed.keys.retainAll(endedKeys)
    }
}

/**
 * The [HomeAlerts] raised from [notifications], their snoozes kept across navigation and rotation,
 * and those of the remembered alerts in [savedSnoozes] across launches too.
 */
@Composable
fun rememberHomeAlerts(notifications: HomeNotificationsUi, savedSnoozes: Preference<Set<String>>): HomeAlerts {
    val snoozed = rememberSaveable(saver = SnoozeSaver) { mutableStateMapOf() }
    val all = homeAlerts(notifications)
    val rememberedKeys = all.filter { it.remembered }.mapTo(HashSet()) { it.key }

    LaunchedEffect(savedSnoozes) {
        // What an earlier launch swiped aside, unless this session already had its say
        savedSnoozes.get().forEach { saved ->
            val [key, revision] = saved.split(SNOOZE_SEPARATOR, limit = 2)
            snoozed.putIfAbsent(key, revision)
        }
        snapshotFlow {
            snoozed.filterKeys(rememberedKeys::contains).mapTo(HashSet()) { [key, revision] ->
                key + SNOOZE_SEPARATOR + revision
            }
        }.collect(savedSnoozes::update)
    }

    // An alert that goes away forgets its snooze, so raised again it is shown again. A remembered
    // one keeps it, as its revision already tells a new state from the old, and on a launch it is
    // not raised until its sources are read
    val hiddenKeys = all.filterNot { it.visible || it.remembered }.map { it.key }
    LaunchedEffect(hiddenKeys) { hiddenKeys.forEach(snoozed::remove) }
    return HomeAlerts(all, snoozed)
}

// Alert keys never hold it, so the revision after it is read back whole
private const val SNOOZE_SEPARATOR = "="

/** Every alert of the strip, raised or not, in order of priority. */
@Composable
private fun homeAlerts(notifications: HomeNotificationsUi): List<HomeAlert> {
    val batchRun = notifications.batchQueue.run
    val batchRunning = batchRun?.isActive == true
    val batchFinished = batchRun?.hasOutcome == true
    val [batchTone, batchIcon, batchTitle] = when {
        // Some of its apps are still to be patched, however many are done
        batchRun?.wasStopped == true ->
            Triple(SemanticTone.Warning, MaterialSymbols.Rounded.Stop, R.string.batch_patch_stopped_title)
        (batchRun?.succeeded ?: 0) > 0 ->
            Triple(SemanticTone.Success, MaterialSymbols.Rounded.Check, R.string.patcher_complete_title)
        else -> Triple(SemanticTone.Error, MaterialSymbols.Rounded.Error, R.string.patcher_failed_title)
    }
    val queued = notifications.batchQueue.saved?.queued.orEmpty()
    val repatch = notifications.repatchAvailable
    // Beside a waiting queue the update alert only counts the apps a tap would add to it
    val [repatchTitle, repatchSubtitle] = if (queued.isEmpty()) {
        R.plurals.repatch_available_count to R.string.home_repatch_available_subtitle
    } else {
        R.plurals.repatch_available_more_count to R.string.home_repatch_available_add_subtitle
    }
    val bundleUpdate = notifications.bundleUpdate
    val managerUpdate = notifications.managerUpdate

    return listOf(
        // Leads while it lasts, so the progress of a running update stays in sight until swiped
        // aside behind the bell, and how the update ended brings it back
        HomeAlert(
            key = "bundle_update",
            visible = bundleUpdate.visible,
            revision = bundleUpdate.status.name,
            passing = true,
            ongoing = bundleUpdate.status == BundleUpdateStatus.Updating
        ) {
            BundleUpdateCard(
                status = bundleUpdate.status,
                progress = bundleUpdate.progress,
                waitingForNetwork = bundleUpdate.waitingForNetwork
            )
        },
        // Blocked source alert takes priority and cannot be dismissed while the block persists
        alert(
            key = "blocked_sources",
            state = notifications.blockedSources,
            tone = SemanticTone.Error,
            icon = MaterialSymbols.Rounded.Block,
            title = stringResource(R.string.home_blocked_source_title),
            subtitle = stringResource(R.string.home_blocked_source_subtitle),
            snoozable = false
        ),
        // The one alert raised by something that already went wrong rather than something
        // that might, so it sits above the rest
        alert(
            key = "held_back_sources",
            state = notifications.heldBackSources,
            tone = SemanticTone.Error,
            icon = MaterialSymbols.Rounded.Error,
            title = stringResource(R.string.home_held_back_title),
            subtitle = stringResource(R.string.home_held_back_subtitle),
            remembered = true
        ),
        // A source built for a newer patcher stays unusable until the app itself is updated
        alert(
            key = "outdated_manager",
            state = notifications.outdatedManager,
            tone = SemanticTone.Error,
            icon = MaterialSymbols.Rounded.System_update,
            title = stringResource(R.string.home_outdated_manager_title),
            subtitle = stringResource(R.string.home_outdated_manager_subtitle),
            remembered = true
        ),
        // Found by a check that left the download to the user
        alert(
            key = "source_updates",
            state = notifications.sourceUpdates,
            tone = SemanticTone.Primary,
            icon = MaterialSymbols.Rounded.Download,
            title = stringResource(R.string.home_source_updates_title),
            subtitle = stringResource(R.string.home_source_updates_subtitle),
            remembered = true
        ),
        alert(
            key = "metadata_errors",
            state = notifications.metadataErrors,
            tone = SemanticTone.Warning,
            icon = MaterialSymbols.Rounded.Cloud_off,
            title = stringResource(R.string.home_metadata_errors_title),
            subtitle = stringResource(R.string.home_metadata_errors_subtitle),
            remembered = true
        ),
        // Snoozed for the session only, as a Morphe update is what keeps the rest working
        HomeAlert(
            key = "manager_update",
            visible = managerUpdate.alert.visible,
            // A failure brings back an update swiped aside
            revision = managerUpdate.alert.revision + if (managerUpdate.failed) ":failed" else ""
        ) {
            ManagerUpdateCard(managerUpdate)
        },
        // Once its screen is gone this is the only way back to a running queue, which holds
        // single-app patching back meanwhile, so it cannot be swiped away
        alert(
            key = "batch_running",
            visible = batchRunning,
            tone = SemanticTone.Primary,
            icon = MaterialSymbols.Rounded.Auto_fix_high,
            progress = batchRun?.let { run -> if (run.total > 0) run.processed.toFloat() / run.total else 0f },
            title = stringResource(R.string.batch_patch_title),
            subtitle = stringResource(
                R.string.batch_patch_progress_counter,
                (batchRun?.position ?: 0).toString(),
                (batchRun?.total ?: 0).toString()
            ),
            onClick = notifications.batchQueue.onShow,
            snoozable = false
        ),
        // The patched APKs of a finished run are only installable from its summary
        alert(
            key = "batch_finished",
            visible = batchFinished,
            tone = batchTone,
            icon = batchIcon,
            title = stringResource(batchTitle),
            subtitle = stringResource(
                R.string.batch_patch_summary,
                (batchRun?.succeeded ?: 0).toString(),
                (batchRun?.failed ?: 0).toString(),
                (batchRun?.skipped ?: 0).toString()
            ),
            onClick = notifications.batchQueue.onShow
        ),
        // Neutral, as it holds the user's own picks rather than news
        alert(
            key = "batch_queued",
            visible = queued.isNotEmpty() && !batchRunning && !batchFinished,
            tone = SemanticTone.Neutral,
            icon = MaterialSymbols.Rounded.Playlist_add.autoMirrored,
            title = pluralStringResource(R.plurals.batch_queue_pending_count, queued.size, queued.size.toString()),
            subtitle = stringResource(R.string.batch_queue_pending_subtitle),
            onClick = notifications.batchQueue.onShow,
            revision = revisionOf(queued.map { it.id }),
            remembered = true
        ),
        // The badges on the cards say the same thing one app at a time. This says it once
        // and queues every one of them, which is the part that is otherwise several taps.
        // While a queue is patching or awaiting review, its own alert stands in for this one
        alert(
            key = "repatch_available",
            visible = repatch.alert.visible && !batchRunning && !batchFinished,
            tone = SemanticTone.Primary,
            icon = if (repatch.patchesOnly) AppStateIcons.NewerPatches else AppStateIcons.NewerVersion,
            title = pluralStringResource(repatchTitle, repatch.alert.count, repatch.alert.count.toString()),
            subtitle = stringResource(repatchSubtitle),
            onClick = repatch.alert.onShow,
            revision = repatch.alert.revision,
            remembered = true
        )
    )
}

/** An alert drawn as a [StatusCard], raised and tapped as [state] says. */
private fun alert(
    key: String,
    state: AlertState,
    tone: SemanticTone,
    icon: ImageVector,
    title: String,
    subtitle: String,
    snoozable: Boolean = true,
    remembered: Boolean = false
) = alert(
    key = key,
    visible = state.visible,
    tone = tone,
    icon = icon,
    title = title,
    subtitle = subtitle,
    onClick = state.onShow,
    snoozable = snoozable,
    revision = state.revision,
    remembered = remembered
)

/**
 * An alert drawn as a [StatusCard].
 *
 * @param progress Share of the work done, which puts [icon] inside a ring filling up with it, for
 *   work still in progress.
 */
private fun alert(
    key: String,
    visible: Boolean,
    tone: SemanticTone,
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    snoozable: Boolean = true,
    revision: String = "",
    remembered: Boolean = false,
    progress: Float? = null
) = HomeAlert(key = key, visible = visible, snoozable = snoozable, revision = revision, remembered = remembered) {
    StatusCard(
        tone = tone,
        title = title,
        subtitle = subtitle,
        onClick = onClick,
        leading = {
            if (progress != null) {
                ProgressRing(progress = progress) { RingIcon(icon) }
            } else {
                StatusDisc(icon = icon, tone = tone)
            }
        }
    )
}

private val SnoozeSaver = listSaver<SnapshotStateMap<String, String>, String>(
    save = { map -> map.flatMap { [key, revision] -> listOf(key, revision) } },
    restore = { saved ->
        mutableStateMapOf<String, String>().apply {
            saved.chunked(2).forEach { [key, revision] -> put(key, revision) }
        }
    }
)
