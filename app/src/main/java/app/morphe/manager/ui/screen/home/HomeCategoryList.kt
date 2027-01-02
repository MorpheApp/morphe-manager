/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import app.morphe.manager.domain.manager.CategoryState
import app.morphe.manager.ui.model.HomeAppItem
import app.morphe.manager.ui.model.groupedByCategory
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.HomeAppSourceGroup
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/** The id of the [HomeCategoryGroup] of this source. */
internal val HomeAppSourceGroup.groupId: String get() = "source_$uid"

/**
 * UI-side group backing one collapsible section in the home list. Represents either a
 * user-defined category (has [id], [editable] true, no source fields), a source group
 * (has [sourceUid] and avatar fields, [editable] false), or the uncategorized bucket
 * ([id] null). None is [collapsible] while a search or a filter keeps them all open.
 */
internal data class HomeCategoryGroup(
    val id: String?,
    val sourceUid: Int? = null,
    val sourceAvatarUrl: String? = null,
    val sourceFallbackAvatarUrl: String? = null,
    val sourceIsDefault: Boolean = false,
    val title: String,
    val items: List<HomeAppItem>,
    val collapsed: Boolean,
    val collapsible: Boolean,
    val editable: Boolean
) {
    /** What the list knows the group by, which the uncategorized one has too. */
    val key: String get() = "category_${id ?: "uncategorized"}"
}

/** The user's custom categories of [items], see [groupedByCategory] for [ignoreCollapsed]. */
internal fun buildHomeCategoryGroups(
    items: List<HomeAppItem>,
    categoryState: CategoryState,
    uncategorizedTitle: String,
    ignoreCollapsed: Boolean
): List<HomeCategoryGroup> {
    return items.groupedByCategory(categoryState, expandAll = ignoreCollapsed) { it.id }.map { group ->
        HomeCategoryGroup(
            id = group.category?.id,
            title = group.category?.name ?: uncategorizedTitle,
            items = group.items,
            collapsed = group.collapsed,
            collapsible = !ignoreCollapsed,
            editable = group.category != null
        )
    }
}

/**
 * Bucket [items] into their owning source groups plus an uncategorized tail for apps
 * no source claimed. If the same package is declared by multiple sources, it appears in
 * each matching source group. [ignoreCollapsed] behaves as in [buildHomeCategoryGroups].
 */
internal fun buildHomeSourceGroups(
    items: List<HomeAppItem>,
    sourceGroups: List<HomeAppSourceGroup>,
    uncategorizedTitle: String,
    uncategorizedCollapsed: Boolean,
    ignoreCollapsed: Boolean
): List<HomeCategoryGroup> {
    // Build a package → owning source(s) index once, then iterate items once
    val sourcesByPackage = HashMap<String, MutableList<HomeAppSourceGroup>>()
    sourceGroups.forEach { sourceGroup ->
        sourceGroup.packageNames.forEach { pkg ->
            sourcesByPackage.getOrPut(pkg) { ArrayList(2) }.add(sourceGroup)
        }
    }
    val itemsPerSource = HashMap<Int, MutableList<HomeAppItem>>(sourceGroups.size)
    // Cards, not packages: every clone of an app belongs to the source that declares the app
    val claimedCards = HashSet<String>(items.size)
    items.forEach { item ->
        val owners = sourcesByPackage[item.packageName] ?: return@forEach
        claimedCards.add(item.id)
        owners.forEach { sourceGroup ->
            itemsPerSource.getOrPut(sourceGroup.uid) { ArrayList() }.add(item)
        }
    }

    val groups = sourceGroups.mapNotNull { sourceGroup ->
        val sourceItems = itemsPerSource[sourceGroup.uid]?.arrangedBy(sourceGroup.cardOrder)
        if (sourceItems.isNullOrEmpty()) {
            null
        } else {
            HomeCategoryGroup(
                id = sourceGroup.groupId,
                sourceUid = sourceGroup.uid,
                sourceAvatarUrl = sourceGroup.avatarUrl,
                sourceFallbackAvatarUrl = sourceGroup.fallbackAvatarUrl,
                sourceIsDefault = sourceGroup.isDefault,
                title = sourceGroup.name,
                items = sourceItems,
                collapsed = !ignoreCollapsed && sourceGroup.collapsed,
                collapsible = !ignoreCollapsed && sourceGroup.collapsible,
                editable = false
            )
        }
    }

    val uncategorizedItems = items.filter { item -> item.id !in claimedCards }
    val uncategorizedGroup = uncategorizedItems.takeIf { it.isNotEmpty() }?.let {
        HomeCategoryGroup(
            id = null,
            title = uncategorizedTitle,
            items = it,
            collapsed = !ignoreCollapsed && uncategorizedCollapsed,
            collapsible = !ignoreCollapsed,
            editable = false
        )
    }

    return groups + listOfNotNull(uncategorizedGroup)
}

/** These cards in the order of their ids in [cardOrder], those it does not name after the rest. */
private fun List<HomeAppItem>.arrangedBy(cardOrder: List<String>): List<HomeAppItem> {
    if (cardOrder.isEmpty()) return this

    val orderIndex = cardOrder.withIndex().associate { [index, id] -> id to index }
    return sortedBy { orderIndex[it.id] ?: Int.MAX_VALUE }
}

/** Row that titles one collapsible section in the home list. */
@Composable
internal fun HomeCategoryHeader(
    group: HomeCategoryGroup,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    onLongPress: (() -> Unit)? = null,
    dragHandle: (@Composable () -> Unit)? = null
) {
    // Surface pending updates on the header so collapsed groups still hint at work to do
    val hasPendingUpdate = group.items.any { it.status.offersRebuild }
    val isSourceGroup = group.sourceUid != null

    CategoryHeader(
        title = group.title,
        count = pluralStringResource(R.plurals.home_category_app_count, group.items.size, group.items.size.toString()),
        collapsed = group.collapsed,
        onToggle = onToggle.takeIf { group.collapsible },
        onLongPress = onLongPress,
        folderTint = if (hasPendingUpdate) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        leading = if (isSourceGroup) {
            { SourceCategoryIcon(group = group, modifier = Modifier.size(24.dp)) }
        } else null,
        // A source's group takes on the color of its icon, as the source's own screens do
        accent = if (isSourceGroup) {
            rememberSourceAccent(group.sourceIsDefault, group.sourceAvatarUrl, group.sourceFallbackAvatarUrl)
        } else null,
        dragHandle = dragHandle,
        modifier = modifier
    )
}

/**
 * Circular avatar for a source-group header. The default (Morphe) source gets the app
 * launcher icon; other sources use the remote avatar from the bundle metadata, with a
 * neutral placeholder when no URL is available.
 */
@Composable
private fun SourceCategoryIcon(
    group: HomeCategoryGroup,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = if (group.sourceIsDefault)
            Color.White
        else
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    ) {
        when {
            group.sourceIsDefault -> MorpheLauncherLogo(modifier = Modifier.fillMaxSize())

            group.sourceAvatarUrl != null -> {
                RemoteAvatar(
                    url = group.sourceAvatarUrl,
                    fallbackUrl = group.sourceFallbackAvatarUrl,
                    modifier = Modifier.fillMaxSize()
                )
            }

            else -> {
                Icon(
                    imageVector = MaterialSymbols.Rounded.Folder_code,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(Defaults.SpaceExtraSmall)
                )
            }
        }
    }
}
