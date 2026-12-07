/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import app.morphe.manager.domain.repository.appsBrought
import app.morphe.manager.patcher.patch.PatchBundleInfo
import java.util.Locale

/**
 * An app the enabled sources have patches for that none of them brings to the home screen, as the
 * search still finds it so it can be brought back.
 *
 * @param sourceUids The sources that list it, every one of which it was left out of.
 * @param sourceTitles The names of those sources, in the order of [sourceUids].
 */
@Immutable
data class LeftOutApp(
    val packageName: String,
    val displayName: String,
    val gradientColors: List<Color>,
    val sourceUids: List<Int>,
    val sourceTitles: List<String>
)

/**
 * The apps [enabledInfo] lists that are kept from every source listing them, by name.
 *
 * @param keptFrom The sources each app is kept from, see [appsBrought].
 * @param onHome Apps with a card of their own regardless, as an install the manager tracks has.
 * @param describe The name, the card colors and the source titles of an app, filled in by the caller.
 */
internal fun leftOutApps(
    enabledInfo: Map<Int, PatchBundleInfo>,
    keptFrom: Map<String, Set<Int>>,
    onHome: Set<String>,
    describe: (packageName: String, sourceUids: List<Int>) -> LeftOutApp
): List<LeftOutApp> {
    val brought = enabledInfo.values.flatMapTo(HashSet()) { it.appsBrought(keptFrom) }
    val listedBy = LinkedHashMap<String, MutableList<Int>>()
    enabledInfo.forEach { (uid, info) ->
        info.listedApps.forEach { packageName ->
            if (packageName !in brought && packageName !in onHome) {
                listedBy.getOrPut(packageName) { mutableListOf() } += uid
            }
        }
    }
    return listedBy
        .map { (packageName, sourceUids) -> describe(packageName, sourceUids) }
        .sortedBy { it.displayName.lowercase(Locale.ROOT) }
}
