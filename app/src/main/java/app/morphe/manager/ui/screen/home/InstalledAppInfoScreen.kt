/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.R
import app.morphe.manager.data.room.apps.installed.*
import app.morphe.manager.domain.apk.exportFileName
import app.morphe.manager.domain.bundles.AppVersionStatus
import app.morphe.manager.domain.bundles.versionStatus
import app.morphe.manager.domain.installer.HiddenMountCause
import app.morphe.manager.domain.installer.shareApks
import app.morphe.manager.domain.links.AppLinksStatus
import app.morphe.manager.ui.model.InstallState
import app.morphe.manager.ui.model.PatchedApp
import app.morphe.manager.ui.model.installOffers
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.theme.AppCardColorDefaults
import app.morphe.manager.ui.viewmodel.HomeViewModel
import app.morphe.manager.ui.viewmodel.InstallViewModel
import app.morphe.manager.ui.viewmodel.InstalledAppInfoViewModel
import app.morphe.manager.ui.viewmodel.labelRes
import app.morphe.manager.util.*
import app.morphe.patcher.patch.FormFactor
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * What is known of the app patched here that is installed as [packageName]: its state, what went
 * into it and what its sources have for it since, over what can be done with it. A window with the
 * room sets the actions beside the information rather than under it.
 *
 * @param onOpen Opens a screen this one leads to, such as the patches that went into the app.
 */
