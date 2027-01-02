/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import app.morphe.manager.domain.bundles.BundleUpdatePhase
import app.morphe.manager.domain.bundles.BundleUpdateProgress
import app.morphe.manager.domain.bundles.PatchBundleSource
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.BundleUpdateStatus
import app.morphe.manager.ui.viewmodel.UpdateViewModel
import app.morphe.manager.util.formatMegabytes
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*

private val StatusLeadingSize = 44.dp

/** Joins the parts of a [StatusCard]'s subtitle, a name and the details about it. */
private const val DETAIL_SEPARATOR = " · "

/**
 * Card of one alert in the notification strip: [leading] beside its [title] over a [subtitle],
 * with an optional [badge], and a chevron when a tap opens more. Laid on the app's own card
 * surface, lightly tinted with [tone], and lifted just enough to stand apart from what it floats over.
 */
@Composable
internal fun StatusCard(
    tone: SemanticTone,
    title: String,
    subtitle: String,
    leading: @Composable () -> Unit,
    badge: String? = null,
    badgeKey: (String) -> Any? = { it },
    onClick: (() -> Unit)? = null
) {
    val neutral = tone == SemanticTone.Neutral
    val containerColor by animateColorAsState(
        targetValue = statusContainerColor(tone),
        animationSpec = tween(Defaults.ANIMATION_DURATION),
        label = "statusCardContainer"
    )
    val borderColor by animateColorAsState(
        targetValue = statusBorderColor(tone),
        animationSpec = tween(Defaults.ANIMATION_DURATION),
        label = "statusCardBorder"
    )
    val shape = RoundedCornerShape(Defaults.CornerLarge)

    Surface(
        onClick = onClick ?: {},
        enabled = onClick != null,
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = Color.Transparent,
        border = glassBorder(CardBorder.of(borderColor)),
        shadowElevation = 2.dp
    ) {
        Row(
            modifier = Modifier
                .glassFill(containerColor, shape, density = GlassDensity.OVERLAY)
                .animateContentSize()
                .padding(Defaults.SpaceLarge),
            horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceMedium),
            verticalAlignment = Alignment.CenterVertically
        ) {
            leading()

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                CrossfadeText(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (subtitle.isNotEmpty()) {
                    // Eased from one text to the next, but keyed by what comes before its details,
                    // so the figures of a running update tick over in place
                    AnimatedContent(
                        targetState = subtitle,
                        transitionSpec = Animations.fadeCrossfade(200),
                        contentKey = { it.substringBefore(DETAIL_SEPARATOR) },
                        label = "statusCardSubtitle"
                    ) { text ->
                        Text(
                            text = text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (badge != null) {
                CounterBadge(
                    text = badge,
                    tone = if (neutral) SemanticTone.Primary else tone,
                    contentKey = badgeKey
                )
            }
            if (onClick != null) {
                ForwardChevronIcon(size = 18.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Fill of a [StatusCard] in [tone]: the app's card surface, lightly tinted unless neutral. */
@Composable
private fun statusContainerColor(tone: SemanticTone): Color {
    val surface = MaterialTheme.colorScheme.surfaceColorAtElevation(3.dp)
    return if (tone == SemanticTone.Neutral) surface else tone.container.copy(alpha = 0.35f).compositeOver(surface)
}

@Composable
private fun statusBorderColor(tone: SemanticTone): Color =
    if (tone == SemanticTone.Neutral) MaterialTheme.colorScheme.outlineVariant else tone.accent.copy(alpha = 0.35f)

/** Leading icon of a [StatusCard] whose work is done, on a disc in [tone]. */
@Composable
internal fun StatusDisc(icon: ImageVector, tone: SemanticTone) {
    StatusCircleIcon(
        icon = icon,
        containerColor = tone.container,
        contentColor = tone.content,
        size = StatusLeadingSize
    )
}

/**
 * Leading of a [StatusCard] whose work is still running: [content] inside a ring filling with
 * [progress], or spinning while there is no share to show yet.
 */
@Composable
internal fun ProgressRing(progress: Float?, content: @Composable () -> Unit) {
    // Eased, since the share arrives in steps. A spring keeps pace where a tween restarts slow
    val animated by animateFloatAsState(
        targetValue = progress ?: 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = 0.001f),
        label = "statusRingProgress"
    )

    Box(
        modifier = Modifier.size(StatusLeadingSize),
        contentAlignment = Alignment.Center
    ) {
        WavyProgressRing(
            progress = progress?.let { { animated } },
            wavelength = 10.dp,
            accentColor = null,
            strokeWidth = 3.5.dp,
            modifier = Modifier.matchParentSize()
        )
        content()
    }
}

/** Icon inside a [ProgressRing], small enough to leave the ring clear. */
@Composable
internal fun RingIcon(icon: ImageVector) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        modifier = Modifier.size(20.dp),
        tint = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

/** The card of an available manager update, which follows the update while its screen is closed. */
@Composable
internal fun ManagerUpdateCard(update: ManagerUpdateAlertState) {
    val download = update.download().takeIf { update.stage == UpdateViewModel.State.DOWNLOADING }
    val installing = update.stage == UpdateViewModel.State.INSTALLING
    val tone = if (update.failed) SemanticTone.Error else SemanticTone.Primary

    StatusCard(
        tone = tone,
        title = stringResource(
            when {
                update.failed -> R.string.home_update_error
                download != null -> R.string.downloading_manager_update
                installing -> R.string.installing_manager_update
                else -> R.string.home_update_available
            }
        ),
        subtitle = when {
            update.failed -> stringResource(R.string.home_manager_update_failed_subtitle)
            download != null -> listOfNotNull(
                stringResource(R.string.app_name),
                updateDownloadText(download, update.waitingForNetwork)
            ).joinToString(DETAIL_SEPARATOR)
            installing -> stringResource(R.string.installing_manager_update_hint)
            update.stage == UpdateViewModel.State.CAN_INSTALL -> stringResource(R.string.home_update_available_subtitle)
            else -> stringResource(R.string.home_whats_new_subtitle)
        },
        badge = download?.fraction?.let {
            stringResource(R.string.patcher_percentage, (it * 100).toInt().toString())
        },
        // The percentage ticks over in place
        badgeKey = {},
        onClick = update.alert.onShow,
        leading = {
            Crossfade(targetState = download != null || installing, label = "managerUpdateLeading") { running ->
                if (running) {
                    ProgressRing(progress = download?.fraction) { RingIcon(MaterialSymbols.Rounded.Update) }
                } else {
                    StatusDisc(
                        icon = if (update.failed) MaterialSymbols.Rounded.Warning else MaterialSymbols.Rounded.Update,
                        tone = tone
                    )
                }
            }
        }
    )
}

private val BundleUpdateStatus.tone: SemanticTone
    get() = when (this) {
        BundleUpdateStatus.Updating -> SemanticTone.Neutral
        BundleUpdateStatus.Success -> SemanticTone.Success
        BundleUpdateStatus.Incomplete -> SemanticTone.Warning
        BundleUpdateStatus.Offline, BundleUpdateStatus.Error -> SemanticTone.Error
    }

/** The card of the bundle update, from its progress while it runs to how it ended. */
@Composable
internal fun BundleUpdateCard(
    status: BundleUpdateStatus,
    progress: () -> BundleUpdateProgress?,
    waitingForNetwork: Boolean
) {
    val progress = progress()
    val sourcesByUid = rememberSourcesByUid()

    val downloadFraction = progress?.bytesTotal
        ?.takeIf { it > 0L }
        ?.let { progress.bytesRead.toFloat() / it }
    val isDownloading = progress?.phase == BundleUpdatePhase.Downloading &&
            downloadFraction != null && downloadFraction > 0f
    val countFraction = progress
        ?.takeIf { it.total > 1 && it.completed > 0 }
        ?.let { it.completed.toFloat() / it.total }
    // Null until there is a share to show, which spins the ring rather than parking it at zero
    val ringProgress = if (isDownloading) downloadFraction else countFraction

    val title = stringResource(
        when (status) {
            BundleUpdateStatus.Updating -> R.string.home_updating_sources
            BundleUpdateStatus.Success -> R.string.home_update_success
            BundleUpdateStatus.Incomplete -> R.string.home_update_incomplete
            BundleUpdateStatus.Offline, BundleUpdateStatus.Error -> R.string.home_update_error
        }
    )

    // One line names the source at work and how much of it has arrived, while the badge carries
    // how far along the whole update is: its share, or how many sources are done when several run
    val activeName = progress?.activeNames?.firstOrNull()
    // A download held up by the device being offline says so instead of a stalled size
    val arrived = if (waitingForNetwork) {
        stringResource(R.string.download_waiting_for_network)
    } else progress?.takeIf { isDownloading }?.let {
        stringResource(
            R.string.manager_update_progress_size,
            formatMegabytes(it.bytesRead),
            formatMegabytes(it.bytesTotal ?: 0L)
        )
    }
    val failed = progress?.failed?.takeIf { it > 0 }
    val subtitle = when (status) {
        BundleUpdateStatus.Updating -> listOfNotNull(activeName, arrived).joinToString(DETAIL_SEPARATOR)
        BundleUpdateStatus.Success -> stringResource(R.string.home_update_success_subtitle)
        BundleUpdateStatus.Offline -> stringResource(R.string.no_network_toast)
        BundleUpdateStatus.Incomplete, BundleUpdateStatus.Error -> failed?.let {
            pluralStringResource(R.plurals.home_update_failed_sources, it, it.toString())
        } ?: stringResource(R.string.home_update_error_subtitle)
    }
    val badge = when {
        status != BundleUpdateStatus.Updating || progress == null -> null
        progress.total > 1 -> stringResource(
            R.string.progress_count,
            progress.completed.toString(),
            progress.total.toString()
        )
        isDownloading -> stringResource(R.string.patcher_percentage, (downloadFraction * 100).toInt().toString())
        else -> null
    }
    // The source at work, by its own picture once it has one. One not downloaded yet, or that failed
    // the last time, is only being fetched, which the ring's own glyph says rather than a warning
    val activeSource = progress?.activeUids?.firstOrNull()?.let(sourcesByUid::get)
        ?.takeIf { it.state is PatchBundleSource.State.Available }

    // A download's percentage ticks over in place, while the count of sources slides to the next
    val countsSources = progress != null && progress.total > 1

    StatusCard(
        tone = status.tone,
        title = title,
        subtitle = subtitle,
        badge = badge,
        badgeKey = { if (countsSources) it else Unit },
        leading = {
            Crossfade(targetState = status, label = "bundleUpdateLeading") { shown ->
                when (shown) {
                    BundleUpdateStatus.Updating -> ProgressRing(progress = ringProgress) {
                        if (activeSource != null) {
                            BundleIcon(bundle = activeSource, modifier = Modifier.size(24.dp))
                        } else {
                            RingIcon(MaterialSymbols.Rounded.Sync)
                        }
                    }
                    BundleUpdateStatus.Success -> StatusDisc(MaterialSymbols.Rounded.Check, SemanticTone.Success)
                    BundleUpdateStatus.Incomplete -> StatusDisc(MaterialSymbols.Rounded.Warning, SemanticTone.Warning)
                    BundleUpdateStatus.Offline -> StatusDisc(MaterialSymbols.Rounded.Cloud_off, SemanticTone.Error)
                    BundleUpdateStatus.Error -> StatusDisc(MaterialSymbols.Rounded.Warning, SemanticTone.Error)
                }
            }
        }
    )
}
