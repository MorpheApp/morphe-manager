/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.R
import app.morphe.manager.domain.bundles.JsonPatchBundle
import app.morphe.manager.domain.bundles.PatchBundleSource.Extensions.bundleAvatarUrl
import app.morphe.manager.domain.bundles.PatchBundleSource.Extensions.ownerAvatarUrl
import app.morphe.manager.domain.repository.PatchBundleRepository.LocalFileCheck
import app.morphe.manager.ui.model.NewSourceOptions
import app.morphe.manager.ui.model.SourceScope
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.screen.sources.*
import app.morphe.manager.ui.theme.AppCardColorDefaults
import app.morphe.manager.ui.viewmodel.*
import app.morphe.manager.util.*
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

/** Container for all home screen dialogs. */
@Composable
fun HomeDialogs(homeViewModel: HomeViewModel) {
    // Deep link: Add source confirmation dialog
    val deepLinkOffer by homeViewModel.sources.deepLinkOffer.collectAsStateWithLifecycle()
    DialogHost(target = deepLinkOffer) { offer ->
        DeepLinkAddSourceDialog(
            url = offer.source.url,
            name = offer.source.name,
            scope = offer.source.scope,
            appName = offer.appName,
            appGradientColors = offer.appGradientColors,
            isAdded = offer.isAdded,
            isAppLeftOut = offer.isAppLeftOut,
            onConfirm = homeViewModel.sources::confirmDeepLinkSource,
            onDismiss = { homeViewModel.sources.dismissDeepLinkSource() }
        )
    }

    // .mpp file opened from file manager: Add or update bundle confirmation dialog
    DialogHost(target = homeViewModel.sources.pendingMpp) { pending ->
        MppImportDialog(
            manifest = pending.manifest,
            fileName = pending.fileName,
            check = pending.check,
            onConfirm = homeViewModel.sources::confirmMppImport,
            onDismiss = { homeViewModel.sources.dismissMppImport() }
        )
    }

    // Rename bundle dialog
    DialogHost(target = homeViewModel.sources.bundleToRename?.takeIf { homeViewModel.sources.showRenameBundleDialog }) { bundle ->
        RenameBundleDialog(
            initialValue = bundle.displayTitle,
            onDismissRequest = homeViewModel.sources::dismissRenameBundle,
            onConfirm = homeViewModel.sources::renameBundle
        )
    }
}

/**
 * Asks before adding a source handed over from outside Morphe, or updating one, by a link or by
 * a file opened in a file manager. Laid out like the result of a patching run: [icon] over
 * [heading] and the [question], then [details] on what would be added.
 *
 * Under the details it asks what the source is added with, [offersChooseApps] and
 * [offersPrerelease] where each applies, see [NewSourceOptionsGroup]. [warns] says to trust the
 * source, which one already added was trusted for. [confirmText] and [confirmIcon] name what
 * confirming does, adding by default.
 */
@Composable
private fun DialogHostScope.AddSourceConfirmDialog(
    heading: String,
    subheading: String?,
    question: String,
    icon: @Composable () -> Unit,
    details: (@Composable () -> Unit)?,
    offersChooseApps: Boolean,
    offersPrerelease: Boolean,
    warns: Boolean,
    onConfirm: (NewSourceOptions) -> Unit,
    onDismiss: () -> Unit,
    confirmText: String = stringResource(R.string.add),
    confirmIcon: ImageVector = MaterialSymbols.Rounded.Extension,
    confirmEnabled: Boolean = true
) {
    var options by rememberSaveable { mutableStateOf(NewSourceOptions()) }

    AppDialog(
        onDismissRequest = onDismiss,
        footer = {
            AppDialogButtonRow(
                primaryText = confirmText,
                onPrimaryClick = { onConfirm(options) },
                primaryIcon = confirmIcon,
                primaryEnabled = confirmEnabled,
                secondaryText = stringResource(android.R.string.cancel),
                onSecondaryClick = onDismiss
            )
        }
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(Defaults.SpaceLarge),
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth()
        ) {
            icon()

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Defaults.SpaceExtraSmall),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = heading,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )
                subheading?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = question,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = Defaults.SpaceSmall)
                )
            }

            details?.invoke()

            // Choices about what happens next, so they stay out of what is added
            NewSourceOptionsGroup(
                options = options,
                onOptionsChange = { options = it },
                offersChooseApps = offersChooseApps,
                offersPrerelease = offersPrerelease
            )

            if (warns) {
                // A line rather than a card, so it reads as a reminder and not as a second question
                val color = SemanticTone.Warning.accent
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Defaults.SpaceSmall)
                ) {
                    Icon(
                        imageVector = MaterialSymbols.Rounded.Warning,
                        contentDescription = null,
                        tint = color,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = stringResource(R.string.deep_link_add_source_warning),
                        style = MaterialTheme.typography.bodyMedium,
                        color = color
                    )
                }
            }
        }
    }
}

