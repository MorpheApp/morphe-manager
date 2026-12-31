/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import app.morphe.manager.domain.bundles.BundledAppTarget
import app.morphe.manager.domain.bundles.installable
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.util.copyableVersion
import app.morphe.manager.util.getRelativeTimeString
import app.morphe.patcher.patch.AppTarget

/**
 * Versions in a card of their own for each source, tappable when [onVersionSelect] is given.
 * The selected entry gets a checkmark; each source's recommended version is labeled.
 * Experimental versions are always labeled regardless of selection state.
 * Versions whose [AppTarget.minSdk] exceeds the current device SDK are shown greyed-out
 * and cannot be selected.
 *
 * @param title Heads the card of a lone source in place of the source itself.
 */
@Composable
internal fun SourceVersionListCard(
    modifier: Modifier = Modifier,
    versions: List<BundledAppTarget>,
    selectedVersion: BundledAppTarget? = null,
    onVersionSelect: ((BundledAppTarget) -> Unit)? = null,
    title: String? = null,
    icon: ImageVector? = null,
    incompatibleSdkVersions: Set<String> = emptySet(),
    savedVersion: String? = null,
    installedVersion: String? = null
) {
    if (versions.isEmpty()) return

    val sections = remember(versions) { versions.groupBy { it.bundleUid } }
    val hasMultipleBundles = sections.size > 1
    val loneSourceTitle = title.takeUnless { hasMultipleBundles }

    // The version each source stands behind, experimental ones aside: a source does not
    // recommend a version it marks experimental, whatever the toggle promotes above it
    val recommendedByBundle = remember(sections) {
        sections.mapValues { [_, section] ->
            section.installable().firstOrNull { !it.target.isExperimental }?.target?.version
        }
    }
    val sourcesByUid = rememberSourcesByUid()
    val anyString = stringResource(R.string.any_version)
    val selectedLabel = stringResource(R.string.home_selected_version)
    val copyToClipboard = rememberCopyToClipboard(stringResource(R.string.home_version_copied))

    // A card of its own for each source, headed by it and edged in its color, as the patch list
    // blocks out its sources. A lone source is named too, as nothing else on the page tells it
    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onVersionSelect != null) Modifier.selectableGroup() else Modifier),
        verticalArrangement = Arrangement.spacedBy(Defaults.SpaceMedium)
    ) {
        sections.forEach { [bundleUid, section] ->
            key(bundleUid) {
                val source = sourcesByUid[bundleUid]
                val sourceColor = source?.let { rememberBundleAccent(it) }
                // Shared by the edge and the header band
                val edgeColor = usableAppAccent(sourceColor).takeIf { loneSourceTitle == null }

                VersionPanel(
                    border = if (edgeColor != null) {
                        CardBorder.of(appAccentBorder(sourceColor))
                    } else {
                        CardBorder.neutral
                    },
                    header = {
                        if (loneSourceTitle != null) {
                            // Neutral edge, so a neutral header band
                            CardHeader(title = loneSourceTitle, accentColor = null, icon = icon)
                        } else {
                            // A version picked here picks its source too, so the sources are told
                            // apart by more than their names
                            val first = section.first()
                            CardHeader(
                                title = first.bundleName,
                                description = listOfNotNull(
                                    pluralStringResource(R.plurals.patch_count, first.patchCount, first.patchCount.toString()),
                                    source?.releasedAt?.let(::getRelativeTimeString)
                                ).joinToString(" • "),
                                accentColor = edgeColor,
                                leading = source?.let {
                                    { BundleIcon(bundle = it, modifier = Modifier.size(24.dp)) }
                                }
                            )
                        }
                    }
                ) {
                    section.forEachIndexed { index, bundled ->
                        val target = bundled.target
                        val versionString = target.version ?: anyString
                        val isIncompatibleSdk = target.version != null && target.version in incompatibleSdkVersions
                        // Sources share versions, so the pick is matched by its source too
                        val isSelected = !isIncompatibleSdk && target.version != null &&
                                selectedVersion?.bundleUid == bundleUid &&
                                target.version == selectedVersion.target.version
                        val isRecommended = !isIncompatibleSdk && target.version != null &&
                                target.version == recommendedByBundle[bundleUid]
                        val tags = versionTagsOf(
                            requiresAndroidSdk = target.minSdk.takeIf { isIncompatibleSdk },
                            isIncompatible = isIncompatibleSdk && target.minSdk == null,
                            isExperimental = target.isExperimental,
                            isRecommended = isRecommended,
                            isSaved = target.version != null && target.version == savedVersion,
                            isInstalled = target.version != null && target.version == installedVersion
                        )
                        val rowContentDescription = buildString {
                            append(versionString)
                            tags.labels().forEach { append(", $it") }
                            if (isSelected) append(", $selectedLabel")
                            target.description?.let { append(", $it") }
                            if (hasMultipleBundles) append(", ${bundled.bundleName}")
                        }

                        VersionRow(
                            version = versionString,
                            tags = tags,
                            buildCode = bundled.buildCodes?.firstOrNull()?.toLong(),
                            onCopy = copyToClipboard.takeIf { onVersionSelect == null && target.version != null },
                            description = target.description,
                            // A list only read keeps no room for a check, and bolds the
                            // recommended version instead of the pick
                            selected = isSelected.takeIf { onVersionSelect != null },
                            enabled = !isIncompatibleSdk,
                            emphasized = if (onVersionSelect != null) isSelected else isRecommended,
                            onClick = onVersionSelect?.let { select -> { select(bundled) } },
                            contentDescription = rowContentDescription
                        )
                        if (index < section.lastIndex) {
                            SettingsDivider()
                        }
                    }
                }
            }
        }
    }
}

