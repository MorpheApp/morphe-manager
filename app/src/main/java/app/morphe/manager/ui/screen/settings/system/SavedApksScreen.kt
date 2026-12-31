/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.system

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.R
import app.morphe.manager.data.room.apps.installed.InstallType
import app.morphe.manager.domain.apk.exportFileName
import app.morphe.manager.domain.installer.shareApks
import app.morphe.manager.domain.manager.ApkSortMode
import app.morphe.manager.ui.model.ApkItemData
import app.morphe.manager.ui.model.SavedApkType
import app.morphe.manager.ui.model.selectionKey
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.theme.AppCardColorDefaults
import app.morphe.manager.ui.viewmodel.InstallViewModel
import app.morphe.manager.ui.viewmodel.OriginalApksViewModel
import app.morphe.manager.ui.viewmodel.PatchedApksViewModel
import app.morphe.manager.ui.viewmodel.SavedApksViewModel
import app.morphe.manager.util.*
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import java.io.File
import java.util.Locale

/**
 * What the list of one type of saved APKs says about them.
 *
 * @param icon Stands for one of the APKs.
 * @param file What a confirmation calls one of the APKs.
 * @param deleteNotice What deleting one of them costs, null where it costs nothing.
 */
private class SavedApkTexts(
    @StringRes val title: Int,
    @StringRes val empty: Int,
    val icon: ImageVector,
    @StringRes val file: Int,
    @StringRes val zipName: Int,
    @PluralsRes val installSummary: Int,
    @StringRes val deleteTitle: Int,
    @StringRes val deleteAllTitle: Int,
    @StringRes val deleteNotice: Int? = null
)

private val SavedApkType.texts: SavedApkTexts
    get() = when (this) {
        SavedApkType.PATCHED -> SavedApkTexts(
            title = R.string.settings_system_patched_apks_title,
            empty = R.string.settings_system_patched_apks_empty,
            icon = MaterialSymbols.Rounded.Android,
            file = R.string.home_app_info_delete_item_patched_apk,
            zipName = R.string.settings_system_patched_apks_export_zip_name,
            installSummary = R.plurals.batch_reinstall_summary,
            deleteTitle = R.string.settings_system_patched_apks_delete_title,
            deleteAllTitle = R.string.settings_system_patched_apks_delete_all_title
        )

        SavedApkType.ORIGINAL -> SavedApkTexts(
            title = R.string.settings_system_original_apks_title,
            empty = R.string.settings_system_original_apks_empty,
            icon = MaterialSymbols.Rounded.File_present,
            file = R.string.home_app_info_delete_item_original_apk,
            zipName = R.string.settings_system_original_apks_export_zip_name,
            installSummary = R.plurals.batch_install_summary,
            deleteTitle = R.string.settings_system_original_apks_delete_title,
            deleteAllTitle = R.string.settings_system_original_apks_delete_all_title,
            deleteNotice = R.string.settings_system_original_apks_delete_notice
        )
    }

/** What the list asks about before it does it. */
private sealed interface ApkQuestion {
    data object DeleteAll : ApkQuestion
    data class Delete(val items: List<ApkItemData>) : ApkQuestion
    data class Uninstall(val items: List<ApkItemData>) : ApkQuestion
}

/** The files of these rows still on disk, each with the name it is handed out under. */
private fun List<ApkItemData>.exportedFiles(): Map<File, String> =
    mapNotNull { item -> item.file?.let { it to item.exportFileName } }.toMap()

private val ApkItemData.isInstallableFromStorage: Boolean
    get() = file != null && installType != InstallType.MOUNT

private val byDisplayName = compareBy<ApkItemData> { it.displayName.lowercase(Locale.ROOT) }

private val ApkSortMode.comparator: Comparator<ApkItemData>
    get() = when (this) {
        ApkSortMode.NAME -> byDisplayName
        ApkSortMode.SIZE_DESC -> compareByDescending<ApkItemData> { it.fileSize }.then(byDisplayName)
        ApkSortMode.SIZE_ASC -> compareBy<ApkItemData> { it.fileSize }.then(byDisplayName)
    }

private val ApkItemData.installLabelRes: Int
    get() = when (installType) {
        InstallType.MOUNT -> R.string.mount
        null -> R.string.install
        else -> R.string.reinstall
    }

