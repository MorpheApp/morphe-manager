/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared

import android.annotation.SuppressLint
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import app.morphe.manager.domain.manager.BackgroundType
import app.morphe.manager.ui.screen.shared.backgrounds.*

/**
 * Animated background with multiple visual styles.
 * Creates subtle floating effects that can be used across all screens.
 *
 * When [type] is [BackgroundType.RANDOM], [resolvedType] must be provided,
 * it holds the already-resolved random type from the ViewModel so the choice
 * stays stable for the current session/interval.
 *
 * @param speedMultiplier How fast the background moves, where 1 is its normal speed and 0 stops it.
 */
@Composable
@SuppressLint("ModifierParameter")
fun AnimatedBackground(
    type: BackgroundType = BackgroundType.CIRCLES,
    resolvedType: BackgroundType? = null,
    enableParallax: Boolean = true,
    speedMultiplier: () -> Float = { 1f },
    patchingCompleted: () -> Boolean = { false }
) {
    val effectiveType = if (type == BackgroundType.RANDOM) {
        resolvedType ?: BackgroundType.CIRCLES
    } else {
        type
    }

    val speed = speedMultiplier()
    // A background that stands still does not follow the tilt of the device either
    val parallax = enableParallax && speed != 0f
    val completed = patchingCompleted()

    // No background blends across its own layers, so clipping alone is enough. Compositing offscreen
    // would allocate a full-screen render target and re-composite it every frame for nothing
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
    ) {
        when (effectiveType) {
            BackgroundType.CIRCLES -> CirclesBackground(enableParallax = parallax, speedMultiplier = speed, patchingCompleted = completed)
            BackgroundType.RINGS -> RingsBackground(enableParallax = parallax, speedMultiplier = speed, patchingCompleted = completed)
            BackgroundType.MESH -> MeshBackground(enableParallax = parallax, speedMultiplier = speed, patchingCompleted = completed)
            BackgroundType.SPIDER_WEB -> SpiderWebBackground(enableParallax = parallax, speedMultiplier = speed)
            BackgroundType.SPACE -> SpaceBackground(enableParallax = parallax, speedMultiplier = speed, patchingCompleted = completed)
            BackgroundType.SHAPES -> ShapesBackground(enableParallax = parallax, speedMultiplier = speed, patchingCompleted = completed)
            BackgroundType.SNOW -> SnowBackground(enableParallax = parallax, speedMultiplier = speed, patchingCompleted = completed)
            BackgroundType.GRID -> GridBackground(enableParallax = parallax, speedMultiplier = speed, patchingCompleted = completed)
            BackgroundType.PARTICLES -> ParticlesBackground(enableParallax = parallax, speedMultiplier = speed, patchingCompleted = completed)
            BackgroundType.LAVA -> LavaBackground(enableParallax = parallax, speedMultiplier = speed, patchingCompleted = completed)
            BackgroundType.MATRIX -> MatrixBackground(enableParallax = parallax, speedMultiplier = speed, patchingCompleted = completed)
            BackgroundType.HALLOWEEN -> HalloweenBackground(enableParallax = parallax, speedMultiplier = speed, patchingCompleted = completed)
            BackgroundType.FIREWORKS -> FireworksBackground(enableParallax = parallax, speedMultiplier = speed, patchingCompleted = completed)
            BackgroundType.NONE -> Unit
            // effectiveType is never RANDOM (resolved above), but the branch is required for exhaustiveness
            BackgroundType.RANDOM -> Unit
        }
    }
}
