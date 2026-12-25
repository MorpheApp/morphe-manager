/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.manager

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlin.random.Random

/**
 * A category the user sorts a list into. [id] is a stable opaque key; [name] is the
 * user-visible label; [collapsed] mirrors the last expand/collapse state.
 */
@Immutable
@Serializable
data class Category(
    val id: String,
    val name: String,
    val collapsed: Boolean = false
)

/**
 * The categories of one list in the user's order, and which of them each item is in. Items not in
 * [assignments] are uncategorized; the collapse flag of their bucket rides here so it persists
 * alongside the rest.
 */
@Immutable
@Serializable
data class CategoryState(
    val categories: List<Category> = emptyList(),
    val assignments: Map<String, String> = emptyMap(),
    val uncategorizedCollapsed: Boolean = false
) {
    /** This with the categories and assignments of [other] it does not have yet. */
    fun mergedWith(other: CategoryState): CategoryState {
        val ids = categories.mapTo(mutableSetOf()) { it.id }
        return copy(
            categories = categories + other.categories.filter { it.id !in ids },
            assignments = other.assignments + assignments
        )
    }

    /** This with each item under the key [key] gives for the one it has. */
    fun withItemKeys(key: (String) -> String): CategoryState =
        copy(assignments = assignments.mapKeys { (item) -> key(item) })
}

/** Keeps the [CategoryState] of one list in [prefs], and makes every change to it. */
@Stable
open class CategoryStore(private val prefs: SharedPreferences) {
    private val _state = MutableStateFlow(load())
    val state: StateFlow<CategoryState> = _state.asStateFlow()

    /**
     * Create a new category with the given user-entered [name]. Returns the new category's
     * opaque id, or null if [name] is blank after normalization.
     */
    fun create(name: String): String? {
        val trimmed = normalizeName(name) ?: return null
        val current = _state.value
        // Random suffix guards against millisecond-level collisions from rapid programmatic creation
        val existingIds = current.categories.mapTo(mutableSetOf()) { it.id }
        var id: String
        do {
            id = "cat_${System.currentTimeMillis().toString(36)}_${
                Random.nextInt(0, Int.MAX_VALUE).toString(36)
            }"
        } while (id in existingIds)
        replace(current.copy(categories = current.categories + Category(id, trimmed)))
        return id
    }

    /** Rename an existing category. No-op if [categoryId] is unknown or [name] is blank. */
    fun rename(categoryId: String, name: String) {
        val trimmed = normalizeName(name) ?: return
        update(categoryId) { it.copy(name = trimmed) }
    }

    /** Delete a category, whose items fall back to uncategorized. */
    fun delete(categoryId: String) {
        val current = _state.value
        replace(current.copy(categories = current.categories.filterNot { it.id == categoryId }))
    }

    /**
     * Reorder categories to match [categoryIds]. Unknown ids are ignored; categories missing
     * from [categoryIds] are appended at the end in their original order.
     */
    fun saveOrder(categoryIds: List<String>) {
        val current = _state.value
        val byId = current.categories.associateBy { it.id }
        val ordered = categoryIds.mapNotNull { byId[it] }
        replace(current.copy(categories = (ordered + current.categories).distinctBy { it.id }))
    }

    /** Folds or unfolds the category [categoryId], or the uncategorized bucket when that is null. */
    fun toggleCollapsed(categoryId: String?) {
        if (categoryId == null) {
            val current = _state.value
            replace(current.copy(uncategorizedCollapsed = !current.uncategorizedCollapsed))
        } else {
            update(categoryId) { it.copy(collapsed = !it.collapsed) }
        }
    }

    /**
     * Assign [items] to [categoryId], or clear their assignment when [categoryId] is null or
     * refers to an unknown category.
     */
    fun assign(items: Set<String>, categoryId: String?) {
        val current = _state.value
        val others = current.assignments - items
        replace(
            current.copy(
                assignments = if (categoryId == null) others else others + items.associateWith { categoryId }
            )
        )
    }

    /** Puts [state] in place of everything held. An item in a category it lacks ends up in none. */
    fun replace(state: CategoryState) {
        val validIds = state.categories.mapTo(mutableSetOf()) { it.id }
        val clean = state.copy(assignments = state.assignments.filterValues { it in validIds })
        prefs.edit {
            putString(
                KEY_CATEGORIES,
                clean.categories.joinToString("\n") { category ->
                    persistedLine(category.id, category.name.sanitizePersistedField(), category.collapsed.toString())
                }
            )
            putString(
                KEY_ASSIGNMENTS,
                clean.assignments.entries.joinToString("\n") { (item, categoryId) ->
                    persistedLine(item.sanitizePersistedField(), categoryId)
                }
            )
            putBoolean(KEY_UNCATEGORIZED_COLLAPSED, clean.uncategorizedCollapsed)
        }
        _state.value = clean
    }

    private fun update(categoryId: String, change: (Category) -> Category) {
        val current = _state.value
        replace(current.copy(categories = current.categories.map { if (it.id == categoryId) change(it) else it }))
    }

    private fun load(): CategoryState {
        val categories = prefs.getString(KEY_CATEGORIES, null).persistedLines().mapNotNull { parts ->
            val id = parts.getOrNull(0)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val name = parts.getOrNull(1)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            Category(id, name, parts.getOrNull(2)?.toBooleanStrictOrNull() == true)
        }.toList()

        val validIds = categories.mapTo(mutableSetOf()) { it.id }
        val assignments = prefs.getString(KEY_ASSIGNMENTS, null).persistedLines().mapNotNull { parts ->
            val item = parts.getOrNull(0)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val categoryId = parts.getOrNull(1)?.takeIf { it in validIds } ?: return@mapNotNull null
            item to categoryId
        }.toMap()

        return CategoryState(
            categories = categories,
            assignments = assignments,
            uncategorizedCollapsed = prefs.getBoolean(KEY_UNCATEGORIZED_COLLAPSED, false)
        )
    }

    private fun normalizeName(name: String): String? =
        name.trim().replace(Regex("\\s+"), " ").takeIf { it.isNotEmpty() }

    private companion object {
        const val KEY_CATEGORIES = "categories"
        const val KEY_ASSIGNMENTS = "category_assignments"
        const val KEY_UNCATEGORIZED_COLLAPSED = "uncategorized_collapsed"
    }
}

/** The categories of the sources page, whose items are the uids of the sources as text. */
class SourceCategoryStore(context: Context) :
    CategoryStore(context.getSharedPreferences("source_categories", Context.MODE_PRIVATE))

private const val PERSISTED_FIELD_SEPARATOR = "\t"

/** [fields] as one line of a persisted list, read back by [persistedLines]. */
internal fun persistedLine(vararg fields: String): String = fields.joinToString(PERSISTED_FIELD_SEPARATOR)

/** The fields of every line in this persisted list, none for one never written. */
internal fun String?.persistedLines(): Sequence<List<String>> =
    this?.lineSequence()?.map { it.split(PERSISTED_FIELD_SEPARATOR) }.orEmpty()

internal fun String.sanitizePersistedField(): String =
    replace(PERSISTED_FIELD_SEPARATOR, " ")
        .replace("\n", " ")
        .replace("\r", " ")
