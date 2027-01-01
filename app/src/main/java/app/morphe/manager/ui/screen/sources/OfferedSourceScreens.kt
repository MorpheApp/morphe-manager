/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.sources

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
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
import app.morphe.manager.ui.model.SourceLink
import app.morphe.manager.ui.model.SourceScope
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.theme.AppCardColorDefaults
import app.morphe.manager.ui.viewmodel.LinkedSourceState
import app.morphe.manager.ui.viewmodel.LinkedSourceViewModel
import app.morphe.manager.ui.viewmodel.SourceFileViewModel
import app.morphe.manager.util.*
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/** Size of an app's icon in a row of what a link adds. */
private val SourceRowIconSize = 40.dp

/**
 * Asks whether to add the source a [link] names, headed by the repository under its owner's avatar
 * as on the page the link comes from.
 *
 * A link that narrows the source lists what it adds instead of offering to choose: the app it
 * names or the universal patches. From a source that is already here, that app is all there is
 * left to do.
 */
@Composable
fun LinkedSourceScreen(
    link: SourceLink,
    onAdd: (NewSourceOptions) -> Unit,
    onBack: () -> Unit,
    viewModel: LinkedSourceViewModel = koinViewModel { parametersOf(link) }
) {
    val current by viewModel.state.collectAsStateWithLifecycle()
    // Held once agreed to, as adding the source changes what is read of it while the page leaves
    var agreed by remember { mutableStateOf<LinkedSourceState?>(null) }
    val state = agreed ?: current ?: return PendingPage(onBack)

    val bringsAppBack = link.scope is SourceScope.App && state.isAdded
    // Links reach here for a repository only, which reads as owner/repo
    val repository = remoteLinkTitle(link.url)
    val endpoint = remember(link) { runCatching { SourceUrl.normalizeBundleUrl(link.url) }.getOrNull() }
    // The picture a source ships beside its bundle, as an added source shows it
    val bundlePicture = endpoint?.let(::bundleAvatarUrl)

    OfferedSourcePage(
        heading = link.name ?: repository.substringAfter('/'),
        subheading = link.url.bareLink().substringBefore('/') + "/" + repository.substringBefore('/'),
        question = stringResource(
            if (bringsAppBack) R.string.deep_link_add_source_app_back else R.string.deep_link_add_source_message
        ),
        icon = {
            SourceIcon(
                icon = remoteLinkIcon(link.url),
                mark = if (state.isAdded) MaterialSymbols.Rounded.Check else remoteLinkIcon(link.url),
                markColor = if (state.isAdded) SemanticTone.Success.accent else MaterialTheme.colorScheme.inverseSurface,
                pictureUrl = bundlePicture ?: ownerAvatarUrl(link.url),
                fallbackPictureUrl = ownerAvatarUrl(link.url).takeIf { bundlePicture != null }
            )
        },
        offersChooseApps = link.scope == SourceScope.Whole,
        // A source already added keeps the channel it is on
        offersPrerelease = !state.isAdded && endpoint != null && JsonPatchBundle.supportsPrerelease(endpoint),
        warns = !bringsAppBack,
        confirmText = stringResource(R.string.add),
        confirmIcon = MaterialSymbols.Rounded.Extension,
        onConfirm = { options ->
            agreed = state
            onAdd(options)
        },
        onBack = onBack
    ) {
        // The heading names the source, so only what the link narrows it to is listed
        LinkScope(link.scope, state)
    }
}

/** The part of a source a link narrows it to, nothing for the whole of it. */
@Composable
private fun LinkScope(scope: SourceScope, state: LinkedSourceState) {
    when (scope) {
        SourceScope.Whole -> {}

        is SourceScope.App -> ScopeRow(
            leadingContent = {
                AppIcon(
                    packageName = scope.packageName,
                    contentDescription = null,
                    modifier = Modifier.size(SourceRowIconSize),
                    placeholderGradientColors = state.appGradientColors ?: AppCardColorDefaults.defaultGradientColors
                )
            },
            title = state.appName ?: scope.packageName,
            description = stringResource(
                when {
                    !state.isAdded -> R.string.deep_link_add_source_only_app
                    state.isAppLeftOut -> R.string.sources_apps_left_out
                    else -> R.string.sources_apps_brought
                }
            )
        )

        // Universal patches are never left out, so an added source brings them already
        SourceScope.Universal -> ScopeRow(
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
                if (state.isAdded) R.string.sources_apps_brought else R.string.deep_link_add_source_only_universal
            )
        )
    }
}