/**
 * A lone version only read rather than picked, in a [VersionPanel] with an optional [title].
 * A null [version] stands for any version, which has nothing to copy.
 */
@Composable
internal fun VersionCard(
    version: String?,
    tags: List<VersionTag>,
    modifier: Modifier = Modifier,
    buildCode: Long? = null,
    title: String? = null,
    icon: ImageVector? = null
) {
    val copyToClipboard = rememberCopyToClipboard(stringResource(R.string.home_version_copied))

    VersionPanel(
        modifier = modifier,
        // Neutral edge, so a neutral header band
        header = title?.let { { CardHeader(title = it, accentColor = null, icon = icon) } }
    ) {
        VersionRow(
            version = version ?: stringResource(R.string.any_version),
            tags = tags,
            buildCode = buildCode,
            onCopy = copyToClipboard.takeIf { version != null },
            emphasized = true
        )
    }
}

/** Build code of [version] as the first source naming it declares it. Null when it declares none. */
internal fun List<BundledAppTarget>.buildCodeOf(version: String?): Long? =
    version?.let { firstOrNull { entry -> entry.target.version == it }?.buildCodes?.firstOrNull()?.toLong() }

/** Shape of a [VersionPanel], which its rows are pressed and focused on too, so either fits its corners. */
private val VersionPanelShape = RoundedCornerShape(Defaults.CornerLarge)

/**
 * A card holding versions, one [VersionRow] after another, neutral or edged in its source's color.
 * [header] is usually a [CardHeader].
 */
@Composable
private fun VersionPanel(
    modifier: Modifier = Modifier,
    border: BorderStroke? = CardBorder.neutral,
    header: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = VersionPanelShape,
        color = MaterialTheme.colorScheme.surfaceColorAtElevation(2.dp),
        tonalElevation = 1.dp,
        border = border
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            header?.invoke()
            content()
        }
    }
}