@Composable
fun InstalledAppInfoScreen(
    packageName: String,
    homeViewModel: HomeViewModel,
    onOpen: (Screen) -> Unit,
    onBack: () -> Unit,
    installViewModel: InstallViewModel = sharedViewModel(),
    viewModel: InstalledAppInfoViewModel = koinViewModel {
        parametersOf(packageName, homeViewModel.apps, installViewModel)
    }
) {
    val context = LocalContext.current
    val appInfo = viewModel.appInfo
    val appliedPatches by viewModel.appliedPatches.collectAsStateWithLifecycle()
    // Kept once the app is removed, so the page leaves as it stood
    val installedApp = rememberLatest(viewModel.installedApp)
    val loadedApp = installedApp?.takeUnless { viewModel.isLoading }

    val isRemoved = viewModel.isRemoved
    LaunchedEffect(isRemoved) {
        if (isRemoved) onBack()
    }

    val installState = installViewModel.installState

    // Get update status from the shared HomeViewModel instance
    val appUpdates by homeViewModel.apps.appUpdatesAvailable.collectAsStateWithLifecycle()
    val ignoredAppUpdates by homeViewModel.apps.ignoredAppUpdates.collectAsStateWithLifecycle()
    val hiddenMountCauses by homeViewModel.apps.hiddenMountCauses.collectAsStateWithLifecycle()

    // Where the install stands against the newest version the enabled sources cover. Keyed by the
    // package the sources know it as, which is the original one for a build that was renamed.
    val catalogPackageName = installedApp?.originalPackageName ?: packageName
    val supportedVersion by viewModel.supportedVersion.collectAsStateWithLifecycle()
    val installedFormFactor by viewModel.installedFormFactor.collectAsStateWithLifecycle()
    val ignoredVersions by homeViewModel.apps.ignoredAppVersions.collectAsStateWithLifecycle()
    val ignoredVersion = ignoredVersions[catalogPackageName]
    val offers = installOffers(
        versionStatus = remember(supportedVersion, ignoredVersion, appInfo, installedApp) {
            versionStatus(
                installedVersion = appInfo?.versionName ?: installedApp?.version,
                supported = supportedVersion,
                ignoredVersion = ignoredVersion
            )
        },
        pendingUpdates = appUpdates?.get(packageName),
        isDeleted = viewModel.isAppDeleted,
        isNotPatched = viewModel.isInstallStateNotPatched,
        isUnknown = viewModel.isInstallStateUnknown
    )
    val showsRebuildBanner = offers.showsRebuildBanner
    // Spent on what the banner names, the app version it offers or else the patch release, so the
    // banner comes back for whatever the sources bring next
    val onIgnoreVersion = offers.versionBehind?.let { status ->
        { homeViewModel.apps.ignoreSupportedVersion(catalogPackageName, status.supportedVersion) }
    } ?: offers.patchUpdates?.let { updates ->
        { homeViewModel.apps.ignorePatchUpdates(packageName, updates) }
    }
    // Offered only while the turned-down version is still the one on offer, since a newer one
    // brings the banner back on its own and leaves nothing to undo
    val onStopIgnoringVersion = ignoredVersion
        ?.takeIf { it == supportedVersion?.version }
        ?.let { { homeViewModel.apps.stopIgnoringSupportedVersion(catalogPackageName) } }
    // An ignored patch update is only held while its release is the newest, so this lasts as long
    val onStopIgnoringPatchUpdate = ignoredAppUpdates[packageName]
        ?.let { { homeViewModel.apps.stopIgnoringPatchUpdate(packageName) } }

    // Accent color resolution order: bundle metadata (appIconColor) -> default. Read from every
    // source, a disabled one included, so the app keeps its color with nothing left to patch it.
    // originalPackageName needed because metadata is keyed by original pkg, not patched.
    val infoAccentColor = rememberAppColor(catalogPackageName) ?: AppCardColorDefaults.defaultDownloadColor

    var showUninstallConfirm by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showMountWarning by remember { mutableStateOf(false) }

    // The link selection can also change on a system screen, which is left by coming back here
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshAppLinks()
    }

    val scope = rememberCoroutineScope()

    val appChangelogs by homeViewModel.apps.appChangelogs.collectAsStateWithLifecycle()
    val appChangelog = appChangelogs[packageName]
    val onShowChangelog: (() -> Unit)? = appChangelog?.let { changelog ->
        { onOpen(Screen.Changelog(changelog.request)) }
    }
    // The rebuild banner reads out the notes of the update it offers, so the info row leaves them to it
    val updateChangelog = onShowChangelog?.takeIf { showsRebuildBanner && appChangelog.updates.isNotEmpty() }
    val bundlesUsedSummary by viewModel.bundlesUsedSummary.collectAsStateWithLifecycle()
    val availablePatches by viewModel.availablePatches.collectAsStateWithLifecycle()

    val appLabel by viewModel.appLabel.collectAsStateWithLifecycle()

    val exportFileName = remember(installedApp, appLabel) {
        installedApp?.exportFileName(appLabel) ?: "morphe_export.apk"
    }

    // Offered under the name an export would suggest, so the file lands the same either way
    val shareSaved: () -> Unit = {
        viewModel.savedApkFile()?.let { file ->
            scope.launch { context.shareApks(listOf(file)) { exportFileName } }
        }
    }

    val exporter = rememberApkExporter()

    // Head of the delete and uninstall confirmations
    @Composable
    fun AppConfirmSubject() {
        ConfirmSubject(name = appLabel) { modifier ->
            // Resolved by name when the record has no metadata to show. A record whose artifacts are
            // gone carries no icon either, and the glass placeholder tinted to the app's accent is what
            // the home card shows for it
            AppIcon(
                packageInfo = appInfo,
                packageName = packageName,
                storePackageName = catalogPackageName,
                contentDescription = null,
                placeholderGradientColors = listOf(infoAccentColor),
                modifier = modifier
            )
        }
    }

    AskOnScreen(
        subject = viewModel.installConflict,
        screen = { request, conflict ->
            Screen.InstallConflict(request, PatchedApp(packageName, catalogPackageName, appLabel), conflict)
        },
        onAnswer = installViewModel::answerConflict
    )

    // Every question raised over the page wears the app's color, as the page itself does
    ProvideAccent(infoAccentColor) {
        if (showMountWarning) {
            ConfirmDialog(
                title = stringResource(R.string.warning),
                message = stringResource(R.string.installer_mount_warning_install),
                primaryText = stringResource(android.R.string.ok),
                isPrimaryDestructive = false,
                onConfirm = {
                    showMountWarning = false
                    viewModel.installSavedCopy()
                },
                onDismiss = { showMountWarning = false }
            )
        }

        if (showUninstallConfirm) {
            ConfirmDialog(
                title = stringResource(R.string.home_app_info_uninstall_title),
                message = stringResource(R.string.home_app_info_uninstall_removes_data),
                primaryText = stringResource(R.string.uninstall),
                subject = { AppConfirmSubject() },
                onConfirm = {
                    viewModel.uninstall()
                    showUninstallConfirm = false
                },
                onDismiss = { showUninstallConfirm = false }
            )
        }

        if (showDeleteDialog) {
            val isSavedOnly = installedApp?.installType == InstallType.SAVED
            val items = buildList {
                if (isSavedOnly) {
                    add(ConfirmItem(MaterialSymbols.Rounded.Delete, stringResource(R.string.home_app_info_delete_item_patched_apk)))
                } else {
                    // A record can outlive both archives, so only list the files that are there
                    add(ConfirmItem(MaterialSymbols.Rounded.Storage, stringResource(R.string.home_app_info_delete_item_database)))
                    if (viewModel.hasSavedCopy) {
                        add(ConfirmItem(MaterialSymbols.Rounded.Android, stringResource(R.string.home_app_info_delete_item_patched_apk)))
                    }
                    if (viewModel.deletesOriginalApk) {
                        add(ConfirmItem(MaterialSymbols.Rounded.File_present, stringResource(R.string.home_app_info_delete_item_original_apk)))
                    }
                }
            }
            ConfirmDialog(
                title = stringResource(R.string.delete),
                primaryText = stringResource(R.string.delete),
                onConfirm = {
                    viewModel.removeAppCompletely()
                    showDeleteDialog = false
                },
                onDismiss = { showDeleteDialog = false },
                subject = { AppConfirmSubject() },
                items = items,
                itemsTitle = stringResource(R.string.home_app_info_remove_app_warning),
                notice = stringResource(R.string.home_app_info_delete_preservation_note).takeUnless { isSavedOnly }
            )
        }
    }

    val split = hasRoomForPanes()

    // Offered only once another version, usually a store update, replaced the mount. An unmounted
    // app still at its patched version is mounted again instead
    val installedVersion = appInfo?.versionName
    val mountRestore = if (
        loadedApp != null &&
        viewModel.isInstallStateNotPatched &&
        loadedApp.installType == InstallType.MOUNT &&
        viewModel.canRestoreMount &&
        installedVersion != null && installedVersion != loadedApp.version
    ) {
        MountRestore(
            versions = installedVersion.withVersionPrefix() to loadedApp.version.withVersionPrefix(),
            label = installState.stageLabel(),
            isRunning = installState is InstallState.Installing,
            onRestore = viewModel::restoreMount,
            onOpenPlayStore = if (viewModel.isReplacedByPlayStore) {
                { context.openPlayStorePage(loadedApp.currentPackageName) }
            } else null
        )
    } else null

    val infoItem: LazyListScope.(InstalledApp) -> Unit = { app ->
        val subject = PatchedApp(app.currentPackageName, app.originalPackageName, appLabel)
        val onOpenAppLinks = { onOpen(Screen.AppLinks(subject)) }
        // The banners share the info's row, since an empty row of their own counts as scrolled past
        // and fades the list's top while it rests there
        item(key = "info") {
            Column {
                InstalledAppBanners(
                    viewModel = viewModel,
                    showsRebuildBanner = showsRebuildBanner,
                    versionBehind = offers.versionBehind,
                    versionAhead = offers.versionAhead,
                    mountRestore = mountRestore,
                    hiddenMountCause = hiddenMountCauses[app.currentPackageName]
                        .takeIf { viewModel.isMounted },
                    onPatch = { homeViewModel.repatch(app) },
                    onShowUpdateChangelog = updateChangelog,
                    onIgnoreVersion = onIgnoreVersion,
                    onOpenAppLinks = onOpenAppLinks
                )
                InfoSection(
                    installedApp = app,
                    supportedVersion = supportedVersion?.version,
                    onStopIgnoringVersion = onStopIgnoringVersion,
                    onStopIgnoringPatchUpdate = onStopIgnoringPatchUpdate,
                    appliedPatches = appliedPatches,
                    bundlesUsedSummary = bundlesUsedSummary,
                    appLinksStatus = viewModel.appLinksStatus,
                    installedApkSize = viewModel.installedApkSize,
                    installedApkAbis = viewModel.installedApkAbis,
                    onShowPatches = { onOpen(Screen.AppliedPatches(subject)) },
                    onShowChangelog = onShowChangelog.takeIf { updateChangelog == null },
                    onOpenAppLinks = onOpenAppLinks
                )
            }
        }
    }
    // A step below the information under it, while heading a pane of their own they start level with it
    val actionsTop = if (split) 0.dp else Defaults.SpaceMedium
    val actionItems: LazyListScope.(InstalledApp) -> Unit = { app ->
        item(key = "actions") {
            ActionsSection(
                // Left out where a banner above already carries it
                primary = ActionItem(
                    text = stringResource(R.string.patch),
                    icon = MaterialSymbols.Rounded.Auto_fix_high,
                    onClick = { homeViewModel.repatch(app) },
                    enabled = availablePatches > 0
                ).takeIf { !offers.bannerOffersPatch },
                groups = installedAppActionGroups(
                    viewModel = viewModel,
                    installViewModel = installViewModel,
                    installedApp = app,
                    restoreOfferedAbove = mountRestore != null,
                    onInstallSavedCopy = {
                        if (viewModel.installSwitchesToMount) showMountWarning = true else viewModel.installSavedCopy()
                    },
                    onExport = { viewModel.savedApkFile()?.let { exporter.export(it, exportFileName) } },
                    onShare = shareSaved,
                    onUninstall = { showUninstallConfirm = true },
                    onDelete = { showDeleteDialog = true }
                ),
                modifier = Modifier.padding(top = actionsTop)
            )
        }

        if (!viewModel.hasOriginalApk) {
            item(key = "no_saved_apk") {
                Footnote(
                    text = stringResource(R.string.home_app_info_no_saved_apk),
                    tone = SemanticTone.Warning,
                    icon = MaterialSymbols.Rounded.Info,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = Defaults.SpaceMedium)
                )
            }
        }
    }

    PageScaffold(
        header = {
            PageHeader(
                title = appLabel,
                subtitle = installedApp?.let { (appInfo?.versionName ?: it.version).withVersionPrefix() },
                subtitleLoading = installedApp == null,
                onBack = onBack
            )
            HeaderBadges(installedApp?.let { app -> { InstalledAppBadges(app, installedFormFactor) } })
        },
        accentColor = infoAccentColor,
        alwaysShowBand = true,
        footer = if (installState.awaitsHiddenConfirmation()) {
            {
                InstallConfirmationActions(
                    onReopen = installViewModel::reopenInstaller,
                    onCancel = installViewModel::cancelAwaitingInstall
                )
            }
        } else null,
        sidePane = if (split) {
            {
                AnimatedVisibility(
                    visible = loadedApp != null,
                    // Along with the app beside it, which a page only just opened has at once
                    enter = if (rememberLoadLasts()) Animations.fadeIn else EnterTransition.None,
                    exit = Animations.fadeOut
                ) {
                    PageLazyList { loadedApp?.let { actionItems(it) } }
                }
            }
        } else null
    ) {
        PageBody(loading = loadedApp == null) {
            val app = loadedApp ?: return@PageBody
            PageLazyList {
                infoItem(app)
                if (!split) actionItems(app)
            }
        }
    }
}