@Composable
private fun ScopeRow(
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
 * Asks whether to import the file of patches at [uri], headed by the name its manifest gives, or
 * the file's where it gives none.
 *
 * As in the add source panel, another version of a local source updates it, and a file already
 * added has nothing to confirm.
 */
@Composable
fun SourceFileScreen(
    uri: Uri,
    onImport: (LocalFileCheck, NewSourceOptions) -> Unit,
    onBack: () -> Unit,
    viewModel: SourceFileViewModel = koinViewModel { parametersOf(uri) }
) {
    val read by viewModel.file.collectAsStateWithLifecycle()
    val file = read ?: return PendingPage(onBack)
    val check = file.check
    val isUpdate = check is LocalFileCheck.Update
    val isAdded = check == LocalFileCheck.Duplicate

    OfferedSourcePage(
        heading = file.manifest?.name ?: file.name ?: stringResource(R.string.deep_link_add_source_title),
        subheading = file.manifest?.description,
        question = when (check) {
            is LocalFileCheck.New -> stringResource(R.string.deep_link_add_source_message)
            is LocalFileCheck.Update -> stringResource(R.string.mpp_import_update_message, check.title)
            LocalFileCheck.Duplicate -> stringResource(R.string.sources_management_already_exists)
            LocalFileCheck.NotBundle -> stringResource(R.string.mpp_import_unreadable)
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
        offersChooseApps = check is LocalFileCheck.New,
        // A file has no branch to switch
        offersPrerelease = false,
        warns = check is LocalFileCheck.New || isUpdate,
        confirmText = stringResource(if (isUpdate) R.string.update else R.string.add),
        confirmIcon = if (isUpdate) MaterialSymbols.Rounded.Update else MaterialSymbols.Rounded.Extension,
        onConfirm = { options: NewSourceOptions -> onImport(check, options) }
            .takeIf { check is LocalFileCheck.New || isUpdate },
        onBack = onBack
    ) {
        BundleFileDetails(file.name, file.manifest)
    }
}

/** What the file called [fileName] says of itself, nothing where it says nothing. */
@Composable
private fun BundleFileDetails(fileName: String?, manifest: MppManifest?) {
    if (manifest == null) return
    val rows = listOfNotNull(
        manifest.version?.let { Triple(MaterialSymbols.Rounded.Update, R.string.version, it.withVersionPrefix()) },
        manifest.author?.let { Triple(MaterialSymbols.Rounded.Person, R.string.author, it) },
        manifest.source?.let { Triple(MaterialSymbols.Rounded.Folder_code, R.string.patcher_field_source, it.bareLink()) },
        // The file only tells something the heading does not once the manifest names the bundle
        fileName?.takeIf { manifest.name != null }?.let { Triple(MaterialSymbols.Rounded.Description, R.string.file, it) }
    )
    if (rows.isEmpty()) return

    InfoPanel {
        rows.forEachIndexed { index, [icon, label, value] ->
            if (index > 0) SettingsDivider()
            InfoRow(icon = icon, label = stringResource(label), value = value)
        }
    }
}

/**
 * Page asking before a source handed over from outside Morphe is added or updated, laid out like
 * the result of a patching run: [icon] over [heading] and the [question], then [details] on what
 * would be added and the choices it is added with, see [NewSourceOptionsGroup].
 *
 * @param warns Says to trust the source, which one already added was trusted for.
 * @param onConfirm Null where there is nothing to confirm, which leaves the way back alone.
 */
@Composable
private fun OfferedSourcePage(
    heading: String,
    subheading: String?,
    question: String,
    icon: @Composable () -> Unit,
    offersChooseApps: Boolean,
    offersPrerelease: Boolean,
    warns: Boolean,
    confirmText: String,
    confirmIcon: ImageVector,
    onConfirm: ((NewSourceOptions) -> Unit)?,
    onBack: () -> Unit,
    details: @Composable () -> Unit
) {
    var options by rememberSaveable { mutableStateOf(NewSourceOptions()) }

    PageScaffold(
        header = null,
        footer = {
            AppDialogActions(
                actions = listOfNotNull(
                    onConfirm?.let {
                        DialogAction(text = confirmText, onClick = { it(options) }, icon = confirmIcon)
                    },
                    DialogAction(
                        text = stringResource(if (onConfirm == null) R.string.close else android.R.string.cancel),
                        onClick = onBack
                    )
                ),
                layout = DialogButtonLayout.Vertical
            )
        }
    ) {
        PageScrollColumn(
            verticalArrangement = Arrangement.spacedBy(Defaults.SpaceLarge, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            icon()

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Defaults.SpaceExtraSmall),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = heading,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() }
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

            details()

            // Choices about what happens next, so they stay out of what is added
            NewSourceOptionsGroup(
                options = options,
                onOptionsChange = { options = it },
                offersChooseApps = offersChooseApps,
                offersPrerelease = offersPrerelease
            )

            // A line rather than a card, so it reads as a reminder and not as a second question
            if (warns) Footnote(text = stringResource(R.string.deep_link_add_source_warning), tone = SemanticTone.Warning)
        }
    }
}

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
        iconSize = ResultIconSize,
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
