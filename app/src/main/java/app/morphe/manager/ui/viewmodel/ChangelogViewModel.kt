/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import android.app.Application
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.morphe.manager.R
import app.morphe.manager.domain.bundles.AppPatchUpdateChecker
import app.morphe.manager.domain.bundles.RemotePatchBundle
import app.morphe.manager.domain.repository.InstalledAppRepository
import app.morphe.manager.domain.repository.PatchBundleRepository
import app.morphe.manager.ui.model.ChangelogRequest
import app.morphe.manager.util.ChangelogEntry
import app.morphe.manager.util.ChangelogSubject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The app the notes of a changelog page are narrowed to. */
class ChangelogApp(
    /** Package it is installed as, whose icon heads the page. */
    val packageName: String,
    /** Package of the app it was patched from, which its color is known by. */
    val storePackageName: String,
    val name: String
)

/** What a changelog page shows: the notes of each source, and the app they are narrowed to, if any. */
class ChangelogContent(val app: ChangelogApp?, val changelogs: List<SourceChangelog>)

/** The changelogs of the sources a page asks for, which last as long as the page does. */
class ChangelogViewModel(
    request: ChangelogRequest,
    private val app: Application,
    private val patchBundleRepository: PatchBundleRepository,
    private val installedAppRepository: InstalledAppRepository,
    private val appPatchUpdates: AppPatchUpdateChecker
) : ViewModel() {
    /** Null until the sources are read. Holds no changelog where the app or its sources are gone. */
    var content: ChangelogContent? by mutableStateOf(null)
        private set

    init {
        viewModelScope.launch {
            // Off the main thread, as the names of an app take a trip to the package manager
            content = withContext(Dispatchers.IO) { read(request) }
        }
    }

    private suspend fun read(request: ChangelogRequest): ChangelogContent {
        val sources = patchBundleRepository.awaitSnapshot()
        val installed = request.packageName?.let { packageName ->
            installedAppRepository.get(packageName) ?: return ChangelogContent(app = null, changelogs = emptyList())
        }
        val appNames = installed?.let { appPatchUpdates.changelogNames(it.originalPackageName, sources) }.orEmpty()
        val remote = sources.sources.filterIsInstance<RemotePatchBundle>().associateBy { it.uid }
        return ChangelogContent(
            app = installed?.let {
                ChangelogApp(
                    packageName = it.currentPackageName,
                    storePackageName = it.originalPackageName,
                    // The name it was patched under, which a record of an older build lacks
                    name = it.appLabel ?: appNames.firstOrNull() ?: it.originalPackageName
                )
            },
            changelogs = request.sources.mapNotNull { notes ->
                SourceChangelog(
                    source = remote[notes.uid] ?: return@mapNotNull null,
                    sinceVersion = notes.sinceVersion,
                    subject = installed?.let { appPatchUpdates.changelogSubject(it, notes.uid, appNames, sources) },
                    generalChangesHeading = app.getString(R.string.changelog_general_changes),
                    scope = viewModelScope
                )
            }
        )
    }
}

/**
 * What a changelog page shows and loads of one [source]. The notes are read for it as it was when
 * the page opened, so an update landing underneath does not reset them.
 */
@Stable
class SourceChangelog internal constructor(
    val source: RemotePatchBundle,
    /** The version what is new is counted from, or null for the one the source is at. */
    val sinceVersion: String?,
    private val subject: ChangelogSubject?,
    private val generalChangesHeading: String,
    private val scope: CoroutineScope
) {
    /** The app the notes are narrowed to by name, or null where they are all shown. */
    val narrowedTo: String? get() = subject?.appNames?.firstOrNull()

    var notes: SourceNotesState by mutableStateOf(SourceNotesState.Loading)
        private set
    var olderNotes: OlderNotesState by mutableStateOf(OlderNotesState.Idle)
        private set

    private var started = false

    /** Loads the notes the first time only. */
    fun start() {
        if (started) return
        started = true
        load()
    }

    /** Loads the notes, again after it failed. */
    fun load() {
        notes = SourceNotesState.Loading
        scope.launch {
            notes = try {
                source.fetchChangelog(sinceVersion, subject, generalChangesHeading)
                    .let { SourceNotesState.Loaded(it.entries, it.latestPageUrl) }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                SourceNotesState.Failed(t)
            }
        }
    }

    fun loadOlder() {
        if (olderNotes is OlderNotesState.Loading || olderNotes is OlderNotesState.Loaded) return
        val shown = (notes as? SourceNotesState.Loaded)?.entries.orEmpty()
        olderNotes = OlderNotesState.Loading
        scope.launch {
            olderNotes = try {
                OlderNotesState.Loaded(source.fetchOlderChangelog(shown, subject, generalChangesHeading))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Kept apart from Idle, so the list waits for a retry instead of loading again
                OlderNotesState.Failed
            }
        }
    }
}

/** How reading the notes of a [SourceChangelog] is doing. */
sealed interface SourceNotesState {
    data object Loading : SourceNotesState

    /** [entries] are already filtered to "missed" versions, newest-first. */
    data class Loaded(
        val entries: List<ChangelogEntry>,
        val latestPageUrl: String?
    ) : SourceNotesState

    data class Failed(val error: Throwable) : SourceNotesState
}

/** How reading the releases before those of a [SourceNotesState] is doing. */
sealed interface OlderNotesState {
    data object Idle : OlderNotesState
    data object Loading : OlderNotesState
    data object Failed : OlderNotesState

    /** [entries] are full-history stable entries, already filtered to exclude what's shown above. */
    data class Loaded(val entries: List<ChangelogEntry>) : OlderNotesState
}