/**
 * The APKs of one [type] kept on the device, to install, hand out and delete, see [StorageSettings].
 */
@Composable
fun SavedApksScreen(type: SavedApkType, onBack: () -> Unit) {
    val viewModel: SavedApksViewModel<*> = when (type) {
        SavedApkType.PATCHED -> sharedViewModel<PatchedApksViewModel>()
        SavedApkType.ORIGINAL -> sharedViewModel<OriginalApksViewModel>()
    }
    val installViewModel: InstallViewModel = koinViewModel()
    val texts = type.texts
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val rows by viewModel.rows.collectAsStateWithLifecycle()
    val sortMode by viewModel.sortMode.getAsState()
    val items = remember(rows) { rows.orEmpty().map { it.data } }
    // Nothing to narrow down or reorder while loading or with a single entry
    val isSearchable = items.size >= 2
    val search = rememberSearchFieldState(searchable = isSearchable)
    val shownItems = remember(items, sortMode, search.query) {
        items
            .filter {
                it.displayName.contains(search.query, ignoreCase = true) ||
                        it.packageName.contains(search.query, ignoreCase = true)
            }
            .sortedWith(sortMode.comparator)
    }

    var question by remember { mutableStateOf<ApkQuestion?>(null) }
    var isSelecting by remember { mutableStateOf(false) }
    val selection = rememberSelectionState<String>()
    val selectedItems = items.filter { selection.contains(it.selectionKey) }
    fun endSelection() {
        selection.clear()
        isSelecting = false
    }
    LaunchedEffect(items) {
        val currentKeys = items.map { it.selectionKey }.toSet()
        selection.retain { it in currentKeys }
    }

    val startInstallQueue = rememberInstallQueue(
        installViewModel = installViewModel,
        completedPluralRes = texts.installSummary
    )
    val exporter = rememberApkExporter()
    var zipExports by remember { mutableStateOf<Map<File, String>>(emptyMap()) }
    val zipSaver = rememberDocumentSaver("application/zip") { uri ->
        val exports = zipExports
        zipExports = emptyMap()
        viewModel.exportZip(uri, exports, onExported = ::endSelection)
    }
    val zipName = stringResource(texts.zipName)

    fun install(item: ApkItemData) {
        // A mount puts the module back over the stock app rather than installing the file
        if (item.installType == InstallType.MOUNT) {
            installViewModel.mount(packageName = item.packageName, version = item.version)
        } else {
            startInstallQueue(viewModel.installRequests(listOf(item)))
        }
    }

    fun share(exports: Map<File, String>) {
        scope.launch { context.shareApks(exports.keys.toList(), exports::getValue) }
    }

    PageScaffold(
        header = {
            PageHeader(
                title = stringResource(texts.title),
                subtitle = listOf(
                    pluralStringResource(R.plurals.settings_system_apks_count, items.size, items.size.toString()),
                    // The bare size: the count before it already says what it is the size of
                    context.formatBytes(items.sumOf { it.fileSize })
                ).joinToString(" · "),
                // Sums the list up once the files are counted
                subtitleLoading = rows == null,
                onBack = onBack,
                search = search,
                searchLabel = stringResource(R.string.home_search_apps),
                searchEnabled = isSearchable
            ) {
                SortModeAction(
                    icon = MaterialSymbols.Rounded.Sort.autoMirrored,
                    contentDescription = stringResource(R.string.sort),
                    current = sortMode,
                    default = viewModel.sortMode.default,
                    options = sortModeOptions(viewModel.sortMode.default),
                    onSelect = viewModel::sortBy,
                    enabled = isSearchable
                )
                TitleAction(
                    icon = MaterialSymbols.Rounded.Delete_forever,
                    contentDescription = stringResource(R.string.delete_all),
                    onClick = { question = ApkQuestion.DeleteAll },
                    style = TitleActionStyle.Destructive,
                    enabled = items.isNotEmpty() && !isSelecting
                )
            }
        },
        bottomBar = if (isSelecting) {
            {
                DockedPanel(visible = true, onBack = ::endSelection) {
                    SelectionActionBar(
                        selectedCount = selectedItems.size,
                        // Scoped to the filtered list so "select all" never reaches hidden entries
                        totalCount = shownItems.size,
                        subtitle = stringResource(
                            R.string.settings_system_apks_size,
                            context.formatBytes(selectedItems.sumOf { it.fileSize })
                        ),
                        onSelectAll = { selection.setAll(shownItems.map { it.selectionKey }) },
                        onDeselectAll = { selection.clear() },
                        onCancel = ::endSelection,
                        actions = selectionActions(
                            items = selectedItems,
                            onInstall = { installable ->
                                startInstallQueue(viewModel.installRequests(installable))
                                endSelection()
                            },
                            onShare = ::share,
                            onExport = { exports ->
                                zipExports = exports
                                zipSaver(FilenameUtils.timestamped(zipName))
                            },
                            onUninstall = { question = ApkQuestion.Uninstall(it) },
                            onDelete = { question = ApkQuestion.Delete(selectedItems) }
                        )
                    )
                }
            }
        } else null
    ) {
        SearchFieldBackHandler(search)

        PageLazyList(
            query = search.query,
            order = sortMode,
            verticalArrangement = Arrangement.spacedBy(CardSpacing)
        ) {
            when {
                rows == null -> items(3) { ShimmerApkItem() }

                shownItems.isEmpty() -> item(key = "empty") {
                    if (search.isFiltering) {
                        EmptyState(
                            message = stringResource(R.string.search_no_results),
                            icon = MaterialSymbols.Rounded.Search_off
                        )
                    } else {
                        EmptyState(message = stringResource(texts.empty), icon = texts.icon)
                    }
                }

                else -> items(items = shownItems, key = { it.selectionKey }) { item ->
                    val file = item.file
                    ApkItemCard(
                        data = item,
                        selected = selection.contains(item.selectionKey),
                        selectionMode = isSelecting,
                        onToggleSelection = {
                            isSelecting = true
                            selection.toggle(item.selectionKey)
                        },
                        onShare = file?.let { { share(mapOf(it to item.exportFileName)) } },
                        onExport = file?.let { { exporter.export(it, item.exportFileName) } },
                        onInstall = { install(item) }.takeIf { !item.isInstalledOnDevice && file != null },
                        onUninstall = { question = ApkQuestion.Uninstall(listOf(item)) }
                            .takeIf { item.isInstalledOnDevice },
                        onDelete = { question = ApkQuestion.Delete(listOf(item)) },
                        // Moves to its new place when the list is sorted another way
                        modifier = Modifier.animateItem()
                    )
                }
            }
        }
    }

    Overlay(visible = viewModel.isExporting) {
        PulsingLogoWithCaption(caption = stringResource(R.string.exporting_apks))
    }

    InstallerFlowDialogs(installViewModel = installViewModel)

    DialogHost(target = question) { asked ->
        ApkQuestionDialog(
            question = asked,
            texts = texts,
            allItems = items,
            onConfirm = {
                when (asked) {
                    ApkQuestion.DeleteAll -> viewModel.delete(items)
                    is ApkQuestion.Delete -> viewModel.delete(asked.items)
                    is ApkQuestion.Uninstall -> viewModel.uninstall(asked.items)
                }
                question = null
                endSelection()
            },
            onDismiss = { question = null }
        )
    }
}

