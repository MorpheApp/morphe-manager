/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.settings.appearance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.domain.bundles.PatchBundleSource
import app.morphe.manager.patcher.patch.BundleAppMetadata
import app.morphe.manager.ui.screen.home.AppCardContent
import app.morphe.manager.ui.screen.home.AppCardLayout
import app.morphe.manager.ui.screen.home.AppCardLine
import app.morphe.manager.ui.screen.home.AppCardUpdateButton
import app.morphe.manager.ui.screen.home.AppStateIcons
import app.morphe.manager.ui.screen.shared.Defaults
import app.morphe.manager.ui.screen.shared.rememberAppMetadata
import app.morphe.manager.ui.screen.shared.rememberSourcesByUid
import app.morphe.manager.ui.screen.sources.BundleManagementCard
import app.morphe.manager.ui.screen.sources.SourceCardActions
import app.morphe.manager.ui.screen.sources.SourceCardInfo
import app.morphe.manager.ui.theme.AppCardColorDefaults
import app.morphe.manager.ui.theme.gradientColors
import app.morphe.manager.ui.viewmodel.SourceAppCount
import app.morphe.manager.util.KnownApps

/** An app's and a source's card in the colors picked for them, as their lists show them. */
@Composable
internal fun PreviewCards(modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)) {
        PreviewAppCard(rememberPreviewApp())
        PreviewSourceCard()
    }
}

/**
 * App the preview card stands for: YouTube where a source colors it, otherwise the first app a
 * source does. The home screen opens each card on its app's color, so a preview without one would
 * not show what [app.morphe.manager.domain.manager.AppCardColorMode.DEFAULT] looks like.
 */
@Composable
internal fun rememberPreviewApp(): BundleAppMetadata? {
    val metadata = rememberAppMetadata()
    return remember(metadata) {
        metadata[KnownApps.YOUTUBE]?.takeIf { it.gradientColors != null }
            ?: metadata.values.firstOrNull { it.gradientColors != null }
    }
}

/**
 * A home screen card for [app], drawn by the same layout as the real ones so a preview of the
 * appearance settings matches the home screen exactly. It shows a build with an update waiting,
 * which wears the card colors and the action a card offers. It stands for no app the user can open
 * from here, so the preview holding it lays it out of reach, see
 * [app.morphe.manager.ui.screen.shared.DisplayOnly].
 *
 * @param app App the card stands for, or null to show Morphe.
 */
@Composable
internal fun PreviewAppCard(app: BundleAppMetadata?) {
    val displayName = app?.displayName ?: stringResource(R.string.app_name)
    AppCardLayout(
        // What its bundle declares, which the card's color mode builds on
        gradientColors = app?.gradientColors ?: AppCardColorDefaults.defaultGradientColors,
        onClick = {},
        trailing = { AppCardUpdateButton(appName = displayName, onClick = {}) }
    ) {
        AppCardContent(
            packageName = app?.packageName,
            packageInfo = null,
            displayName = displayName,
            subtitle = AppCardLine(
                text = stringResource(R.string.home_app_status_newer_patches),
                icon = AppStateIcons.NewerPatches,
                emphasized = true
            )
        )
    }
}

/**
 * A card of the sources page for the first source in working order, as [PreviewAppCard] is one of
 * the home screen. Left out while there is no such source.
 */
@Composable
private fun PreviewSourceCard() {
    val sources = rememberSourcesByUid()
    val source = remember(sources) {
        sources.values.firstOrNull { it.enabled && it.state is PatchBundleSource.State.Available }
    } ?: return
    BundleManagementCard(
        bundle = source,
        info = PreviewSourceInfo,
        actions = PreviewSourceActions,
        expanded = false,
        onHeaderClick = null
    )
}

private val PreviewSourceInfo = SourceCardInfo(
    patchCount = 0,
    searchMatches = null,
    appCount = SourceAppCount.NONE,
    isUpdating = false,
    metadataFetchError = null,
    blockedInfo = null,
    useExperimentalVersions = false
)

private val PreviewSourceActions = SourceCardActions(
    onPatchesClick = {},
    onAppsClick = {},
    onVersionClick = {},
    onOutdatedManagerClick = {},
    onReviewSigningKey = {},
    onChangeLink = null,
    onOpenInBrowser = {},
    onReportIssue = {},
    onShare = null,
    onExport = null,
    onPrereleasesToggle = null,
    onExperimentalVersionsToggle = null,
    onDisable = {},
    onUpdate = {},
    onRename = {},
    onDelete = {}
)
