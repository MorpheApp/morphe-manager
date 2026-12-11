/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.util

/** Regions where Chinese is written in the Traditional script, for a locale that names no script. */
val TRADITIONAL_CHINESE_REGIONS = setOf("TW", "HK", "MO")

private const val LEFT_TO_RIGHT_ISOLATE = '\u2066'
private const val POP_DIRECTIONAL_ISOLATE = '\u2069'

/**
 * Wraps the string in Unicode isolate marks so a left-to-right token (version name, URL,
 * package name) keeps its internal order when placed inside right-to-left UI text.
 */
fun String.isolateLtr(): String = "$LEFT_TO_RIGHT_ISOLATE$this$POP_DIRECTIONAL_ISOLATE"