/** Size of the source's icon, the one a patching run's result gives the app's on a phone. */
private val SourceIconSize = 112.dp

/** Size of an app's icon in a row of what a link adds. */
private val SourceRowIconSize = 40.dp

/**
 * [icon] on a disc, covered by the picture at [pictureUrl], or at [fallbackPictureUrl] where that one
 * fails, once it loads, with [mark] cut into its corner the way the result of a patching run marks
 * the app's icon.
 */
@Composable
private fun SourceIcon(
    icon: ImageVector,
    mark: ImageVector,
    markColor: Color,
    pictureUrl: String? = null,
    fallbackPictureUrl: String? = null
) {
    MarkedIcon(
        mark = mark,
        markColor = markColor,
        iconSize = SourceIconSize,
        modifier = Modifier.padding(bottom = IconMarkOverhang)
    ) {
        IconDisc(icon) {
            // Opaque, so an avatar with a transparent background does not show the host through it
            pictureUrl?.let {
                RemoteAvatar(
                    url = it,
                    fallbackUrl = fallbackPictureUrl,
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.primaryContainer)
                )
            }
        }
    }
}

/**
 * Confirmation dialog shown when the app is opened via a deep link to add a patch source, headed
 * by the repository under its owner's avatar as on the page the link comes from.
 *
 * A link that narrows the source by [scope] lists what it adds instead of offering to choose: the
 * app named [appName], in [appGradientColors] while its icon is not on the device, or the universal
 * patches. From a source that [isAdded] already, that app is all there is left to do, and
 * [isAppLeftOut] says whether it needs bringing back.
 */
@Composable
fun DialogHostScope.DeepLinkAddSourceDialog(
    url: String,
    name: String?,
    scope: SourceScope,
    appName: String?,
    appGradientColors: List<Color>?,
    isAdded: Boolean,
    isAppLeftOut: Boolean,
    onConfirm: (NewSourceOptions) -> Unit,
    onDismiss: () -> Unit
) {
    val bringsAppBack = scope is SourceScope.App && isAdded
    // Links reach here for a repository only, which reads as owner/repo
    val repository = remoteLinkTitle(url)
    val endpoint = remember(url) { runCatching { SourceUrl.normalizeBundleUrl(url) }.getOrNull() }
    // The picture a source ships beside its bundle, as an added source shows it
    val bundlePicture = endpoint?.let(::bundleAvatarUrl)

    AddSourceConfirmDialog(
        heading = name ?: repository.substringAfter('/'),
        subheading = url.bareLink().substringBefore('/') + "/" + repository.substringBefore('/'),
        question = stringResource(
            if (bringsAppBack) R.string.deep_link_add_source_app_back else R.string.deep_link_add_source_message
        ),
        icon = {
            SourceIcon(
                icon = remoteLinkIcon(url),
                mark = if (isAdded) MaterialSymbols.Rounded.Check else remoteLinkIcon(url),
                markColor = if (isAdded) SemanticTone.Success.accent else MaterialTheme.colorScheme.inverseSurface,
                pictureUrl = bundlePicture ?: ownerAvatarUrl(url),
                fallbackPictureUrl = ownerAvatarUrl(url).takeIf { bundlePicture != null }
            )
        },
        // The header names the source, so only what the link narrows it to is listed
        details = when (scope) {
            SourceScope.Whole -> null
            is SourceScope.App -> {
                {
                    DeepLinkScopeRow(
                        leadingContent = {
                            AppIcon(
                                packageName = scope.packageName,
                                contentDescription = null,
                                modifier = Modifier.size(SourceRowIconSize),
                                placeholderGradientColors = appGradientColors
                                    ?: AppCardColorDefaults.defaultGradientColors
                            )
                        },
                        title = appName ?: scope.packageName,
                        description = stringResource(
                            when {
                                !isAdded -> R.string.deep_link_add_source_only_app
                                isAppLeftOut -> R.string.sources_apps_left_out
                                else -> R.string.sources_apps_brought
                            }
                        )
                    )
                }
            }
            // Universal patches are never left out, so an added source brings them already
            SourceScope.Universal -> {
                {
                    DeepLinkScopeRow(
                        leadingContent = {
                            Icon(
                                imageVector = MaterialSymbols.Rounded.Public,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(SourceRowIconSize)
                            )
                        },
                        title = stringResource(R.string.expert_mode_universal_patches),
                        description = stringResource(
                            if (isAdded) R.string.sources_apps_brought else R.string.deep_link_add_source_only_universal
                        )
                    )
                }
            }
        },
        offersChooseApps = scope == SourceScope.Whole,
        // A source already added keeps the channel it is on
        offersPrerelease = !isAdded && endpoint != null && JsonPatchBundle.supportsPrerelease(endpoint),
        warns = !bringsAppBack,
        onConfirm = onConfirm,
        onDismiss = onDismiss
    )
}

