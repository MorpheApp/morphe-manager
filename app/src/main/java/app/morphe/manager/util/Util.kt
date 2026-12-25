/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 *
 * Original hard forked code:
 * https://github.com/Jman-Github/Universal-ReVanced-Manager/blob/597b3173a004f5a9aae54326046dd7fd4c5b7777/app/src/main/java/app/revanced/manager/util/Util.kt
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.manager.util

/** bundleUid → set of selected patch names. */
typealias PatchSelection = Map<Int, Set<String>>
/** bundleUid → patchName → optionKey → value. */
typealias Options = Map<Int, Map<String, Map<String, Any?>>>

/** Returns the most meaningful available message from this throwable. */
fun Throwable.simpleMessage() = this.message ?: this.cause?.message ?: this::class.simpleName

/**
 * Returns a human-readable Android version name for this SDK integer.
 */
fun Int.androidVersionName(): String = when (this) {
    37 -> "17"
    36 -> "16"
    35 -> "15"
    34 -> "14"
    33 -> "13"
    32 -> "12L"
    31 -> "12"
    30 -> "11"
    29 -> "10"
    28 -> "9"
    27 -> "8.1"
    26 -> "8.0"
    else -> "$this" // future or very old SDK - just use the number
}

/** The [E] entry named [name], or null when nothing matches, as for a stale persisted value. */
inline fun <reified E : Enum<E>> enumByNameOrNull(name: String?): E? =
    enumValues<E>().firstOrNull { it.name == name }
