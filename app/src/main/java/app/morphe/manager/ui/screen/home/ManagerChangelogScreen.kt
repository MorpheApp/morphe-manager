/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.BuildConfig
import app.morphe.manager.R
import app.morphe.manager.ui.model.UpdateDownload
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.UpdateViewModel
import app.morphe.manager.util.ChangelogEntry
import app.morphe.manager.util.MANAGER_REPO_URL
import app.morphe.manager.util.formatMegabytes
import app.morphe.manager.util.isolateLtr
import app.morphe.manager.util.releasePageUrl
import app.morphe.manager.util.withVersionPrefix
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import java.text.NumberFormat

/** The bodies the screen can show. The changelog stays in place until an update fails. */
private enum class UpdateContent {
    Loading,
    Changelog,
    ChangelogFailed,
    UpdateFailed
}

private fun updateContentOf(updateViewModel: UpdateViewModel): UpdateContent = when {
    updateViewModel.failure != null -> UpdateContent.UpdateFailed
    updateViewModel.changelogEntries != null -> UpdateContent.Changelog
    updateViewModel.changelogError != null -> UpdateContent.ChangelogFailed
    else -> UpdateContent.Loading
}

/**
 * Changelog of the manager, which its updates are installed from as well. The timeline runs from
 * the releases an available update brings, summed up above them, through the installed version to
 * the history below. An update runs in the footer's button, and what ended one
 * takes the place of the list.
 *
 * @param expectsUpdate Whether the screen was opened for an update, from the banner or its
 *   notification. It then keeps to the update even when the check comes back empty, saying the
 *   release is not ready yet and offering to check again.
 */
@Composable
fun ManagerChangelogScreen(
    expectsUpdate: Boolean,
    onBack: () -> Unit,
    updateViewModel: UpdateViewModel = sharedViewModel()
) {
    val state = updateViewModel.state
    val content = updateContentOf(updateViewModel)
    val hasUpdate = updateViewModel.releaseInfo != null
    // A banner can outlive the release it points at, and a check can fail outright, so name the
    // situation rather than wait on data that is not coming
    val isUpdateUnavailable = expectsUpdate && !hasUpdate && !updateViewModel.isCheckingForUpdate
    val morpheAccent = rememberSourceAccent(isDefault = true, avatarUrl = null, fallbackAvatarUrl = null)
    val older = OlderReleases(
        entries = updateViewModel.olderManagerEntries,
        isLoading = updateViewModel.isLoadingOlderEntries,
        isFailed = updateViewModel.olderEntriesFailed,
        onLoad = updateViewModel::loadOlderManagerEntries
    )

    // Fades out with what it said rather than going blank first
    val shownFailure = rememberLatest(updateViewModel.failure)

    DisposableEffect(Unit) {
        updateViewModel.onScreenShown()
        onDispose { updateViewModel.onScreenHidden() }
    }

    PageScaffold(
        header = {
            // Headed by Morphe itself, as a source's changelog is by the source. The version is the
            // one on its way where there is one, so a download names what it fetches
            PageHeader(
                title = stringResource(
                    // With no update on the way, this is just the changelog
                    if (state == UpdateViewModel.State.CAN_DOWNLOAD && !hasUpdate && !expectsUpdate) R.string.changelog
                    else state.title
                ),
                subtitle = listOf(
                    stringResource(R.string.app_name),
                    (updateViewModel.releaseInfo?.version ?: BuildConfig.VERSION_NAME).withVersionPrefix().isolateLtr()
                ).joinToString(" · "),
                onBack = onBack
            )
        },
        // Worn by the whole screen, as a source's changelog wears the source's color
        accentColor = morpheAccent,
        footer = {
            // The buttons an update brings along ease the footer open rather than jolt the list, once
            // the page has come in
            val eases = rememberLoadLasts()
            Box(modifier = if (eases) Modifier.animateContentSize(Animations.defaultTween()) else Modifier) {
                UpdateFooter(
                    updateViewModel = updateViewModel,
                    expectsUpdate = expectsUpdate,
                    hasChangelog = content == UpdateContent.Changelog
                )
            }
        }
    ) {
        AnimatedContent(
            targetState = content,
            transitionSpec = rememberLoadedTransition(),
            modifier = Modifier.fillMaxSize(),
            label = "updateContent"
        ) { content ->
            when (content) {
                UpdateContent.Loading -> ChangelogListLoading(
                    withSummary = hasUpdate || expectsUpdate,
                    modifier = Modifier.padding(LocalPageInsets.current.contentPadding)
                )

                UpdateContent.ChangelogFailed -> updateViewModel.changelogError?.let { error ->
                    ChangelogError(error, onRetry = updateViewModel::loadChangelog)
                }

                UpdateContent.UpdateFailed -> shownFailure?.let { failure ->
                    FailureDetails(
                        status = stringResource(R.string.home_update_error),
                        name = listOfNotNull(
                            stringResource(R.string.app_name),
                            updateViewModel.releaseInfo?.version?.withVersionPrefix()?.isolateLtr()
                        ).joinToString(" "),
                        message = failure.message,
                        icon = { MorpheDisc() },
                        details = failure.keys?.let { { KeyComparison(it) } }
                    )
                }

                UpdateContent.Changelog -> {
                    val entries = updateViewModel.changelogEntries.orEmpty()
                    ChangelogList(
                        entries = entries,
                        older = older,
                        badges = mapOf(BuildConfig.VERSION_NAME to ChangelogBadge.INSTALLED),
                        header = if (hasUpdate || isUpdateUnavailable) {
                            {
                                UpdateHead(
                                    updateViewModel = updateViewModel,
                                    newReleases = entries.take(updateViewModel.newReleaseCount),
                                    isUpdateUnavailable = isUpdateUnavailable
                                )
                            }
                        } else null
                    )
                }
            }
        }
    }

    // Internet check dialog
    if (updateViewModel.showInternetCheckDialog) {
        ConfirmDialog(
            title = stringResource(R.string.download_update_confirmation),
            message = stringResource(R.string.download_confirmation_metered),
            primaryText = stringResource(R.string.download),
            isPrimaryDestructive = false,
            onConfirm = {
                updateViewModel.showInternetCheckDialog = false
                updateViewModel.downloadUpdate(ignoreInternetCheck = true)
            },
            onDismiss = { updateViewModel.showInternetCheckDialog = false }
        )
    }
}