/**
 * What an install is and when it was made. The clone and device chips sit between the two: they
 * qualify the install the same way its type does, rather than dating it.
 */
@Composable
private fun InstalledAppBadges(installedApp: InstalledApp, installedFormFactor: FormFactor?) {
    val [typeIcon, typeLabel] = installedApp.installType.badge
    AppAccentBadge(text = stringResource(typeLabel), icon = typeIcon)
    if (installedApp.isClone) {
        AppAccentBadge(text = stringResource(R.string.clone), icon = AppStateIcons.Clone)
    }
    // The home card marks it by its glyph alone, so the details name it in full
    rememberAppMetadata()[installedApp.originalPackageName]?.formFactors.orEmpty()
        .marks(installedFormFactor)
        .forEach { AppAccentBadge(text = stringResource(it.label), icon = it.icon) }
    val relativeTime = remember(installedApp.patchedAt) { installedApp.patchedAt?.let { getRelativeTimeString(it) } }
    relativeTime?.let { AppAccentBadge(text = it, icon = MaterialSymbols.Rounded.Schedule) }
}

/**
 * The banners above an installed app's information. Each carries the gap below it, so a hidden
 * one leaves no space behind in a list that spaces nothing of its own.
 */
@Composable
private fun InstalledAppBanners(
    viewModel: InstalledAppInfoViewModel,
    showsRebuildBanner: Boolean,
    versionBehind: AppVersionStatus?,
    versionAhead: AppVersionStatus?,
    mountRestore: MountRestore?,
    hiddenMountCause: HiddenMountCause?,
    onPatch: () -> Unit,
    onShowUpdateChangelog: (() -> Unit)?,
    onIgnoreVersion: (() -> Unit)?,
    onOpenAppLinks: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ignoredAppLinksPackages by viewModel.ignoredAppLinksPackages.getAsState()
    val showsAppLinksBanner = viewModel.appLinksStatus?.opensInBrowser == true &&
            viewModel.installedApp?.currentPackageName !in ignoredAppLinksPackages
    val patchAction = ActionItem(
        text = stringResource(R.string.patch),
        icon = MaterialSymbols.Rounded.Auto_fix_high,
        onClick = onPatch
    )

    Column(modifier = modifier) {
        BannerSlot(visible = viewModel.isAppDeleted && !viewModel.isInstallStateNotPatched) {
            WarningBanner(
                icon = AppStateIcons.Uninstalled,
                title = stringResource(R.string.home_app_info_app_deleted_warning),
                description = stringResource(R.string.home_app_info_app_deleted_description),
                action = patchAction,
                isError = true
            )
        }
        BannerSlot(ReplacedInstall(mountRestore, versionAhead).takeIf { viewModel.isInstallStateNotPatched }) { replaced ->
            val restore = replaced.mountRestore
            WarningBanner(
                icon = AppStateIcons.NotPatched,
                title = stringResource(R.string.home_unpatched_version_installed),
                // Naming the store is what tells the user how to keep this from happening again
                description = stringResource(
                    when {
                        restore == null -> R.string.home_app_info_not_patched_description
                        restore.onOpenPlayStore != null -> R.string.home_app_info_mount_replaced_by_play_store_description
                        else -> R.string.home_app_info_mount_replaced_description
                    }
                ),
                action = restore?.let {
                    ActionItem(
                        text = it.label ?: stringResource(R.string.restore),
                        icon = MaterialSymbols.Rounded.History,
                        onClick = it.onRestore,
                        isLoading = it.isRunning
                    )
                } ?: patchAction,
                // Back to the patched version for a restore, else the version patching again reaches
                versions = restore?.versions ?: replaced.versionAhead?.versions,
                versionsReadOutRes = if (restore != null) R.string.home_app_info_version_restore
                else R.string.home_app_info_version_move,
                secondaryActions = if (restore != null) {
                    listOfNotNull(
                        patchAction,
                        restore.onOpenPlayStore?.let {
                            ActionItem(
                                text = stringResource(R.string.google_play),
                                icon = MaterialSymbols.Rounded.Shop,
                                onClick = it
                            )
                        }
                    )
                } else {
                    emptyList()
                }
            )
        }
        BannerSlot(visible = viewModel.isInstallStateUnknown) {
            Notice(
                text = stringResource(R.string.home_app_info_install_unverified),
                tone = SemanticTone.Warning,
                icon = AppStateIcons.Unverified
            )
        }
        val shownHiddenMountCause = rememberLatest(hiddenMountCause)
        BannerSlot(visible = hiddenMountCause != null) {
            Notice(
                text = stringResource(
                    if (shownHiddenMountCause == HiddenMountCause.NO_MOUNT_EXCLUSION) {
                        R.string.home_app_info_mount_hidden_by_nomount
                    } else {
                        R.string.home_app_info_mount_hidden
                    }
                ),
                tone = SemanticTone.Warning,
                icon = AppStateIcons.NotPatched
            )
        }
        // Newer patches and a newer supported app version are both answered by rebuilding the
        // app, so they share a banner rather than stacking two with the same button
        val rebuildOffer = RebuildOffer(versionBehind, onShowUpdateChangelog, onIgnoreVersion)
        BannerSlot(rebuildOffer.takeIf { showsRebuildBanner }) { offer ->
            WarningBanner(
                icon = if (offer.versionBehind != null) {
                    AppStateIcons.NewerVersion
                } else {
                    AppStateIcons.NewerPatches
                },
                title = stringResource(
                    if (offer.versionBehind != null) R.string.home_app_info_app_update_available
                    else R.string.home_app_info_patch_update_available
                ),
                description = stringResource(
                    if (offer.versionBehind != null) R.string.home_app_info_app_update_available_description
                    else R.string.home_app_info_patch_update_available_description
                ),
                versions = offer.versionBehind?.versions,
                action = patchAction,
                isError = false,
                secondaryActions = listOfNotNull(
                    offer.onShowChangelog?.let {
                        ActionItem(
                            text = stringResource(R.string.whats_new),
                            icon = MaterialSymbols.Rounded.History,
                            onClick = it
                        )
                    },
                    offer.onIgnore?.let {
                        ActionItem(
                            text = stringResource(R.string.ignore),
                            icon = MaterialSymbols.Rounded.Visibility_off,
                            onClick = it
                        )
                    }
                )
            )
        }
        // Last, since links opening in the browser is an inconvenience the app works fine with
        BannerSlot(visible = showsAppLinksBanner) {
            WarningBanner(
                icon = MaterialSymbols.Rounded.Link_off,
                title = stringResource(R.string.app_links_unverified_banner_title),
                description = stringResource(R.string.app_links_unverified_banner_description),
                action = ActionItem(
                    text = stringResource(R.string.app_links_fix),
                    icon = MaterialSymbols.Rounded.Link,
                    onClick = onOpenAppLinks
                ),
                secondaryActions = listOf(
                    ActionItem(
                        text = stringResource(R.string.ignore),
                        icon = MaterialSymbols.Rounded.Visibility_off,
                        onClick = viewModel::ignoreAppLinks
                    )
                )
            )
        }
    }
}

