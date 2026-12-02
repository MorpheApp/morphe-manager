/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.patcher.patch

import app.morphe.patcher.patch.FormFactor
import app.morphe.patcher.patch.Patch
import app.morphe.patcher.patch.appliesTo

/**
 * The patches that apply to [packageName], by the key selections and options name them with. The
 * patcher has to resolve a selection to the very patch the user picked, so the app keys what it
 * shows the same way.
 *
 * @param formFactor The build the app narrowed the list to, which leaves out the patches of the
 *   other builds before same-named ones are told apart, as the list did.
 */
fun Collection<Patch>.keyedFor(packageName: String, formFactor: FormFactor? = null): Map<String, Patch> {
    val relevant = filter { it.appliesTo(packageName, formFactor) }
    return uniqueKeys(relevant, { it.name.orEmpty() }) { patch -> patch.compatibility?.map { it.packageName } }
        .zip(relevant)
        .toMap()
}

/**
 * Keys for [items], in the same order, keeping same-named ones apart so they cannot share one
 * entry. Scoped to a single app's list, because that is how selections are stored.
 *
 * @param packageNames The packages an item names, null or a null entry for a universal patch.
 */
fun <T> uniqueKeys(items: List<T>, name: (T) -> String, packageNames: (T) -> List<String?>?): List<String> {
    val keys = items.mapTo(mutableListOf(), name)
    val duplicates = items.withIndex().groupBy { name(it.value) }.filterValues { it.size > 1 }
    if (duplicates.isEmpty()) return keys

    // Each package counts once, as a patch for several builds of one app is listed with only the
    // entries of the build being patched
    fun specificity(item: T) = packageNames(item)?.filterNotNull()?.toSortedSet()?.joinToString().orEmpty()

    val taken = keys.toMutableSet()
    duplicates.forEach { (duplicateName, group) ->
        // The most specific patch keeps the plain name, so already stored keys stay valid
        group.sortedByDescending { specificity(it.value) }.drop(1).forEach { (index, _) ->
            var occurrence = 1
            var key = duplicateName
            while (!taken.add(key)) key = "$duplicateName (${++occurrence})"
            keys[index] = key
        }
    }
    return keys
}
