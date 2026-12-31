/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.sources

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.morphe.manager.R
import app.morphe.manager.domain.bundles.RemotePatchBundle
import app.morphe.manager.ui.model.ChangelogRequest
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.ChangelogViewModel
import app.morphe.manager.ui.viewmodel.OlderNotesState
import app.morphe.manager.ui.viewmodel.SourceChangelog
import app.morphe.manager.ui.viewmodel.SourceNotesState
import app.morphe.manager.util.isolateLtr
import app.morphe.manager.util.normalizeVersion
import app.morphe.manager.util.withVersionPrefix
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.History
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * What is new in the sources of [request], narrowed to the app it names. A lone source heads its own
 * notes. Several share the page with a tab each, headed by the app, as the tabs name the sources.
 *
 * A source's notes are fetched once its tab is first opened, so one never looked at costs no request.
 */
@Composable
fun ChangelogScreen(
    request: ChangelogRequest,
    onBack: () -> Unit,
    viewModel: ChangelogViewModel = koinViewModel { parametersOf(request) }
) {
    val content = rememberSubject(viewModel.content, onMissing = onBack) { read ->
        read.takeIf { it.changelogs.isNotEmpty() }
    } ?: return PendingPage(onBack)
    val changelogs = content.changelogs
    val app = content.app?.takeIf { changelogs.size > 1 }

    // The notes hold on to the source as it was, while the header and the marks follow its updates
    val sourcesByUid = rememberSourcesByUid()
    fun sourceOf(changelog: SourceChangelog) =
        sourcesByUid[changelog.source.uid] as? RemotePatchBundle ?: changelog.source

    val pagerState = rememberSourcePagerState(changelogs.map { it.source.uid })
    LaunchedEffect(changelogs, pagerState.settledIndex) {
        changelogs.getOrNull(pagerState.settledIndex)?.start()
    }

    PageScaffold(
        header = {
            if (app != null) {
                PageHeader(
                    title = app.name,
                    subtitle = stringResource(R.string.whats_new),
                    icon = { modifier ->
                        AppIcon(
                            packageName = app.packageName,
                            storePackageName = app.storePackageName,
                            contentDescription = null,
                            modifier = modifier
                        )
                    },
                    onBack = onBack
                )
                SourceTabRow(pagerState, modifier = Modifier.padding(top = Defaults.SpaceSmall)) { index, selected, onClick ->
                    val source = sourceOf(changelogs[index])
                    SourceTab(
                        source = source,
                        name = source.displayTitle,
                        // The version the source is at, which its newest notes are for
                        detail = source.installedVersionSignature?.withVersionPrefix()?.isolateLtr().orEmpty(),
                        selected = selected,
                        onClick = onClick
                    )
                }
            } else {
                // Releases show only their versions, so the header names whose they are, and which
                // app they were narrowed to
                val changelog = changelogs.first()
                val source = sourceOf(changelog)
                PageHeader(
                    title = source.displayTitle,
                    subtitle = changelog.narrowedTo?.let { stringResource(R.string.changelog_for_app, it) }
                        ?: source.installedVersionSignature?.withVersionPrefix()?.isolateLtr(),
                    icon = { modifier -> BundleIcon(bundle = source, modifier = modifier) },
                    onBack = onBack
                )
            }
        },
        accentColor = if (app != null) {
            rememberAppColor(app.storePackageName)
        } else {
            rememberSourceHeaderColor(sourceOf(changelogs.first()))
        },
        // Answers for the page in view, as translating is about its notes alone
        footer = {
            val shown = changelogs.getOrNull(pagerState.openIndex)?.notes as? SourceNotesState.Loaded
            ChangelogFooter(hasChangelog = !shown?.entries.isNullOrEmpty(), pageUrl = shown?.latestPageUrl)
        }
    ) {
        SourcePager(state = pagerState, modifier = Modifier.fillMaxSize()) { index, listState, modifier ->
            val changelog = changelogs.getOrNull(index) ?: return@SourcePager
            SourceNotesPage(
                changelog = changelog,
                downloadedVersion = sourceOf(changelog).installedVersionSignature,
                listState = listState,
                modifier = modifier
            )
        }
    }
}

/** The notes of one source, or how reading them is doing. */
@Composable
private fun SourceNotesPage(
    changelog: SourceChangelog,
    downloadedVersion: String?,
    listState: LazyListState,
    modifier: Modifier = Modifier
) {
    AnimatedContent(
        targetState = changelog.notes,
        transitionSpec = Animations.fadeCrossfade(),
        modifier = modifier,
        label = "sourceNotes"
    ) { notes ->
        when (notes) {
            SourceNotesState.Loading -> ChangelogListLoading(
                modifier = Modifier.padding(LocalPageInsets.current.contentPadding)
            )

            is SourceNotesState.Failed -> ChangelogError(notes.error, onRetry = changelog::load)

            is SourceNotesState.Loaded -> {
                val older = changelog.olderReleases()
                // Releases with nothing for the app still leave its history below them to read
                if (notes.entries.isEmpty() && older.entries?.isEmpty() == true) {
                    EmptyState(
                        message = stringResource(R.string.changelog_empty),
                        icon = MaterialSymbols.Rounded.History,
                        modifier = Modifier.padding(LocalPageInsets.current.contentPadding)
                    )
                    return@AnimatedContent
                }

                // The release the app was patched with, the point its changes are counted from,
                // marked where it is listed and named over the history where it is not, as a dev
                // build or a release with no changes for the app is not
                val patchedVersion = changelog.sinceVersion
                val isPatchedListed = patchedVersion != null &&
                        (notes.entries + older.entries.orEmpty()).any {
                            it.version.normalizeVersion() == patchedVersion.normalizeVersion()
                        }
                ChangelogList(
                    entries = notes.entries,
                    older = older,
                    // The version a source holds is the one it patches with, nothing on the device
                    badges = buildMap {
                        patchedVersion?.let { put(it, ChangelogBadge.INSTALLED) }
                        downloadedVersion?.let { put(it, ChangelogBadge.DOWNLOADED) }
                    },
                    olderLabel = patchedVersion?.takeUnless { isPatchedListed }?.let {
                        stringResource(R.string.changelog_patched_with, it.withVersionPrefix().isolateLtr())
                    },
                    listState = listState,
                    showIndicators = false
                )
            }
        }
    }
}

/** The releases older than the ones shown, as the list offers to load them. */
private fun SourceChangelog.olderReleases(): OlderReleases {
    val older = olderNotes
    return OlderReleases(
        entries = (older as? OlderNotesState.Loaded)?.entries,
        isLoading = older is OlderNotesState.Loading,
        isFailed = older is OlderNotesState.Failed,
        onLoad = ::loadOlder
    )
}