/**
 * Putting a replaced mount back from the saved builds. [versions] runs from the version installed
 * to the patched one, [label] names the step while it runs, and [onOpenPlayStore] is set when
 * Google Play did the replacing.
 */
private class MountRestore(
    val versions: Pair<String, String>,
    val label: String?,
    val isRunning: Boolean,
    val onRestore: () -> Unit,
    val onOpenPlayStore: (() -> Unit)?
)

/** A build another one took the place of, with what puts it back or the newer version patching again reaches. */
private class ReplacedInstall(val mountRestore: MountRestore?, val versionAhead: AppVersionStatus?)

/** What building the app again brings: the version [versionBehind] tells of, or else newer patches alone. */
private class RebuildOffer(
    val versionBehind: AppVersionStatus?,
    val onShowChangelog: (() -> Unit)?,
    val onIgnore: (() -> Unit)?
)

/** One banner's place in the group, animated in and out of it. */
@Composable
private fun BannerSlot(visible: Boolean, content: @Composable () -> Unit) =
    BannerSlot(value = Unit.takeIf { visible }) { content() }

/** The place of a banner that tells of [value], and goes on telling of the last one as it folds away. */
@Composable
private fun <T : Any> BannerSlot(value: T?, content: @Composable (T) -> Unit) {
    FoldingContent(value = value) {
        Column {
            content(it)
            Spacer(Modifier.height(Defaults.SpaceMedium))
        }
    }
}

/** The two versions a status stands between, in the order a banner prints them. */
private val AppVersionStatus.versions: Pair<String, String>
    get() = installedVersion.withVersionPrefix() to supportedVersion.withVersionPrefix()

/**
 * The move a banner is offering, from the version installed to the one it would end up on. The
 * banner's own wording says which is which, so the line is unlabeled and read out labeled instead.
 */
