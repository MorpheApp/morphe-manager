/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model.navigation

import android.net.Uri
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.navigation3.runtime.NavKey
import app.morphe.manager.BuildConfig
import app.morphe.manager.domain.batch.BatchTarget
import app.morphe.manager.domain.installer.InstallerManager
import app.morphe.manager.domain.manager.Category
import app.morphe.manager.patcher.progress.PatchRunReport
import app.morphe.manager.ui.model.ApkProblem
import app.morphe.manager.ui.model.CategoryTarget
import app.morphe.manager.ui.model.ChangelogRequest
import app.morphe.manager.ui.model.ConflictAnswer
import app.morphe.manager.ui.model.InstallState
import app.morphe.manager.ui.model.PatchedApp
import app.morphe.manager.ui.model.PatcherErrorInfo
import app.morphe.manager.ui.model.PatcherFailure
import app.morphe.manager.ui.model.PeopleList
import app.morphe.manager.ui.model.SavedApkType
import app.morphe.manager.ui.model.SavedSelection
import app.morphe.manager.ui.model.SourceLink
import app.morphe.manager.ui.model.UnavailableInstallerAnswer
import kotlinx.serialization.Serializable
import java.io.File
import java.util.UUID

/**
 * A screen of the app along with what it opens on. Which screens are open is up to the
 * [app.morphe.manager.ui.viewmodel.Navigator], which saves them as they are, all but the [Unsaved] ones.
 */
@Serializable
sealed interface Screen : NavKey {
    /** The main screen, which every other one opens over. */
    @Serializable
    data object Home : Screen

    /** The apps hidden from the main screen. */
    @Serializable
    data object HiddenApps : Screen

    /** What is known of the app patched here that is installed as [packageName], and what can be done with it. */
    @Serializable
    data class InstalledAppInfo(val packageName: String) : Screen

    /** The patches an [app] was built with. */
    @Serializable
    data class AppliedPatches(val app: PatchedApp) : Screen

    /** The web links an [app] opens. */
    @Serializable
    data class AppLinks(val app: PatchedApp) : Screen

    /** The patches the enabled sources have for the app of the home screen card [cardId]. */
    @Serializable
    data class AppPatches(val cardId: String) : Screen

    /** Which sources the apps of [packages] are patched from. */
    @Serializable
    data class AppPatchSources(val packages: Set<String>) : Screen

    /**
     * The patches of the source [uid].
     *
     * @param query What the list opens searched by, carried over from the search that found the source.
     * @param packageName The app whose patches the list opens filtered to, the whole source where null.
     */
    @Serializable
    data class SourcePatches(val uid: Int, val query: String = "", val packageName: String? = null) : Screen

    /** Which of its apps the source [uid] brings, searched by [query] at first. */
    @Serializable
    data class SourceApps(val uid: Int, val query: String = "") : Screen

    /** Where sources are added, from links and from files on the device. */
    @Serializable
    data object AddSource : Screen

    /** The source a [link] from outside the app asks to add, or the part of it the link names. */
    @Serializable
    data class LinkedSource(val link: SourceLink) : Screen

    /** The key a refused release of the source [uid] is signed with, against the one it trusts. */
    @Serializable
    data class SigningKey(val uid: Int) : Screen

    /**
     * What keeps the source [uid] from being patched with, as it needs a newer patcher than this manager has.
     *
     * @param patcherVersion The version of the patcher it needs.
     */
    @Serializable
    data class ManagerOutdated(val uid: Int, val sourceName: String, val patcherVersion: String) : Screen

    /** What is new in the sources of a [request]. */
    @Serializable
    data class Changelog(val request: ChangelogRequest) : Screen

    /** A part of the settings with a screen of its own. */
    @Serializable
    data class Settings(val subpage: SettingsSubpage) : Screen

    /** The languages the app can be shown in. */
    @Serializable
    data object AppLanguage : Screen

    /** The languages what sources write in English can be translated into. */
    @Serializable
    data object TranslationLanguage : Screen

    /** The backgrounds playing behind the app's screens, with the settings of the one picked. */
    @Serializable
    data object Backgrounds : Screen

