/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

/** Why Android keeps a patched APK from replacing the installed app. */
enum class InstallConflictReason {
    /** The two are signed with different keys, as a patched app and its original always are. */
    DIFFERENT_KEY,

    /** The installed app is a patched build too, so patching with the key it was signed with updates it. */
    PATCHED_WITH_OTHER_KEY,

    /** The keys match, but the installed app is newer. */
    NEWER_INSTALLED
}

/**
 * The reason to give for a conflict. The two special ones each name a way around uninstalling,
 * which only works while nothing else blocks the install.
 */
fun installConflictReason(
    keysDiffer: Boolean,
    olderThanInstalled: Boolean,
    installedIsPatched: Boolean
): InstallConflictReason = when {
    !keysDiffer && olderThanInstalled -> InstallConflictReason.NEWER_INSTALLED
    keysDiffer && !olderThanInstalled && installedIsPatched -> InstallConflictReason.PATCHED_WITH_OTHER_KEY
    else -> InstallConflictReason.DIFFERENT_KEY
}