/**
 * What can be done with the picked [items] at once. Installing and uninstalling each reach only
 * those they apply to, so a selection mixing them offers both.
 */
@Composable
private fun selectionActions(
    items: List<ApkItemData>,
    onInstall: (List<ApkItemData>) -> Unit,
    onShare: (Map<File, String>) -> Unit,
    onExport: (Map<File, String>) -> Unit,
    onUninstall: (List<ApkItemData>) -> Unit,
    onDelete: () -> Unit
): List<SelectionAction> {
    val installed = items.filter { it.isInstalledOnDevice }
    val installable = items.filter { !it.isInstalledOnDevice && it.isInstallableFromStorage }
    val exports = items.exportedFiles()

    val installLabel = stringResource(
        installable.map { it.installLabelRes }.distinct().singleOrNull() ?: R.string.install
    )
    val shareLabel = stringResource(R.string.share)
    val exportLabel = stringResource(R.string.export)
    val uninstallLabel = stringResource(R.string.uninstall)
    val deleteLabel = stringResource(R.string.delete)
    return buildList {
        if (installable.isNotEmpty()) {
            add(
                SelectionAction(
                    icon = MaterialSymbols.Rounded.Install_mobile,
                    label = installLabel,
                    onClick = { onInstall(installable) },
                    tone = ActionTone.Primary
                )
            )
        }
        if (exports.isNotEmpty()) {
            add(SelectionAction(MaterialSymbols.Rounded.Share, shareLabel, { onShare(exports) }))
            add(SelectionAction(MaterialSymbols.Rounded.Upload, exportLabel, { onExport(exports) }))
        }
        if (installed.isNotEmpty()) {
            add(
                SelectionAction(
                    icon = MaterialSymbols.Rounded.Delete_forever,
                    label = uninstallLabel,
                    onClick = { onUninstall(installed) },
                    tone = ActionTone.Destructive
                )
            )
        }
        add(
            SelectionAction(
                icon = MaterialSymbols.Rounded.Delete,
                label = deleteLabel,
                onClick = onDelete,
                tone = ActionTone.Destructive
            )
        )
    }
}