    /** What swiping an app card on the home screen does, each way. */
    @Serializable
    data object CardSwipes : Screen

    /** The scale the interface is drawn at. */
    @Serializable
    data object UiScale : Screen

    /** The launcher icon, built from a background and a logo. */
    @Serializable
    data object LauncherIcon : Screen

    /** What stands between Shizuku and an install through it. */
    @Serializable
    data object ShizukuStatus : Screen

    /** The key patched apps are signed with, backed up and brought back. */
    @Serializable
    data object AppSigningKey : Screen

    /** The parts of the manager's settings to save to a file. */
    @Serializable
    data object SettingsExport : Screen

    /** The parts of the manager's settings to bring back from a file. */
    @Serializable
    data object SettingsImport : Screen

    /** The tokens the code hosts are asked with. */
    @Serializable
    data object AccessTokens : Screen

    /** The name and icon simple mode builds the app of [packageName] with. */
    @Serializable
    data class CustomBranding(val packageName: String) : Screen

    /** The header simple mode builds the app of [packageName] with. */
    @Serializable
    data class CustomHeader(val packageName: String) : Screen

    /** The APKs of one [type] kept on the device. */
    @Serializable
    data class SavedApks(val type: SavedApkType) : Screen

    /** The patch selections expert mode saves, a list of its own opened from the settings. */
    @Serializable
    data object PatchSelections : Screen

    /** The patches and options one [selection] saves. */
    @Serializable
    data class SavedPatches(val selection: SavedSelection) : Screen

    /** The manager itself: its version, the project's links and the people behind it. */
    @Serializable
    data object About : Screen

    /** One [list] of the people behind Morphe. */
    @Serializable
    data class People(val list: PeopleList) : Screen

    /**
     * The changelog of the manager, which its updates are installed from.
     *
     * @param updateFrom The version installed when it was opened for an update, or null where it was
     *   opened for the changelog alone.
     */
    @Serializable
    data class ManagerChangelog(val updateFrom: String? = null) : Screen {
        /**
         * Whether an update is still to come, which the screen then keeps to even when the check comes
         * back empty. Installing one restarts the app on this same screen, with nothing left to expect.
         */
        val expectsUpdate: Boolean get() = updateFrom == BuildConfig.VERSION_NAME

        companion object {
            /** The screen opened to update the version installed now. */
            fun forUpdate() = ManagerChangelog(updateFrom = BuildConfig.VERSION_NAME)
        }
    }

    /** The open-source licenses the manager is built on, a list of its own opened from the settings. */
    @Serializable
    data object Licenses : Screen

    /** What the [library] of that name comes under. */
    @Serializable
    data class License(val library: String) : Screen

    /**
     * A screen that takes the whole window however wide it is, as does what opens over it. Any other
     * stands beside the [Home] where there is the room for both.
     */
    sealed interface WholeWindow : Screen

    /** The mini-games, opened from the settings or while a run goes on. */
    @Serializable
    data object MiniGames : WholeWindow

    /** The queue patching [targets] one after another. */
    @Serializable
    data class BatchPatcher(val targets: List<BatchTarget>) : WholeWindow

    /**
     * One run of the patcher.
     *
     * @param id Tells the run apart from another started with the same [input], which begins afresh.
     */
    @Serializable
    data class Patcher(
        @Serializable(with = PatcherInputSerializer::class) val input: PatcherInput,
        val id: String = UUID.randomUUID().toString()
    ) : WholeWindow

    /**
     * A screen of what only the running app holds. It is left out of what is saved, so the one under it
     * is there once the system has ended the app.
     */
    sealed interface Unsaved : Screen

    /** The file of patches at [uri] that was opened with the app, which may read it no longer than it runs. */
    data class SourceFile(val uri: Uri) : Unsaved

    /**
     * A step of setting a run up, which shows what the run knows by then, see
     * [app.morphe.manager.ui.viewmodel.RunSetup]. It closes along with the run.
     */
    sealed interface RunStep : Unsaved, WholeWindow {
        /** The queue the app is in, null for a run of one app. */
        val queue: BatchPatcher?
    }

    /** Which of its sources an app is patched from, asked in simple mode. */
    data class SourceChoice(override val queue: BatchPatcher? = null) : RunStep

