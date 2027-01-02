/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import android.app.Application
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.morphe.manager.R
import app.morphe.manager.domain.bundles.PatchBundleSource
import app.morphe.manager.domain.bundles.RemotePatchBundle
import app.morphe.manager.domain.repository.PatchBundleRepository
import app.morphe.manager.domain.repository.PatchBundleRepository.LocalFileCheck
import app.morphe.manager.domain.repository.SourceMuteRepository
import app.morphe.manager.notification.UserMessages
import app.morphe.manager.patcher.patch.PatchBundleInfo
import app.morphe.manager.ui.model.NewSourceOptions
import app.morphe.manager.ui.model.SourceLink
import app.morphe.manager.ui.model.SourceScope
import app.morphe.manager.ui.model.navigation.Screen
import app.morphe.manager.util.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.InputStream
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** How long an added source is waited on before its app list is no longer opened for it. */
private val NEW_SOURCE_LOAD_TIMEOUT = 10.minutes

/**
 * The patch sources as the user manages them: adding them from links and files, changing and
 * removing them. Owned by [HomeViewModel], so what it has begun goes on whichever screen is open.
 */
class HomeSources(
    private val coroutineScope: CoroutineScope,
    /** Opens the app list of a source added with its apps to be chosen. */
    private val navigator: Navigator,
    /** The app list, which hints at the swipe gestures once a source is added. */
    private val apps: HomeApps,
    app: Application,
    private val messages: UserMessages,
    private val patchBundleRepository: PatchBundleRepository,
    private val sourceMuteRepository: SourceMuteRepository
) {
    private val contentResolver: ContentResolver = app.contentResolver

    /**
     * The import [check] calls for, as [importLocalFiles] takes it: a new bundle as a source of its
     * own, another version of a local source into it. Null for a file that adds nothing.
     */
    private fun importOf(uri: Uri, check: LocalFileCheck?): Pair<Uri, Int?>? = when (check) {
        is LocalFileCheck.New -> uri to null
        is LocalFileCheck.Update -> uri to check.uid
        else -> null
    }

    /** Imports the file at [uri], into the local source it is another version of, if any. */
    fun importFile(uri: Uri, check: LocalFileCheck, options: NewSourceOptions) =
        add(imports = listOfNotNull(importOf(uri, check)), options = options)

    /**
     * Adds a remote source for each of [urls] and imports [files], a new bundle as a source of its
     * own and another version of a local source into it, as its update action would. Files already
     * added are left out. Each new source starts with [options], see [onSourcesAdded].
     */
    fun addSources(urls: List<String>, files: List<PickedBundle>, options: NewSourceOptions) =
        add(urls, files.mapNotNull { importOf(it.uri, it.check) }, options)

    /** Local source waiting for a replacement file, so the picker result knows what it updates. */
    var localBundleUpdateUid by mutableStateOf<Int?>(null)

    /** Downloads the patch updates a check left to the user, as the user asked for them. */
    fun downloadPendingUpdates() {
        coroutineScope.launch { patchBundleRepository.updateCheckAndAwait(allowUnsafeNetwork = true) }
    }

    /**
     * Adds a remote source for each of [urls], downloaded together as one update, and imports each of
     * [imports], see [importLocalFiles]. Each new source starts with [options], see [onSourcesAdded],
     * and brings as much as [scope] asks for.
     */
    private fun add(
        urls: List<String> = emptyList(),
        imports: List<Pair<Uri, Int?>> = emptyList(),
        options: NewSourceOptions = NewSourceOptions(),
        scope: SourceScope = SourceScope.Whole
    ) = coroutineScope.launch {
        val added = withContext(NonCancellable) {
            val remote = if (urls.isEmpty()) emptyList() else {
                patchBundleRepository.createRemotes(
                    urls, keptApps = scope.keptApps, usePrerelease = options.usePrerelease
                )
            }
            remote + importLocalFiles(imports)
        }
        onSourcesAdded(added, options, scope)
    }

    /**
     * Imports each file, as a new local source or into the one its uid names, one after another
     * under one import message.
     *
     * @return The uids of the new sources, without the ones updated in place.
     */
    private suspend fun importLocalFiles(imports: List<Pair<Uri, Int?>>): List<Int> {
        if (imports.isEmpty()) return emptyList()
        val importing = messages.showUntilDismissed(R.string.importing_ellipsis)
        val imported = try {
            imports.map { [uri, replacingUid] -> replacingUid to importLocalFile(uri, replacingUid) }
        } finally {
            importing.dismiss()
        }
        // A file that failed has already said why
        if (imported.any { [_, uid] -> uid != null }) messages.show(R.string.imported_successfully)
        // Two files carrying the same bundle land on the same source
        return imported.mapNotNull { [replacingUid, uid] -> uid.takeIf { replacingUid == null } }.distinct()
    }

    /**
     * With [NewSourceOptions.chooseApps] opens the app list of each of [uids] that has apps to list
     * as its patches load, then hints at the swipe gestures of the source cards. The lists come up
     * one after another once the user is back on the main screen.
     *
     * A source only appears among the loaded ones once its patches are in, which is also what the
     * list is built from. The sources load together, so they are taken as each one arrives rather
     * than in turn, and one that never loads holds back none of the others.
     *
     * A source added for less than the whole of it has left out its other apps as it loaded, see
     * [PatchBundleRepository.createRemotes]. They were never offered, so none of them is new to the
     * user, and a source that turns out not to have what [scope] asks for is added as any other.
     */
    private suspend fun onSourcesAdded(uids: List<Int>, options: NewSourceOptions, scope: SourceScope) {
        if (uids.isEmpty()) return

        val pending = uids.toMutableList()
        val loaded = mutableMapOf<Int, PatchBundleInfo>()
        withTimeoutOrNull(NEW_SOURCE_LOAD_TIMEOUT) {
            patchBundleRepository.allBundlesInfoFlow.first { info ->
                pending.removeAll { uid ->
                    val bundle = info[uid] ?: return@removeAll false
                    loaded[uid] = bundle
                    // Universal patches put no app on the home screen, so there would be nothing to list
                    if (options.chooseApps && bundle.listedApps.isNotEmpty()) {
                        navigator.openOver(Screen.Home, Screen.SourceApps(uid))
                    }
                    true
                }
                pending.isEmpty()
            }
        }
        if (scope != SourceScope.Whole) withContext(NonCancellable) {
            loaded.forEach { [uid, bundle] ->
                if (scope.isMetBy(bundle)) sourceMuteRepository.markNewAppsSeen(uid)
                else sourceMuteRepository.resetForBundle(uid)
            }
        }
        delay(1.5.seconds)
        apps.triggerSwipeGestureHint()
    }

    /**
     * Points an existing local source at a newly picked file. Adding the updated file instead
     * would create a second source and strand the patch selection on the old one.
     */
    fun updateLocalSource(uid: Int, patchBundle: Uri) = add(imports = listOf(patchBundle to uid))

    fun removeSources(bundles: List<PatchBundleSource>) = coroutineScope.launch {
        patchBundleRepository.remove(*bundles.toTypedArray())
    }

    /** Flips each of [bundles], on or off. */
    fun toggleSources(bundles: List<PatchBundleSource>) = coroutineScope.launch {
        patchBundleRepository.disable(*bundles.toTypedArray())
    }

    /** Downloads [bundles] again, a failed one from scratch, telling the user how it went. */
    fun updateSources(bundles: List<RemotePatchBundle>) = coroutineScope.launch {
        patchBundleRepository.updateOrRepair(bundles, showMessage = true)
    }

    /**
     * Updates the sources at [endpoints] again once the local network is allowed. A connection
     * still waiting goes through by itself, so only the sources whose update already gave up are.
     */
    fun retryLocalNetworkSources(endpoints: Collection<String>) = coroutineScope.launch {
        val updating = patchBundleRepository.activeUpdateUidsFlow.value
        val failed = patchBundleRepository.sources.value
            .filterIsInstance<RemotePatchBundle>()
            .filter { it.enabled && it.endpoint in endpoints && it.uid !in updating }
        patchBundleRepository.updateOrRepair(failed, showMessage = true)
    }

    fun reorderSources(orderedUids: List<Int>) = coroutineScope.launch {
        patchBundleRepository.reorderBundles(orderedUids)
    }

    fun setUsePrerelease(bundles: List<PatchBundleSource>, usePrerelease: Boolean) = coroutineScope.launch {
        patchBundleRepository.setUsePrerelease(bundles.mapTo(mutableSetOf()) { it.uid }, usePrerelease)
    }

    fun setUseExperimentalVersions(bundles: List<PatchBundleSource>, useExperimental: Boolean) = coroutineScope.launch {
        patchBundleRepository.setUseExperimentalVersions(bundles.mapTo(mutableSetOf()) { it.uid }, useExperimental)
    }

    /** Trusts the key [bundle] is signed with now, after the user accepted the change. */
    fun trustNewSigningKey(bundle: RemotePatchBundle) = coroutineScope.launch {
        patchBundleRepository.trustNewSigningKey(bundle)
    }

    fun changeSourceLink(bundle: RemotePatchBundle, url: String) = coroutineScope.launch {
        patchBundleRepository.changeRemoteLink(bundle, url)
    }

    /** @return The uid of the source [patchBundle] landed under, or null when it could not be read. */
    private suspend fun importLocalFile(patchBundle: Uri, replacingUid: Int?): Int? {
        val permissionFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION
        var persistedPermission = false
        try {
            contentResolver.takePersistableUriPermission(patchBundle, permissionFlags)
            persistedPermission = true
        } catch (_: SecurityException) {
            // Provider may not support persistable permissions; fall back to transient grant
        }

        val openStream: suspend () -> InputStream = { contentResolver.openBundleFile(patchBundle) }
        return try {
            if (replacingUid != null) {
                patchBundleRepository.replaceLocal(replacingUid, openStream)
            } else {
                patchBundleRepository.createLocal(openStream)
            }
        } finally {
            if (persistedPermission) {
                try {
                    contentResolver.releasePersistableUriPermission(
                        patchBundle,
                        permissionFlags
                    )
                } catch (_: SecurityException) {
                    // Ignore if provider revoked or already released
                }
            }
        }
    }

    /**
     * Adds the source a [link] names, as much of it as the link asks for.
     *
     * A link for one app from a source that is already here only asks for that app, so it is
     * brought back to the source rather than the source being refused as a duplicate.
     */
    fun addLinked(link: SourceLink, options: NewSourceOptions) {
        val scope = link.scope
        val existingUid = patchBundleRepository.existingSourceUid(link.url)
        if (scope is SourceScope.App && existingUid != null) {
            coroutineScope.launch { sourceMuteRepository.unmuteApps(existingUid, listOf(scope.packageName)) }
        } else {
            add(urls = listOf(link.url), options = options, scope = scope)
        }
    }

    /** Names [bundle] [displayName], or gives it back its own name when that is blank. */
    fun renameSource(bundle: PatchBundleSource, displayName: String) = coroutineScope.launch {
        val newName = displayName.trim().ifEmpty { null }
        when (patchBundleRepository.setDisplayName(bundle.uid, newName)) {
            PatchBundleRepository.DisplayNameUpdateResult.SUCCESS ->
                messages.show(R.string.sources_dialog_renamed, newName ?: bundle.name)
            PatchBundleRepository.DisplayNameUpdateResult.NO_CHANGE -> {}
            PatchBundleRepository.DisplayNameUpdateResult.DUPLICATE ->
                messages.show(R.string.sources_dialog_duplicate_name_error)
            PatchBundleRepository.DisplayNameUpdateResult.NOT_FOUND ->
                messages.show(R.string.sources_dialog_missing_error)
        }
    }
}