@Composable
private fun VersionTransition(
    versions: Pair<String, String>,
    contentColor: Color,
    @StringRes readOutRes: Int,
    modifier: Modifier = Modifier
) {
    val [from, to] = versions
    val rtl = isRtl()
    // Points the way the language runs, so the move reads forwards in Arabic and Hebrew too
    val arrow = if (rtl) "←" else "→"
    val readOut = stringResource(readOutRes, from, to)

    Text(
        // Each version is isolated and the line runs the layout's way, since a line opening with a
        // Latin version would otherwise be laid out left to right with the versions in LTR order
        text = buildAnnotatedString {
            withStyle(SpanStyle(color = contentColor.copy(alpha = 0.75f))) { append(from.isolateLtr()) }
            withStyle(SpanStyle(color = contentColor.copy(alpha = 0.5f))) { append("  $arrow  ") }
            withStyle(SpanStyle(color = contentColor, fontWeight = FontWeight.Medium)) { append(to.isolateLtr()) }
        },
        style = MaterialTheme.typography.bodyMedium.copy(
            textDirection = if (rtl) TextDirection.Rtl else TextDirection.Ltr
        ),
        textAlign = TextAlign.Center,
        modifier = modifier.semantics { contentDescription = readOut }
    )
}

/**
 * Unified banner component for warnings and updates.
 *
 * Neutral like the app's other cards, with its color on the edge: red for an [isError] banner, whose
 * heading takes the same red, the app's own otherwise. Its button is the app's either way, being the
 * way out rather than a destructive action.
 *
 * [versions] is the move being offered, from the version installed to the one it would end up on,
 * printed under the description as one line.
 */
@Composable
private fun WarningBanner(
    icon: ImageVector,
    title: String,
    description: String,
    action: ActionItem,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    versions: Pair<String, String>? = null,
    @StringRes versionsReadOutRes: Int = R.string.home_app_info_version_move,
    secondaryActions: List<ActionItem> = emptyList()
) {
    val accentColor = LocalAccent.current
    val fill = cardFill()
    val contentColor = MaterialTheme.colorScheme.onSurface
    // The warning is carried by the heading rather than the fill, which would only muddy the red
    val headingColor = if (isError) destructiveColor() else contentColor
    val borderColor = if (isError) destructiveEdgeColor() else appAccentBorder(accentColor)

    ProvideCardAccent(accentColor, fill) {
        FoldingColumn(
            spacing = Defaults.SpaceSmall,
            modifier = modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Defaults.CornerMedium))
                .cardBorder(CardBorder.of(borderColor), RoundedCornerShape(Defaults.CornerMedium))
                .background(fill)
                .padding(Defaults.SpaceMedium),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // A banner stays up while what it offers changes, so its words fade rather than being swapped
            AnimatedContent(
                targetState = icon to title,
                transitionSpec = Animations.fadeCrossfade(),
                contentAlignment = Alignment.Center,
                label = "banner_heading"
            ) { [shownIcon, shownTitle] ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = shownIcon,
                        contentDescription = null,
                        tint = headingColor,
                        modifier = Modifier.size(Defaults.SpaceLarge)
                    )
                    Text(
                        text = shownTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = headingColor,
                        textAlign = TextAlign.Center
                    )
                }
            }

            CrossfadeText(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
                label = "banner_description"
            )

            // The versions and the extra actions depend on what the sources say, which can arrive
            // after the banner is already up
            FoldingContent(value = versions) {
                VersionTransition(versions = it, contentColor = contentColor, readOutRes = versionsReadOutRes)
            }

            // Buttons sit as far apart as the page's own, only the text over them sits closer
            FoldingColumn(spacing = Defaults.SpaceMedium, modifier = Modifier.fillMaxWidth()) {
                // Action button
                PrimaryActionButton(
                    action = action,
                    modifier = Modifier.fillMaxWidth()
                )

                // One joined group, because the banner's own button is the one meant to stand out
                // and separate buttons under it would read as offers of equal weight
                FoldingContent(value = secondaryActions.takeIf { it.isNotEmpty() }) { ActionGroup(actions = it) }
            }
        }
    }
}

/** The icon and label an install type is badged with in the app's header. */
private val InstallType.badge: Pair<ImageVector, Int>
    get() = when (this) {
        InstallType.MOUNT   -> MaterialSymbols.Rounded.Link to R.string.mount
        InstallType.SHIZUKU -> MaterialSymbols.Rounded.Terminal to R.string.home_app_info_install_type_shizuku
        InstallType.SHIZUKU_PLAY_STORE -> MaterialSymbols.Rounded.Terminal to R.string.home_app_info_install_type_shizuku_play_store
        InstallType.DHIZUKU -> MaterialSymbols.Rounded.Terminal to R.string.home_app_info_install_type_dhizuku
        InstallType.PLAY_STORE -> MaterialSymbols.Rounded.Shop to R.string.home_app_info_install_type_play_store
        InstallType.ROOT -> MaterialSymbols.Rounded.Security to R.string.home_app_info_install_type_root
        InstallType.ROOT_PLAY_STORE -> MaterialSymbols.Rounded.Security to R.string.home_app_info_install_type_root_play_store
        InstallType.CUSTOM  -> MaterialSymbols.Rounded.Build to R.string.home_app_info_install_type_custom_installer
        InstallType.SAVED   -> MaterialSymbols.Rounded.Save to R.string.saved
        InstallType.DEFAULT -> MaterialSymbols.Rounded.Install_mobile to R.string.home_app_info_install_type_system_installer
    }

