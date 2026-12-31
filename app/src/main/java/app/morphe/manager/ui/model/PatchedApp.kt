/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import kotlinx.serialization.Serializable

/**
 * An app patched here, as the pages about it are headed.
 *
 * @param packageName The package it is installed as.
 * @param originalPackageName The package the sources know it by, which patching may have changed.
 * @param name What the page it was opened from calls it.
 */
@Serializable
data class PatchedApp(
    val packageName: String,
    val originalPackageName: String,
    val name: String
)
