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

    // Hints for the Compose compiler on models the UI shows, which bring no UI along
    private val composeHints = setOf("androidx.compose.runtime.Immutable", "androidx.compose.runtime.Stable")

    @Test
    fun `layers below the ui do not depend on it`() = assertNoImports(
        layers = listOf("data", "domain", "network", "notification", "patcher", "service", "util", "worker"),
        forbidden = listOf("$APP.ui.", "androidx.compose.", "androidx.lifecycle.compose.", "coil."),
        allowed = composeHints
    )

    @Test
    fun `view models and their models do not depend on screens`() = assertNoImports(
        layers = listOf("ui/model", "ui/viewmodel"),
        forbidden = listOf("$APP.ui.screen.")
    )

    @Test
    fun `the patcher does not know the app that runs it`() = assertNoImports(
        layers = listOf("patcher"),
        forbidden = listOf("domain", "network", "notification", "service", "worker").map { "$APP.$it." }
    )

    @Test
    fun `utilities stand on their own`() = assertNoImports(
        layers = listOf("util"),
        forbidden = listOf("data", "domain", "network", "notification", "patcher", "service", "worker").map { "$APP.$it." }
    )

    private fun assertNoImports(
        layers: List<String>,
        forbidden: List<String>,
        allowed: Set<String> = emptySet()
    ) {
        val sources = layers.flatMap { layer ->
            root.resolve(layer).walk().filter { it.extension == "kt" }.toList().also {
                assertTrue(it.isNotEmpty(), "No sources in $layer")
            }
        }
        val offending = sources.flatMap { file ->
            file.readLines()
                .filter { it.startsWith("import ") }
                .map { it.removePrefix("import ").substringBefore(" as ").trim() }
                .filter { name -> name !in allowed && forbidden.any(name::startsWith) }
                .map { "${file.relativeTo(root).invariantSeparatorsPath}: $it" }
        }
        assertEquals(emptyList(), offending)
    }

    private companion object {
        const val APP = "app.morphe.manager"
    }
}
