/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model.navigation

import androidx.navigation3.runtime.NavKey
import app.morphe.manager.domain.batch.BatchTarget
import app.morphe.manager.ui.model.ChangelogRequest
import app.morphe.manager.ui.model.PatchedApp
import app.morphe.manager.ui.model.PeopleList
import app.morphe.manager.ui.model.SavedApkType
import app.morphe.manager.ui.model.SavedSelection
import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * A screen of the app along with what it opens on. Which screens are open is up to the
 * [app.morphe.manager.ui.viewmodel.Navigator], which saves them as they are.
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

    /** The key a refused release of the source [uid] is signed with, against the one it trusts. */
    @Serializable
    data class SigningKey(val uid: Int) : Screen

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

    /** The launcher icon, built from a background and a logo. */
    @Serializable
    data object LauncherIcon : Screen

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
     * @param expectsUpdate Whether it is opened for an update, which it then keeps to even when the
     *   check comes back empty.
     */
    @Serializable
    data class ManagerChangelog(val expectsUpdate: Boolean = false) : Screen

    /** The open-source licenses the manager is built on, a list of its own opened from the settings. */
    @Serializable
    data object Licenses : Screen

    /** What the [library] of that name comes under. */
    @Serializable
    data class License(val library: String) : Screen

    /** The mini-games, opened from the settings or while a run goes on. */
    @Serializable
    data object MiniGames : Screen

    /** The queue patching [targets] one after another. */
    @Serializable
    data class BatchPatcher(val targets: List<BatchTarget>) : Screen

    /**
     * One run of the patcher.
     *
     * @param id Tells the run apart from another started with the same [input], which begins afresh.
     */
    @Serializable
    data class Patcher(
        @Serializable(with = PatcherInputSerializer::class) val input: PatcherInput,
        val id: String = UUID.randomUUID().toString()
    ) : Screen
}