    /** Where the APK of an app comes from. */
    data class ApkSource(override val queue: BatchPatcher? = null) : RunStep

    /** How the APK of an app is downloaded. */
    data class ApkDownload(override val queue: BatchPatcher? = null) : RunStep

    /** The APK file of an app, picked by the user or waited for while they download it. */
    data class ApkFile(override val queue: BatchPatcher? = null) : RunStep

    /** The installed apps, one of which is patched with universal patches. */
    data object InstalledApps : RunStep {
        override val queue: BatchPatcher? get() = null
    }

    /** The [problem] a run of one app has come upon. */
    data class RunProblem(val problem: ApkProblem) : RunStep {
        override val queue: BatchPatcher? get() = null
    }

    /** The patches an app is built with, picked by hand. */
    data class PatchChoice(override val queue: BatchPatcher? = null) : RunStep

    /** The options of the patch [patchName] of the source [bundleUid], opened from the [PatchChoice]. */
    data class PatchOptions(
        val bundleUid: Int,
        val patchName: String,
        override val queue: BatchPatcher? = null
    ) : RunStep

    /** What the run of the app [packageName] logged. */
    data class RunReport(val packageName: String, val appName: String, val report: PatchRunReport) : Unsaved

    /** Why the run of an app or the install of what it built failed, with what either said, if anything. */
    data class RunFailure(val failure: PatcherFailure, val info: PatcherErrorInfo, val message: String) : Unsaved

    /** A screen opened for what it is closed with, which goes to whoever made the [request]. */
    sealed interface ForResult<out T : Any> : Unsaved, WholeWindow {
        val request: String
    }

    /**
     * The files on the device, to pick from.
     *
     * @param mimeTypes What the files shown are narrowed down to, where that says which they are.
     * @param multiple Whether several can be picked, across folders too.
     * @param allowFolderSelection Whether it is a folder that is picked, which can be made there too.
     * @param suggestedFolderName Names a folder made there until the user types another.
     */
    data class FilePicker(
        override val request: String,
        val mimeTypes: List<String>,
        val multiple: Boolean = false,
        val allowFolderSelection: Boolean = false,
        val suggestedFolderName: String? = null
    ) : ForResult<List<File>>

    /** The guide to a creator, headed by [titleRes], its [sections] a title and what that explains each. */
    data class CreatorGuide(@param:StringRes val titleRes: Int, val sections: List<Pair<Int, Int>>) : Unsaved

    /** The editor making an icon for the app of [packageName], closed with the folder it is written to. */
    data class IconCreator(override val request: String, val packageName: String) : ForResult<String>

    /** The editor making a header for the app of [packageName], closed with the folder it is written to. */
    data class HeaderCreator(override val request: String, val packageName: String) : ForResult<String>

    /**
     * The [conflict] keeping an [app] from being installed, closed with what to do about it.
     *
     * @param isExpected Whether it is a step on the way, the app having been patched from the one installed.
     */
    data class InstallConflict(
        override val request: String,
        val app: PatchedApp,
        val conflict: InstallState.Conflict,
        val isExpected: Boolean = false
    ) : ForResult<ConflictAnswer>

    /** The [installer] of an install that cannot be used for [reason], closed with how to go on without it. */
    data class InstallerUnavailable(
        override val request: String,
        val installer: InstallerManager.Entry,
        @param:StringRes val reason: Int?
    ) : ForResult<UnavailableInstallerAnswer>

    /**
     * The places the [itemCount] items picked in a list can be moved to, [categories] among them, closed
     * with the one picked.
     *
     * @param counted Counts the items by what they are.
     * @param nameDescription Says what the name of a category is for.
     */
    data class MoveToCategory(
        override val request: String,
        val itemCount: Int,
        @param:PluralsRes val counted: Int,
        val categories: List<Category>,
        @param:StringRes val nameDescription: Int
    ) : ForResult<CategoryTarget>

    /** The installers the install of [packageName] can go through, closed with the one picked. */
    data class InstallerChoice(
        override val request: String,
        val packageName: String
    ) : ForResult<InstallerManager.Token>
}
