/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import app.morphe.manager.util.ChangelogSubject

/**
 * What a changelog dialog shows: the source it reads, the version "new" is measured from,
 * and the app the entries are narrowed to.
 */
data class BundleChangelogRequest(
    val bundleUid: Int,
    val sinceVersion: String? = null,
    val subject: ChangelogSubject? = null
)

/**
 * What "What's new" shows for an install: the changelog of each source it was patched from, in the
 * order of their tabs, and the app they are read for.
 *
 * @param packageName Package the install goes by, whose icon heads the dialog.
 * @param storePackageName Package of the app it was patched from, which its color is known by.
 */
data class AppChangelogRequest(
    val packageName: String,
    val storePackageName: String,
    val appName: String,
    val sources: List<BundleChangelogRequest>
)