/** Heads the changelog with how the update is doing, over what it brings. */
@Composable
private fun UpdateHead(
    updateViewModel: UpdateViewModel,
    newReleases: List<ChangelogEntry>,
    isUpdateUnavailable: Boolean
) {
    Column {
        ListRowFold(visible = updateViewModel.state == UpdateViewModel.State.INSTALLING) {
            Notice(
                icon = MaterialSymbols.Rounded.Info,
                text = stringResource(R.string.installing_manager_update_hint),
                modifier = Modifier.padding(bottom = Defaults.SpaceLarge)
            )
        }

        if (isUpdateUnavailable) {
            Notice(
                icon = MaterialSymbols.Rounded.Hourglass_empty,
                text = stringResource(R.string.manager_update_not_ready),
                tone = SemanticTone.Warning
            )
        } else if (newReleases.isNotEmpty()) {
            ChangelogUpdateSummary(
                fromVersion = BuildConfig.VERSION_NAME,
                entries = newReleases
            )
        }
    }
}

@Composable
private fun MorpheDisc() = Surface(modifier = Modifier.fillMaxSize(), shape = CircleShape, color = Color.White) {
    MorpheLauncherLogo(modifier = Modifier.fillMaxSize())
}

/** The actions of the screen. The first one carries the update from the download to its end, and stays the same button. */
@Composable
private fun UpdateFooter(
    updateViewModel: UpdateViewModel,
    expectsUpdate: Boolean,
    hasChangelog: Boolean
) {
    val releaseInfo = updateViewModel.releaseInfo

    // Different keys fail every retry, so only a new install gets past them
    val afterFailure = listOfNotNull(
        ButtonAction(
            text = stringResource(R.string.retry),
            onClick = { updateViewModel.retryUpdate() },
            icon = MaterialSymbols.Rounded.Refresh
        ).takeIf { updateViewModel.failure?.keys == null }
    )

    val actions: List<ButtonAction> = when (updateViewModel.state) {
        UpdateViewModel.State.CAN_DOWNLOAD -> if (updateViewModel.failure != null) {
            afterFailure
        } else if (releaseInfo == null && !expectsUpdate) {
            // Opened for the changelog alone, the screen offers the download only once an update turns up
            emptyList()
        } else {
            val download = ButtonAction(
                text = stringResource(R.string.download),
                onClick = { updateViewModel.downloadUpdate() },
                icon = MaterialSymbols.Rounded.Download,
                // Nothing to download until the check resolves an actual release
                enabled = releaseInfo != null
            )
            // Offered once the check has settled on nothing, which is recoverable
            // on its own a moment later
            val checkAgain = ButtonAction(
                text = stringResource(R.string.retry),
                onClick = { updateViewModel.retryUpdateCheck() },
                icon = MaterialSymbols.Rounded.Refresh
            )
            listOfNotNull(
                download,
                checkAgain.takeIf { releaseInfo == null && !updateViewModel.isCheckingForUpdate }
            )
        }

        UpdateViewModel.State.DOWNLOADING -> {
            val waitingForNetwork by updateViewModel.waitingForNetwork.collectAsStateWithLifecycle()
            listOf(downloadingAction(updateViewModel.download, waitingForNetwork))
        }

        UpdateViewModel.State.CAN_INSTALL -> listOf(
            ButtonAction(
                text = stringResource(R.string.install),
                onClick = { updateViewModel.installUpdate() },
                icon = MaterialSymbols.Rounded.Install_mobile
            )
        )

        // The install itself runs in Android's hands, so there is only its progress to show
        UpdateViewModel.State.INSTALLING -> listOf(
            ButtonAction(
                text = stringResource(R.string.installing_ellipsis),
                onClick = {},
                icon = MaterialSymbols.Rounded.Install_mobile,
                progress = ButtonProgress(fraction = null)
            )
        )

        UpdateViewModel.State.FAILED -> afterFailure

        UpdateViewModel.State.SUCCESS -> listOf(
            ButtonAction(
                text = stringResource(R.string.update_completed),
                onClick = {},
                icon = MaterialSymbols.Rounded.Check,
                progress = ButtonProgress(fraction = 1f)
            )
        )
    }

    // The page of the update while there is one, else that of the newest release listed
    val pageUrl = releaseInfo?.pageUrl
        ?: updateViewModel.changelogEntries?.firstOrNull()?.version?.let { releasePageUrl(MANAGER_REPO_URL, it) }

    ChangelogFooter(actions = actions, hasChangelog = hasChangelog, pageUrl = pageUrl)
}

