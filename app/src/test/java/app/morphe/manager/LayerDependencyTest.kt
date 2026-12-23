/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Dependencies run one way, from the UI down, so what lies below it works without a screen. */
class LayerDependencyTest {
    private val root = File("src/main/java/app/morphe/manager")

    private val layersBelowUi =
        listOf("data", "domain", "network", "notification", "patcher", "service", "util", "worker")

    private val uiPackages = listOf("app.morphe.manager.ui.", "androidx.compose.", "androidx.lifecycle.compose.", "coil.")

    // Hints for the Compose compiler on models the UI shows, which bring no UI along
    private val allowed = setOf("androidx.compose.runtime.Immutable", "androidx.compose.runtime.Stable")

    @Test
    fun `layers below the ui do not depend on it`() {
        val sources = layersBelowUi.flatMap { layer ->
            root.resolve(layer).walk().filter { it.extension == "kt" }.toList().also {
                assertTrue(it.isNotEmpty(), "No sources in $layer")
            }
        }
        val offending = sources.flatMap { file ->
            file.readLines()
                .filter { it.startsWith("import ") }
                .map { it.removePrefix("import ").substringBefore(" as ").trim() }
                .filter { name -> name !in allowed && uiPackages.any(name::startsWith) }
                .map { "${file.relativeTo(root).invariantSeparatorsPath}: $it" }
        }
        assertEquals(emptyList(), offending)
    }
}
