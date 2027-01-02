/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

/** Which of the APKs kept on the device a list of them holds. */
enum class SavedApkType {
    /** What patching built. */
    PATCHED,

    /** What was patched, kept for patching it again. */
    ORIGINAL
}