/** What is known of the install, a row for each fact and a way on from those that lead further. */
@Composable
private fun InfoSection(
    installedApp: InstalledApp,
    supportedVersion: String?,
    onStopIgnoringVersion: (() -> Unit)?,
    onStopIgnoringPatchUpdate: (() -> Unit)?,
    appliedPatches: Map<Int, Set<String>>?,
    bundlesUsedSummary: String,
    appLinksStatus: AppLinksStatus?,
    installedApkSize: Long?,
    installedApkAbis: List<String>,
    onShowPatches: () -> Unit,
    onShowChangelog: (() -> Unit)?,
    onOpenAppLinks: () -> Unit,
    modifier: Modifier = Modifier
) {
    val totalPatches = appliedPatches?.values?.sumOf { it.size } ?: 0
    val context = LocalContext.current

    val apkSize = remember(installedApkSize) { installedApkSize?.let(context::formatBytes) }

    // Edged like the app's cards elsewhere, so the panel reads as part of the app's page
    SurfaceCard(
        cornerRadius = Defaults.CornerLarge,
        showBorder = true,
        borderColor = appAccentBorder(LocalAccent.current),
        color = cardFill(),
        modifier = modifier
    ) {
        Column {
            InfoRow(
                icon = MaterialSymbols.Rounded.Inventory_2,
                label = stringResource(R.string.package_name),
                value = installedApp.currentPackageName,
                copyText = installedApp.currentPackageName
            )

            if (installedApp.originalPackageName != installedApp.currentPackageName) {
                SettingsDivider()
                InfoRow(
                    icon = MaterialSymbols.Rounded.Category,
                    label = stringResource(R.string.home_app_info_original_package_name),
                    value = installedApp.originalPackageName,
                    copyText = installedApp.originalPackageName
                )
            }

            // Kept in place even while a banner above says the same thing, so the version the
            // sources cover can be looked up rather than only met as a warning. A version that
            // was turned down is where the offer is taken back up again
            InfoSlot(supportedVersion) { version ->
                IgnorableInfoRow(
                    icon = MaterialSymbols.Rounded.Update,
                    label = stringResource(R.string.home_app_info_newest_supported_version),
                    value = version.withVersionPrefix(),
                    copyText = version,
                    onStopIgnoring = onStopIgnoringVersion
                )
            }

            InfoSlot(apkSize) { size ->
                InfoRow(
                    icon = MaterialSymbols.Rounded.Sd_card,
                    label = stringResource(R.string.home_app_info_apk_size),
                    value = size,
                    copyText = size
                )
            }

            InfoSlot(installedApkAbis.takeIf { it.isNotEmpty() }) { abis ->
                InfoRow(
                    icon = MaterialSymbols.Rounded.Memory,
                    label = stringResource(R.string.home_app_info_cpu_arch),
                    value = abis.joinToString(" • "),
                    copyText = abis.joinToString(", ")
                )
            }

            InfoSlot(totalPatches.takeIf { it > 0 }) { count ->
                InfoRowWithActions(
                    icon = MaterialSymbols.Rounded.Done_all,
                    label = stringResource(R.string.home_app_info_applied_patches),
                    value = pluralStringResource(R.plurals.patch_count, count, count.toString()),
                    actions = listOf(
                        InfoRowAction(MaterialSymbols.Rounded.List.autoMirrored, stringResource(R.string.view), onShowPatches)
                    )
                )
            }

            // Where the source's notes are read, and a patch update that was turned down is taken
            // back up again
            InfoSlot(bundlesUsedSummary.takeIf { it.isNotBlank() }) { summary ->
                IgnorableInfoRow(
                    icon = MaterialSymbols.Rounded.Folder_code,
                    label = stringResource(R.string.home_app_info_patch_source_used),
                    value = summary,
                    copyText = summary,
                    onStopIgnoring = onStopIgnoringPatchUpdate,
                    actions = listOfNotNull(
                        onShowChangelog?.let {
                            InfoRowAction(MaterialSymbols.Rounded.History, stringResource(R.string.whats_new), it)
                        }
                    )
                )
            }

            InfoSlot(appLinksStatus?.takeIf { it.hasSupportedLinks }) { status ->
                val linksValue = if (status.isFullyConfigured) {
                    pluralStringResource(
                        R.plurals.app_links_count_enabled,
                        status.domains.size,
                        status.domains.size
                    )
                } else {
                    pluralStringResource(
                        R.plurals.app_links_count_unverified,
                        status.unhandledDomains.size,
                        status.unhandledDomains.size
                    )
                }
                InfoRowWithActions(
                    icon = if (status.isFullyConfigured) MaterialSymbols.Rounded.Link else MaterialSymbols.Rounded.Link_off,
                    label = stringResource(R.string.app_links_title),
                    value = linksValue,
                    actions = listOf(
                        InfoRowAction(MaterialSymbols.Rounded.Settings, stringResource(R.string.configure), onOpenAppLinks)
                    )
                )
            }
        }
    }
}

/**
 * [InfoRow] for something whose offer can be turned down. While it is, [onStopIgnoring] is set and
 * the row trades [icon] for a crossed out eye and takes the offer back up from its end, after
 * its other [actions].
 */
@Composable
private fun IgnorableInfoRow(
    icon: ImageVector,
    label: String,
    value: String,
    copyText: String?,
    onStopIgnoring: (() -> Unit)?,
    actions: List<InfoRowAction> = emptyList()
) {
    InfoRowWithActions(
        icon = if (onStopIgnoring != null) MaterialSymbols.Rounded.Visibility_off else icon,
        label = label,
        value = value,
        copyText = copyText,
        actions = actions + listOfNotNull(
            onStopIgnoring?.let {
                InfoRowAction(MaterialSymbols.Rounded.Visibility, stringResource(R.string.stop_ignoring), it)
            }
        )
    )
}

/**
 * A row of the info card shown while [value] is there. Some of what the card lists is read after
 * the page opens, so rows slide in as it arrives instead of pushing the card apart.
 */
@Composable
private fun <T : Any> InfoSlot(value: T?, content: @Composable (T) -> Unit) {
    FoldingContent(value = value) {
        Column {
            SettingsDivider()
            content(it)
        }
    }
}

/** A pill at the end of an info row. */
private class InfoRowAction(val icon: ImageVector, val contentDescription: String, val onClick: () -> Unit)

/** [InfoRow] ending in [actions] side by side, or a plain one without any. */
@Composable
private fun InfoRowWithActions(
    icon: ImageVector,
    label: String,
    value: String,
    actions: List<InfoRowAction>,
    copyText: String? = null
) {
    InfoRow(
        icon = icon,
        label = label,
        value = value,
        copyText = copyText,
        trailing = actions.takeIf { it.isNotEmpty() }?.let { shown ->
            {
                Row(horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)) {
                    // A plain pill takes the app's color the page hands it, as the pills on its cards do
                    shown.forEach { action ->
                        ActionPillButton(
                            onClick = action.onClick,
                            icon = action.icon,
                            contentDescription = action.contentDescription
                        )
                    }
                }
            }
        }
    )
}

/**
 * The actions under an installed app's information, grouped by what they do: using the patched
 * build, its mount and removing it, so the destructive ones stand together and last.
 */
