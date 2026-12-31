/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model.navigation

import androidx.navigation3.runtime.NavKey
import app.morphe.manager.domain.batch.BatchTarget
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

    /** A part of the settings with a screen of its own. */
    @Serializable
    data class Settings(val subpage: SettingsSubpage) : Screen

    /** The patch selections expert mode saves, a list of its own opened from the settings. */
    @Serializable
    data object PatchSelections : Screen

    /** The open-source licenses the manager is built on, a list of its own opened from the settings. */
    @Serializable
    data object Licenses : Screen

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
