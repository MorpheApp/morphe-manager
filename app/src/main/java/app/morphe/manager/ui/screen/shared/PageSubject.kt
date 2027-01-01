/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.domain.bundles.PatchBundleSource
import app.morphe.manager.domain.repository.PatchBundleRepository
import org.koin.compose.koinInject

/**
 * What a page is about, which [find] picks out of [read], null until that is read. One gone since
 * stays as it was, so a page open on it holds still. A page that finds nothing from the start, such
 * as one opened by a notification about a source deleted since, closes through [onMissing].
 */
@Composable
fun <S : Any, T : Any> rememberSubject(read: S?, onMissing: () -> Unit, find: (S) -> T?): T? {
    val subject = rememberLatest(read?.let(find))
    val isMissing = read != null && subject == null
    LaunchedEffect(isMissing) {
        if (isMissing) onMissing()
    }
    return subject
}

/** The source [uid] a page is about, see [rememberSubject]. */
@Composable
fun rememberSource(uid: Int, onMissing: () -> Unit): PatchBundleSource? {
    val patchBundleRepository: PatchBundleRepository = koinInject()
    val snapshot by patchBundleRepository.snapshot.collectAsStateWithLifecycle()
    return rememberSubject(snapshot, onMissing) { read -> read.sources.find { it.uid == uid } }
}

/** A page until what it is about is read, which it can be opened ahead of as the app starts. */
@Composable
fun PendingPage(onBack: () -> Unit) {
    PageScaffold(header = { PageHeader(title = null, onBack = onBack) }) {
        PageLoading()
    }
}