@Composable
private fun installedAppActionGroups(
    viewModel: InstalledAppInfoViewModel,
    installViewModel: InstallViewModel,
    installedApp: InstalledApp,
    restoreOfferedAbove: Boolean,
    onInstallSavedCopy: () -> Unit,
    onExport: () -> Unit,
    onShare: () -> Unit,
    onUninstall: () -> Unit,
    onDelete: () -> Unit
): List<List<ActionItem>> {
    val isInstalling = installViewModel.installState is InstallState.Installing
    val isMountBusy = installViewModel.mountOperation != null
    val stageLabel = installViewModel.installState.stageLabel()
    val packageName = installedApp.currentPackageName

    val canOpen = installedApp.installType != InstallType.SAVED && viewModel.appInfo != null &&
            viewModel.isInstalledOnDevice

    // Led by opening the app, or by installing the saved build where it cannot be opened, with the
    // rest beside it as icons and the file's own actions last, as the patcher's result sets them out
    val use = buildList {
        if (canOpen) {
            add(ActionItem(stringResource(R.string.open), MaterialSymbols.Rounded.Open_in_new.autoMirrored, viewModel::launch))
        }

        if (viewModel.hasSavedCopy) {
            val install = ActionItem(
                text = stageLabel ?: stringResource(
                    if (viewModel.isInstalledOnDevice) R.string.reinstall else R.string.install
                ),
                icon = MaterialSymbols.Rounded.Install_mobile,
                onClick = onInstallSavedCopy,
                isLoading = isInstalling,
                iconOnly = canOpen
            )
            add(install)
            add(ActionItem(stringResource(R.string.export), MaterialSymbols.Rounded.Save, onExport, iconOnly = true))
            add(ActionItem(stringResource(R.string.share), MaterialSymbols.Rounded.Share, onShare, iconOnly = true))
        }
    }

    // A plain mount or remount, while reinstalling the saved build is in the group above
    val mount = buildList {
        if (installedApp.installType == InstallType.MOUNT) {
            if (viewModel.isMounted) {
                add(
                    ActionItem(
                        text = stringResource(R.string.remount),
                        icon = MaterialSymbols.Rounded.Refresh,
                        onClick = { installViewModel.remount(packageName, installedApp.version) },
                        isLoading = isMountBusy || isInstalling
                    )
                )
                add(
                    ActionItem(
                        text = stringResource(R.string.unmount),
                        icon = MaterialSymbols.Rounded.Link_off,
                        onClick = { installViewModel.unmount(packageName) },
                        isLoading = isMountBusy
                    )
                )
            } else if (!restoreOfferedAbove) {
                add(
                    ActionItem(
                        text = stringResource(R.string.mount),
                        icon = MaterialSymbols.Rounded.Link,
                        onClick = { installViewModel.mount(packageName, installedApp.version) },
                        isLoading = isMountBusy || isInstalling
                    )
                )
            }
        }
    }

    val remove = buildList {
        if (viewModel.isInstalledOnDevice) {
            add(
                ActionItem(
                    text = stringResource(R.string.uninstall),
                    icon = MaterialSymbols.Rounded.Delete_forever,
                    onClick = onUninstall,
                    isDestructive = true
                )
            )
        }
        if (viewModel.canRemoveRecord) {
            add(
                ActionItem(
                    text = stringResource(R.string.delete),
                    icon = MaterialSymbols.Rounded.Delete,
                    onClick = onDelete,
                    isDestructive = true
                )
            )
        }
    }

    return listOf(use, mount, remove)
}

/** The step a running mount install is on, in the words its buttons show. */
@Composable
private fun InstallState.stageLabel(): String? =
    (this as? InstallState.Installing)?.stage?.let { stringResource(it.labelRes) }

/** The [primary] button over the [groups] of the rest, see [ActionGroup]. */
@Composable
private fun ActionsSection(
    primary: ActionItem?,
    groups: List<List<ActionItem>>,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier = modifier.animateContentSize(animationSpec = tween(Defaults.ANIMATION_DURATION))) {
        // The groups split evenly label their actions one way, so a pair with room beside its icons
        // still sets its labels under them when another pair has to
        val sideLabels = groups
            .filter { group -> group.size > 1 && group.none { it.iconOnly } }
            .all { group ->
                labelsFitSlots(
                    labels = group.map { it.text },
                    style = SideLabelStyle,
                    width = maxWidth,
                    spacing = ButtonGroupDefaults.ConnectedSpaceBetween,
                    inset = SideLabelInset
                )
            }

        Column(verticalArrangement = Arrangement.spacedBy(Defaults.SpaceMedium)) {
            primary?.let { PrimaryActionButton(action = it, modifier = Modifier.fillMaxWidth()) }
            // A fixed set of groups, so each keeps its place in composition as others empty out
            groups.forEach { group ->
                if (group.isNotEmpty()) ActionGroup(actions = group, sideLabels = sideLabels || group.any { it.iconOnly })
            }
        }
    }
}

/**
 * Actions that belong together, joined into one piece: a row with labels beside or under the icons,
 * or a column of full-width buttons once a row would cut any translation short. In a row the
 * [ActionItem.iconOnly] ones keep to squares and the rest share what is left.
 *
 * @param sideLabels Whether labels may sit beside their icons, given room for them.
 */
@Composable
private fun ActionGroup(actions: List<ActionItem>, modifier: Modifier = Modifier, sideLabels: Boolean = true) {
    // Actions there when the group appears are drawn in place; only later arrivals fade
    val settled = remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { settled.value = true }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val labels = actions.filterNot { it.iconOnly }.map { it.text }
        val spacing = ButtonGroupDefaults.ConnectedSpaceBetween
        val labelWidth = maxWidth - (IconTileWidth + spacing) * actions.count { it.iconOnly }
        val besideFits = sideLabels && labelsFitSlots(labels, SideLabelStyle, labelWidth, spacing, SideLabelInset)
        val underFits = labelsFitSlots(labels, StackedLabelStyle, labelWidth, spacing, StackedLabelInset)
        val inRow = actions.size > 1 && (besideFits || underFits)

        if (inRow) {
            ButtonGroupRow(spacing = spacing) {
                actions.forEachIndexed { index, action ->
                    GroupedAction(
                        action = action,
                        settled = settled.value,
                        inRow = true,
                        shape = ConnectedShapes.Pill.inRow(index, actions.size),
                        stacked = !besideFits
                    )
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(spacing)) {
                actions.forEachIndexed { index, action ->
                    GroupedAction(
                        action = action,
                        settled = settled.value,
                        inRow = false,
                        shape = ConnectedShapes.Pill.inColumn(index, actions.size),
                        stacked = false
                    )
                }
            }
        }
    }
}

