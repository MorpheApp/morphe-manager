/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import android.content.pm.PackageInfo
import app.morphe.manager.data.room.apps.installed.InstallType
import java.io.File

/** Data class representing an APK item for display. */
data class ApkItemData(
    val packageName: String,
    val displayName: String,
    /** The name the APK is shared and exported under, rather than the one it is stored under. */
    val exportFileName: String,
    val version: String,
    val fileSize: Long,
    /** The APK itself, null where it was no longer on disk when the row was read. */
    val file: File? = null,
    val installType: InstallType? = null,
    val isInstalledOnDevice: Boolean = false,
    val abis: List<String> = emptyList(),
    /** Info of the APK the row stands for, so its icon comes from that APK without another lookup. */
    val packageInfo: PackageInfo? = null,
    /**
     * Package the sources know the app by, which a patched app renamed on the way no longer
     * carries itself. Its color is looked up by this one, as the home screen does.
     */
    val originalPackageName: String = packageName
)

internal val ApkItemData.selectionKey: String
    get() = file?.absolutePath ?: "$packageName:$version"