/** Asks [question], naming the app where it is about one APK and counting them where about more. */
@Composable
private fun DialogHostScope.ApkQuestionDialog(
    question: ApkQuestion,
    texts: SavedApkTexts,
    allItems: List<ApkItemData>,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    when (question) {
        ApkQuestion.DeleteAll -> ConfirmDialog(
            title = stringResource(texts.deleteAllTitle),
            message = stringResource(R.string.settings_system_apks_delete_all_confirm),
            primaryText = stringResource(R.string.delete_all),
            items = listOf(apkCountItem(allItems)),
            onConfirm = onConfirm,
            onDismiss = onDismiss
        )

        is ApkQuestion.Delete -> {
            val item = question.items.singleOrNull()
            if (item != null) {
                ConfirmDialog(
                    title = stringResource(texts.deleteTitle),
                    primaryText = stringResource(R.string.delete),
                    onConfirm = onConfirm,
                    onDismiss = onDismiss,
                    subject = { ApkConfirmSubject(item) },
                    accentColor = rememberAppColor(item.originalPackageName),
                    items = listOf(
                        ConfirmItem(
                            icon = texts.icon,
                            text = stringResource(texts.file),
                            detail = LocalContext.current.formatBytes(item.fileSize)
                        )
                    ),
                    itemsTitle = stringResource(R.string.home_app_info_remove_app_warning),
                    notice = texts.deleteNotice?.let { stringResource(it) }
                )
            } else {
                ConfirmDialog(
                    title = stringResource(R.string.settings_system_apks_delete_selected_title),
                    message = stringResource(R.string.settings_system_apks_delete_selected_confirm),
                    primaryText = stringResource(R.string.delete),
                    items = listOf(apkCountItem(question.items)),
                    onConfirm = onConfirm,
                    onDismiss = onDismiss
                )
            }
        }

        is ApkQuestion.Uninstall -> {
            val count = question.items.size
            val item = question.items.singleOrNull()
            ConfirmDialog(
                title = pluralStringResource(R.plurals.batch_uninstall_confirm_title, count, count.toString()),
                message = stringResource(R.string.batch_uninstall_confirm_body),
                primaryText = stringResource(R.string.uninstall),
                subject = item?.let { { ApkConfirmSubject(it) } },
                accentColor = item?.let { rememberAppColor(it.originalPackageName) },
                onConfirm = onConfirm,
                onDismiss = onDismiss
            )
        }
    }
}

