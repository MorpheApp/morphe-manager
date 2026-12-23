/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.sources

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.R
import app.morphe.manager.domain.bundles.PatchBundleSource
import app.morphe.manager.domain.bundles.RemotePatchBundle
import app.morphe.manager.domain.repository.PatchBundleRepository
import app.morphe.manager.domain.repository.PatchBundleRepository.RemoteUrlCheck
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.patcher.patch.appIconColorOf
import app.morphe.manager.ui.model.AppChangelogRequest
import app.morphe.manager.ui.model.BundleChangelogRequest
import app.morphe.manager.ui.screen.home.*
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.theme.AppCardColorDefaults
import app.morphe.manager.ui.theme.gradientColors
import app.morphe.manager.ui.viewmodel.SourceAppsViewModel
import app.morphe.manager.ui.viewmodel.SourcePatches
import app.morphe.manager.util.*
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

/**
 * Asks before a source takes a release that is not signed by the key it trusts.
 *
 * @param trustedKey Fingerprint of the key the source trusts.
 * @param newKey Fingerprint of the key the release is signed with, or null if it is not signed.
 */
@Composable
fun DialogHostScope.SigningKeyTrustDialog(
    bundle: PatchBundleSource,
    trustedKey: String?,
    newKey: String?,
    onTrust: () -> Unit,
    onDismiss: () -> Unit
) {
    AppDialog(
        onDismissRequest = onDismiss,
        accentColor = rememberSourceHeaderColor(bundle),
        title = stringResource(R.string.sources_signing_key_trust_title),
        description = stringResource(
            if (newKey != null) R.string.sources_signing_key_trust_message
            else R.string.sources_signing_key_trust_message_unsigned
        ),
        footer = {
            AppDialogButtonRow(
                primaryText = stringResource(R.string.trust),
                onPrimaryClick = onTrust,
                isPrimaryDestructive = true,
                secondaryText = stringResource(android.R.string.cancel),
                onSecondaryClick = onDismiss
            )
        }
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Defaults.SpaceLarge),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            ConfirmSubject(name = bundle.displayTitle) { modifier ->
                BundleIcon(bundle = bundle, modifier = modifier)
            }

            // The two are read against each other, so the tone carries which is which
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(Defaults.SpaceMedium)
            ) {
                trustedKey?.let {
                    MonospaceValuePanel(
                        value = it,
                        label = stringResource(R.string.sources_signing_key_trusted),
                        tone = SemanticTone.Success,
                        textAlign = TextAlign.Center
                    )
                }
                newKey?.let {
                    MonospaceValuePanel(
                        value = it,
                        label = stringResource(R.string.sources_signing_key_new),
                        tone = SemanticTone.Error,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

/**
 * Dialog for renaming a bundle.
 */
@Composable
fun DialogHostScope.RenameBundleDialog(
    initialValue: String,
    onDismissRequest: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var textValue by remember { mutableStateOf(initialValue) }

    // Left empty, the source goes back to its own name
    TextInputDialog(
        title = stringResource(R.string.sources_dialog_display_name),
        description = stringResource(R.string.sources_dialog_rename),
        value = textValue,
        onValueChange = { textValue = it },
        placeholder = stringResource(R.string.patch_option_enter_value),
        leadingIcon = MaterialSymbols.Rounded.Edit,
        confirmText = stringResource(R.string.rename),
        confirmEnabled = true,
        onConfirm = { onConfirm(textValue) },
        onDismiss = onDismissRequest
    )
}

/**
 * Dialog for changing the link a source downloads from, checked as it is typed the way adding a
 * source checks it, see [PatchBundleRepository.changeRemoteLink].
 */
@Composable
fun DialogHostScope.ChangeSourceLinkDialog(
    initialValue: String,
    onCheckUrl: (String) -> RemoteUrlCheck,
    onDismissRequest: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var textValue by remember { mutableStateOf(initialValue) }
    val check = remember(textValue) { textValue.trim().takeIf { it.isNotEmpty() }?.let(onCheckUrl) }

    TextInputDialog(
        title = stringResource(R.string.sources_dialog_remote_url),
        description = stringResource(R.string.sources_dialog_change_url),
        value = textValue,
        onValueChange = { textValue = it },
        placeholder = REMOTE_URL_PLACEHOLDER,
        leadingIcon = MaterialSymbols.Rounded.Link,
        isError = check is RemoteUrlCheck.Rejected,
        keyboardOptions = RemoteUrlKeyboardOptions,
        confirmText = stringResource(R.string.save),
        confirmEnabled = check is RemoteUrlCheck.Accepted,
        onConfirm = { onConfirm(textValue.trim()) },
        onDismiss = onDismissRequest,
        supporting = { RemoteUrlCheckHint(check = check, showHint = false) }
    )
}

/**
 * Dialog listing the patches of a source, one block per app they patch and the universal ones last.
 *
 * @param initialQuery Query to open filtered by, carried over from the search that found the source.
 * @param initialApp Package of the app whose block the list opens on, the whole source where null.
 */
@Composable
fun DialogHostScope.BundlePatchesDialog(
    onDismissRequest: () -> Unit,
    src: PatchBundleSource,
    initialQuery: String = "",
    initialApp: String? = null,
    viewModel: SourceAppsViewModel = koinViewModel()
) {
    val messages = koinInject<UserMessages>()
    val patches by remember(src.uid) { viewModel.sourcePatches(src.uid) }.collectAsStateWithLifecycle(null)
    val patchCount = patches?.count ?: 0

    val universalTitle = stringResource(R.string.expert_mode_universal_patches)
    val sections = remember(patches, universalTitle) { patches?.let { patchSections(it, universalTitle) }.orEmpty() }
    val appCount = patches?.byApp?.size ?: 0
    val expertBadgeTooltip = stringResource(
        R.string.sources_patch_expert_badge_tooltip,
        settingsPath(R.string.settings_advanced_expert_mode)
    )

    PatchListDialog(
        icon = { modifier -> BundleIcon(bundle = src, modifier = modifier) },
        title = src.displayTitle,
        subtitle = listOfNotNull(
            pluralStringResource(R.plurals.patch_count, patchCount, patchCount.toString()),
            pluralStringResource(R.plurals.home_category_app_count, appCount, appCount.toString())
                .takeIf { appCount > 1 }
        ).joinToString(" · "),
        sections = sections,
        isLoading = patchCount == 0,
        saveStateKey = "bundle_${src.uid}",
        onDismiss = onDismissRequest,
        initialQuery = initialQuery,
        initialSection = initialApp,
        accentColor = rememberSourceHeaderColor(src),
        // The list is reachable while the source is off, so it says so up front rather than
        // reading as patches that are ready to be applied
        notice = if (src.enabled) null else {
            {
                Notice(
                    text = stringResource(R.string.sources_patches_source_disabled_hint),
                    icon = MaterialSymbols.Rounded.Visibility_off,
                    tone = SemanticTone.Warning,
                    density = NoticeDensity.Compact
                )
            }
        },
        onExpertBadgeClick = { messages.show(expertBadgeTooltip) }
    )
}

/** [patches] as the list's blocks, the universal ones last under [universalTitle]. */
private fun patchSections(patches: SourcePatches, universalTitle: String): List<PatchListSection> =
    buildList {
        patches.byApp.forEach { (app, appPatches) ->
            val packageName = app.packageName ?: return@forEach
            add(
                PatchListSection(
                    key = packageName,
                    title = app.displayName ?: packageName,
                    patches = appPatches,
                    packageName = packageName,
                    // Tinted after the app's own icon, so each block reads as that app at a glance
                    accentColor = app.appIconColor?.let(::appIconColorOf),
                    icon = { modifier ->
                        AppIcon(packageName = packageName, contentDescription = null, modifier = modifier)
                    }
                )
            )
        }
        val universal = patches.universal
        if (universal.isNotEmpty()) {
            add(
                PatchListSection(
                    key = UNIVERSAL_GROUP_KEY,
                    title = universalTitle,
                    patches = universal,
                    packageName = null,
                    icon = { modifier ->
                        Icon(
                            imageVector = MaterialSymbols.Rounded.Public,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = modifier
                        )
                    }
                )
            )
        }
    }

/**
 * Hosts [BundleChangelogDialog] for the source a [request] names, so every entry point opens
 * it the same way. A missing source, deleted under an open dialog included, shows nothing.
 */
@Composable
fun BundleChangelogHost(
    request: BundleChangelogRequest?,
    sources: List<PatchBundleSource>,
    onDismissRequest: () -> Unit
) {
    val shown = request?.let {
        sources.filterIsInstance<RemotePatchBundle>().find { it.uid == request.bundleUid }?.let { request to it }
    }
    DialogHost(target = shown) { (request, bundle) ->
        // The notes are read against the version installed when the dialog opened, so only another
        // request starts the fetch over: an update landing underneath must not reset it
        key(request) {
            BundleChangelogDialog(
                src = bundle,
                onDismissRequest = onDismissRequest,
                sinceVersion = request.sinceVersion,
                subject = request.subject
            )
        }
    }
}

/**
 * Hosts the changelogs of an [AppChangelogRequest]. A lone source opens as [BundleChangelogHost]
 * opens it, several share one dialog with a tab each. A source deleted under an open dialog drops
 * out of it, and the last one going closes it.
 */
@Composable
fun AppChangelogHost(
    request: AppChangelogRequest?,
    sources: List<PatchBundleSource>,
    onDismissRequest: () -> Unit
) {
    val shown = request?.let {
        val remote = sources.filterIsInstance<RemotePatchBundle>().associateBy { it.uid }
        request.sources
            .mapNotNull { page -> remote[page.bundleUid]?.let { page to it } }
            .takeIf { it.isNotEmpty() }
            ?.let { request to it }
    }
    DialogHost(target = shown) { (request, pages) ->
        // See BundleChangelogHost: only another request starts the fetch over
        key(request) {
            val single = pages.singleOrNull()
            if (single != null) {
                val (page, bundle) = single
                BundleChangelogDialog(
                    src = bundle,
                    onDismissRequest = onDismissRequest,
                    sinceVersion = page.sinceVersion,
                    subject = page.subject
                )
            } else {
                AppChangelogDialog(request = request, pages = pages, onDismissRequest = onDismissRequest)
            }
        }
    }
}

/**
 * Changelog dialog for a bundle, showing what [RemotePatchBundle.fetchChangelog] reads for
 * [sinceVersion] and [subject], with older releases loaded on request.
 *
 * Fetched once and cached; cache invalidated on channel switch.
 */
@Composable
fun DialogHostScope.BundleChangelogDialog(
    src: RemotePatchBundle,
    onDismissRequest: () -> Unit,
    sinceVersion: String? = null,
    subject: ChangelogSubject? = null
) {
    val changelog = rememberBundleChangelogLoader(src, sinceVersion, subject)

    ListDialog(
        onDismissRequest = onDismissRequest,
        accentColor = rememberSourceHeaderColor(src),
        // Start fetch only after the dialog enter animation completes so the shimmer
        // is always visible first, even when data is cached and would resolve instantly
        onEntered = changelog::start,
        // Releases show only their versions, so the header names whose they are, and which app
        // they were narrowed to. It stays the same through loading, so nothing shifts once the
        // entries arrive
        header = {
            ListDialogHeader(
                icon = { modifier -> BundleIcon(bundle = src, modifier = modifier) },
                title = src.displayTitle,
                subtitle = subject?.appNames?.firstOrNull()?.let { stringResource(R.string.changelog_for_app, it) }
                    ?: src.installedVersionSignature?.withVersionPrefix()?.isolateLtr().orEmpty()
            )
        },
        footer = { BundleChangelogFooter(changelog, onDismissRequest) }
    ) {
        BundleChangelogContent(
            state = changelog.state,
            installedVersion = src.installedVersionSignature,
            patchedVersion = sinceVersion,
            older = changelog.olderReleases(),
            modifier = Modifier.weight(1f)
        )
    }
}

/**
 * The changelogs of the sources an app was patched from, a tab and a page for each. Headed by the
 * app rather than by a source, as the tabs name the sources and every page is narrowed to the app.
 *
 * A page is fetched once its tab is first opened, so a source never looked at costs no request.
 */
@Composable
private fun DialogHostScope.AppChangelogDialog(
    request: AppChangelogRequest,
    pages: List<Pair<BundleChangelogRequest, RemotePatchBundle>>,
    onDismissRequest: () -> Unit
) {
    val scope = rememberCoroutineScope()
    // Kept by source, so one deleted under the dialog takes only its own notes with it
    val changelogs = pages.map { (page, src) ->
        key(src.uid) { rememberBundleChangelogLoader(src, page.sinceVersion, page.subject) }
    }

    val pagerState = rememberPagerState { pages.size }
    // The pager settles its own page as the count changes, so a frame can arrive holding an
    // index past the pages a deleted source just left
    val openIndex = pagerState.currentPage.coerceAtMost(pages.lastIndex)

    // Not before the dialog has come in, so the shimmer is always seen first, see BundleChangelogDialog
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(entered, pagerState.settledPage, changelogs) {
        if (entered) changelogs.getOrNull(pagerState.settledPage)?.start()
    }

    ListDialog(
        onDismissRequest = onDismissRequest,
        accentColor = rememberAppColor(request.storePackageName),
        onEntered = { entered = true },
        header = {
            ListDialogHeader(
                icon = { modifier ->
                    AppIcon(
                        packageName = request.packageName,
                        storePackageName = request.storePackageName,
                        contentDescription = null,
                        modifier = modifier
                    )
                },
                title = request.appName,
                subtitle = stringResource(R.string.whats_new),
                // The tabs between the sources stay put while the notes scroll
                content = {
                    SourceTabRow(
                        selectedTabIndex = openIndex,
                        modifier = Modifier.padding(top = Defaults.SpaceSmall)
                    ) {
                        pages.forEachIndexed { index, (_, src) ->
                            SourceTab(
                                source = src,
                                name = src.displayTitle,
                                // The version the source is at, which its newest notes are for
                                detail = src.installedVersionSignature?.withVersionPrefix()?.isolateLtr().orEmpty(),
                                selected = openIndex == index,
                                onClick = { scope.launch { pagerState.animateScrollToPage(index) } }
                            )
                        }
                    }
                }
            )
        },
        // Answers for the page in view, as translating and retrying are about its notes alone
        footer = { BundleChangelogFooter(changelogs[openIndex], onDismissRequest) }
    ) {
        // A remote stays on its source's page, the tabs being the way to the others
        val pageFocus = rememberPagerPageFocus()
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) { index ->
            val (page, src) = pages.getOrNull(index) ?: return@HorizontalPager
            val changelog = changelogs[index]
            BundleChangelogContent(
                state = changelog.state,
                installedVersion = src.installedVersionSignature,
                patchedVersion = page.sinceVersion,
                older = changelog.olderReleases(),
                modifier = pageFocus.fillMaxSize()
            )
        }
    }
}

/** What a changelog dialog ends with for the notes [changelog] holds: closing, and what they allow. */
@Composable
private fun BundleChangelogFooter(changelog: BundleChangelogLoader, onDismissRequest: () -> Unit) {
    when (val current = changelog.state) {
        is BundleChangelogState.Entries -> {
            // An empty changelog has nothing to translate
            val hasList = current.entries.isNotEmpty()
            ChangelogFooter(
                actions = listOf(
                    DialogAction(
                        text = stringResource(R.string.close),
                        onClick = onDismissRequest,
                        emphasis = DialogActionEmphasis.Outlined
                    )
                ),
                translatable = hasList,
                pageUrl = current.latestPageUrl
            )
        }
        is BundleChangelogState.Error -> {
            AppDialogActions(
                actions = listOf(
                    DialogAction(
                        text = stringResource(R.string.retry),
                        onClick = changelog::load,
                        icon = MaterialSymbols.Rounded.Refresh
                    ),
                    DialogAction(
                        text = stringResource(R.string.close),
                        onClick = onDismissRequest,
                        emphasis = DialogActionEmphasis.Outlined
                    )
                ),
                layout = DialogButtonLayout.Vertical
            )
        }
        BundleChangelogState.Loading -> {
            AppDialogOutlinedButton(
                text = stringResource(R.string.close),
                onClick = onDismissRequest,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun BundleChangelogContent(
    state: BundleChangelogState,
    installedVersion: String?,
    patchedVersion: String?,
    older: OlderReleases,
    modifier: Modifier = Modifier
) {
    Crossfade(
        targetState = state,
        animationSpec = tween(Defaults.ANIMATION_DURATION),
        modifier = modifier.fillMaxWidth(),
        label = "changelog_state"
    ) { current ->
        when (current) {
            BundleChangelogState.Loading -> ChangelogListLoading(
                modifier = Modifier.padding(LocalDialogBarInsets.current)
            )
            is BundleChangelogState.Error -> ChangelogError(error = current.throwable)
            is BundleChangelogState.Entries -> {
                // Releases with nothing for the app still leave its history below them to read
                if (current.entries.isEmpty() && older.entries?.isEmpty() == true) {
                    EmptyState(
                        message = stringResource(R.string.changelog_empty),
                        icon = MaterialSymbols.Rounded.History,
                        modifier = Modifier.padding(LocalDialogBarInsets.current)
                    )
                } else {
                    // The release the app was patched with, the point its changes are counted from,
                    // marked where it is listed and named over the history where it is not, as a dev
                    // build or a release with no changes for the app is not
                    val isPatchedListed = patchedVersion != null &&
                            (current.entries + older.entries.orEmpty()).any {
                                it.version.normalizeVersion() == patchedVersion.normalizeVersion()
                            }
                    ChangelogList(
                        entries = current.entries,
                        older = older,
                        // The version a source holds is the one it patches with, nothing on the device
                        badges = buildMap {
                            patchedVersion?.let { put(it, ChangelogBadge.INSTALLED) }
                            installedVersion?.let { put(it, ChangelogBadge.DOWNLOADED) }
                        },
                        olderLabel = patchedVersion?.takeUnless { isPatchedListed }?.let {
                            stringResource(R.string.changelog_patched_with, it.withVersionPrefix().isolateLtr())
                        }
                    )
                }
            }
        }
    }
}

private sealed interface BundleChangelogState {
    data object Loading : BundleChangelogState
    /** [entries] are already filtered to "missed" versions, newest-first. */
    data class Entries(
        val entries: List<ChangelogEntry>,
        val latestPageUrl: String?
    ) : BundleChangelogState
    data class Error(val throwable: Throwable) : BundleChangelogState
}

/**
 * What a changelog dialog shows and loads of one source, for as long as the dialog is up. The
 * notes are read for [src] as it was when the dialog opened, so an update landing underneath does
 * not reset them.
 */
@Stable
private class BundleChangelogLoader(
    private val src: RemotePatchBundle,
    private val sinceVersion: String?,
    private val subject: ChangelogSubject?,
    private val generalChangesHeading: String,
    private val scope: CoroutineScope
) {
    var state: BundleChangelogState by mutableStateOf(BundleChangelogState.Loading)
        private set
    var olderState: OlderBundleState by mutableStateOf(OlderBundleState.Idle)
        private set

    private var started = false

    /** Loads the changelog the first time only, after the dialog has come in. */
    fun start() {
        if (started) return
        started = true
        load()
    }

    /** Loads the changelog, again after it failed. */
    fun load() {
        state = BundleChangelogState.Loading
        scope.launch {
            state = try {
                src.fetchChangelog(sinceVersion, subject, generalChangesHeading)
                    .let { BundleChangelogState.Entries(it.entries, it.latestPageUrl) }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                BundleChangelogState.Error(t)
            }
        }
    }

    fun loadOlder() {
        if (olderState is OlderBundleState.Loading || olderState is OlderBundleState.Loaded) return
        val shown = (state as? BundleChangelogState.Entries)?.entries.orEmpty()
        olderState = OlderBundleState.Loading
        scope.launch {
            olderState = try {
                OlderBundleState.Loaded(src.fetchOlderChangelog(shown, subject, generalChangesHeading))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Kept apart from Idle, so the list waits for a retry instead of loading again
                OlderBundleState.Failed
            }
        }
    }
}

/** The loader of one source's notes, kept for as long as the dialog showing them is up. */
@Composable
private fun rememberBundleChangelogLoader(
    src: RemotePatchBundle,
    sinceVersion: String?,
    subject: ChangelogSubject?
): BundleChangelogLoader {
    val generalChangesHeading = stringResource(R.string.changelog_general_changes)
    val scope = rememberCoroutineScope()
    return remember { BundleChangelogLoader(src, sinceVersion, subject, generalChangesHeading, scope) }
}

/** The releases older than the ones [BundleChangelogLoader] shows, as the list offers to load them. */
private fun BundleChangelogLoader.olderReleases(): OlderReleases {
    val older = olderState
    return OlderReleases(
        entries = (older as? OlderBundleState.Loaded)?.entries,
        isLoading = older is OlderBundleState.Loading,
        isFailed = older is OlderBundleState.Failed,
        onLoad = ::loadOlder
    )
}

private sealed interface OlderBundleState {
    data object Idle : OlderBundleState
    data object Loading : OlderBundleState
    data object Failed : OlderBundleState
    /** [entries] are full-history stable entries, already filtered to exclude what's shown above. */
    data class Loaded(val entries: List<ChangelogEntry>) : OlderBundleState
}

/**
 * Which of the apps a source brings the user wants from it.
 *
 * A source with hundreds of apps is usually added for one or two of them. An app left out here is
 * kept from this source, the same exclusion the per-app source choice records: the source is no
 * longer offered when the app is patched, and no longer brings it to the home screen. An app
 * another source still brings stays there.
 *
 * Laid out like a patch list: a ticked app is brought, a tap answers for one app and the header
 * answers for everything the search left, so the few wanted out of hundreds take one tap there and
 * a few on them. Leaving out the apps the source adds later keeps that cut as it grows.
 *
 * @param initialQuery Query to open filtered by, carried over from the search that found the source.
 */
@Composable
fun DialogHostScope.SourceAppsDialog(
    onDismissRequest: () -> Unit,
    src: PatchBundleSource,
    initialQuery: String = "",
    viewModel: SourceAppsViewModel = koinViewModel()
) {
    // Null until what is kept from the source is read
    val state by remember(src.uid) { viewModel.sourceApps(src.uid) }.collectAsStateWithLifecycle(null)
    val apps = state?.apps.orEmpty()
    val broughtApps = state?.brought.orEmpty()
    val isSourceRead = state?.isSourceRead == true

    // Searchable until the source is read, so a query carried over is not dropped before the
    // apps it was looking for arrive
    val search = rememberSearchFieldState(
        searchable = !isSourceRead || apps.size > 1,
        initialQuery = initialQuery
    )
    val filtered = remember(apps, search.query) {
        apps.filter { appMatchesQuery(it.packageName, it.label, search.query) }
    }

    // Scoped to the search, so bringing or leaving out all never reaches apps out of view
    val allFilteredBrought = remember(filtered, broughtApps) {
        filtered.all { it.packageName in broughtApps }
    }

    fun bring(packageNames: Collection<String>, brought: Boolean) =
        viewModel.setOffered(src.uid, packageNames, offered = brought)

    // The new apps have been seen once the list closes, so the source card stops counting them
    fun dismiss() {
        if (state?.hasNewApps == true) viewModel.markNewAppsSeen(src.uid)
        onDismissRequest()
    }

    // What this source patches in one app, opened by swiping its card
    var patchesFor by remember { mutableStateOf<String?>(null) }
    DialogHost(target = patchesFor) { packageName ->
        BundlePatchesDialog(
            onDismissRequest = { patchesFor = null },
            src = src,
            initialApp = packageName
        )
    }

    ListDialog(
        onDismissRequest = ::dismiss,
        accentColor = rememberSourceHeaderColor(src),
        // Headed by the source, as its patches are
        header = {
            ListDialogHeader(
                icon = { modifier -> BundleIcon(bundle = src, modifier = modifier) },
                title = src.displayTitle,
                subtitle = if (state == null) {
                    pluralStringResource(R.plurals.home_category_app_count, apps.size, apps.size.toString())
                } else {
                    stringResource(R.string.expert_mode_selected_count, broughtApps.size, apps.size)
                },
                search = search,
                searchLabel = stringResource(R.string.home_search_apps),
                // A lone app leaves nothing to search through
                searchEnabled = apps.size > 1,
                // Answers for everything in view at once, so keeping a few apps out of hundreds is
                // one tap here and a few on the apps wanted
                actions = {
                    TitleAction(
                        icon = if (allFilteredBrought) MaterialSymbols.Rounded.Remove_done else MaterialSymbols.Rounded.Done_all,
                        contentDescription = stringResource(
                            if (allFilteredBrought) R.string.deselect_all else R.string.select_all
                        ),
                        // Only the apps that change, so a few left out of hundreds write a few rows
                        onClick = {
                            bring(
                                filtered.mapNotNull { app ->
                                    app.packageName.takeIf { (it in broughtApps) == allFilteredBrought }
                                },
                                brought = !allFilteredBrought
                            )
                        },
                        style = TitleActionStyle.Toggle,
                        active = allFilteredBrought,
                        enabled = filtered.isNotEmpty()
                    )
                }
            )
        },
        footer = {
            AppDialogOutlinedButton(
                text = stringResource(R.string.close),
                onClick = ::dismiss,
                modifier = Modifier.fillMaxWidth()
            )
        },
        hideFooterWhileTyping = true
    ) {
        SearchFieldBackHandler(search)

        DialogLazyList(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(DialogListSpacing)
        ) {
            // Scrolls with the apps, so it gives the list its room back once read
            item(key = "description") {
                Text(
                    text = stringResource(R.string.sources_apps_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = dialogSecondaryTextColor(),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // Not before it is read, so the switch never shows the default before the stored answer
            state?.let { state ->
                item(key = "new_apps") {
                    val bringsNewApps = state.bringsNewApps
                    SettingsSwitchItem(
                        checked = bringsNewApps,
                        onToggle = {
                            viewModel.setBringsNewApps(src.uid, !bringsNewApps, state.listedApps)
                        },
                        icon = MaterialSymbols.Rounded.Auto_awesome,
                        title = stringResource(R.string.sources_apps_new_apps),
                        subtitle = stringResource(R.string.sources_apps_new_apps_description),
                        showBorder = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            if (isSourceRead && filtered.isEmpty() && search.query.isNotBlank()) {
                item(key = "empty_state") {
                    EmptyState(
                        message = stringResource(R.string.search_no_results),
                        icon = MaterialSymbols.Rounded.Search_off,
                        modifier = Modifier.animateItem()
                    )
                }
            }

            items(items = filtered, key = { it.packageName }) { app ->
                val packageName = app.packageName
                val brought = packageName in broughtApps
                val gradientColors = app.metadata?.gradientColors ?: AppCardColorDefaults.defaultGradientColors

                // The card's mark and dimming tell whether the source brings it, so they mean nothing else
                SelectableCard(
                    modifier = Modifier.animatedListItem(this),
                    isSelected = brought,
                    isSelectionMode = true
                ) {
                    SwipeableCardContainer(
                        end = SwipeAction(rememberPatchesSwipeAction(packageName)) { patchesFor = packageName }
                    ) {
                        AppCardLayout(
                            gradientColors = gradientColors,
                            onClick = { bring(listOf(packageName), brought = !brought) },
                            selected = brought,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            val patchCount = app.patchCount
                            AppCardContent(
                                packageName = packageName,
                                packageInfo = null,
                                displayName = app.label,
                                subtitle = AppCardLine(
                                    listOfNotNull(
                                        pluralStringResource(R.plurals.patch_count, patchCount, patchCount.toString()),
                                        // Left out, it would be gone from the home screen but for its install
                                        stringResource(R.string.sources_apps_stays_patched)
                                            .takeIf { !brought && app.isPatched }
                                    ).joinToString(" · ")
                                )
                            ) {
                                FormFactorTags(app.metadata?.formFactors.orEmpty())
                                // Shown until the list is closed once, so it has to catch the eye
                                if (app.isNew) {
                                    StatusBadge(
                                        text = stringResource(R.string.sources_apps_new),
                                        tone = SemanticTone.Primary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Whether an app answers to a search query, by the name the sources give it or by its package. A
 * blank query matches every app, so a search field can be passed through unchecked.
 */
internal fun appMatchesQuery(packageName: String, label: String?, query: String): Boolean =
    query.isBlank() ||
            label?.contains(query, ignoreCase = true) == true ||
            packageName.contains(query, ignoreCase = true)
