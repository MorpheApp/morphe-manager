/*
 * Copyright 2027 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.shared.backgrounds

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.StrokeCap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * A gently breathing silk web with spring-like movement at its intersections and a small spider
 * that patrols the strands. The drawing uses the shared background clock and parallax sensor.
 */
@Composable
fun SpiderWebBackground(
    modifier: Modifier = Modifier,
    enableParallax: Boolean = true,
    speedMultiplier: Float = 1f
) {
    val palette = themePalette()
    val parallax = rememberParallaxState(enableParallax = enableParallax, sensitivity = 0.35f)
    val time = rememberAnimatedTime(speedMultiplier)

    Spacer(
        modifier = modifier
            .fillMaxSize()
            .drawWithCache {
                val center = Offset(size.width * 0.5f, size.height * 0.5f)
                val webRadius = size.minDimension * 0.455f
                val lineWidth = 0.85f * density
                val accent = palette[0]
                val silk = palette[1]
                val teal = Color(0xFF35C8D0)
                onDrawBehind {
                    drawSpiderWeb(
                        center = Offset(
                            center.x + parallax.tiltX.value * density * 7f,
                            center.y + parallax.tiltY.value * density * 7f
                        ),
                        radius = webRadius,
                        timeSeconds = time.value / 1000f,
                        lineWidth = lineWidth,
                        accent = accent,
                        silk = silk,
                        teal = teal
                    )
                }
            }
    )
}

private fun DrawScope.drawSpiderWeb(
    center: Offset,
    radius: Float,
    timeSeconds: Float,
    lineWidth: Float,
    accent: Color,
    silk: Color,
    teal: Color
) {
    val rings = 10
    val spokes = 20
    val segments = 72
    val twoPi = 2f * PI.toFloat()
    val pulse = sin(timeSeconds * 0.7f)

    // A restrained center glow gives the strands some depth without obscuring the background.
    drawCircle(
        color = teal,
        radius = radius * 0.17f,
        center = center,
        alpha = 0.035f + 0.012f * pulse
    )

    // Each radial strand passes through all ten springing intersections.
    for (spoke in 0 until spokes) {
        val baseAngle = twoPi * spoke / spokes
        var previous = center
        for (ring in 1..rings) {
            val fraction = ring / rings.toFloat()
            val angle = baseAngle + sin(timeSeconds * 0.85f + ring * 0.63f + spoke * 0.31f) * 0.006f
            val spring = sin(timeSeconds * 1.35f - spoke * 0.42f + ring * 0.58f) *
                (radius * 0.0045f) * (1f - fraction * 0.35f)
            val pointRadius = radius * fraction + spring
            val point = Offset(
                center.x + cos(angle) * pointRadius,
                center.y + sin(angle) * pointRadius
            )
            drawLine(
                color = if (spoke % 5 == 0) teal.copy(alpha = 0.27f) else silk.copy(alpha = 0.19f),
                start = previous,
                end = point,
                strokeWidth = lineWidth * if (spoke % 5 == 0) 1.15f else 0.8f,
                cap = StrokeCap.Round
            )
            previous = point
        }
    }

    // Ten concentric rings. Their small travelling wave is what makes the silk feel alive.
    for (ring in 1..rings) {
        val baseRadius = radius * ring / rings.toFloat()
        val ringColor = if (ring % 3 == 0) accent else silk
        for (segment in 0 until segments) {
            val a0 = twoPi * segment / segments
            val a1 = twoPi * (segment + 1) / segments
            val r0 = baseRadius + sin(timeSeconds * 0.92f - a0 * 2.4f + ring * 0.47f) * radius * 0.006f
            val r1 = baseRadius + sin(timeSeconds * 0.92f - a1 * 2.4f + ring * 0.47f) * radius * 0.006f
            val p0 = Offset(center.x + cos(a0) * r0, center.y + sin(a0) * r0)
            val p1 = Offset(center.x + cos(a1) * r1, center.y + sin(a1) * r1)
            drawLine(
                color = ringColor.copy(alpha = 0.16f + (ring % 3) * 0.025f),
                start = p0,
                end = p1,
                strokeWidth = lineWidth * if (ring % 5 == 0) 1.2f else 0.82f,
                cap = StrokeCap.Round
            )
        }
    }

    // A small eight-legged spider follows an inner strand, with its legs moving as it walks.
    val spiderAngle = timeSeconds * 0.22f + 0.8f
    val spiderRadius = radius * 0.47f
    val spiderCenter = Offset(
        center.x + cos(spiderAngle) * spiderRadius,
        center.y + sin(spiderAngle) * spiderRadius
    )
    val bodyRadius = radius * 0.018f
    val legColor = teal.copy(alpha = 0.9f)
    for (leg in 0 until 8) {
        val side = if (leg < 4) -1f else 1f
        val index = if (leg < 4) leg else leg - 4
        val spread = (index - 1.5f) * 0.52f
        val phase = timeSeconds * 5.2f + leg * 1.1f
        val direction = spiderAngle + spread + if (side < 0f) -0.95f else 0.95f
        val shoulder = Offset(
            spiderCenter.x + cos(direction) * bodyRadius * 0.55f,
            spiderCenter.y + sin(direction) * bodyRadius * 0.55f
        )
        val reach = bodyRadius * (2.5f + 0.35f * sin(phase))
        val elbow = Offset(
            spiderCenter.x + cos(direction + side * 0.42f) * reach,
            spiderCenter.y + sin(direction + side * 0.42f) * reach
        )
        val foot = Offset(
            spiderCenter.x + cos(direction + side * 0.18f) * reach * 1.8f,
            spiderCenter.y + sin(direction + side * 0.18f) * reach * 1.8f
        )
        drawLine(legColor, shoulder, elbow, lineWidth * 1.45f, cap = StrokeCap.Round)
        drawLine(legColor, elbow, foot, lineWidth * 1.2f, cap = StrokeCap.Round)
    }
    drawCircle(color = accent.copy(alpha = 0.95f), radius = bodyRadius * 0.9f, center = spiderCenter)
    drawCircle(
        color = teal,
        radius = bodyRadius * 0.58f,
        center = Offset(
            spiderCenter.x + cos(spiderAngle) * bodyRadius * 1.15f,
            spiderCenter.y + sin(spiderAngle) * bodyRadius * 1.15f
        )
    )
}