@Composable
private fun ApkItemCard(
    data: ApkItemData,
    selected: Boolean,
    selectionMode: Boolean,
    onToggleSelection: () -> Unit,
    onShare: (() -> Unit)?,
    onExport: (() -> Unit)?,
    onInstall: (() -> Unit)?,
    onUninstall: (() -> Unit)?,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val selectLabel = stringResource(R.string.accessibility_select_app)

    SelectableCard(
        modifier = modifier.fillMaxWidth(),
        isSelected = selected,
        isSelectionMode = selectionMode
    ) {
        // Worn the way the home screen wears it, so the app reads as itself here too
        SectionCard(accentColor = rememberAppColor(data.originalPackageName)) {
            Column {
                // Header with app icon
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .shapedCombinedClickable(
                            shape = SectionCardShape,
                            onClick = {
                                if (selectionMode) onToggleSelection()
                            },
                            onLongClickLabel = selectLabel.takeIf { !selectionMode },
                            onLongClick = onToggleSelection
                        )
                        .semantics { if (selectionMode) this.selected = selected }
                        .padding(Defaults.SpaceLarge),
                    horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceMedium),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ApkAppIcon(data = data, modifier = Modifier.size(48.dp))

                    // App info
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(Defaults.SpaceExtraSmall)
                    ) {
                        Text(
                            text = data.displayName,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = data.packageName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = stringResource(
                                    R.string.settings_system_apk_item_info,
                                    data.version,
                                    LocalContext.current.formatBytes(data.fileSize)
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (data.abis.isNotEmpty()) {
                                Text(
                                    text = data.abis.joinToString(" • "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    // Outside a selection the slot offers what can be done with the APK, behind one
                    // button so the card keeps to its details
                    SelectionMark(
                        selected = selected.takeIf { selectionMode },
                        idle = { RowActionsMenu(apkActions(data, onShare, onExport, onInstall, onUninstall, onDelete)) }
                    )
                }
            }
        }
    }
}

/**
 * What can be done with the APK of [data], for its card's [RowActionsMenu]: passing it on first,
 * then installing it or uninstalling the app it was installed as, and deleting it last.
 */
@Composable
private fun apkActions(
    data: ApkItemData,
    onShare: (() -> Unit)?,
    onExport: (() -> Unit)?,
    onInstall: (() -> Unit)?,
    onUninstall: (() -> Unit)?,
    onDelete: () -> Unit
): List<SelectionAction> {
    val shareLabel = stringResource(R.string.share)
    val exportLabel = stringResource(R.string.export)
    val uninstallLabel = stringResource(R.string.uninstall)
    val installLabel = stringResource(data.installLabelRes)
    val deleteLabel = stringResource(R.string.delete)
    return buildList {
        onShare?.let { add(SelectionAction(MaterialSymbols.Rounded.Share, shareLabel, it)) }
        onExport?.let { add(SelectionAction(MaterialSymbols.Rounded.Upload, exportLabel, it)) }
        if (onUninstall != null) {
            add(
                SelectionAction(
                    MaterialSymbols.Rounded.Delete_forever,
                    uninstallLabel,
                    onUninstall,
                    tone = ActionTone.Destructive
                )
            )
        } else if (onInstall != null) {
            val icon = if (data.installType == InstallType.MOUNT) {
                MaterialSymbols.Rounded.Link
            } else {
                MaterialSymbols.Rounded.Install_mobile
            }
            add(SelectionAction(icon, installLabel, onInstall))
        }
        add(SelectionAction(MaterialSymbols.Rounded.Delete, deleteLabel, onDelete, tone = ActionTone.Destructive))
    }
}

/** Head of a confirmation about one APK: the app's icon over its name. */
@Composable
private fun ApkConfirmSubject(data: ApkItemData) {
    ConfirmSubject(name = data.displayName) { modifier -> ApkAppIcon(data = data, modifier = modifier) }
}

/**
 * Icon of the app behind [data]. An app gone from the device and from the Play Store gets the
 * placeholder in its own color, as its own screen shows it.
 */
@Composable
private fun ApkAppIcon(data: ApkItemData, modifier: Modifier = Modifier) {
    val accentColor = rememberAppColor(data.originalPackageName) ?: AppCardColorDefaults.defaultDownloadColor
    AppIcon(
        packageInfo = data.packageInfo,
        packageName = data.packageName,
        storePackageName = data.originalPackageName,
        contentDescription = null,
        placeholderGradientColors = listOf(accentColor),
        modifier = modifier
    )
}

/** How many APKs an action removes and how much room that frees, as the one line of its confirmation. */
@Composable
private fun apkCountItem(items: List<ApkItemData>) = ConfirmItem(
    icon = MaterialSymbols.Rounded.Delete,
    text = pluralStringResource(R.plurals.settings_system_apks_count, items.size, items.size.toString()),
    detail = LocalContext.current.formatBytes(items.sumOf { it.fileSize })
)
