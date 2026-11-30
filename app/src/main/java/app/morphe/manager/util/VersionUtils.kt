/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.util

import app.morphe.patcher.patch.compareVersions

/**
 * Strips a leading `v` and surrounding whitespace so version strings from different
 * sources (GitHub tags, JSON metadata, BuildConfig) can be compared without mismatch.
 */
fun String.normalizeVersion(): String = removePrefix("v").trim()

/** Adds the conventional display prefix without duplicating one already supplied by the app. */
fun String.withVersionPrefix(): String = if (startsWith("v")) this else "v$this"

/**
 * The text copied from a version listing, ready to paste into a website search: the version, and
 * the build in brackets after it when the patches require one specific build of that version.
 */
fun copyableVersion(version: String, buildCode: Long?): String =
    if (buildCode != null) "$version ($buildCode)" else version

/**
 * Check if newVersion is newer than oldVersion.
 */
fun isNewerVersion(oldVersion: String?, newVersion: String?): Boolean {
    return compareVersions(oldVersion, newVersion) < 0
}

/**
 * Builds a release page URL for [version] in [repoUrl], on the [CodeHost.releasePath] of its host
 * and the GitHub one for any other. [version] is normalized to include a `v` prefix if absent.
 */
fun releasePageUrl(repoUrl: String, version: String): String {
    val host = SourceUrl.parse(repoUrl)?.codeHost ?: CodeHost.GITHUB
    return "$repoUrl/${host.releasePath(version.withVersionPrefix())}"
}