/** The one row a narrowed deep link lists, for the part of the source it adds. */
@Composable
private fun DeepLinkScopeRow(
    leadingContent: @Composable () -> Unit,
    title: String,
    description: String
) {
    SettingsGroup {
        SettingsItemCard(onClick = null) {
            IconTextRow(
                modifier = Modifier.padding(Defaults.SpaceLarge),
                leadingContent = leadingContent,
                title = title,
                description = description
            )
        }
    }
}

/**
 * Confirmation dialog shown when a .mpp file is opened from a file manager, headed by the name its
 * manifest gives, or the file's while it is read.
 *
 * As in the add source panel, a file that [check] finds to be another version of a local source
 * updates it, and one already added has nothing to confirm.
 */
@Composable
fun DialogHostScope.MppImportDialog(
    manifest: MppManifest?,
    fileName: String?,
    check: LocalFileCheck?,
    onConfirm: (NewSourceOptions) -> Unit,
    onDismiss: () -> Unit
) {
    val versionLabel = stringResource(R.string.version)
    val authorLabel = stringResource(R.string.author)
    val sourceLabel = stringResource(R.string.patcher_field_source)
    val fileLabel = stringResource(R.string.file)
    val rows = buildList<@Composable () -> Unit> {
        manifest?.version?.let { version ->
            add { InfoRow(icon = MaterialSymbols.Rounded.Update, label = versionLabel, value = version.withVersionPrefix()) }
        }
        manifest?.author?.let { author ->
            add { InfoRow(icon = MaterialSymbols.Rounded.Person, label = authorLabel, value = author) }
        }
        manifest?.source?.let { source ->
            add { InfoRow(icon = MaterialSymbols.Rounded.Folder_code, label = sourceLabel, value = source.bareLink()) }
        }
        // The file only tells something the heading does not once the manifest names the bundle
        if (fileName != null && manifest?.name != null) add {
            InfoRow(icon = MaterialSymbols.Rounded.Description, label = fileLabel, value = fileName)
        }
    }

    val isUpdate = check is LocalFileCheck.Update
    val isAdded = check == LocalFileCheck.Duplicate

    AddSourceConfirmDialog(
        heading = manifest?.name ?: fileName ?: stringResource(R.string.deep_link_add_source_title),
        subheading = manifest?.description,
        question = when (check) {
            is LocalFileCheck.Update -> stringResource(R.string.mpp_import_update_message, check.title)
            LocalFileCheck.Duplicate -> stringResource(R.string.sources_management_already_exists)
            LocalFileCheck.NotBundle -> stringResource(R.string.mpp_import_unreadable)
            else -> stringResource(R.string.deep_link_add_source_message)
        },
        icon = {
            SourceIcon(
                icon = MaterialSymbols.Rounded.Extension,
                mark = when {
                    isUpdate -> MaterialSymbols.Rounded.Update
                    isAdded -> MaterialSymbols.Rounded.Check
                    else -> MaterialSymbols.Rounded.Draft.autoMirrored
                },
                markColor = if (isAdded) SemanticTone.Success.accent else MaterialTheme.colorScheme.inverseSurface
            )
        },
        details = if (rows.isEmpty()) null else {
            {
                InfoPanel {
                    rows.forEachIndexed { index, row ->
                        if (index > 0) SettingsDivider()
                        row()
                    }
                }
            }
        },
        // Shown while the file is read too, as most files opened add a source
        offersChooseApps = check == null || check is LocalFileCheck.New,
        // A file has no branch to switch
        offersPrerelease = false,
        warns = !isAdded,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        confirmText = stringResource(if (isUpdate) R.string.update else R.string.add),
        confirmIcon = if (isUpdate) MaterialSymbols.Rounded.Update else MaterialSymbols.Rounded.Extension,
        confirmEnabled = check is LocalFileCheck.New || isUpdate
    )
}