/** One action of an [ActionGroup], fading in unless the group was [settled] without it. */
@Composable
private fun GroupedAction(
    action: ActionItem,
    settled: Boolean,
    inRow: Boolean,
    shape: Shape,
    stacked: Boolean
) {
    // Keyed by the icon, which holds still while a running install steps its label through
    key(action.icon) {
        val interactionSource = remember { MutableInteractionSource() }
        val appeared = remember { MutableTransitionState(!settled) }
        appeared.targetState = true
        AnimatedVisibility(
            visibleState = appeared,
            enter = Animations.fadeIn,
            modifier = if (inRow) {
                Modifier.buttonGroupItem(
                    interactionSource,
                    enabled = action.enabled && !action.isLoading,
                    width = IconTileWidth.takeIf { action.iconOnly },
                    minWidth = Defaults.MinTouchTarget.takeIf { action.iconOnly }
                )
            } else {
                Modifier.fillMaxWidth()
            }
        ) {
            val iconOnly = inRow && action.iconOnly
            // Named by a tooltip once its label is left out, and only then, so the two never repeat
            IconTooltip(text = action.text.takeIf { iconOnly }) {
                TileActionButton(
                    action = action,
                    shape = shape,
                    stacked = stacked,
                    iconOnly = iconOnly,
                    interactionSource = interactionSource
                )
            }
        }
    }
}

private data class ActionItem(
    val text: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    val isDestructive: Boolean = false,
    val isLoading: Boolean = false,
    /** Shown as its icon alone beside the action leading its row, see [ActionGroup]. */
    val iconOnly: Boolean = false
)

/** Shared loading/icon content used by action buttons. */
@Composable
private fun LoadingOrIcon(isLoading: Boolean, action: ActionItem, tint: Color) {
    if (isLoading) {
        InlineSpinner(size = ActionIconSize, color = tint)
    } else {
        Icon(action.icon, null, modifier = Modifier.size(ActionIconSize))
    }
}

private val ActionIconSize = 22.dp

/** Width of an action shown as its icon alone, square with the buttons' height. */
private val IconTileWidth = Defaults.TallTouchTarget

private val StackedTilePadding = 8.dp

/** Label of a tile that holds it under its icon, and what such a tile spends on the rest. */
private val StackedLabelStyle: TextStyle
    @Composable get() = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
private val StackedLabelInset = StackedTilePadding * 2

/** Label of a button that holds it beside its icon, and what such a button spends on the rest. */
private val SideLabelStyle: TextStyle
    @Composable get() = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
private val SideLabelInset = Defaults.SpaceLarge * 2 + ActionIconSize + Defaults.SpaceSmall

/**
 * Shared Surface shell for all action buttons. Callers pick the colors of a button in reach, and
 * any button out of reach, primary included, takes the same muted look.
 */
@Composable
private fun ActionButton(
    action: ActionItem,
    containerColor: Color,
    contentColor: Color,
    borderColor: Color,
    shape: Shape,
    modifier: Modifier = Modifier,
    stacked: Boolean = false,
    iconOnly: Boolean = false,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() }
) {
    val isEnabled = action.enabled && !action.isLoading
    // A button still loading is busy rather than unavailable, so only a disabled one is muted
    val colors = MaterialTheme.colorScheme
    val container = if (action.enabled) containerColor else colors.surfaceVariant.copy(alpha = 0.4f)
    val content = if (action.enabled) contentColor else colors.onSurface.copy(alpha = Defaults.DISABLED_ALPHA)
    val border = if (action.enabled) borderColor else colors.outlineVariant.copy(alpha = 0.2f)

    Surface(
        onClick = action.onClick,
        enabled = isEnabled,
        modifier = modifier
            .height(Defaults.TallTouchTarget)
            .then(if (iconOnly) Modifier.semantics { contentDescription = action.text } else Modifier),
        shape = rememberPressShape(interactionSource, shape, isEnabled),
        color = container,
        contentColor = content,
        border = CardBorder.of(border),
        interactionSource = interactionSource
    ) {
        if (iconOnly) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                LoadingOrIcon(action.isLoading, action, content)
            }
        } else if (stacked) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = StackedTilePadding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                LoadingOrIcon(action.isLoading, action, content)
                Spacer(Modifier.height(Defaults.SpaceExtraSmall))
                // Steps through a running mount install, which a fade carries from one to the next
                CrossfadeText(
                    text = action.text,
                    style = StackedLabelStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = Defaults.SpaceLarge),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                LoadingOrIcon(action.isLoading, action, content)
                Spacer(Modifier.width(Defaults.SpaceSmall))
                CrossfadeText(
                    text = action.text,
                    style = SideLabelStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** Full-width primary button in the app's color, see [LocalAccent]. */
@Composable
private fun PrimaryActionButton(
    action: ActionItem,
    modifier: Modifier = Modifier
) {
    val accent = LocalAccent.current
    // A step over the other tiles, which take the app's color at the band's fill, so it leads them
    val containerColor = accent?.copy(alpha = AccentAlpha.LEAD)
        ?: MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.9f)
    ActionButton(
        action = action,
        containerColor = containerColor,
        contentColor = appAccentContent(containerColor),
        borderColor = accent?.copy(alpha = 0.35f) ?: MaterialTheme.colorScheme.onBackground.copy(alpha = 0.2f),
        shape = Defaults.PillShape,
        modifier = modifier
    )
}

/**
 * A secondary action of an [ActionGroup], [stacked] with its label under the icon or beside it, or
 * shown as the icon alone when [iconOnly].
 */
@Composable
private fun TileActionButton(
    action: ActionItem,
    shape: Shape,
    stacked: Boolean,
    iconOnly: Boolean,
    interactionSource: MutableInteractionSource
) {
    // One veil for every tile, so only the primary action wears a color and destructive ones their red
    ActionButton(
        action = action,
        containerColor = neutralVeil(),
        contentColor = when {
            action.isDestructive -> destructiveColor()
            else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f)
        },
        borderColor = when {
            action.isDestructive -> destructiveEdgeColor()
            else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        },
        shape = shape,
        modifier = Modifier.fillMaxWidth(),
        stacked = stacked,
        iconOnly = iconOnly,
        interactionSource = interactionSource
    )
}