/** The download button while it fills up, labeled with how much has arrived. */
@Composable
private fun downloadingAction(download: UpdateDownload, waitingForNetwork: Boolean): ButtonAction {
    val locale = LocalConfiguration.current.locales[0]
    val percentFormat = remember(locale) { NumberFormat.getPercentInstance(locale) }
    val percent = download.fraction
        ?.takeIf { download.bytesTotal > 0L && !waitingForNetwork }
        ?.let(percentFormat::format)
    val arrived = updateDownloadText(download, waitingForNetwork)

    return ButtonAction(
        text = listOfNotNull(percent, arrived ?: stringResource(R.string.downloading_manager_update))
            .joinToString(" · "),
        onClick = {},
        icon = if (waitingForNetwork) MaterialSymbols.Rounded.Cloud_off else MaterialSymbols.Rounded.Download,
        progress = ButtonProgress(download.fraction)
    )
}

/**
 * How much of [download] has arrived, or null before anything has. A download held up by the
 * device being offline says so instead of a stalled size.
 */
@Composable
internal fun updateDownloadText(download: UpdateDownload, waitingForNetwork: Boolean): String? = when {
    waitingForNetwork -> stringResource(R.string.download_waiting_for_network)
    download.bytesTotal > 0L -> stringResource(
        R.string.manager_update_progress_size,
        formatMegabytes(download.bytesRead),
        formatMegabytes(download.bytesTotal)
    )
    download.bytesRead > 0L -> stringResource(
        R.string.manager_update_progress_downloaded,
        formatMegabytes(download.bytesRead)
    )
    else -> null
}