/**
 * One version of a [VersionPanel]: the version, its build and description, and its tags. A lone
 * badge sits beside the version, where most rows carry theirs, and several go on a line of their
 * own under it, since beside it, they would squeeze the version out of sight. The build and the
 * APKs on hand, see [isOnHand], are no badges but one quiet line under the version.
 *
 * @param selected Whether it is the pick, for a list picked from, which checks it in the app's
 *   color. Null for a list only read, which keeps no room for a check.
 * @param onCopy Copies the version and build of a row that is no pick, for a list read to search a
 *   website by. Ignored by a row that is picked from, where a press is the pick.
 * @param emphasized Sets the version in bold, as the pick or the recommended one is.
 * @param contentDescription What a screen reader announces the row as, in place of its texts.
 */
@Composable
private fun VersionRow(
    version: String,
    tags: List<VersionTag>,
    modifier: Modifier = Modifier,
    buildCode: Long? = null,
    description: String? = null,
    selected: Boolean? = null,
    onCopy: ((String) -> Unit)? = null,
    enabled: Boolean = true,
    emphasized: Boolean = selected == true,
    onClick: (() -> Unit)? = null,
    contentDescription: String? = null
) {
    val [onHandTags, badgeTags] = tags.partition { it.isOnHand }
    val copyLabel = stringResource(R.string.home_version_copy)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (selected != null && onClick != null && enabled) {
                    Modifier.shapedSelectable(VersionPanelShape, selected = selected, role = Role.RadioButton, onClick = onClick)
                } else if (onCopy != null && onClick == null && enabled) {
                    Modifier.shapedClickable(
                        VersionPanelShape,
                        onClickLabel = copyLabel,
                        onClick = { onCopy(copyableVersion(version, buildCode)) }
                    )
                } else Modifier
            )
            .then(if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription } else Modifier)
            .padding(horizontal = Defaults.SpaceLarge, vertical = Defaults.SpaceMedium),
        horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceMedium),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // The app's own round check, in its color, as the other pickers mark their pick
        if (selected != null) {
            SelectionCheckIndicator(
                state = ToggleableState(selected),
                enabled = enabled
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .then(if (enabled) Modifier else Modifier.alpha(Defaults.DISABLED_ALPHA)),
            verticalArrangement = Arrangement.spacedBy(Defaults.SpaceExtraSmall)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = version,
                    style = MaterialTheme.typography.bodyLarge,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = if (emphasized) FontWeight.Bold else FontWeight.Normal,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    modifier = Modifier
                        .weight(1f)
                        .marquee()
                )
                if (badgeTags.size == 1) VersionTagBadge(badgeTags.single())
            }
            if (buildCode != null || onHandTags.isNotEmpty()) {
                VersionDetailsLine(buildCode = buildCode, onHandTags = onHandTags)
            }
            if (badgeTags.size > 1) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall),
                    verticalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)
                ) {
                    badgeTags.forEach { VersionTagBadge(it) }
                }
            }
            if (description != null) {
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * A version's build and the APKs on hand at it, parted by dots in the secondary text color. Only the
 * build number is set in monospace, lining up with the version above it, and its label reads as text.
 */
@Composable
private fun VersionDetailsLine(buildCode: Long?, onHandTags: List<VersionTag>) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val buildText = buildCode?.let { stringResource(R.string.home_dialog_unsupported_version_build, it) }
    val buildLabel = remember(buildText, buildCode) {
        buildText?.let { text ->
            buildAnnotatedString {
                append(text)
                val number = buildCode.toString()
                val start = text.indexOf(number)
                if (start >= 0) {
                    addStyle(SpanStyle(fontFamily = FontFamily.Monospace), start, start + number.length)
                }
            }
        }
    }

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        itemVerticalAlignment = Alignment.CenterVertically
    ) {
        buildLabel?.let {
            Text(text = it, style = MaterialTheme.typography.bodySmall, color = color)
        }
        onHandTags.forEachIndexed { index, tag ->
            if (index > 0 || buildLabel != null) {
                Text(text = "·", style = MaterialTheme.typography.bodySmall, color = color)
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceExtraSmall),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = tag.icon,
                    contentDescription = null,
                    tint = color,
                    modifier = Modifier.size(14.dp)
                )
                Text(text = tag.label(), style = MaterialTheme.typography.bodySmall, color = color)
            }
        }
    }
}
